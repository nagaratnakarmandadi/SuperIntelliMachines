"""Policy validation engine that runs P1-P12 validators against expense claims.

Supports editable policy rules: update `policy_rules.json` (directly or via
`save_policy` / `update_policy_rule`) and re-run without modifying any code.

CLI usage:
    python policy_engine.py
    python policy_engine.py --policy policy_rules.json --input test_receipts --output results/validation_results.json
"""

from __future__ import annotations

import argparse
import json
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Union

from validators import (
    STATUS_FLAG,
    STATUS_PASS,
    STATUS_PENDING_APPROVAL,
    STATUS_REJECT,
    STATUS_SEVERITY,
    STATUS_SKIPPED,
    get_claim_amount,
    make_result,
    month_key,
    norm_category,
    norm_str,
    p1_submission,
    p2_receipts,
    p3_hotel,
    p4_meals,
    p5_client_meals,
    p6_local_travel,
    p7_intercity,
    p8_laundry,
    p9_non_reimbursable,
    p10_duplicates,
    p11_business_purpose,
    p12_approvals,
    parse_date,
    resolve_city_tier,
)

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_POLICY_PATH = BASE_DIR / "policy_rules.json"
DEFAULT_INPUT_DIR = BASE_DIR / "test_receipts"
DEFAULT_OUTPUT_PATH = BASE_DIR / "results" / "validation_results.json"

ValidatorFn = Callable[[Dict[str, Any], Dict[str, Any], Dict[str, Any]], Dict[str, Any]]

VALIDATOR_ORDER: List[tuple[str, ValidatorFn]] = [
    ("P1", p1_submission.validate),
    ("P2", p2_receipts.validate),
    ("P3", p3_hotel.validate),
    ("P4", p4_meals.validate),
    ("P5", p5_client_meals.validate),
    ("P6", p6_local_travel.validate),
    ("P7", p7_intercity.validate),
    ("P8", p8_laundry.validate),
    ("P9", p9_non_reimbursable.validate),
    ("P10", p10_duplicates.validate),
    ("P11", p11_business_purpose.validate),
    ("P12", p12_approvals.validate),
]

CUMULATIVE_RULES = {"P2", "P4", "P6", "P8"}


def load_policy(policy_path: Union[str, Path] = DEFAULT_POLICY_PATH) -> Dict[str, Any]:
    """Load policy rules JSON from disk."""
    path = Path(policy_path)
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def save_policy(policy: Dict[str, Any], policy_path: Union[str, Path] = DEFAULT_POLICY_PATH) -> Path:
    """Persist an edited policy rules dict back to JSON."""
    path = Path(policy_path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as fh:
        json.dump(policy, fh, indent=2, ensure_ascii=False)
        fh.write("\n")
    return path


def update_policy_rule(
    rule_id: str,
    updates: Dict[str, Any],
    policy_path: Union[str, Path] = DEFAULT_POLICY_PATH,
) -> Dict[str, Any]:
    """Helper for UI/apps to modify a rule's parameters and save without touching code."""
    policy = load_policy(policy_path)
    rules = policy.setdefault("rules", {})
    if rule_id not in rules:
        raise KeyError(f"Unknown rule_id: {rule_id}")
    rules[rule_id].update(updates)
    save_policy(policy, policy_path)
    return policy


def get_city_tier(city: str, policy: Optional[Dict[str, Any]] = None) -> str:
    """Public helper returning tier_1, tier_2, or tier_3 for a city."""
    active_policy = policy if policy is not None else load_policy()
    return resolve_city_tier(city, active_policy)


def load_claims_from_path(input_path: Union[str, Path] = DEFAULT_INPUT_DIR) -> List[Dict[str, Any]]:
    """Load claims from a single JSON file or all JSON files inside a directory.

    Each JSON file may contain:
      - a single claim dict
      - a list of claim dicts
      - a dict with a "claims" list
    """
    path = Path(input_path)
    files: List[Path] = []
    if path.is_dir():
        files = sorted(path.glob("*.json"))
    elif path.is_file():
        files = [path]
    else:
        raise FileNotFoundError(f"Input path does not exist: {path}")

    claims: List[Dict[str, Any]] = []
    for file_path in files:
        with file_path.open("r", encoding="utf-8") as fh:
            payload = json.load(fh)
        if isinstance(payload, list):
            for item in payload:
                if isinstance(item, dict):
                    item = dict(item)
                    item.setdefault("_source_file", file_path.name)
                    claims.append(item)
        elif isinstance(payload, dict):
            if isinstance(payload.get("claims"), list):
                for item in payload["claims"]:
                    if isinstance(item, dict):
                        item = dict(item)
                        item.setdefault("_source_file", file_path.name)
                        claims.append(item)
            else:
                item = dict(payload)
                item.setdefault("_source_file", file_path.name)
                claims.append(item)

    for idx, claim in enumerate(claims, start=1):
        claim.setdefault("claim_id", f"CLM-{idx:04d}")
    return claims


def _build_context(claims: List[Dict[str, Any]], policy: Dict[str, Any]) -> Dict[str, Any]:
    """Pre-compute cross-claim context needed by P2, P4, P8, P10, and P12."""
    hotel_cats = {
        norm_category(c)
        for c in ((policy.get("rules") or {}).get("P3") or {}).get(
            "applicable_categories", ["hotel", "lodging", "accommodation", "stay"]
        )
    }

    hotel_breakfast_dates: set[tuple[str, str]] = set()
    trip_nights_map: Dict[tuple[str, str], int] = {}
    employee_monthly_totals: Dict[tuple[str, str], float] = {}

    for claim in claims:
        emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
        exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
        amount = get_claim_amount(claim)

        # Monthly totals for P12
        m_key = (emp_id, month_key(exp_date))
        employee_monthly_totals[m_key] = round(employee_monthly_totals.get(m_key, 0.0) + amount, 2)

        # Hotel metadata for P4 & P8
        category = norm_category(claim.get("category"))
        if category in hotel_cats:
            nights = 0
            if claim.get("nights") is not None:
                try:
                    nights = max(0, int(claim["nights"]))
                except (TypeError, ValueError):
                    nights = 0
            check_in = parse_date(claim.get("check_in"))
            check_out = parse_date(claim.get("check_out"))
            if nights == 0 and check_in and check_out and check_out > check_in:
                nights = (check_out - check_in).days

            trip_key = norm_str(claim.get("trip") or claim.get("trip_id") or claim.get("trip_name"))
            if trip_key and nights > 0:
                tk = (emp_id, trip_key)
                trip_nights_map[tk] = trip_nights_map.get(tk, 0) + nights

            if claim.get("includes_breakfast"):
                explicit_dates = claim.get("breakfast_dates")
                if isinstance(explicit_dates, list) and explicit_dates:
                    for raw_d in explicit_dates:
                        parsed = parse_date(raw_d)
                        if parsed:
                            hotel_breakfast_dates.add((emp_id, parsed.isoformat()))
                elif check_in and check_out and check_out > check_in:
                    num_days = (check_out - check_in).days
                    for offset in range(1, num_days + 1):
                        hotel_breakfast_dates.add((emp_id, (check_in + timedelta(days=offset)).isoformat()))
                elif exp_date:
                    hotel_breakfast_dates.add((emp_id, exp_date.isoformat()))

    return {
        "hotel_breakfast_dates": hotel_breakfast_dates,
        "trip_nights_map": trip_nights_map,
        "employee_monthly_totals": employee_monthly_totals,
        "no_receipt_monthly_totals": {},
        "daily_meal_totals": {},
        "daily_local_travel_totals": {},
        "daily_laundry_totals": {},
        "seen_bill_numbers": {},
        "seen_vendor_date_amount": {},
    }


def _claim_sort_key(claim: Dict[str, Any]) -> tuple[str, str, str]:
    exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
    sub_date = parse_date(claim.get("submission_date"))
    return (
        exp_date.isoformat() if exp_date else "9999-12-31",
        sub_date.isoformat() if sub_date else "9999-12-31",
        str(claim.get("claim_id", "")),
    )


def validate_claims(
    claims: List[Dict[str, Any]],
    policy: Optional[Dict[str, Any]] = None,
    policy_path: Union[str, Path] = DEFAULT_POLICY_PATH,
) -> Dict[str, Any]:
    """Validate a list of claims against the active policy and return full structured results."""
    active_policy = policy if policy is not None else load_policy(policy_path)
    ordered_claims = sorted(claims, key=_claim_sort_key)
    context = _build_context(ordered_claims, active_policy)

    claim_results: List[Dict[str, Any]] = []
    status_counts = {
        STATUS_PASS: 0,
        STATUS_PENDING_APPROVAL: 0,
        STATUS_FLAG: 0,
        STATUS_REJECT: 0,
    }
    by_rule_summary: Dict[str, Dict[str, Any]] = {
        rule_id: {
            "area": ((active_policy.get("rules") or {}).get(rule_id) or {}).get("area", rule_id),
            "enabled": bool(((active_policy.get("rules") or {}).get(rule_id) or {}).get("enabled", True)),
            "passed": 0,
            "pending_approval": 0,
            "flagged": 0,
            "rejected": 0,
            "skipped": 0,
        }
        for rule_id, _ in VALIDATOR_ORDER
    }

    total_claimed = 0.0
    total_disallowed = 0.0
    total_reimbursable = 0.0

    for claim in ordered_claims:
        claimed_amount = get_claim_amount(claim)
        # Evaluate P10 and P9 first so duplicate or wholly non-reimbursable claims do not pollute cumulative caps
        p10_res = p10_duplicates.validate(claim, active_policy, context)
        is_duplicate = p10_res["status"] == STATUS_REJECT
        p9_res = p9_non_reimbursable.validate(claim, active_policy, context)
        is_whole_non_reimbursable = (
            p9_res["status"] == STATUS_REJECT
            and (p9_res.get("details") or {}).get("match_type") in {"category", "description"}
        )

        rule_results: List[Dict[str, Any]] = []
        overall_status = STATUS_PASS
        required_approvals: List[str] = []
        violations: List[Dict[str, Any]] = []
        sum_disallowed = 0.0

        for rule_id, validator_fn in VALIDATOR_ORDER:
            if rule_id == "P10":
                res = p10_res
            elif rule_id == "P9":
                res = p9_res
            elif is_duplicate and rule_id in CUMULATIVE_RULES:
                area = ((active_policy.get("rules") or {}).get(rule_id) or {}).get("area", rule_id)
                res = make_result(
                    rule_id,
                    area,
                    STATUS_SKIPPED,
                    "Skipped cumulative cap tracking because claim is a duplicate (P10).",
                )
            elif is_whole_non_reimbursable and rule_id in {"P4", "P6", "P8"}:
                area = ((active_policy.get("rules") or {}).get(rule_id) or {}).get("area", rule_id)
                res = make_result(
                    rule_id,
                    area,
                    STATUS_SKIPPED,
                    "Skipped cumulative cap tracking because claim is non-reimbursable (P9).",
                )
            else:
                res = validator_fn(claim, active_policy, context)

            rule_results.append(res)

            r_stat = res["status"]
            stats = by_rule_summary[rule_id]
            if r_stat == STATUS_PASS:
                stats["passed"] += 1
            elif r_stat == STATUS_PENDING_APPROVAL:
                stats["pending_approval"] += 1
            elif r_stat == STATUS_FLAG:
                stats["flagged"] += 1
            elif r_stat == STATUS_REJECT:
                stats["rejected"] += 1
            else:
                stats["skipped"] += 1

            if STATUS_SEVERITY.get(r_stat, 0) > STATUS_SEVERITY.get(overall_status, 0):
                overall_status = r_stat

            for appr in res.get("required_approvals", []):
                if appr not in required_approvals:
                    required_approvals.append(appr)

            if not res["compliant"]:
                violations.append(
                    {
                        "rule_id": rule_id,
                        "area": res["area"],
                        "status": r_stat,
                        "message": res["message"],
                        "disallowed_amount": res["disallowed_amount"],
                    }
                )
                sum_disallowed += float(res.get("disallowed_amount", 0.0) or 0.0)

        disallowed_amount = round(min(claimed_amount, sum_disallowed), 2)
        reimbursable_amount = round(max(0.0, claimed_amount - disallowed_amount), 2)

        status_counts[overall_status] = status_counts.get(overall_status, 0) + 1
        total_claimed += claimed_amount
        total_disallowed += disallowed_amount
        total_reimbursable += reimbursable_amount

        exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
        claim_results.append(
            {
                "claim_id": claim.get("claim_id"),
                "source_file": claim.get("_source_file"),
                "employee_id": claim.get("employee_id"),
                "employee_name": claim.get("employee_name"),
                "category": claim.get("category"),
                "vendor": claim.get("vendor"),
                "bill_number": claim.get("bill_number") or claim.get("invoice_number"),
                "expense_date": exp_date.isoformat() if exp_date else None,
                "city": claim.get("city"),
                "city_tier": resolve_city_tier(claim.get("city"), active_policy) if claim.get("city") else None,
                "description": claim.get("description"),
                "claimed_amount": claimed_amount,
                "disallowed_amount": disallowed_amount,
                "reimbursable_amount": reimbursable_amount,
                "overall_status": overall_status,
                "required_approvals": required_approvals,
                "violations": violations,
                "rule_results": rule_results,
            }
        )

    return {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "policy_version": active_policy.get("policy_version", "1.0.0"),
        "currency": active_policy.get("currency", "INR"),
        "currency_symbol": active_policy.get("currency_symbol", "₹"),
        "summary": {
            "total_claims": len(claim_results),
            "passed": status_counts[STATUS_PASS],
            "pending_approval": status_counts[STATUS_PENDING_APPROVAL],
            "flagged": status_counts[STATUS_FLAG],
            "rejected": status_counts[STATUS_REJECT],
            "total_claimed_amount": round(total_claimed, 2),
            "total_disallowed_amount": round(total_disallowed, 2),
            "total_reimbursable_amount": round(total_reimbursable, 2),
        },
        "by_rule_summary": by_rule_summary,
        "results": claim_results,
    }


def run_validation(
    policy_path: Union[str, Path] = DEFAULT_POLICY_PATH,
    input_path: Union[str, Path] = DEFAULT_INPUT_DIR,
    output_path: Union[str, Path] = DEFAULT_OUTPUT_PATH,
) -> Dict[str, Any]:
    """Load policy & claims, run all validators, and save validation_results.json."""
    policy = load_policy(policy_path)
    claims = load_claims_from_path(input_path)
    report = validate_claims(claims, policy=policy)

    out_path = Path(output_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("w", encoding="utf-8") as fh:
        json.dump(report, fh, indent=2, ensure_ascii=False)
        fh.write("\n")

    return report


def _print_summary(report: Dict[str, Any], output_path: Path) -> None:
    sym = report.get("currency_symbol", "₹")
    s = report["summary"]
    print(f"Policy Validation Complete (v{report['policy_version']})")
    print(f"Saved results to: {output_path}")
    print("-" * 60)
    print(
        f"Total Claims : {s['total_claims']} | "
        f"PASS: {s['passed']} | "
        f"PENDING_APPROVAL: {s['pending_approval']} | "
        f"FLAG: {s['flagged']} | "
        f"REJECT: {s['rejected']}"
    )
    print(
        f"Amounts      : Claimed {sym}{s['total_claimed_amount']:,.2f} | "
        f"Disallowed {sym}{s['total_disallowed_amount']:,.2f} | "
        f"Reimbursable {sym}{s['total_reimbursable_amount']:,.2f}"
    )
    print("-" * 60)
    print(f"{'Claim ID':<12} {'Category':<16} {'Claimed':>10} {'Disallowed':>11} {'Status':<18} Violated Rules")
    for r in report["results"]:
        viol_ids = ",".join(v["rule_id"] for v in r["violations"]) or "-"
        print(
            f"{str(r['claim_id']):<12} "
            f"{str(r['category'] or ''):<16} "
            f"{sym}{r['claimed_amount']:>9,.2f} "
            f"{sym}{r['disallowed_amount']:>10,.2f} "
            f"{r['overall_status']:<18} "
            f"{viol_ids}"
        )


def main() -> None:
    parser = argparse.ArgumentParser(description="Run P1-P12 corporate expense policy validation.")
    parser.add_argument("--policy", default=str(DEFAULT_POLICY_PATH), help="Path to policy_rules.json")
    parser.add_argument("--input", default=str(DEFAULT_INPUT_DIR), help="Path to test_receipts dir or JSON file")
    parser.add_argument("--output", default=str(DEFAULT_OUTPUT_PATH), help="Path to output validation_results.json")
    args = parser.parse_args()

    report = run_validation(policy_path=args.policy, input_path=args.input, output_path=args.output)
    _print_summary(report, Path(args.output))


if __name__ == "__main__":
    main()

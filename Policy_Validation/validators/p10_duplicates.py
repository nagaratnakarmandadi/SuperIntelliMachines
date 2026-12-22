"""P10: Duplicate expense validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_PASS,
    STATUS_REJECT,
    STATUS_SKIPPED,
    format_inr,
    get_claim_amount,
    get_currency_symbol,
    get_rule_config,
    is_rule_enabled,
    make_result,
    norm_str,
    parse_date,
)

RULE_ID = "P10"


def _normalize(value: Any, case_insensitive: bool) -> str:
    text = " ".join(str(value or "").strip().split())
    return text.lower() if case_insensitive else text


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Duplicates")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P10 is disabled in policy.")

    check_bill_no = bool(cfg.get("check_bill_number", True))
    check_tuple = bool(cfg.get("check_vendor_date_amount", True))
    case_insensitive = bool(cfg.get("case_insensitive", True))
    ignore_bills = {norm_str(b) for b in cfg.get("ignore_bill_numbers", ["", "n/a", "na", "none", "null", "-"])}

    seen_bills: Dict[str, str] = context.setdefault("seen_bill_numbers", {})
    seen_tuples: Dict[tuple[str, str, float], str] = context.setdefault("seen_vendor_date_amount", {})

    claim_id = str(claim.get("claim_id") or "unknown")
    bill_no_raw = claim.get("bill_number") or claim.get("invoice_number") or ""
    bill_no_norm = _normalize(bill_no_raw, case_insensitive)
    vendor_raw = claim.get("vendor") or ""
    vendor_norm = _normalize(vendor_raw, case_insensitive)
    exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
    date_iso = exp_date.isoformat() if exp_date else ""
    amount = get_claim_amount(claim)

    reasons: List[str] = []
    matched_claim_id = None
    match_types: List[str] = []

    if check_bill_no and bill_no_norm and norm_str(bill_no_norm) not in ignore_bills:
        if bill_no_norm in seen_bills:
            matched_claim_id = seen_bills[bill_no_norm]
            match_types.append("bill_number")
            reasons.append(f"Bill number '{bill_no_raw}' was already claimed in {matched_claim_id}.")
        else:
            seen_bills[bill_no_norm] = claim_id

    if check_tuple and vendor_norm and date_iso and amount > 0:
        key = (vendor_norm, date_iso, round(amount, 2))
        if key in seen_tuples:
            other_id = seen_tuples[key]
            matched_claim_id = matched_claim_id or other_id
            match_types.append("vendor_date_amount")
            reasons.append(
                f"Same vendor '{vendor_raw}', date {date_iso}, and amount {format_inr(amount, sym)} "
                f"already claimed in {other_id}."
            )
        else:
            seen_tuples[key] = claim_id

    details = {
        "bill_number": bill_no_raw or None,
        "vendor": vendor_raw or None,
        "date": date_iso or None,
        "amount": amount,
        "duplicate_of": matched_claim_id,
        "match_types": match_types,
    }

    if reasons:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            "Duplicate claim detected: " + " ".join(reasons),
            details=details,
            disallowed_amount=amount,
        )

    return make_result(
        RULE_ID,
        area,
        STATUS_PASS,
        "No duplicate bill number or vendor/date/amount match found.",
        details=details,
    )

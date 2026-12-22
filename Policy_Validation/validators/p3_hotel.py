"""P3: Hotel per-night limit and invoice compliance validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_FLAG,
    STATUS_PASS,
    STATUS_REJECT,
    STATUS_SKIPPED,
    format_inr,
    get_claim_amount,
    get_currency_symbol,
    get_rule_config,
    is_rule_enabled,
    make_result,
    norm_category,
    norm_str,
    parse_date,
    resolve_city_tier,
    tier_label,
)

RULE_ID = "P3"


def _compute_nights(claim: Dict[str, Any]) -> tuple[int, bool]:
    """Return (nights, inferred)."""
    raw_nights = claim.get("nights")
    if raw_nights is not None:
        try:
            n = int(raw_nights)
            if n > 0:
                return n, False
        except (TypeError, ValueError):
            pass

    check_in = parse_date(claim.get("check_in"))
    check_out = parse_date(claim.get("check_out"))
    if check_in and check_out and check_out > check_in:
        return (check_out - check_in).days, False

    return 1, True


def _compute_base_amount(claim: Dict[str, Any], exclude_gst: bool) -> tuple[float, str]:
    """Compute hotel total excluding GST when configured."""
    total_amount = get_claim_amount(claim)
    if not exclude_gst:
        return total_amount, "gross_amount"

    if claim.get("amount_excluding_gst") is not None:
        return round(float(claim["amount_excluding_gst"]), 2), "amount_excluding_gst"

    if claim.get("gst_amount") is not None:
        return round(max(0.0, total_amount - float(claim["gst_amount"])), 2), "amount_minus_gst_amount"

    if claim.get("gst_rate") is not None:
        rate = float(claim["gst_rate"])
        if rate >= 0:
            return round(total_amount / (1.0 + rate / 100.0), 2), f"derived_from_gst_rate_{rate}%"

    return total_amount, "assumed_excluding_gst"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Hotel")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P3 is disabled in policy.")

    applicable = {norm_category(c) for c in cfg.get("applicable_categories", ["hotel", "lodging", "accommodation"])}
    category = norm_category(claim.get("category"))
    if category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not a hotel expense (category: '{claim.get('category')}').")

    tier = resolve_city_tier(claim.get("city"), policy)
    limits = cfg.get("per_night_limits", {"tier_1": 5500, "tier_2": 4000, "tier_3": 2500})
    per_night_limit = float(limits.get(tier, limits.get("tier_3", 2500)))
    exclude_gst = bool(cfg.get("exclude_gst", True))
    req_gstin = bool(cfg.get("require_company_gstin", True))
    req_emp_name = bool(cfg.get("require_employee_name", True))
    company_gstin = norm_str(policy.get("company_gstin"))

    nights, nights_inferred = _compute_nights(claim)
    base_amount, amount_basis = _compute_base_amount(claim, exclude_gst)
    per_night_rate = round(base_amount / nights, 2)

    issues: List[str] = []
    disallowed = 0.0
    hard_reject = False

    # 1. Per-night cap check
    if per_night_rate > per_night_limit:
        excess = round((per_night_rate - per_night_limit) * nights, 2)
        disallowed += excess
        hard_reject = True
        issues.append(
            f"Room rate {format_inr(per_night_rate, sym)}/night ({'excl. GST' if exclude_gst else 'incl. GST'}) "
            f"exceeds {tier_label(tier)} limit of {format_inr(per_night_limit, sym)}/night "
            f"for {claim.get('city', 'unknown city')} (excess {format_inr(excess, sym)} over {nights} night(s))."
        )

    # 2. Company GSTIN check
    invoice_gstin = claim.get("invoice_gstin")
    gstin_flag = claim.get("invoice_shows_company_gstin")
    gstin_ok = True
    if req_gstin:
        if gstin_flag is False:
            gstin_ok = False
            issues.append("Hotel invoice does not show the company GSTIN.")
        elif invoice_gstin is not None and str(invoice_gstin).strip() != "":
            if company_gstin and norm_str(invoice_gstin) != company_gstin:
                gstin_ok = False
                issues.append(
                    f"Invoice GSTIN '{invoice_gstin}' does not match company GSTIN '{policy.get('company_gstin')}'."
                )
        elif gstin_flag is not True:
            gstin_ok = False
            issues.append("Hotel invoice is missing the company GSTIN.")

    # 3. Employee name check
    emp_name = norm_str(claim.get("employee_name"))
    invoice_emp_name = claim.get("invoice_employee_name")
    emp_flag = claim.get("invoice_shows_employee_name")
    emp_name_ok = True
    if req_emp_name:
        if emp_flag is False:
            emp_name_ok = False
            issues.append("Hotel invoice does not show the employee's name.")
        elif invoice_emp_name is not None and str(invoice_emp_name).strip() != "":
            if emp_name and norm_str(invoice_emp_name) != emp_name:
                emp_name_ok = False
                issues.append(
                    f"Invoice guest name '{invoice_emp_name}' does not match employee name '{claim.get('employee_name')}'."
                )
        elif emp_flag is not True:
            emp_name_ok = False
            issues.append("Hotel invoice is missing the employee's name.")

    details = {
        "city": claim.get("city"),
        "city_tier": tier,
        "nights": nights,
        "nights_inferred": nights_inferred,
        "amount_basis": amount_basis,
        "base_amount_checked": base_amount,
        "per_night_rate": per_night_rate,
        "per_night_limit": per_night_limit,
        "gstin_compliant": gstin_ok,
        "employee_name_compliant": emp_name_ok,
        "includes_breakfast": bool(claim.get("includes_breakfast", False)),
    }

    if not issues:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            (
                f"Hotel rate {format_inr(per_night_rate, sym)}/night is within {tier_label(tier)} limit "
                f"of {format_inr(per_night_limit, sym)}/night; company GSTIN and employee name verified."
            ),
            details=details,
        )

    status = STATUS_REJECT if hard_reject else STATUS_FLAG
    if not gstin_ok or not emp_name_ok:
        # Compliance defects require corrected invoice before reimbursement
        details["invoice_correction_required"] = True

    return make_result(
        RULE_ID,
        area,
        status,
        " ".join(issues),
        details=details,
        disallowed_amount=disallowed,
    )

"""P12: Manager and Finance Head approvals validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_PASS,
    STATUS_PENDING_APPROVAL,
    STATUS_SKIPPED,
    format_inr,
    get_currency_symbol,
    get_rule_config,
    is_approved,
    is_rule_enabled,
    make_result,
    month_key,
    norm_str,
    parse_date,
)

RULE_ID = "P12"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Approvals")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P12 is disabled in policy.")

    req_mgr = bool(cfg.get("manager_approval_required", True))
    fin_threshold = float(cfg.get("finance_head_monthly_threshold", 25000))
    req_fin_above = bool(cfg.get("finance_head_approval_required_above_threshold", True))

    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    exp_month = month_key(parse_date(claim.get("expense_date") or claim.get("date")))
    monthly_totals: Dict[tuple[str, str], float] = context.get("employee_monthly_totals", {})
    monthly_total = round(float(monthly_totals.get((emp_id, exp_month), 0.0)), 2)

    approvals_obj = claim.get("approvals") if isinstance(claim.get("approvals"), dict) else {}
    mgr_approved = is_approved(
        claim.get("manager_approved") if "manager_approved" in claim else approvals_obj.get("manager")
    )
    fin_approved = is_approved(
        claim.get("finance_head_approved") if "finance_head_approved" in claim else approvals_obj.get("finance_head")
    )

    needs_fin = req_fin_above and monthly_total > fin_threshold
    missing_approvals: List[str] = []
    if req_mgr and not mgr_approved:
        missing_approvals.append("manager")
    if needs_fin and not fin_approved:
        missing_approvals.append("finance_head")

    details = {
        "month": exp_month,
        "employee_monthly_total": monthly_total,
        "finance_head_monthly_threshold": fin_threshold,
        "finance_head_required": needs_fin,
        "manager_approved": mgr_approved,
        "finance_head_approved": fin_approved,
    }

    if not missing_approvals:
        if needs_fin:
            msg = (
                f"Both manager and finance head approvals present "
                f"(monthly total {format_inr(monthly_total, sym)} > {format_inr(fin_threshold, sym)})."
            )
        else:
            msg = (
                f"Manager approval present "
                f"(monthly total {format_inr(monthly_total, sym)} ≤ {format_inr(fin_threshold, sym)})."
            )
        return make_result(RULE_ID, area, STATUS_PASS, msg, details=details)

    readable = " and ".join(a.replace("_", " ").title() for a in missing_approvals)
    reason_suffix = (
        f" (monthly total {format_inr(monthly_total, sym)} exceeds {format_inr(fin_threshold, sym)} threshold)"
        if needs_fin
        else f" (monthly total {format_inr(monthly_total, sym)})"
    )
    return make_result(
        RULE_ID,
        area,
        STATUS_PENDING_APPROVAL,
        f"Pending approval from: {readable}{reason_suffix}.",
        details=details,
        required_approvals=missing_approvals,
    )

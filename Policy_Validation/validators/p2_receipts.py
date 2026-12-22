"""P2: Receipts requirement validator."""

from __future__ import annotations

from typing import Any, Dict

from . import (
    STATUS_PASS,
    STATUS_REJECT,
    STATUS_SKIPPED,
    format_inr,
    get_claim_amount,
    get_currency_symbol,
    get_rule_config,
    has_receipt,
    is_rule_enabled,
    make_result,
    month_key,
    norm_str,
    parse_date,
)

RULE_ID = "P2"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Receipts")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P2 is disabled in policy.")

    receipt_above = float(cfg.get("receipt_required_above", 200))
    monthly_cap = float(cfg.get("monthly_no_receipt_limit", 1000))
    amount = get_claim_amount(claim)
    receipt_present = has_receipt(claim)

    if receipt_present:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Receipt attached for expense of {format_inr(amount, sym)}.",
            details={
                "has_receipt": True,
                "amount": amount,
                "receipt_required_above": receipt_above,
            },
        )

    if amount > receipt_above:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            (
                f"Receipt missing for expense of {format_inr(amount, sym)}. "
                f"A receipt is mandatory for any expense above {format_inr(receipt_above, sym)}."
            ),
            details={
                "has_receipt": False,
                "amount": amount,
                "receipt_required_above": receipt_above,
            },
            disallowed_amount=amount,
        )

    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    exp_month = month_key(parse_date(claim.get("expense_date") or claim.get("date")))
    bucket = context.setdefault("no_receipt_monthly_totals", {})
    key = (emp_id, exp_month)
    previous_total = round(float(bucket.get(key, 0.0)), 2)
    new_total = round(previous_total + amount, 2)
    bucket[key] = new_total

    details = {
        "has_receipt": False,
        "amount": amount,
        "month": exp_month,
        "receipt_required_above": receipt_above,
        "previous_monthly_no_receipt_total": previous_total,
        "new_monthly_no_receipt_total": new_total,
        "monthly_no_receipt_limit": monthly_cap,
    }

    if new_total <= monthly_cap:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            (
                f"No receipt allowed for {format_inr(amount, sym)} (≤ {format_inr(receipt_above, sym)}). "
                f"Monthly no-receipt total: {format_inr(new_total, sym)} / {format_inr(monthly_cap, sym)}."
            ),
            details=details,
        )

    allowed_portion = max(0.0, round(monthly_cap - previous_total, 2))
    excess = round(amount - allowed_portion, 2)
    details["allowed_portion"] = allowed_portion
    details["excess_amount"] = excess

    return make_result(
        RULE_ID,
        area,
        STATUS_REJECT,
        (
            f"Monthly no-receipt limit exceeded for {exp_month}: "
            f"previous {format_inr(previous_total, sym)} + {format_inr(amount, sym)} = {format_inr(new_total, sym)} "
            f"(limit {format_inr(monthly_cap, sym)}). Excess {format_inr(excess, sym)} is not reimbursable without a receipt."
        ),
        details=details,
        disallowed_amount=excess,
    )

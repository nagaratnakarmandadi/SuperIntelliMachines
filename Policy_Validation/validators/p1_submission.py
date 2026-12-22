"""P1: Submission window validator."""

from __future__ import annotations

from typing import Any, Dict

from . import (
    STATUS_FLAG,
    STATUS_PASS,
    STATUS_PENDING_APPROVAL,
    STATUS_REJECT,
    STATUS_SKIPPED,
    get_rule_config,
    is_approved,
    is_rule_enabled,
    make_result,
    parse_date,
)

RULE_ID = "P1"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Submission window")

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P1 is disabled in policy.")

    max_days = int(cfg.get("max_days_after_expense", 30))
    allow_future = bool(cfg.get("allow_future_dates", False))
    needs_mgr_approval = bool(cfg.get("requires_manager_approval_when_late", True))

    expense_date = parse_date(claim.get("expense_date") or claim.get("date"))
    submission_date = parse_date(claim.get("submission_date") or context.get("default_submission_date"))

    if expense_date is None or submission_date is None:
        missing = []
        if expense_date is None:
            missing.append("expense_date")
        if submission_date is None:
            missing.append("submission_date")
        return make_result(
            RULE_ID,
            area,
            STATUS_FLAG,
            f"Cannot verify submission window; missing {', '.join(missing)}.",
            details={"missing_fields": missing, "max_days_after_expense": max_days},
        )

    days_elapsed = (submission_date - expense_date).days
    details = {
        "expense_date": expense_date.isoformat(),
        "submission_date": submission_date.isoformat(),
        "days_elapsed": days_elapsed,
        "max_days_after_expense": max_days,
    }

    if days_elapsed < 0 and not allow_future:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            f"Expense date ({expense_date}) is after submission date ({submission_date}).",
            details=details,
            disallowed_amount=float(claim.get("amount", 0.0) or 0.0),
        )

    if days_elapsed <= max_days:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Submitted {days_elapsed} day(s) after expense date (within {max_days}-day limit).",
            details=details,
        )

    mgr_approved = is_approved(
        claim.get("late_submission_manager_approval", claim.get("manager_approved", claim.get("approvals", {}).get("manager")))
    )
    details["late_by_days"] = days_elapsed - max_days
    details["manager_approved"] = mgr_approved

    if needs_mgr_approval and mgr_approved:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Submitted {days_elapsed} days after expense date ({days_elapsed - max_days} days late), approved by manager.",
            details=details,
        )

    if needs_mgr_approval:
        return make_result(
            RULE_ID,
            area,
            STATUS_PENDING_APPROVAL,
            f"Late submission: {days_elapsed} days after expense date (limit {max_days} days). Manager approval required.",
            details=details,
            required_approvals=["manager_late_submission"],
        )

    return make_result(
        RULE_ID,
        area,
        STATUS_FLAG,
        f"Late submission: {days_elapsed} days after expense date (limit {max_days} days).",
        details=details,
    )

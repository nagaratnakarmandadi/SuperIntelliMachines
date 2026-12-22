"""P5: Client meals validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_PASS,
    STATUS_PENDING_APPROVAL,
    STATUS_REJECT,
    STATUS_SKIPPED,
    format_inr,
    get_claim_amount,
    get_currency_symbol,
    get_rule_config,
    is_approved,
    is_rule_enabled,
    make_result,
    norm_category,
)

RULE_ID = "P5"


def _extract_attendees(claim: Dict[str, Any]) -> List[str]:
    raw = claim.get("attendees") or claim.get("attendee_names") or []
    if isinstance(raw, str):
        parts = [p.strip() for p in raw.split(",")]
        return [p for p in parts if p]
    if isinstance(raw, list):
        names: List[str] = []
        for item in raw:
            if isinstance(item, dict):
                name = str(item.get("name", "")).strip()
            else:
                name = str(item).strip()
            if name:
                names.append(name)
        return names
    return []


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Client meals")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P5 is disabled in policy.")

    applicable = {norm_category(c) for c in cfg.get("applicable_categories", ["client_meal", "client_entertainment", "business_meal"])}
    category = norm_category(claim.get("category"))
    if category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not a client meal expense (category: '{claim.get('category')}').")

    per_head_limit = float(cfg.get("per_head_limit", 1500))
    req_written = bool(cfg.get("require_written_manager_approval_above_limit", True))
    req_attendees = bool(cfg.get("require_attendee_names", True))
    req_purpose = bool(cfg.get("require_business_purpose", True))

    amount = get_claim_amount(claim)
    attendees = _extract_attendees(claim)
    headcount = len(attendees)
    if headcount == 0 and claim.get("attendee_count"):
        try:
            headcount = max(0, int(claim["attendee_count"]))
        except (TypeError, ValueError):
            headcount = 0

    purpose = str(claim.get("business_purpose") or "").strip()
    per_head = round(amount / headcount, 2) if headcount > 0 else amount

    written_approval = is_approved(
        claim.get("written_manager_approval")
        if claim.get("written_manager_approval") is not None
        else (claim.get("approvals") or {}).get("written_manager"),
        require_written=True,
    )

    issues: List[str] = []
    required_approvals: List[str] = []
    status = STATUS_PASS
    disallowed = 0.0

    if req_attendees and len(attendees) == 0:
        issues.append("Attendee names are required for client meals.")
        status = STATUS_REJECT

    if req_purpose and not purpose:
        issues.append("Business purpose is required for client meals.")
        status = STATUS_REJECT

    if headcount > 0 and per_head > per_head_limit:
        if req_written and written_approval:
            pass
        else:
            excess = round((per_head - per_head_limit) * headcount, 2)
            issues.append(
                f"Per-head cost {format_inr(per_head, sym)} ({format_inr(amount, sym)} / {headcount} attendee(s)) "
                f"exceeds limit of {format_inr(per_head_limit, sym)}/head (excess {format_inr(excess, sym)}); "
                f"written manager approval is required."
            )
            required_approvals.append("written_manager_client_meal")
            if status != STATUS_REJECT:
                status = STATUS_PENDING_APPROVAL
            disallowed = excess if not req_written else 0.0

    details = {
        "amount": amount,
        "attendees": attendees,
        "headcount": headcount,
        "per_head_amount": per_head,
        "per_head_limit": per_head_limit,
        "business_purpose": purpose,
        "written_manager_approval": written_approval,
    }

    if not issues:
        note = " (written manager approval verified)" if per_head > per_head_limit else ""
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            (
                f"Client meal {format_inr(per_head, sym)}/head ({headcount} attendee(s)) satisfies policy"
                f"{note}; attendee names and business purpose provided."
            ),
            details=details,
        )

    return make_result(
        RULE_ID,
        area,
        status,
        " ".join(issues),
        details=details,
        disallowed_amount=disallowed,
        required_approvals=required_approvals,
    )

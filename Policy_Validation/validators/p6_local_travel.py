"""P6: Local travel validator."""

from __future__ import annotations

from typing import Any, Dict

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
)

RULE_ID = "P6"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Local travel")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P6 is disabled in policy.")

    applicable = {
        norm_category(c)
        for c in cfg.get(
            "applicable_categories",
            ["local_travel", "local_conveyance", "cab", "taxi", "auto", "metro", "ride_hailing", "airport_transfer"],
        )
    }
    category = norm_category(claim.get("category"))
    if category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not a local travel expense (category: '{claim.get('category')}').")

    include_airport = bool(cfg.get("include_airport_transfers", True))
    is_airport = bool(claim.get("is_airport_transfer", False)) or category == "airport_transfer" or "airport" in norm_str(claim.get("description"))
    if is_airport and not include_airport:
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Airport transfers are excluded from P6 cap by policy.")

    allowed_modes = {norm_str(m).replace("-", " ").replace("_", " ") for m in cfg.get("allowed_modes", [])}
    raw_mode = claim.get("travel_mode") or claim.get("mode") or (category if category != "local_travel" else "")
    norm_mode = norm_str(raw_mode).replace("-", " ").replace("_", " ")

    amount = get_claim_amount(claim)
    daily_limit = float(cfg.get("daily_limit", 1500))
    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
    date_iso = exp_date.isoformat() if exp_date else "unknown"

    mode_valid = True
    if allowed_modes and norm_mode and norm_mode not in allowed_modes:
        mode_valid = False

    if not mode_valid:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            (
                f"Local travel mode '{raw_mode}' is not permitted under policy. "
                f"Allowed modes include cab, auto, metro, and ride-hailing."
            ),
            details={
                "date": date_iso,
                "travel_mode": raw_mode,
                "is_airport_transfer": is_airport,
                "daily_limit": daily_limit,
            },
            disallowed_amount=amount,
        )

    daily_totals = context.setdefault("daily_local_travel_totals", {})
    key = (emp_id, date_iso)
    previous_total = round(float(daily_totals.get(key, 0.0)), 2)
    new_total = round(previous_total + amount, 2)
    daily_totals[key] = new_total

    details = {
        "date": date_iso,
        "travel_mode": raw_mode or "unspecified",
        "is_airport_transfer": is_airport,
        "previous_daily_total": previous_total,
        "new_daily_total": new_total,
        "daily_limit": daily_limit,
    }

    if new_total <= daily_limit:
        note = " (includes airport transfer)" if is_airport else ""
        msg = (
            f"Daily local travel total on {date_iso} is {format_inr(new_total, sym)}"
            f"{note} (within limit of {format_inr(daily_limit, sym)}/day)."
        )
        if not raw_mode:
            return make_result(RULE_ID, area, STATUS_FLAG, msg + " Travel mode was not specified.", details=details)
        return make_result(RULE_ID, area, STATUS_PASS, msg, details=details)

    allowed_portion = max(0.0, round(daily_limit - previous_total, 2))
    excess = round(amount - allowed_portion, 2)
    details["allowed_portion"] = allowed_portion
    details["excess_amount"] = excess

    return make_result(
        RULE_ID,
        area,
        STATUS_REJECT,
        (
            f"Daily local travel limit exceeded on {date_iso}: "
            f"previous {format_inr(previous_total, sym)} + {format_inr(amount, sym)} = {format_inr(new_total, sym)} "
            f"(limit {format_inr(daily_limit, sym)}/day, airport transfers included). "
            f"Excess {format_inr(excess, sym)} is not reimbursable."
        ),
        details=details,
        disallowed_amount=excess,
    )

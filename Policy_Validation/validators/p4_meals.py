"""P4: Meals while travelling validator."""

from __future__ import annotations

import re
from typing import Any, Dict, Set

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
    norm_category,
    norm_str,
    parse_date,
    resolve_city_tier,
    tier_label,
)

RULE_ID = "P4"


def _is_breakfast_bill(claim: Dict[str, Any], keywords: list[str]) -> bool:
    meal_type = norm_str(claim.get("meal_type"))
    category = norm_category(claim.get("category"))
    if meal_type == "breakfast" or category == "breakfast":
        return True
    desc = norm_str(claim.get("description"))
    for kw in keywords:
        pattern = r"\b" + re.escape(norm_str(kw)) + r"\b"
        if kw and re.search(pattern, desc):
            return True
    return False


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Meals while travelling")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P4 is disabled in policy.")

    category = norm_category(claim.get("category"))
    excluded = {norm_category(c) for c in cfg.get("excluded_categories", ["client_meal", "client_entertainment", "business_meal"])}
    applicable = {norm_category(c) for c in cfg.get("applicable_categories", ["meal", "meals", "food", "travel_meal", "dining", "breakfast", "lunch", "dinner"])}

    if category in excluded or category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not a travel meal expense (category: '{claim.get('category')}').")

    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
    date_iso = exp_date.isoformat() if exp_date else "unknown"
    amount = get_claim_amount(claim)

    tier = resolve_city_tier(claim.get("city"), policy)
    limits = cfg.get("daily_limits", {"tier_1": 1000, "tier_2": 800, "tier_3": 600})
    daily_limit = float(limits.get(tier, limits.get("tier_3", 600)))

    disallow_breakfast = bool(cfg.get("disallow_separate_breakfast_if_hotel_includes", True))
    keywords = list(cfg.get("breakfast_keywords", ["breakfast", "bfast", "morning meal"]))
    hotel_breakfast_dates: Set[tuple[str, str]] = context.get("hotel_breakfast_dates", set())

    is_breakfast = _is_breakfast_bill(claim, keywords)
    if disallow_breakfast and is_breakfast and (emp_id, date_iso) in hotel_breakfast_dates:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            (
                f"Separate breakfast bill of {format_inr(amount, sym)} on {date_iso} is not reimbursable "
                f"because the hotel invoice for this date already includes breakfast."
            ),
            details={
                "date": date_iso,
                "city": claim.get("city"),
                "city_tier": tier,
                "is_breakfast": True,
                "hotel_includes_breakfast": True,
                "daily_limit": daily_limit,
            },
            disallowed_amount=amount,
        )

    daily_totals = context.setdefault("daily_meal_totals", {})
    key = (emp_id, date_iso)
    previous_total = round(float(daily_totals.get(key, 0.0)), 2)
    new_total = round(previous_total + amount, 2)
    daily_totals[key] = new_total

    details = {
        "date": date_iso,
        "city": claim.get("city"),
        "city_tier": tier,
        "is_breakfast": is_breakfast,
        "previous_daily_total": previous_total,
        "new_daily_total": new_total,
        "daily_limit": daily_limit,
    }

    if new_total <= daily_limit:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            (
                f"Daily meal total on {date_iso} is {format_inr(new_total, sym)} "
                f"(within {tier_label(tier)} limit of {format_inr(daily_limit, sym)}/day)."
            ),
            details=details,
        )

    allowed_portion = max(0.0, round(daily_limit - previous_total, 2))
    excess = round(amount - allowed_portion, 2)
    details["allowed_portion"] = allowed_portion
    details["excess_amount"] = excess

    return make_result(
        RULE_ID,
        area,
        STATUS_REJECT,
        (
            f"Daily meal limit exceeded on {date_iso} ({tier_label(tier)} {claim.get('city', '')}): "
            f"previous {format_inr(previous_total, sym)} + {format_inr(amount, sym)} = {format_inr(new_total, sym)} "
            f"(limit {format_inr(daily_limit, sym)}/day). Excess {format_inr(excess, sym)} is not reimbursable."
        ),
        details=details,
        disallowed_amount=excess,
    )

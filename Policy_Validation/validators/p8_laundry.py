"""P8: Laundry expense validator."""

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

RULE_ID = "P8"


def _resolve_trip_nights(claim: Dict[str, Any], context: Dict[str, Any]) -> tuple[int | None, str]:
    """Determine trip duration in nights from claim or trip context."""
    raw = claim.get("trip_nights")
    if raw is not None:
        try:
            return int(raw), "claim.trip_nights"
        except (TypeError, ValueError):
            pass

    start = parse_date(claim.get("trip_start_date"))
    end = parse_date(claim.get("trip_end_date"))
    if start and end and end >= start:
        return (end - start).days, "claim.trip_dates"

    trip_key = norm_str(claim.get("trip") or claim.get("trip_id") or claim.get("trip_name"))
    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    trip_nights_map = context.get("trip_nights_map", {})
    if trip_key and (emp_id, trip_key) in trip_nights_map:
        return int(trip_nights_map[(emp_id, trip_key)]), "trip_hotel_context"

    return None, "missing"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Laundry")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P8 is disabled in policy.")

    applicable = {norm_category(c) for c in cfg.get("applicable_categories", ["laundry", "dry_cleaning", "dry cleaning"])}
    category = norm_category(claim.get("category"))
    if category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not a laundry expense (category: '{claim.get('category')}').")

    min_nights_excl = int(cfg.get("min_trip_nights_exclusive", 3))
    daily_limit = float(cfg.get("daily_limit", 400))
    amount = get_claim_amount(claim)

    trip_nights, source = _resolve_trip_nights(claim, context)
    emp_id = norm_str(claim.get("employee_id") or claim.get("employee_name") or "unknown")
    exp_date = parse_date(claim.get("expense_date") or claim.get("date"))
    date_iso = exp_date.isoformat() if exp_date else "unknown"

    details: Dict[str, Any] = {
        "date": date_iso,
        "amount": amount,
        "trip_nights": trip_nights,
        "trip_nights_source": source,
        "min_trip_nights_exclusive": min_nights_excl,
        "daily_limit": daily_limit,
    }

    if trip_nights is None:
        return make_result(
            RULE_ID,
            area,
            STATUS_FLAG,
            f"Cannot verify laundry eligibility; trip duration (nights) is missing (must be > {min_nights_excl} nights).",
            details=details,
        )

    if trip_nights <= min_nights_excl:
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            (
                f"Laundry is not reimbursable for a {trip_nights}-night trip. "
                f"Eligible only for trips longer than {min_nights_excl} nights."
            ),
            details=details,
            disallowed_amount=amount,
        )

    days_covered = 1
    if claim.get("days") is not None:
        try:
            d = int(claim["days"])
            if d > 0:
                days_covered = d
        except (TypeError, ValueError):
            days_covered = 1

    if days_covered > 1:
        effective_limit = round(daily_limit * days_covered, 2)
        details["days_covered"] = days_covered
        details["effective_limit"] = effective_limit
        if amount <= effective_limit:
            return make_result(
                RULE_ID,
                area,
                STATUS_PASS,
                (
                    f"Laundry of {format_inr(amount, sym)} over {days_covered} day(s) on a {trip_nights}-night trip "
                    f"is within {format_inr(daily_limit, sym)}/day ({format_inr(effective_limit, sym)} total)."
                ),
                details=details,
            )
        excess = round(amount - effective_limit, 2)
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            (
                f"Laundry of {format_inr(amount, sym)} over {days_covered} day(s) exceeds "
                f"{format_inr(daily_limit, sym)}/day ({format_inr(effective_limit, sym)} total) by {format_inr(excess, sym)}."
            ),
            details=details,
            disallowed_amount=excess,
        )

    daily_totals = context.setdefault("daily_laundry_totals", {})
    key = (emp_id, date_iso)
    previous_total = round(float(daily_totals.get(key, 0.0)), 2)
    new_total = round(previous_total + amount, 2)
    daily_totals[key] = new_total
    details["previous_daily_total"] = previous_total
    details["new_daily_total"] = new_total

    if new_total <= daily_limit:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            (
                f"Laundry total on {date_iso} is {format_inr(new_total, sym)} on a {trip_nights}-night trip "
                f"(within limit of {format_inr(daily_limit, sym)}/day)."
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
            f"Daily laundry limit exceeded on {date_iso}: "
            f"previous {format_inr(previous_total, sym)} + {format_inr(amount, sym)} = {format_inr(new_total, sym)} "
            f"(limit {format_inr(daily_limit, sym)}/day). Excess {format_inr(excess, sym)} is not reimbursable."
        ),
        details=details,
        disallowed_amount=excess,
    )

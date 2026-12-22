"""P7: Intercity travel validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_FLAG,
    STATUS_PASS,
    STATUS_PENDING_APPROVAL,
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
)

RULE_ID = "P7"


def _detect_mode(claim: Dict[str, Any]) -> str:
    mode = norm_str(claim.get("travel_mode") or claim.get("mode"))
    category = norm_category(claim.get("category"))
    if mode in {"air", "flight", "airplane", "airline"} or category in {"flight", "air", "airfare"}:
        return "air"
    if mode in {"train", "rail", "railway", "irctc"} or category in {"train", "rail", "railway"}:
        return "train"
    desc = norm_str(claim.get("description"))
    if any(w in desc for w in ("flight", "airlines", "indigo", "air india", "vistara", "spicejet", "akasa")):
        return "air"
    if any(w in desc for w in ("train", "rajdhani", "shatabdi", "vande bharat", "irctc", "express")):
        return "train"
    return mode or "unknown"


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Intercity travel")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P7 is disabled in policy.")

    applicable = {
        norm_category(c)
        for c in cfg.get(
            "applicable_categories",
            ["intercity_travel", "intercity", "flight", "air", "airfare", "train", "rail", "railway"],
        )
    }
    category = norm_category(claim.get("category"))
    if category not in applicable:
        return make_result(RULE_ID, area, STATUS_SKIPPED, f"Not an intercity travel expense (category: '{claim.get('category')}').")

    mode = _detect_mode(claim)
    travel_class_raw = str(claim.get("travel_class") or claim.get("class") or "").strip()
    travel_class = norm_str(travel_class_raw)
    amount = get_claim_amount(claim)

    allowed_air = {norm_str(c) for c in cfg.get("allowed_air_classes", ["economy", "economy class"])}
    allowed_train = {
        norm_str(c)
        for c in cfg.get("allowed_train_classes", ["2nd ac", "2ac", "2a", "3rd ac", "3ac", "3a", "sleeper", "sl", "chair car", "cc"])
    }
    flight_threshold = float(cfg.get("flight_prior_approval_threshold", 10000))
    req_prior_approval = bool(cfg.get("require_prior_approval_reference", True))
    prior_approval_ref = str(claim.get("prior_approval_ref") or claim.get("prior_approval_reference") or "").strip()

    issues: List[str] = []
    required_approvals: List[str] = []
    status = STATUS_PASS
    disallowed = 0.0

    if mode == "air":
        if not travel_class:
            issues.append("Travel class not specified for flight; economy class only is permitted.")
            status = STATUS_FLAG
        elif travel_class not in allowed_air:
            issues.append(
                f"Flight class '{travel_class_raw}' is not allowed. Only Economy class is permitted for air travel."
            )
            status = STATUS_REJECT
            disallowed = amount

        if req_prior_approval and amount > flight_threshold:
            if not prior_approval_ref or norm_str(prior_approval_ref) in {"n/a", "na", "none", "null", "-"}:
                issues.append(
                    f"Flight ticket of {format_inr(amount, sym)} exceeds {format_inr(flight_threshold, sym)} "
                    f"and requires a prior-approval reference."
                )
                required_approvals.append("prior_approval_reference")
                if status != STATUS_REJECT:
                    status = STATUS_PENDING_APPROVAL

    elif mode == "train":
        if not travel_class:
            issues.append("Travel class not specified for train; up to 2nd AC is permitted.")
            status = STATUS_FLAG
        elif travel_class not in allowed_train:
            issues.append(
                f"Train class '{travel_class_raw}' exceeds the permitted limit (up to 2nd AC only)."
            )
            status = STATUS_REJECT
            disallowed = amount

    else:
        issues.append(f"Unrecognized intercity travel mode '{mode}'.")
        status = STATUS_FLAG

    details = {
        "mode": mode,
        "travel_class": travel_class_raw or "unspecified",
        "amount": amount,
        "flight_prior_approval_threshold": flight_threshold,
        "prior_approval_ref": prior_approval_ref or None,
    }

    if not issues:
        extra = f" (prior-approval ref: {prior_approval_ref})" if (mode == "air" and amount > flight_threshold and prior_approval_ref) else ""
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Intercity {mode} travel in '{travel_class_raw}' ({format_inr(amount, sym)}) complies with policy{extra}.",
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

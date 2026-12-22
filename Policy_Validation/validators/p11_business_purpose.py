"""P11: Business purpose validator."""

from __future__ import annotations

from typing import Any, Dict, List

from . import (
    STATUS_PASS,
    STATUS_REJECT,
    STATUS_SKIPPED,
    get_rule_config,
    is_rule_enabled,
    make_result,
    norm_str,
)

RULE_ID = "P11"

FIELD_ALIASES = {
    "trip": ("trip", "trip_name", "trip_id"),
    "client": ("client", "client_name", "client_id"),
    "project": ("project", "project_name", "project_id"),
}


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Business purpose")

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P11 is disabled in policy.")

    required_any = [norm_str(f) for f in cfg.get("require_any_of", ["trip", "client", "project"])]
    min_len = int(cfg.get("min_length", 2))
    allow_free_text = bool(cfg.get("allow_free_text_purpose", False))
    placeholders = {norm_str(p) for p in cfg.get("disallowed_placeholders", ["", "n/a", "na", "none", "null", "tbd", "-"])}

    found: Dict[str, str] = {}
    for target in required_any:
        aliases = FIELD_ALIASES.get(target, (target,))
        for field in aliases:
            raw = claim.get(field)
            if raw is None:
                continue
            val = str(raw).strip()
            if len(val) >= min_len and norm_str(val) not in placeholders:
                found[target] = val
                break

    free_text = str(claim.get("business_purpose") or "").strip()
    free_text_valid = allow_free_text and len(free_text) >= min_len and norm_str(free_text) not in placeholders

    details: Dict[str, Any] = {
        "required_any_of": required_any,
        "found_references": found,
        "business_purpose": free_text or None,
    }

    if found:
        refs = ", ".join(f"{k}: '{v}'" for k, v in found.items())
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Valid business reference provided ({refs}).",
            details=details,
        )

    if free_text_valid:
        return make_result(
            RULE_ID,
            area,
            STATUS_PASS,
            f"Business purpose provided ('{free_text}').",
            details=details,
        )

    targets_str: List[str] = required_any or ["trip", "client", "project"]
    return make_result(
        RULE_ID,
        area,
        STATUS_REJECT,
        f"Every claim must name a valid {', '.join(targets_str[:-1])} or {targets_str[-1]}.",
        details=details,
    )

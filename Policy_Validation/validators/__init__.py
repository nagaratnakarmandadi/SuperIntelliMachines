"""Shared helper utilities for P1-P12 policy validators."""

from __future__ import annotations

from datetime import date, datetime
from typing import Any, Dict, List, Optional


STATUS_PASS = "PASS"
STATUS_SKIPPED = "SKIPPED"
STATUS_PENDING_APPROVAL = "PENDING_APPROVAL"
STATUS_FLAG = "FLAG"
STATUS_REJECT = "REJECT"

STATUS_SEVERITY = {
    STATUS_SKIPPED: 0,
    STATUS_PASS: 1,
    STATUS_PENDING_APPROVAL: 2,
    STATUS_FLAG: 3,
    STATUS_REJECT: 4,
}


def make_result(
    rule_id: str,
    area: str,
    status: str,
    message: str,
    details: Optional[Dict[str, Any]] = None,
    disallowed_amount: float = 0.0,
    required_approvals: Optional[List[str]] = None,
) -> Dict[str, Any]:
    """Build a standardized validator result dict."""
    disallowed = round(max(0.0, float(disallowed_amount or 0.0)), 2)
    return {
        "rule_id": rule_id,
        "area": area,
        "status": status,
        "compliant": status in (STATUS_PASS, STATUS_SKIPPED),
        "message": message,
        "disallowed_amount": disallowed,
        "required_approvals": list(required_approvals or []),
        "details": details or {},
    }


def get_rule_config(policy: Dict[str, Any], rule_id: str) -> Dict[str, Any]:
    """Return rule configuration dict from policy_rules.json."""
    return (policy.get("rules") or {}).get(rule_id, {})


def is_rule_enabled(policy: Dict[str, Any], rule_id: str) -> bool:
    """Return False only if the rule is explicitly disabled."""
    return bool(get_rule_config(policy, rule_id).get("enabled", True))


def norm_str(value: Any) -> str:
    """Normalize arbitrary value to a trimmed lowercase string."""
    if value is None:
        return ""
    return " ".join(str(value).strip().lower().split())


def norm_category(value: Any) -> str:
    """Normalize category name (lowercase, underscores)."""
    return norm_str(value).replace("-", "_").replace(" ", "_")


def parse_date(value: Any) -> Optional[date]:
    """Parse ISO or common Indian date formats into a datetime.date."""
    if value is None or value == "":
        return None
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    text = str(value).strip()
    for fmt in ("%Y-%m-%d", "%d-%m-%Y", "%d/%m/%Y", "%Y/%m/%d", "%d %b %Y", "%d %B %Y"):
        try:
            return datetime.strptime(text, fmt).date()
        except ValueError:
            continue
    return None


def month_key(d: Optional[date]) -> str:
    """Return YYYY-MM key for monthly aggregations."""
    return d.strftime("%Y-%m") if d else "unknown"


def get_claim_amount(claim: Dict[str, Any]) -> float:
    """Extract numeric claim amount."""
    try:
        return round(float(claim.get("amount", 0.0) or 0.0), 2)
    except (TypeError, ValueError):
        return 0.0


def get_currency_symbol(policy: Dict[str, Any]) -> str:
    """Return configured currency symbol."""
    return str(policy.get("currency_symbol", "₹"))


def resolve_city_tier(city: Any, policy: Dict[str, Any]) -> str:
    """Resolve city name to 'tier_1', 'tier_2', or 'tier_3' using policy city_tiers."""
    tiers_cfg = policy.get("city_tiers") or {}
    default_tier = tiers_cfg.get("default_tier", "tier_3")
    raw = norm_str(city)
    if not raw:
        return default_tier

    aliases = {norm_str(k): norm_str(v) for k, v in (tiers_cfg.get("aliases") or {}).items()}
    canonical = aliases.get(raw, raw)

    tier_1 = {norm_str(c) for c in tiers_cfg.get("tier_1", [])}
    tier_2 = {norm_str(c) for c in tiers_cfg.get("tier_2", [])}

    if canonical in tier_1:
        return "tier_1"
    if canonical in tier_2:
        return "tier_2"
    return default_tier


def tier_label(tier: str) -> str:
    """Human-readable label for a tier key."""
    return tier.replace("_", " ").title()


def is_approved(value: Any, require_written: bool = False) -> bool:
    """Evaluate boolean or dict approval fields cleanly.

    Supports formats like:
      - True / False
      - {"approved": True, "written": True, "by": "..."}
      - "approved" / "yes"
    """
    if isinstance(value, dict):
        approved = bool(value.get("approved", False))
        if require_written:
            return approved and bool(value.get("written", True if value.get("reference") or value.get("email_ref") else False))
        return approved
    if isinstance(value, str):
        return norm_str(value) in {"true", "yes", "approved", "y", "1"}
    return bool(value)


def has_receipt(claim: Dict[str, Any]) -> bool:
    """Determine whether a receipt is attached/present for a claim."""
    if "has_receipt" in claim:
        return bool(claim.get("has_receipt"))
    if "receipt_attached" in claim:
        return bool(claim.get("receipt_attached"))
    for key in ("receipt_file", "receipt_url", "receipt_path", "receipt_id", "invoice_number"):
        val = claim.get(key)
        if val is not None and str(val).strip() != "":
            return True
    return False


def format_inr(amount: float, symbol: str = "₹") -> str:
    """Format an amount cleanly (drop .00 when integer)."""
    rounded = round(float(amount), 2)
    if rounded == int(rounded):
        return f"{symbol}{int(rounded):,}"
    return f"{symbol}{rounded:,.2f}"

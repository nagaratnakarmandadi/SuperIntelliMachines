"""P9: Non-reimbursable items validator."""

from __future__ import annotations

import re
from typing import Any, Dict, List, Tuple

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
)

RULE_ID = "P9"


def _match_keywords(text: str, keywords_by_group: Dict[str, List[str]]) -> List[Tuple[str, str]]:
    """Return list of (group, keyword) matches using whole-word regex boundaries."""
    normalized = norm_str(text)
    if not normalized:
        return []
    hits: List[Tuple[str, str]] = []
    for group, keywords in keywords_by_group.items():
        for kw in keywords:
            kw_norm = norm_str(kw)
            if not kw_norm:
                continue
            pattern = r"\b" + re.escape(kw_norm) + r"\b"
            if re.search(pattern, normalized):
                hits.append((group, kw))
                break
    return hits


def validate(claim: Dict[str, Any], policy: Dict[str, Any], context: Dict[str, Any]) -> Dict[str, Any]:
    cfg = get_rule_config(policy, RULE_ID)
    area = cfg.get("area", "Not reimbursable")
    sym = get_currency_symbol(policy)

    if not is_rule_enabled(policy, RULE_ID):
        return make_result(RULE_ID, area, STATUS_SKIPPED, "Rule P9 is disabled in policy.")

    prohibited_categories = {norm_category(c) for c in cfg.get("prohibited_categories", [])}
    keywords_by_group: Dict[str, List[str]] = cfg.get("prohibited_keywords", {})

    amount = get_claim_amount(claim)
    category = norm_category(claim.get("category"))
    sub_category = norm_category(claim.get("sub_category"))

    # 1. Check entire claim category
    if category in prohibited_categories or sub_category in prohibited_categories:
        matched = claim.get("category") if category in prohibited_categories else claim.get("sub_category")
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            f"Expense category '{matched}' is non-reimbursable under company policy.",
            details={"match_type": "category", "matched_category": matched},
            disallowed_amount=amount,
        )

    # 2. Check itemized line items first so mixed bills (e.g. hotel + minibar) only disallow prohibited lines
    line_items = claim.get("line_items") or []
    flagged_lines: List[Dict[str, Any]] = []
    line_disallowed = 0.0
    if isinstance(line_items, list) and line_items:
        for item in line_items:
            if not isinstance(item, dict):
                continue
            item_desc = str(item.get("description") or item.get("item") or item.get("name") or "")
            item_cat = norm_category(item.get("category"))
            try:
                item_amt = round(float(item.get("amount", 0.0) or 0.0), 2)
            except (TypeError, ValueError):
                item_amt = 0.0

            hits = _match_keywords(item_desc, keywords_by_group)
            if item_cat in prohibited_categories:
                hits.append(("prohibited_category", str(item.get("category"))))
            if hits:
                flagged_lines.append(
                    {
                        "description": item_desc,
                        "amount": item_amt,
                        "matched": [{"group": g, "keyword": k} for g, k in hits],
                    }
                )
                line_disallowed += item_amt

    # 3. Check top-level description
    desc_text = str(claim.get("description") or "")
    desc_hits = _match_keywords(desc_text, keywords_by_group)

    if flagged_lines:
        summary = "; ".join(
            f"'{fl['description']}' ({format_inr(fl['amount'], sym)} — {fl['matched'][0]['group'].replace('_', ' ')})"
            for fl in flagged_lines
        )
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            f"Non-reimbursable line item(s) found: {summary}.",
            details={"match_type": "line_items", "flagged_lines": flagged_lines},
            disallowed_amount=min(amount, round(line_disallowed, 2)),
        )

    if desc_hits:
        groups_str = ", ".join(sorted({f"{g.replace('_', ' ')} ('{k}')" for g, k in desc_hits}))
        return make_result(
            RULE_ID,
            area,
            STATUS_REJECT,
            f"Expense description matches non-reimbursable item(s): {groups_str}.",
            details={
                "match_type": "description",
                "matches": [{"group": g, "keyword": k} for g, k in desc_hits],
            },
            disallowed_amount=amount,
        )

    return make_result(
        RULE_ID,
        area,
        STATUS_PASS,
        "No non-reimbursable items detected.",
        details={"checked_line_items": len(line_items) if isinstance(line_items, list) else 0},
    )

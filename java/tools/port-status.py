#!/usr/bin/env python3
"""Summarize the audited native-history ledger; not a server parity score."""
import argparse
from collections import Counter
import json
from pathlib import Path

STATES = {
    "partial", "audited_gap", "audited_native_qa", "verified_focused_behavior",
    "synced_non_java", "deferred_perf", "verified_existing_behavior",
}
EVIDENCE = {"partial", "verified_focused_behavior", "verified_existing_behavior"}
PENDING = {"partial", "audited_gap"}


def summarize(ledger):
    rows = ledger["commits"]
    total = ledger["native_history_synced"]
    if not isinstance(total, int) or total < 1 or total != len(rows) or len({row["commit"] for row in rows}) != total:
        raise ValueError("native revision inventory is not unique and complete")
    counts = Counter(row["functional_port_audit"] for row in rows)
    unknown = counts.keys() - STATES
    if unknown:
        raise ValueError(f"unknown audit states: {sorted(unknown)}")
    evidence = sum(counts[state] for state in EVIDENCE)
    pending = sum(counts[state] for state in PENDING)
    verified = counts["verified_focused_behavior"] + counts["verified_existing_behavior"]
    functional_scope = verified + pending
    paths = {
        path for row in rows if row["functional_port_audit"] in PENDING
        for path in row["paths"]
        if path.startswith("src/") and not path.startswith("src/test/")
        and path.endswith(".calx")
    }
    return {
        "native_base": ledger["native_base"],
        "native_head": ledger["native_head"],
        "revisions": total,
        "revisions_with_some_functional_evidence": evidence,
        "evidence_percent": round(100 * evidence / total, 2),
        "verified_focused_or_existing": verified,
        "functional_revision_scope": functional_scope,
        "verified_functional_scope_percent": round(100 * verified / functional_scope, 2) if functional_scope else None,
        "partial": counts["partial"],
        "audited_gap": counts["audited_gap"],
        "functional_revisions_pending": pending,
        "distinct_native_production_calx_paths_touched_by_pending": len(paths),
        "pending_native_paths_by_area": dict(sorted(Counter(
            path.split("/", 2)[1] for path in paths
        ).items())),
        "native_qa": counts["audited_native_qa"],
        "non_java": counts["synced_non_java"],
        "deferred_performance": counts["deferred_perf"],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ledger", type=Path, default=Path(__file__).resolve().parent.parent / "docs/upstream/0a957126-delta.json")
    parser.add_argument("--json", action="store_true", help="emit machine-readable counts")
    parser.add_argument("--pending", action="store_true", help="include pending native revision IDs, states and subjects")
    args = parser.parse_args()
    ledger = json.loads(args.ledger.read_text(encoding="utf-8"))
    status = summarize(ledger)
    if args.pending:
        status["pending_revisions"] = [
            {"commit": row["commit"], "status": row["functional_port_audit"], "subject": row["subject"]}
            for row in ledger["commits"] if row["functional_port_audit"] in PENDING
        ]
    if args.json:
        print(json.dumps(status, indent=2, sort_keys=True))
        return
    print(f"native {status['native_base'][:8]} .. {status['native_head'][:8]}")
    print(f"functional evidence: {status['revisions_with_some_functional_evidence']}/{status['revisions']} ({status['evidence_percent']:.2f}%)")
    if status["functional_revision_scope"]:
        print(f"verified focused/existing: {status['verified_focused_or_existing']}/{status['functional_revision_scope']} ({status['verified_functional_scope_percent']:.2f}% of functional revision scope)")
    else:
        print("verified focused/existing: no functional revisions in this ledger")
    print(f"remaining functional revisions: {status['functional_revisions_pending']} "
          f"({status['partial']} partial, {status['audited_gap']} gaps)")
    print(f"pending revisions touch {status['distinct_native_production_calx_paths_touched_by_pending']} distinct native production .calx paths")
    print(f"separate: {status['native_qa']} native QA, {status['non_java']} non-Java, {status['deferred_performance']} performance")
    print("evidence coverage is not full port completion, a Java file count, or official-client parity")
    if args.pending:
        print("pending native production paths by area (touched, not necessarily unported):")
        for area, count in sorted(status["pending_native_paths_by_area"].items(), key=lambda item: (-item[1], item[0])):
            print(f"  {area}: {count}")
        for row in status["pending_revisions"]:
            print(f"{row['commit'][:8]} {row['status']}: {row['subject']}")


if __name__ == "__main__":
    main()

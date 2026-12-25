#!/usr/bin/env python3
"""Check upstream rig session captures without decoding or normalizing packets."""

import argparse
from hashlib import sha256
from itertools import zip_longest
import json
from pathlib import Path
import socket
import struct
import sys

from smoke_server import HOST, frame, receive, vi, VERSION

STATES = ("handshake", "status", "login", "configuration", "play")
MARK = 255
MAX_RECORD = 8 << 20
MAX_MARK = 4096
FAILED_MARKS = {"timeout", "timeout before the last step", "undecodable"}


def packet_id(body):
    value = 0
    for i, byte in enumerate(body[:5]):
        value |= (byte & 127) << (7 * i)
        if byte < 128 and value <= 0x7fffffff:
            return value
    raise ValueError("invalid packet id")


def records(src):
    step = None
    index = 0
    while header := src.read(5):
        index += 1
        try:
            if len(header) != 5:
                raise ValueError("truncated record header")
            state, length = struct.unpack(">Bi", header)
            if not (state == MARK or state < len(STATES)):
                raise ValueError(f"unknown state {state}")
            if not 0 < length <= (MAX_MARK if state == MARK else MAX_RECORD):
                raise ValueError(f"invalid record length {length}")
            body = src.read(length)
            if len(body) != length:
                raise ValueError("truncated record body")
            if state == MARK:
                mark = body.decode("utf-8")
                if mark.startswith("step "):
                    step = mark.removeprefix("step ")
                    if not step:
                        raise ValueError("empty step name")
                yield {"step": step, "mark": mark}, body
            else:
                if step is None:
                    raise ValueError("packet before a step marker")
                yield {"step": step, "state": STATES[state], "id": packet_id(body),
                       "size": length, "sha256": sha256(body).hexdigest()}, body
        except ValueError as exc:
            raise ValueError(f"record {index}: {exc}") from exc


def compare(reference, candidate):
    counts = [{"records": 0, "packets": 0, "failed_markers": []} for _ in range(2)]
    first = None
    matching_packets = 0
    for ordinal, (a, b) in enumerate(zip_longest(records(reference), records(candidate)), 1):
        for r, out in zip((a, b), counts):
            if r is None:
                continue
            meta, _ = r
            out["records"] += 1
            if "state" in meta:
                out["packets"] += 1
            if meta.get("mark") in FAILED_MARKS:
                if meta["mark"] not in out["failed_markers"]:
                    out["failed_markers"].append(meta["mark"])
        if a == b:
            matching_packets += int("state" in a[0])
        elif first is None:
            first = {"record": ordinal, "reference": a[0] if a else None,
                     "candidate": b[0] if b else None}
            if a and b and "state" in a[0] and "state" in b[0]:
                for offset, (x, y) in enumerate(zip_longest(a[1], b[1])):
                    if x != y:
                        first["body_byte_offset"] = offset
                        break
    incomplete = any(not out["packets"] or out["failed_markers"] for out in counts)
    return {"comparison": "ordered_exact_capture", "status": "incomplete" if incomplete else
            "mismatch" if first else "match", "reference": counts[0], "candidate": counts[1],
            "matching_packet_records": matching_packets, "first_difference": first}


def compare_batch(manifest):
    """Compare independently named capture pairs without losing later outcomes on a bad capture."""
    rows = json.loads(manifest.read_text(encoding="utf-8"))
    if not isinstance(rows, list) or not rows:
        raise ValueError("batch manifest requires a nonempty array of capture pairs")
    sessions = set()
    pairs = []
    # Validate the entire manifest before opening any capture. Invalid manifest schema
    # or duplicate names are invocation errors, not silently skipped sessions.
    for index, row in enumerate(rows, 1):
        if (not isinstance(row, dict) or set(row) != {"session", "reference", "candidate"} or
                any(not isinstance(row[k], str) or not row[k].strip() or "\0" in row[k]
                    for k in ("session", "reference", "candidate"))):
            raise ValueError(f"invalid batch capture pair {index}")
        session = row["session"]
        if session in sessions:
            raise ValueError(f"duplicate batch session {session!r}")
        sessions.add(session)
        pairs.append((session, manifest.parent / row["reference"], manifest.parent / row["candidate"]))

    results = []
    counts = dict.fromkeys(("match", "mismatch", "incomplete", "error"), 0)
    for session, reference, candidate in pairs:
        try:
            with reference.open("rb") as a, candidate.open("rb") as b:
                result = compare(a, b)
        except (OSError, ValueError) as exc:
            # A corrupted or unavailable capture fails only this session, never as
            # a match of its readable prefix. Keep the normal strict parser intact.
            result = {"comparison": "ordered_exact_capture", "status": "error", "reason": str(exc)}
        results.append({"session": session, **result})
        counts[result["status"]] += 1
    return {"comparison": "ordered_exact_capture_batch", "counts": counts,
            "all_selected_matched": counts["match"] == len(pairs), "sessions": results}


def write_record(dest, state, body):
    dest.write(struct.pack(">Bi", state, len(body)))
    dest.write(body)


def capture_status(port, path):
    # same client request sequence and nonce as the upstream rig's status scenario
    host = b"localhost"
    handshake = b"\0" + vi(VERSION) + vi(len(host)) + host + struct.pack(">H", port) + b"\1"
    nonce = struct.pack(">q", 1234)
    with socket.create_connection((HOST, port), timeout=4) as conn, conn.makefile("rb") as src:
        conn.sendall(frame(handshake) + frame(b"\0"))
        response = receive(src)
        if packet_id(response) != 0:
            raise ValueError("unexpected status response id")
        conn.sendall(frame(b"\1" + nonce))
        pong = receive(src)
        if pong != b"\1" + nonce:
            raise ValueError("status pong did not echo the rig nonce")
    with path.open("xb") as out:
        write_record(out, MARK, b"step status")
        write_record(out, 1, response)
        write_record(out, 1, pong)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(required=True, dest="command")
    cmp = commands.add_parser("compare", help="compare ordered marks and exact packet bodies")
    cmp.add_argument("reference", type=Path)
    cmp.add_argument("candidate", type=Path)
    batch = commands.add_parser("compare-batch", help="compare independent pairs from a JSON manifest")
    batch.add_argument("manifest", type=Path)
    status = commands.add_parser("status", help="capture the upstream status scenario on loopback")
    status.add_argument("port", type=int)
    status.add_argument("capture", type=Path)
    args = parser.parse_args()
    try:
        if args.command == "status":
            if not 0 < args.port <= 65535:
                raise ValueError("port must be within 1..65535")
            capture_status(args.port, args.capture)
            return 0
        if args.command == "compare-batch":
            result = compare_batch(args.manifest)
            print(json.dumps(result, indent=2))
            return 0 if result["all_selected_matched"] else 1
        with args.reference.open("rb") as a, args.candidate.open("rb") as b:
            result = compare(a, b)
        print(json.dumps(result, indent=2))
        return 0 if result["status"] == "match" else 1
    except (OSError, ValueError) as exc:
        print(f"replay_session: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

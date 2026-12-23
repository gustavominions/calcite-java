#!/usr/bin/env python3
"""Report sealed 26.4.1 vanilla-golden and original-native parity as separate axes."""
import argparse
from collections import Counter, defaultdict
from contextlib import ExitStack, contextmanager
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import time

sys.dont_write_bytecode = True
from oracle_unordered import normalize_vanilla_blobs
from reference_profiles import MANIFEST, VERSION, add_reference_argument, checked_file, load_reference, require, sealed_case_files, sha
from score_oracle import blob, digest, exchange, parse_cases


HERE = Path(__file__).resolve().parent
DIVERGENCES = HERE / "reference" / "pinned-upstream-divergences.json"
CALX_TEXT = "explicit_calx_text_utf8"
JAVA_OPTION_ENV = ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")
JAVA_HELLO_KEYS = ("os.arch", "java.vm.version", "config")
FEATURE_SHARD = "feature_case_shard"
FEATURE_PROBE = "features"
SESSION_BATCH_PROBE = "structures"
MAX_CASES_PER_SESSION = 10000
STATUSES = (
    "match", "mismatch", "java_unimplemented", "java_error", "reference_error",
    "comparison_unsupported", "native_unimplemented", "native_error", "native_not_run",
    "platform_excluded", "not_selected",
)


def read_sealed_cases(root, probe, fixture_files):
    return parse_cases(probe, sealed_case_files(root, probe, fixture_files))


def feature_shard_cases(expected, shard):
    """Interleave sorted sealed IDs, independent of fixture order or the host."""
    require(isinstance(shard, dict) and shard.keys() == {"index", "count"}
            and type(shard["index"]) is int and type(shard["count"]) is int,
            "invalid feature case shard metadata")
    ids = sorted(expected[FEATURE_PROBE]["hashes"])
    index, count = shard["index"], shard["count"]
    require(2 <= count <= len(ids) and 0 <= index < count, "invalid feature case shard index or count")
    return frozenset(ids[index::count])


def reference_description(manifest, expected, quarantined, manifest_hash):
    return {"commit": manifest["source_commit"], "game_version": VERSION, "config": manifest["config"],
            "manifest_sha256": manifest_hash, "recorded_cases": manifest["recorded_cases"],
            "quarantined_cases_not_in_denominator": quarantined,
            "probes": {p: {"version": v["probe_version"], "cases": len(v["hashes"])} for p, v in expected.items()}}


def check_local_game_data(upstream, manifest):
    info = manifest["optional_game_data"]
    bundle = upstream / info["path"]
    if not bundle.exists():
        return {"present": False}
    with bundle.open("rb") as src:
        actual = hashlib.file_digest(src, "sha256").hexdigest()
    require(actual == info["sha256"], "optional local game data does not match the pinned official bundle")
    return {"present": True, "sha1": info["sha1"], "sha256": actual}


def native_receipt_hash(path, native, manifest, binary_sha=None):
    if path is None:
        return None
    raw = path.read_bytes()
    receipt = json.loads(raw)
    require(receipt["source_commit"] == manifest["source_commit"], "native receipt source revision differs")
    require(receipt["calx_commit"] == manifest["calx_commit"], "native receipt compiler revision differs")
    require(receipt["binary_sha256"] == (binary_sha or sha(native.read_bytes())), "native receipt binary hash differs")
    require(receipt["target"] == "src/rig/adapter.calx" and receipt["release"] is True,
            "receipt is not for the release rig adapter")
    return sha(raw)


def verify_native_receipt(path, native, manifest, binary_sha=None):
    return native_receipt_hash(path, native, manifest, binary_sha) is not None


def java_launch_inputs(command, cwd, no_perfdata=False):
    if os.path.dirname(command):
        launcher = cwd / command
    else:
        paths = os.pathsep.join(str(cwd / entry) for entry in os.get_exec_path())
        launcher = shutil.which(command, path=paths)
        require(launcher is not None, "cannot resolve the Java launcher for replay provenance")
    launcher = Path(launcher).absolute()
    with launcher.open("rb") as executable:
        executable_hash = hashlib.file_digest(executable, "sha256").hexdigest()
    options = [os.environ.get(key) for key in JAVA_OPTION_ENV]
    require(not any(options), "recorded replay requires JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS and _JAVA_OPTIONS unset or empty")
    options = sha(json.dumps(options).encode())
    profile = {"launcher_sha256": executable_hash, "options_env_sha256": options}
    if no_perfdata:
        profile["perfdata_disabled"] = True
    return str(launcher), profile


def verify_text_profile(hello, calx_text, literal_text, has_bundle):
    advertised = hello.get("about", {}).get("text_json", "default")
    require(advertised == ("calx-utf8" if calx_text else "default")
            and (not calx_text or (literal_text and has_bundle and hello["probes"].get("text") == 1)),
            "Calx text replay option lacks a matching Hello, text probe or bundle")


def java_hello_profile(hello):
    about = hello.get("about", {})
    require(isinstance(about, dict) and all(isinstance(about.get(key), str) and about[key]
                                          for key in JAVA_HELLO_KEYS),
            "Java adapter Hello lacks runtime, architecture or configuration")
    return {key: about[key] for key in JAVA_HELLO_KEYS}


def replay_inputs(args):
    classes = args.classes.resolve()
    require(classes.is_dir(), "replay provenance requires a compiled classes directory")

    def file_hash(path):
        with path.open("rb") as src:
            return hashlib.file_digest(src, "sha256").hexdigest()

    entries = []
    for path in sorted(classes.rglob("*"), key=lambda p: p.relative_to(classes).as_posix()):
        require(not path.is_symlink(), "replay provenance does not accept linked classes or resources")
        if path.is_file():
            entries.append((path.relative_to(classes).as_posix(), file_hash(path)))
    require(bool(entries), "replay provenance requires nonempty classes")
    assets = {name: file_hash(path.resolve()) if path is not None else None for name, path in (
        ("registry_snapshot", args.registry_snapshot), ("vanilla_bundle", args.vanilla_bundle),
        ("surface_assets", args.surface_assets), ("carver_assets", args.carver_assets),
        ("structure_assets", args.structure_assets), ("feature_facts", args.features_stock_slice))}
    return {"version": 2, "system": platform.system().lower(), "java_tree_sha256": sha(json.dumps(entries).encode()),
            "java_assets_sha256": assets}


@contextmanager
def adapter(argv, cwd, ident):
    proc = subprocess.Popen(argv, stdin=subprocess.PIPE, stdout=subprocess.PIPE, cwd=cwd)
    try:
        hello, data = exchange(proc, {"type": "hello", "protocol": 1})
        require(hello.get("type") == "hello" and hello.get("protocol") == 1 and not data, "invalid rig hello")
        require(hello.get("game_version") == VERSION and hello.get("adapter") == ident,
                f"expected adapter {ident} for {VERSION}; got {hello}")
        require(isinstance(hello.get("probes"), dict), "missing adapter probe versions")
        yield proc, hello
        bye, data = exchange(proc, {"type": "bye"})
        require(bye.get("type") == "bye" and not data, "invalid rig bye")
        proc.stdin.close()
        require(proc.wait(timeout=10) == 0, f"adapter {ident} did not exit normally")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()


def invoke(proc, request, payloads):
    message, out = exchange(proc, request, payloads)
    require(message.get("type") == "result" and message.get("id") == request["id"], "misrouted rig reply")
    status = message.get("status")
    require(status in ("ok", "error", "unimplemented"), f"unknown rig status {status!r}")
    if status == "ok":
        require(isinstance(message.get("output"), dict), "adapter success without an output object")
    else:
        require(not out, "adapter supplied output blobs for an unsuccessful result")
    return status, message.get("output") if status == "ok" else message.get("message", status), out


class Axis:
    def __init__(self):
        self.rows = defaultdict(Counter)
        self.remaining = defaultdict(lambda: defaultdict(list))

    def add(self, probe, case, status, **detail):
        require(status in STATUSES, f"unknown status {status}")
        self.rows[probe][status] += 1
        if status != "match":
            # Bulk missing IDs remain compact strings; observed failures retain diagnostics.
            self.remaining[probe][status].append(dict(case_id=case, **detail) if detail else case)

    def report(self, denominator):
        counts = dict(sum(self.rows.values(), Counter()))
        require(sum(counts.values()) == denominator, "classified cases do not equal pinned denominator")
        return {"totals": counts, "by_probe": dict(self.rows), "remaining_cases": dict(self.remaining),
                "full_match": counts.get("match", 0) == denominator}


def slice_match(axis, advertised, selected, expected, *, explicit=False):
    comparable = {p for p in selected if advertised.get(p) == expected[p]["probe_version"]}
    if explicit and comparable != selected:
        return False
    seen = 0
    for probe in comparable:
        row = axis["by_probe"].get(probe, {})
        applicable = len(expected[probe]["hashes"]) - row.get("platform_excluded", 0)
        if row.get("match", 0) != applicable:
            return False
        seen += applicable
    return seen > 0


def failure(axis_pdf, status, case_id, probe, reason=None):
    axis_pdf.add(probe, case_id, status, **({"reason": str(reason)} if reason else {}))


class ReplayAdapterBatches:
    """Recreate verified processes at explicit case boundaries, never on a failed request."""

    def __init__(self, java_command, native_command, upstream, limit, fingerprint=None):
        self.java_command = java_command
        self.native_command = native_command
        self.upstream = upstream
        self.limit = limit
        self.fingerprint = fingerprint
        self.children = None
        self.hello = None
        self.processes = None
        self.cases = 0

    def __enter__(self):
        self._open()
        return self

    def __exit__(self, *failure):
        if self.children is not None:
            return self.children.__exit__(*failure)
        return False

    def _open(self):
        if self.children is not None:
            previous, self.children = self.children, None
            previous.close()
        if self.native_command is not None and self.fingerprint is not None:
            require(sha(Path(self.native_command[0]).read_bytes()) == self.fingerprint,
                    "pinned native executable changed before restarting oracle session")
        with ExitStack() as fresh:
            java, j_hello = fresh.enter_context(adapter(self.java_command, self.upstream, "calcite-java"))
            native, n_hello = (fresh.enter_context(adapter(self.native_command, self.upstream, "calcite"))
                               if self.native_command is not None else (None, None))
            expected = (j_hello, n_hello)
            require(self.hello is None or self.hello == expected, "restarted oracle Hello changed")
            self.hello = expected
            self.processes = (java, native)
            self.children = fresh.pop_all()
            self.cases = 0

    def next_case(self):
        if self.cases == self.limit:
            self._open()
        self.cases += 1
        return self.processes


class SweepProgress:
    """Optional stderr-only progress; numbers count classified selected cases, not matches."""

    def __init__(self, expected, selected, stream, *, feature_cases=None, clock=time.monotonic, interval=5):
        self.total = sum(len(feature_cases if probe == FEATURE_PROBE and feature_cases is not None
                             else expected[probe]["hashes"]) for probe in selected)
        self.stream = stream
        self.clock = clock
        self.interval = interval
        self.started = self.last = clock()
        self.completed = 0
        self.probe = self.size = None

    def _write(self, count, event, now):
        print(f"parity: {self.probe} {count}/{self.size} {event}; "
              f"selected {self.completed + count}/{self.total} classified; {now - self.started:.1f}s elapsed",
              file=self.stream, flush=True)
        self.last = now

    def start(self, probe, size):
        self.probe, self.size = probe, size
        self._write(0, "started", self.clock())

    def between_cases(self, completed):
        if completed:
            now = self.clock()
            if now - self.last >= self.interval:
                self._write(completed, "in progress", now)

    def finish(self):
        self._write(self.size, "finished", self.clock())
        self.completed += self.size


def sweep(upstream, expected, selected, jp, j_hello, native, n_hello, selected_native,
          progress=None, before_case=None, *, fixture_files, feature_cases=None):
    gold = Axis()
    original = Axis()
    request_id = 0
    for probe, baseline in sorted(expected.items()):
        version = baseline["probe_version"]
        is_java = j_hello["probes"].get(probe) == version
        is_native = n_hello is not None and n_hello["probes"].get(probe) == version
        chosen = feature_cases if probe == FEATURE_PROBE else None
        show_progress = progress is not None and probe in selected
        if show_progress:
            progress.start(probe, len(baseline["hashes"] if chosen is None else chosen))
        cases = read_sealed_cases(upstream, probe, fixture_files) if probe in selected else {}
        complete = 0
        for ident, expected_digest in baseline["hashes"].items():
            def both(status, reason=None):
                failure(gold, status, ident, probe, reason)
                failure(original, status, ident, probe, reason)

            if probe not in selected or (chosen is not None and ident not in chosen):
                both("not_selected")
                continue
            if show_progress:
                progress.between_cases(complete)
                complete += 1
            if ident not in cases or cases[ident][0] != version:
                both("reference_error", "pinned binding or version missing")
                continue
            _, case = cases[ident]
            if case.get("system", platform.system().lower()) != platform.system().lower():
                both("platform_excluded", case["system"])
                continue
            if not is_java:
                both("java_unimplemented")
                continue
            if before_case is not None:
                jp, native = before_case()
            request_id += 1
            frame = {"type": "run", "id": request_id, "probe": probe, "case": ident, "input": case["input"]}
            payload = [blob(x) for x in case.get("blobs", [])]
            status, java_output, java_blobs = invoke(jp, frame, payload)
            if status != "ok":
                both("java_unimplemented" if status == "unimplemented" else "java_error", java_output)
                continue
            java_raw = digest(java_output, java_blobs)
            try:
                normalized = normalize_vanilla_blobs(probe, case.get("unordered"), java_blobs)
                java_golden = digest(java_output, normalized) if case.get("unordered") else java_raw
            except ValueError as e:
                failure(gold, "reference_error", ident, probe, f"Vanilla normalization: {e}")
            else:
                if java_golden == expected_digest:
                    gold.add(probe, ident, "match")
                else:
                    gold.add(probe, ident, "mismatch", expected=expected_digest, observed=java_golden)
            if native is None or probe not in selected_native:
                failure(original, "native_not_run", ident, probe)
            elif not is_native:
                failure(original, "native_unimplemented", ident, probe, "probe/version not advertised")
            else:
                status, native_output, native_blobs = invoke(native, frame, payload)
                if status != "ok":
                    failure(original, "native_unimplemented" if status == "unimplemented" else "native_error",
                            ident, probe, native_output)
                else:
                    # Deliberately do not apply Vanilla's compound ordering to native parity.
                    upstream_raw = digest(native_output, native_blobs)
                    if java_raw == upstream_raw:
                        original.add(probe, ident, "match")
                    else:
                        original.add(probe, ident, "mismatch", expected=upstream_raw, observed=java_raw)
        if show_progress:
            progress.finish()
    return gold, original


def annotate_divergences(gold, native, rows, native_verified):
    """Explain verified upstream differences without reclassifying mismatches or passing gates."""
    if not native_verified:
        return []
    verified_differences = []
    for row in rows:
        probe, case = row["probe"], row["case_id"]
        other_results = native["remaining_cases"].get(probe, {})
        comparable = native["by_probe"].get(probe, {}).get("match", 0)
        if not comparable or any((r.get("case_id") if isinstance(r, dict) else r) == case
                                 for failures in other_results.values() for r in failures):
            continue
        for mismatch in gold["remaining_cases"].get(probe, {}).get("mismatch", []):
            if (mismatch["case_id"], mismatch["expected"], mismatch["observed"]) != (
                    case, row["vanilla_sha256"], row["native_sha256"]):
                continue
            mismatch["verified_upstream_difference"] = {"source": row["source"], "reason": row["reason"]}
            verified_differences.append({"probe": probe, "case_id": case, **mismatch["verified_upstream_difference"]})
    return verified_differences


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    parser.add_argument("--upstream", required=True, type=Path)
    parser.add_argument("--classes", type=Path, default=Path("target/jdk-build/classes"))
    home = os.environ.get("JAVA_HOME")
    java_executable = "java.exe" if platform.system() == "Windows" else "java"
    parser.add_argument("--java", default=str(Path(home) / "bin" / java_executable) if home else "java")
    parser.add_argument("--java-no-perfdata", action="store_true", help="Disable JVM perfdata files for isolated concurrent binary adapters; recorded in provenance")
    parser.add_argument("--probe", action="append", help="A probe to run; remaining cases still appear as not selected")
    parser.add_argument("--experimental-command-parse", action="store_true", help="Explicit incomplete syntax-only command grammar")
    parser.add_argument("--experimental-block-entity", action="store_true",
                        help="Opt in to the detached block_entity save oracle; requires --vanilla-bundle")
    parser.add_argument("--experimental-world-folder", action="store_true",
                        help="Opt in to the detached world_folder save trace oracle (Linux or Windows; links require Linux)")
    parser.add_argument("--items-stock-slice", action="store_true", help="Opt in to measuring the incomplete items probe")
    parser.add_argument("--text-literal-slice", action="store_true", help="Opt in to detached literal text replay")
    parser.add_argument("--text-calx-utf8", action="store_true",
                        help="Match Calx's UTF-8 scalar JSON component decoding; requires text slice and bundle")
    parser.add_argument("--density-direct-slice", action="store_true", help="Opt in to detached gradient, distance, axis and marker replay")
    parser.add_argument("--density-unary-slice", action="store_true", help="Opt in to detached stock unary density replay")
    parser.add_argument("--density-arithmetic-slice", action="store_true", help="Opt in to detached binary arithmetic and clamp density replay")
    parser.add_argument("--density-rounding-slice", action="store_true", help="Opt in to detached stock rounding density replay")
    parser.add_argument("--density-power-slice", action="store_true", help="Opt in to detached stock power density replay")
    parser.add_argument("--density-selector-slice", action="store_true", help="Opt in to detached stock range and interval selectors")
    parser.add_argument("--density-noise-slice", action="store_true", help="Opt in to detached named density noise and shifts")
    parser.add_argument("--density-extended-slice", action="store_true", help="Opt in to composed detached density transforms")
    parser.add_argument("--density-blended-slice", action="store_true", help="Opt in to detached old blended terrain density")
    parser.add_argument("--datafix-saved-slice", action="store_true", help="Opt in to detached saved-data migration replay")
    parser.add_argument("--datafix-flat-worldgen-slice", action="store_true", help="Opt in to detached historical flat Overworld settings replay")
    parser.add_argument("--datafix-structure-palette-slice", action="store_true", help="Opt in to detached historical structure palette migration")
    parser.add_argument("--datafix-progress-slice", action="store_true", help="Opt in to detached statistics and advancement migrations")
    parser.add_argument("--datafix-legacy-progress-slice", action="store_true", help="Opt in to detached pre-2700 player progress migration")
    parser.add_argument("--datafix-scoreboard-slice", action="store_true", help="Opt in to detached scoreboard migration")
    parser.add_argument("--datafix-legacy-worldgen-slice", action="store_true", help="Opt in to detached pre-2550 world preset migration")
    parser.add_argument("--datafix-noise-worldgen-slice", action="store_true", help="Opt in to detached typed stock noise-world settings migration")
    parser.add_argument("--datafix-map-data-slice", action="store_true", help="Opt in to detached map marker migration")
    parser.add_argument("--filefix-post-layout-slice", action="store_true", help="Opt in to the virtual metadata-only filefix transcript")
    parser.add_argument("--filefix-split-level-slice", action="store_true", help="Opt in to the virtual 4770–4771 level metadata split")
    parser.add_argument("--filefix-legacy-level-slice", action="store_true", help="Opt in to virtual stock legacy level metadata packing")
    parser.add_argument("--packs-directory-slice", action="store_true",
                        help="Opt in to virtual directory packs replay; requires --vanilla-bundle")
    parser.add_argument("--registry-snapshot", type=Path, help="Explicit authenticated local production 26.4.1 registry export")
    parser.add_argument("--vanilla-bundle", type=Path, help="Explicit checksum-verified 26.4.1 bundle for environment assets")
    parser.add_argument("--surface-assets", type=Path, help="Explicit checksum-verified generated 26.4.1 material export")
    parser.add_argument("--carver-assets", type=Path, help="Explicit verified generated carver export; requires --surface-assets")
    parser.add_argument("--structure-assets", type=Path,
                        help="Explicit verified structure export; requires --surface-assets and --vanilla-bundle")
    parser.add_argument("--features-stock-slice", type=Path,
                        help="Explicit verified feature facts for a partial probe; needs surface and carver assets")
    parser.add_argument("--native-adapter", type=Path, help="Local pinned Calx release adapter; never launches a game JAR")
    parser.add_argument("--native-receipt", type=Path, help="Validate the source/compiler/binary build receipt")
    parser.add_argument("--native-probe", action="append", help="Native subset (default: selected, Java-advertised probes)")
    parser.add_argument("--gate", default="vanilla-full", choices=("vanilla-full", "native-full", "vanilla-slice",
                        "native-slice", "observe"))
    parser.add_argument("--cases-per-session", type=int,
                        help="Split the isolated structures probe into sessions of this many replayed cases")
    parser.add_argument("--shard-index", type=int, help="Zero-based sealed feature case shard index")
    parser.add_argument("--shard-count", type=int, help="Number of independent feature case shards")
    parser.add_argument("--progress", action="store_true", help="Report completed case counts and elapsed time to stderr")
    parser.add_argument("--record-replay-inputs", action="store_true",
                        help="Fingerprint Java classes, assets and observable runtime inputs for inventory comparison")
    parser.add_argument("--report", required=True, type=Path)
    a = parser.parse_args()
    try:
        require(a.cases_per_session is None or 1 <= a.cases_per_session <= MAX_CASES_PER_SESSION,
                f"cases per session must be between 1 and {MAX_CASES_PER_SESSION}")
        require(not a.experimental_world_folder or platform.system() in {"Linux", "Windows"},
                "world_folder opt-in requires Linux or Windows")
        require(not (a.filefix_post_layout_slice or a.filefix_split_level_slice or a.filefix_legacy_level_slice)
                or platform.system() in ("Linux", "Windows"),
                "virtual filefix supports Linux and Windows only")
        require(not a.text_calx_utf8 or (a.text_literal_slice and a.vanilla_bundle),
                "--text-calx-utf8 requires --text-literal-slice and --vanilla-bundle")
        require(not a.packs_directory_slice or a.vanilla_bundle, "directory packs require --vanilla-bundle")
        require(not a.experimental_block_entity or a.vanilla_bundle, "block_entity requires --vanilla-bundle")
        require(not a.carver_assets or a.surface_assets, "carver assets require a local surface export")
        require(not a.structure_assets or (a.surface_assets and a.vanilla_bundle),
                "structure assets require both a local surface export and the verified official bundle")
        require(not a.features_stock_slice or (a.surface_assets and a.carver_assets),
                "features stock slice requires both surface and carver assets")
        upstream = a.upstream.resolve()
        manifest, expected, quarantined, manifest_hash = load_reference(upstream, a.reference)
        denominator = manifest["recorded_cases"]
        selected = set(a.probe or expected)
        require(a.cases_per_session is None or selected == {SESSION_BATCH_PROBE},
                "case batches require the independently replayable structures probe by itself")
        selected_native = set(a.native_probe or selected)
        require(selected <= expected.keys(), "unknown selected probe")
        require(selected_native <= selected, "native probes must be in the selected probe set")
        shard = None
        feature_cases = None
        if a.shard_index is not None or a.shard_count is not None:
            require(selected == selected_native == {FEATURE_PROBE} and a.gate == "observe"
                    and a.record_replay_inputs and a.native_receipt is not None,
                    "feature case sharding requires an observed features-only replay with a verified native receipt")
            shard = {"index": a.shard_index, "count": a.shard_count}
            feature_cases = feature_shard_cases(expected, shard)
        require(not a.native_receipt or a.native_adapter, "a receipt requires a local native adapter")
        native_binary = a.native_adapter.resolve() if a.native_adapter else None
        native_hash = sha(native_binary.read_bytes()) if native_binary else None
        receipt_hash = native_receipt_hash(a.native_receipt, native_binary, manifest, native_hash)
        native_verified = receipt_hash is not None
        local_game_data = check_local_game_data(upstream, manifest) if native_binary else None
        inputs = replay_inputs(a) if a.record_replay_inputs else None
        launch = java_launch_inputs(a.java, upstream, a.java_no_perfdata) if inputs is not None else None
        with ExitStack() as stack:
            java_command = [launch[0] if launch is not None else a.java]
            if a.java_no_perfdata:
                java_command.append("-XX:-UsePerfData")
            java_command.extend(("-cp", str(a.classes.resolve()), "calcite.oracle.Main"))
            if a.registry_snapshot is not None:
                java_command.extend(("--registry-snapshot", str(a.registry_snapshot.resolve())))
            if a.experimental_command_parse:
                java_command.append("--experimental-command-parse")
            if a.experimental_block_entity:
                java_command.append("--experimental-block-entity")
            if a.experimental_world_folder:
                java_command.append("--experimental-world-folder")
            if a.items_stock_slice:
                java_command.append("--items-stock-slice")
            if a.text_literal_slice:
                java_command.append("--text-literal-slice")
            if a.text_calx_utf8:
                java_command.append("--text-calx-utf8")
            if a.density_direct_slice:
                java_command.append("--density-direct-slice")
            if a.density_unary_slice:
                java_command.append("--density-unary-slice")
            if a.density_arithmetic_slice:
                java_command.append("--density-arithmetic-slice")
            if a.density_rounding_slice:
                java_command.append("--density-rounding-slice")
            if a.density_power_slice:
                java_command.append("--density-power-slice")
            if a.density_selector_slice:
                java_command.append("--density-selector-slice")
            if a.density_noise_slice:
                java_command.append("--density-noise-slice")
            if a.density_extended_slice:
                java_command.append("--density-extended-slice")
            if a.density_blended_slice:
                java_command.append("--density-blended-slice")
            if a.datafix_saved_slice:
                java_command.append("--datafix-saved-slice")
            if a.datafix_flat_worldgen_slice:
                java_command.append("--datafix-flat-worldgen-slice")
            if a.datafix_structure_palette_slice:
                java_command.append("--datafix-structure-palette-slice")
            if a.datafix_progress_slice:
                java_command.append("--datafix-progress-slice")
            if a.datafix_legacy_progress_slice:
                java_command.append("--datafix-legacy-progress-slice")
            if a.datafix_scoreboard_slice:
                java_command.append("--datafix-scoreboard-slice")
            if a.datafix_legacy_worldgen_slice:
                java_command.append("--datafix-legacy-worldgen-slice")
            if a.datafix_noise_worldgen_slice:
                java_command.append("--datafix-noise-worldgen-slice")
            if a.datafix_map_data_slice:
                java_command.append("--datafix-map-data-slice")
            if a.filefix_post_layout_slice:
                java_command.append("--filefix-post-layout-slice")
            if a.filefix_split_level_slice:
                java_command.append("--filefix-split-level-slice")
            if a.filefix_legacy_level_slice:
                java_command.append("--filefix-legacy-level-slice")
            if a.packs_directory_slice:
                java_command.append("--packs-directory-slice")
            if a.vanilla_bundle is not None:
                java_command.extend(("--vanilla-bundle", str(a.vanilla_bundle.resolve())))
            if a.surface_assets is not None:
                java_command.extend(("--surface-assets", str(a.surface_assets.resolve())))
            if a.carver_assets is not None:
                java_command.extend(("--carver-assets", str(a.carver_assets.resolve())))
            if a.structure_assets is not None:
                java_command.extend(("--structure-assets", str(a.structure_assets.resolve())))
            if a.features_stock_slice is not None:
                java_command.extend(("--features-stock-slice", str(a.features_stock_slice.resolve())))
            native_command = [str(native_binary)] if native_binary else None
            before_case = None
            if a.cases_per_session is not None:
                batches = stack.enter_context(ReplayAdapterBatches(
                    java_command, native_command, upstream, a.cases_per_session, native_hash))
                jp, native = batches.processes
                j_hello, n_hello = batches.hello
                before_case = batches.next_case
            else:
                jp, j_hello = stack.enter_context(adapter(java_command, upstream, "calcite-java"))
                native, n_hello = (stack.enter_context(adapter(native_command, upstream, "calcite"))
                                   if native_command is not None else (None, None))
            verify_text_profile(j_hello, a.text_calx_utf8, a.text_literal_slice, a.vanilla_bundle is not None)
            progress = (SweepProgress(expected, selected, sys.stderr, feature_cases=feature_cases)
                        if a.progress else None)
            gold, original = sweep(upstream, expected, selected, jp, j_hello, native, n_hello,
                                   selected_native, progress, before_case, fixture_files=manifest["fixture_files"],
                                   feature_cases=feature_cases)
        require(inputs is None or inputs == replay_inputs(a), "replay inputs changed while the inventory was running")
        if native_binary is not None:
            require(local_game_data == check_local_game_data(upstream, manifest),
                    "native local game data presence changed while the inventory was running")
        gv = gold.report(denominator)
        nv = original.report(denominator)
        differences = annotate_divergences(gv, nv, json.loads(DIVERGENCES.read_text()), native_verified)
        gv["slice_match"] = slice_match(gv, j_hello["probes"], selected, expected, explicit=a.probe is not None)
        nv["slice_match"] = slice_match(nv, j_hello["probes"], selected_native, expected,
                                        explicit=a.probe is not None or a.native_probe is not None)
        nv["full_match"] = nv["full_match"] and native_verified
        nv["slice_match"] = nv["slice_match"] and native_verified
        gates = {"vanilla-full": gv["full_match"], "native-full": nv["full_match"],
                 "vanilla-slice": gv["slice_match"], "native-slice": nv["slice_match"], "observe": True}
        result = {
            "schema_version": 1, "reference": reference_description(manifest, expected, quarantined, manifest_hash),
            "java_adapter": j_hello, "native_adapter": n_hello, "native_binary_sha256": native_hash,
            "native_build_receipt_verified": native_verified, "native_local_game_data": local_game_data,
            "selected_probes": sorted(selected),
            "selected_native_probes": sorted(selected_native), "platform": platform.platform(),
            "explicit_stock_items_slice": a.items_stock_slice,
            "experimental_command_parse": a.experimental_command_parse,
            "experimental_block_entity": a.experimental_block_entity,
            "experimental_world_folder": a.experimental_world_folder,
            "explicit_local_registry_snapshot": a.registry_snapshot is not None,
            "explicit_local_vanilla_bundle": a.vanilla_bundle is not None,
            "explicit_local_surface_assets": a.surface_assets is not None,
            "explicit_local_carver_assets": a.carver_assets is not None,
            "explicit_local_structure_assets": a.structure_assets is not None,
            "explicit_stock_features_slice": a.features_stock_slice is not None,
            "axes": {"vanilla_goldens": gv, "original_calcite": nv},
            "axis_semantics": {"vanilla_goldens": "ordered blobs unless pinned Vanilla case declares registry-content normalization",
                               "original_calcite": "exact ordered blob bytes; never normalized"},
            "verified_upstream_differences": differences,
            "gates": gates, "requested_gate": a.gate,
            "server_parity_claim": False,
        }
        if shard is not None:
            result[FEATURE_SHARD] = shard
        if a.cases_per_session is not None:
            result["cases_per_adapter_session"] = a.cases_per_session
        if a.text_literal_slice:
            result["explicit_literal_text_slice"] = True
        if a.text_calx_utf8:
            result[CALX_TEXT] = True
        if a.density_direct_slice:
            result["explicit_direct_density_slice"] = True
        if a.density_unary_slice:
            result["explicit_unary_density_slice"] = True
        if a.density_arithmetic_slice:
            result["explicit_arithmetic_density_slice"] = True
        if a.density_rounding_slice:
            result["explicit_rounding_density_slice"] = True
        if a.density_power_slice:
            result["explicit_power_density_slice"] = True
        if a.density_selector_slice:
            result["explicit_selector_density_slice"] = True
        if a.density_noise_slice:
            result["explicit_noise_density_slice"] = True
        if a.density_extended_slice:
            result["explicit_extended_density_slice"] = True
        if a.density_blended_slice:
            result["explicit_blended_density_slice"] = True
        if a.datafix_saved_slice:
            result["explicit_saved_datafix_slice"] = True
        if a.datafix_flat_worldgen_slice:
            result["explicit_flat_worldgen_datafix_slice"] = True
        if a.datafix_structure_palette_slice:
            result["explicit_structure_palette_datafix_slice"] = True
        if a.datafix_progress_slice:
            result["explicit_progress_datafix_slice"] = True
        if a.datafix_legacy_progress_slice:
            result["explicit_legacy_progress_datafix_slice"] = True
        if a.datafix_scoreboard_slice:
            result["explicit_scoreboard_datafix_slice"] = True
        if a.datafix_legacy_worldgen_slice:
            result["explicit_legacy_worldgen_datafix_slice"] = True
        if a.datafix_noise_worldgen_slice:
            result["explicit_noise_worldgen_datafix_slice"] = True
        if a.datafix_map_data_slice:
            result["explicit_map_datafix_slice"] = True
        if a.filefix_post_layout_slice:
            result["explicit_post_layout_filefix_slice"] = True
        if a.filefix_split_level_slice:
            result["explicit_split_level_filefix_slice"] = True
        if a.packs_directory_slice:
            result["explicit_directory_packs_slice"] = True
        if a.filefix_legacy_level_slice:
            result["explicit_legacy_level_filefix_slice"] = True
        if inputs is not None:
            require(launch == java_launch_inputs(a.java, upstream, a.java_no_perfdata), "Java launcher or option environment changed")
            inputs["java_runtime"] = {**java_hello_profile(j_hello), **launch[1]}
            if native_verified:
                require(native_receipt_hash(a.native_receipt, native_binary, manifest) == receipt_hash,
                        "native receipt changed while the inventory was running")
                result["native_receipt_sha256"] = receipt_hash
            result["replay_inputs"] = inputs
        a.report.write_text(json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        for name, axis in result["axes"].items():
            counts = ", ".join(f"{k}={v}" for k, v in sorted(axis["totals"].items()))
            print(f"{name}: {axis['totals'].get('match', 0)}/{denominator}; {counts}")
        if a.gate == "observe":
            print("observe: measured only; no parity gate was requested")
        else:
            print(f"{a.gate}: {'PASS' if gates[a.gate] else 'INCOMPLETE OR FAILED'}; complete server parity is not asserted")
        return 0 if gates[a.gate] else 1
    except (OSError, ValueError, EOFError, KeyError, subprocess.SubprocessError) as e:
        print(f"parity inventory error: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

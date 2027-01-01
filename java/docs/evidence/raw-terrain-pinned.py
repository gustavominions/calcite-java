#!/usr/bin/env python3
"""Evidence replay of the pinned two-terrain nine-fork comparison.
Only filesystem arguments are portable; no performance claims from a new run are implied.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import statistics
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'tools'))
import bench_oracle as bench
from bench_hot_paths import classpath_hash

NATIVE_REV = '0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0'
COMPILER_REV = 'ff3db0faa92327a95489169732761d34c24ce9a7'
PERF_REV = '87ae848d0017d90c000c54e49215c930f1593f9b'
CANDIDATE_REV = 'a6bbefc5ee4f5cb41d87bdd661e92b9ac94315ba'
ASSET_SHA = (
    '3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b',
    '8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e',
)
INPUT_SHA = 'cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321'
NATIVE_BINARY_SHA = '563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d'
BUNDLE_SHA = '20079a472e74225dc17f924ae69eb7710b372f58'
CPU = 8
WARM = 150
ROUNDS = 60
ORDER = ['perf', 'java-port', 'calx', 'java-port', 'calx', 'perf', 'calx', 'perf', 'java-port']

def require(ok, msg):
    if not ok:
        raise RuntimeError(msg)

def file_hash(p, algo='sha256'):
    with p.open('rb') as f:
        return hashlib.file_digest(f, algo).hexdigest()

def git(src, *args):
    return subprocess.check_output(['git', '-C', str(src), *args], text=True).strip()

def checked_ref(src, revision):
    require(git(src, 'rev-parse', 'HEAD') == revision, f'wrong source revision: {src}')
    require(not git(src, 'status', '--porcelain', '--untracked-files=no'), f'dirty tracked source: {src}')
    return git(src, 'rev-parse', 'HEAD^{tree}')

def adapter_cpu_seconds(pid):
    stat = Path(f'/proc/{pid}/stat').read_text().rsplit(')', 1)[1].split()
    return (int(stat[11]) + int(stat[12])) / os.sysconf('SC_CLK_TCK')

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--native-source', required=True, type=Path)
    parser.add_argument('--native', required=True, type=Path)
    parser.add_argument('--compiler', required=True, type=Path)
    parser.add_argument('--perf-source', required=True, type=Path)
    parser.add_argument('--perf-classes', required=True, type=Path, action='append')
    parser.add_argument('--surface-assets', required=True, type=Path)
    parser.add_argument('--carver-assets', required=True, type=Path)
    parser.add_argument('--candidate-source', required=True, type=Path)
    parser.add_argument('--candidate-classes', required=True, type=Path, action='append')
    parser.add_argument('--candidate-revision', default=CANDIDATE_REV)
    parser.add_argument('--verify-only', action='store_true')
    parser.add_argument('--report', type=Path)
    args = parser.parse_args()
    require(args.verify_only or args.report, '--report required for timing')
    require(os.sched_getaffinity(0) == {CPU}, 'pin the driver with taskset -c 8')
    require(not any(os.environ.get(k) for k in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS')), 'inherited JVM options')
    native_src = args.native_source.resolve()
    native_bin = args.native.resolve()
    compiler = args.compiler.resolve()
    native_tree = checked_ref(native_src, NATIVE_REV)
    require((native_src / '.github/calx-min-commit').read_text().strip() == COMPILER_REV, 'compiler source pin changed')
    compiler_version = subprocess.check_output([str(compiler), '--version'], text=True).strip()
    require(COMPILER_REV[:12] in compiler_version, 'compiler identity mismatch')
    require(file_hash(native_bin) == NATIVE_BINARY_SHA, 'native binary identity mismatch')
    require(file_hash(native_src / 'oracle/jars/server-26.4.1.jar', 'sha1') == BUNDLE_SHA, 'native bundle identity mismatch')

    perf_src = args.perf_source.resolve()
    perf_tree = checked_ref(perf_src, PERF_REV)
    candidate_src = args.candidate_source.resolve()
    candidate_tree = checked_ref(candidate_src, args.candidate_revision)
    classpaths = {
        'java-port': [p.resolve() for p in args.candidate_classes] + [candidate_src / 'java/src/main/resources'],
        'perf': [p.resolve() for p in args.perf_classes] + [perf_src / 'java/src/main/resources'],
    }
    for paths in classpaths.values():
        require(all(p.is_dir() for p in paths), 'missing classpath directory')
    assets = [args.surface_assets.resolve(), args.carver_assets.resolve()]
    require(all(p.is_file() for p in assets), 'missing official stock projections')
    require(tuple(file_hash(p) for p in assets) == ASSET_SHA, 'stock projection identity mismatch')
    classpath_digests = {label: classpath_hash(paths) for label,paths in classpaths.items()}
    commands = {'calx': [str(native_bin)]}
    common = ['java', '-Xms512m', '-Xmx512m', '-cp']
    for label, paths in classpaths.items():
        commands[label] = common + [os.pathsep.join(map(str, paths))] + [
            'calcite.oracle.Main', '--surface-assets', str(assets[0]), '--carver-assets', str(assets[1])]
    case = {v['id']: v for v in json.loads((native_src / 'cases/terrain/generated.json').read_text())['cases']}
    golden = json.loads((native_src / 'expected/26.4.1/terrain.json').read_text())['hashes']
    keys = ['amplified-origin', 'overworld-origin']
    records = [(i, k, bench.pack(case[k], 'terrain', i)[0]) for i, k in enumerate(keys, 1)]
    raw = b''.join(x[2] for x in records)
    require(len(raw) == 747 and hashlib.sha256(raw).hexdigest() == INPUT_SHA, 'input frame identity mismatch')
    def sweep(proc):
        return [bench.run_frame(proc, frame, i) for i, _, frame in records]
    def launch(label):
        return bench.adapter(commands[label], native_src)
    def check_hello(hello):
        require(hello['probes'].get('terrain') == 1, 'terrain probe version mismatch')
    def verify_golden(rows):
        for (_, key, _), row in zip(records, rows):
            require(bench.digest(*row) == golden[key], 'sealed result mismatch: ' + key)
    with launch('calx') as (proc, hello, _):
        check_hello(hello)
        expected = sweep(proc)
        verify_golden(expected)
    output_bytes = sum(sum(map(len,row[1])) for row in expected)
    output_sha = hashlib.sha256(b''.join(blob for row in expected for blob in row[1])).hexdigest()
    require(output_bytes == 56976 and output_sha == '746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e', 'native raw output identity mismatch')
    def exact(label, rows):
        require(rows == expected, label + ': binary blob or result metadata differs')
    for label in ['perf', 'java-port']:
        with launch(label) as (proc, hello, _):
            check_hello(hello)
            rows = sweep(proc)
            verify_golden(rows)
            exact(label, rows)
        print(f'preflight {label}: 2 exact native frames, {output_bytes} binary bytes', flush=True)
    print(f'input SHA256: {INPUT_SHA}; all 6 preflight frames verified', flush=True)
    if args.verify_only:
        return
    # Every warmup and measured output is compared with the native result objects and raw blobs.
    # Time only the complete adapter round trip; comparison follows the timer.
    runs = {label: [] for label in commands}
    checked_frames = 0
    for label in ORDER:
        with launch(label) as (proc, hello, startup):
            check_hello(hello)
            exact(label, sweep(proc))
            for _ in range(WARM):
                exact(label, sweep(proc))
            times = []
            cpu0 = adapter_cpu_seconds(proc.pid)
            for _ in range(ROUNDS):
                start = time.perf_counter_ns()
                rows = sweep(proc)
                times.append((time.perf_counter_ns() - start) / 1e6)
                exact(label, rows)
            mean_cpu_ms = (adapter_cpu_seconds(proc.pid) - cpu0) * 1000 / ROUNDS
            exact(label, sweep(proc))
            row = {'startup_ms': startup/1e6, 'round_ms': times,
                   'median_ms': statistics.median(times), 'p95_ms': bench.median_p95(times)['p95'],
                   'mean_process_cpu_ms_per_sweep': mean_cpu_ms, 'peak_rss_kib': bench.linux_peak_kib(proc.pid)}
            runs[label].append(row)
            checked_frames += 2 * (WARM + ROUNDS + 2)
            print(f'{label} fork {len(runs[label])}/3: {row["median_ms"]:.3f} ms p50, frames {checked_frames}/3816', flush=True)
    require(checked_frames == 3816, 'wrong measured protocol denominator')
    # Recheck tracked source identity after the complete run, not after each sweep.
    require(checked_ref(candidate_src, args.candidate_revision) == candidate_tree, 'candidate source changed')
    require(checked_ref(perf_src, PERF_REV) == perf_tree, 'perf source changed')
    require({label: classpath_hash(paths) for label,paths in classpaths.items()} == classpath_digests, 'compiled classpaths changed')
    results = {}
    for label, rows in runs.items():
        times = [t for row in rows for t in row['round_ms']]
        require(len(times) == 180, 'wrong measured sweep count')
        results[label] = {'p50_ms': statistics.median(times), 'p95_ms': bench.median_p95(times)['p95'],
            'median_process_cpu_ms_per_sweep': statistics.median(row['mean_process_cpu_ms_per_sweep'] for row in rows),
            'processes': rows}
    report = {'scope': 'raw pre-surface terrain adapter round trip; independent reconstruction, not live server TPS',
        'native_revision': NATIVE_REV, 'native_tree': native_tree, 'compiler_revision': COMPILER_REV,
        'compiler_version': compiler_version, 'native_binary_sha256': NATIVE_BINARY_SHA,
        'perf_revision': PERF_REV, 'perf_tree': perf_tree, 'candidate_revision': args.candidate_revision,
        'candidate_tree': candidate_tree, 'java_version': subprocess.check_output(['java','-version'],stderr=subprocess.STDOUT,text=True).strip(),
        'classpath_sha256': classpath_digests,
        'asset_sha256': {p.name: file_hash(p) for p in assets}, 'bundle_sha1': BUNDLE_SHA,
        'commands': commands, 'cpu_affinity': CPU, 'input_sha256': INPUT_SHA, 'output_binary_bytes_per_sweep': output_bytes, 'output_binary_sha256': output_sha, 'environment': {'cpu_model': next(line.partition(':')[2].strip() for line in Path('/proc/cpuinfo').read_text().splitlines() if line.startswith('model name')), 'driver_affinity':sorted(os.sched_getaffinity(0)), 'uname':os.uname()._asdict() if hasattr(os.uname(),'_asdict') else list(os.uname())},
        'warmup_sweeps': WARM, 'measured_sweeps_per_fork': ROUNDS, 'order': ORDER, 'preflight_frames': 6,
        'protocol_verified_frames': checked_frames, 'results': results}
    args.report.write_text(json.dumps(report, indent=2)+'\n')
    for label, row in results.items():
        print(label, row['p50_ms'], row['p95_ms'], row['median_process_cpu_ms_per_sweep'])

if __name__ == '__main__':
    main()

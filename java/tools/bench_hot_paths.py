#!/usr/bin/env python3
"""Compare Java revisions and the pinned native adapter on identical sealed cases."""
import argparse
import hashlib
import json
import math
import os
import shutil
from pathlib import Path
import platform
import statistics
import struct
import subprocess
import time

import bench_oracle as bench
from parity_inventory import read_sealed_cases
from reference_profiles import PROFILES, load_reference, require


def classpath_hash(roots):
    digest = hashlib.sha256()
    for index, root in enumerate(roots):
        root = root.resolve()
        for path in sorted(p for p in root.rglob('*') if p.is_file()):
            name = path.relative_to(root).as_posix().encode()
            digest.update(f'{index}:{len(name)}:'.encode() + name)
            with path.open('rb') as stream:
                digest.update(hashlib.file_digest(stream, 'sha256').digest())
    return digest.hexdigest()


def process_cpu_seconds(pid):
    # Whole adapter CPU, including its JIT and GC threads; Linux only.
    try:
        fields = Path(f'/proc/{pid}/stat').read_text().rsplit(')', 1)[1].split()
        return (int(fields[11]) + int(fields[12])) / os.sysconf('SC_CLK_TCK')
    except (OSError, ValueError, IndexError, AttributeError):
        return None


def percentile(values, fraction):
    return sorted(values)[max(0, math.ceil(len(values) * fraction) - 1)]


def sample(command, upstream, versions, records, warmup, rounds):
    with bench.adapter(command, upstream) as (proc, hello, startup):
        require(all(hello['probes'].get(k) == v for k, v in versions.items()), 'probe versions differ')

        def verify():
            for rid, probe, ident, golden, frame, _ in records:
                output, blobs = bench.run_frame(proc, frame, rid)
                require(bench.digest(output, blobs) == golden, f'{probe}/{ident}: output differs')

        def sweep():
            for rid, _, _, _, frame, _ in records:
                bench.run_frame(proc, frame, rid)

        verify()
        warmup_ms = []
        for _ in range(warmup):
            start = time.perf_counter_ns()
            sweep()
            warmup_ms.append((time.perf_counter_ns() - start) / 1e6)
        timings = []
        cpu_before = process_cpu_seconds(proc.pid)
        for _ in range(rounds):
            start = time.perf_counter_ns()
            sweep()
            timings.append((time.perf_counter_ns() - start) / 1e6)
        cpu_after = process_cpu_seconds(proc.pid)
        verify()
        return {'startup_ms': startup / 1e6, 'warmup_ms': warmup_ms,
                'round_ms': timings, 'median_ms': statistics.median(timings),
                'p95_ms': percentile(timings, .95),
                'cpu_ms_per_round': (cpu_after - cpu_before) * 1000 / rounds
                    if cpu_before is not None and cpu_after is not None else None,
                'peak_rss_kib': bench.linux_peak_kib(proc.pid), 'about': hello.get('about', {})}


def case_breakdown(command, upstream, versions, records, warmup, rounds, java_profile=False):
    """Measure individual frames. Java reports time inside the feature entry point."""
    if java_profile:
        command = list(command)
        java_index = 3 if command[:2] == ['taskset', '-c'] else 0
        command.insert(java_index + 1, '-Dcalcite.profile.features=true')
    rows = {f'{probe}/{ident}': [] for _, probe, ident, _, _, _ in records}
    with bench.adapter(command, upstream) as (proc, hello, _):
        require(all(hello['probes'].get(k) == v for k, v in versions.items()), 'probe versions differ')
        for rid, probe, ident, golden, frame, _ in records:
            output, blobs = bench.run_frame(proc, frame, rid)
            require(bench.digest(output, blobs) == golden, f'{probe}/{ident}: output differs')
        for _ in range(warmup):
            for rid, _, _, _, frame, _ in records:
                bench.run_frame(proc, frame, rid)
        for _ in range(rounds):
            for rid, probe, ident, _, frame, _ in records:
                start = time.perf_counter_ns()
                proc.stdin.write(frame)
                proc.stdin.flush()
                size, = struct.unpack('>I', bench.exact(proc.stdout, 4))
                require(0 < size <= 64 << 20, 'invalid response header size')
                header = __import__('json').loads(bench.exact(proc.stdout, size))
                require(header.get('status') == 'ok' and header.get('id') == rid, 'invalid response')
                for length in header.get('blobs', []):
                    bench.exact(proc.stdout, length)
                elapsed = time.perf_counter_ns() - start
                profile = header.get('profile', {}) if java_profile else {}
                engine = profile.get('feature_ns')
                require(not java_profile or isinstance(engine, int), 'missing Java feature timing')
                rows[f'{probe}/{ident}'].append({'round_trip_ms': elapsed / 1e6,
                    'feature_entry_ms': engine / 1e6 if engine is not None else None,
                    'outside_entry_ms': (elapsed-engine) / 1e6 if engine is not None else None,
                    'feature_cpu_ms': profile.get('feature_cpu_ns', 0) / 1e6 if java_profile else None,
                    'feature_allocated_mb': profile.get('feature_allocated_bytes', 0) / 1e6 if java_profile else None})
    return {key: {metric: statistics.median(row[metric] for row in values)
                  for metric in values[0] if values[0][metric] is not None}
            for key, values in rows.items()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', default='faf2c24c', choices=tuple(PROFILES),
                        help='Source, compiler and corpus receipt profile')
    parser.add_argument('--upstream', required=True, type=Path)
    parser.add_argument('--java', default='java', help='Explicit JDK executable')
    parser.add_argument('--cpu', type=int, help='Optional Linux logical CPU affinity for all processes')
    parser.add_argument('--native', required=True, type=Path)
    parser.add_argument('--receipt', required=True, type=Path)
    parser.add_argument('--classes', required=True, type=Path, action='append', help='One or more classpath roots')
    parser.add_argument('--baseline-classes', type=Path, action='append')
    parser.add_argument('--java-arg', action='append', default=[], help='Use --java-arg=--flag for adapter options')
    parser.add_argument('--probe', action='append', required=True)
    parser.add_argument('--case', action='append', help='Optional PROBE/ID filter')
    parser.add_argument('--warmup', type=int, default=6)
    parser.add_argument('--rounds', type=int, default=12)
    parser.add_argument('--forks', type=int, default=4)
    parser.add_argument('--case-breakdown', action='store_true',
                        help='also run separately instrumented per-case frame timings')
    parser.add_argument('--report', required=True, type=Path)
    args = parser.parse_args()
    require(min(args.warmup, args.rounds, args.forks) > 0, 'timing counts must be positive')
    upstream = args.upstream.resolve()
    manifest, expected, _, manifest_hash = load_reference(upstream, args.reference)
    require(not any(os.environ.get(k) for k in ('JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS')),
            'unset inherited Java flags before comparing')
    java=shutil.which(args.java)
    require(java is not None,'Java executable unavailable')
    affinity=[]
    if args.cpu is not None:
        require(platform.system()=='Linux' and args.cpu in os.sched_getaffinity(0) and shutil.which('taskset'),
                'CPU affinity unavailable')
        affinity=['taskset','-c',str(args.cpu)]
    native = args.native.resolve()
    receipt = json.loads(args.receipt.read_text(encoding='utf-8'))
    with native.open('rb') as stream:
        binary_hash = hashlib.file_digest(stream, 'sha256').hexdigest()
    require(receipt['source_commit'] == manifest['source_commit']
            and receipt['calx_commit'] == manifest['calx_commit']
            and receipt['release'] is True and receipt['target'] == 'src/rig/adapter.calx'
            and receipt['binary_sha256'] == binary_hash, 'native release receipt differs')

    versions, records, selected = {}, [], set(args.case or [])
    found = set()
    for probe in dict.fromkeys(args.probe):
        versions[probe] = expected[probe]['probe_version']
        cases = read_sealed_cases(upstream, probe, manifest['fixture_files'])
        for ident, golden in expected[probe]['hashes'].items():
            key = f'{probe}/{ident}'
            if selected and key not in selected:
                continue
            version, case = cases[ident]
            require(version == versions[probe] and not case.get('unordered'), f'unsupported case {key}')
            if case.get('system', platform.system().lower()) != platform.system().lower():
                continue
            found.add(key)
            rid = len(records) + 1
            frame, size = bench.pack(case, probe, rid)
            records.append((rid, probe, ident, golden, frame, size))
    require(records and (not selected or found == selected), 'missing or inapplicable cases')

    def java_command(roots):
        require(all(root.is_dir() for root in roots), 'missing classpath directory')
        return [*affinity, java, '-Xms512m', '-Xmx512m', '-cp',
                __import__('os').pathsep.join(str(root.resolve()) for root in roots),
                'calcite.oracle.Main', *args.java_arg]

    commands = {'candidate': java_command(args.classes), 'native': [*affinity,str(native)]}
    if args.baseline_classes:
        commands['baseline'] = java_command(args.baseline_classes)
    observations = {label: [] for label in commands}
    for fork in range(args.forks):
        for label in list(commands)[::1 if fork % 2 == 0 else -1]:
            observations[label].append(sample(commands[label], upstream, versions, records,
                                               args.warmup, args.rounds))
    result = {'reference_profile':args.reference,'reference': manifest['source_commit'],
              'manifest_sha256':manifest_hash,'native_receipt': receipt,'cpu_affinity':args.cpu,
              'platform': platform.platform(), 'probes': versions, 'cases_per_round': len(records),
              'case_filter': sorted(selected), 'java_args': args.java_arg,
              'input_sha256': hashlib.sha256(b''.join(r[4] for r in records)).hexdigest(),
              'candidate_classpath_sha256': classpath_hash(args.classes),
              'baseline_classpath_sha256': classpath_hash(args.baseline_classes) if args.baseline_classes else None,
              'java_version': subprocess.check_output([java, '-version'], stderr=subprocess.STDOUT, text=True).strip(),
              'warmup': args.warmup, 'rounds': args.rounds, 'forks': args.forks, 'measurements': {}}
    for label, rows in observations.items():
        times = [ms for row in rows for ms in row['round_ms']]
        median = statistics.median(times)
        result['measurements'][label] = {'median_ms': median, 'p95_ms': percentile(times, .95),
                                         'p99_ms': percentile(times, .99),
                                         'fork_median_ms': [row['median_ms'] for row in rows],
                                         'cases_per_second': len(records) * 1000 / median, 'processes': rows}
        print(f'{label}: {median:.3f} ms, {len(records) * 1000 / median:.1f} cases/s')
    native_rate = result['measurements']['native']['cases_per_second']
    result['candidate_native_ratio'] = result['measurements']['candidate']['cases_per_second'] / native_rate
    if args.baseline_classes:
        result['candidate_baseline_ratio'] = (result['measurements']['candidate']['cases_per_second']
                                              / result['measurements']['baseline']['cases_per_second'])
    if args.case_breakdown:
        require(set(versions) == {'features'}, 'case breakdown currently requires the features probe')
        result['case_breakdown'] = {
            label: [case_breakdown(commands[label], upstream, versions, records, args.warmup,
                                   args.rounds, label != 'native')
                    for _ in range(args.forks)]
            for label in commands}
    print(f"candidate/native: {result['candidate_native_ratio']:.3f}x (adapter round trips)")
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    main()

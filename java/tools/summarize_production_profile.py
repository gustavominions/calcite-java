#!/usr/bin/env python3
"""Summarize worker samples inside ProductionProfileBench's JFR window."""
import argparse
from collections import Counter
from datetime import datetime
import json
from pathlib import Path
import re
import subprocess


def timestamp(value):
    return datetime.fromisoformat(value.replace('Z', '+00:00'))


def seconds(value):
    match = re.fullmatch(r'PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?', value)
    if not match:
        raise ValueError(f'unsupported duration {value}')
    h, m, s = match.groups()
    return int(h or 0)*3600 + int(m or 0)*60 + float(s or 0)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('recording', type=Path)
    parser.add_argument('--jfr', default='jfr')
    parser.add_argument('--cpu-seconds', type=float, required=True, help='Measured worker CPU from the bench')
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    def events(names):
        raw = subprocess.check_output([args.jfr, 'print', '--json', '--stack-depth', '48',
                                       '--events', names, str(args.recording)])
        return json.loads(raw)['recording']['events']

    windows = events('calcite.ProfileWindow')
    if len(windows) != 1:
        raise ValueError('expected exactly one profile window')
    window = windows[0]['values']
    start = timestamp(window['startTime'])
    wall = seconds(window['duration'])
    cpu, alloc, locks, parks = Counter(), Counter(), Counter(), Counter()
    counts = Counter()
    for event in events('jdk.ExecutionSample,jdk.ObjectAllocationSample,jdk.JavaMonitorEnter,jdk.ThreadPark'):
        v = event['values']
        offset = (timestamp(v['startTime']) - start).total_seconds()
        if not 0 <= offset <= wall:
            continue
        thread = v.get('sampledThread') or v.get('eventThread') or {}
        if not (thread.get('javaName') or '').startswith('profile-worker-'):
            continue
        frames = (v.get('stackTrace') or {}).get('frames', [])
        method = '<outside project>'
        for frame in frames:
            m = frame['method']
            name = m['type']['name'].replace('/', '.')
            if name.startswith('calcite.'):
                method = name + '.' + m['name']
                break
        kind = event['type']
        counts[kind] += 1
        if kind == 'jdk.ExecutionSample':
            cpu[method] += 1
        elif kind == 'jdk.ObjectAllocationSample':
            alloc[method] += int(v['weight'])
        elif kind == 'jdk.JavaMonitorEnter':
            locks[method] += seconds(v['duration'])
        else:
            parks[method] += seconds(v['duration'])
    total = sum(cpu.values())
    result = {'window_seconds': wall, 'worker_cpu_seconds': args.cpu_seconds, 'event_counts': counts,
              'cpu_sample_attribution': [{'method': k, 'samples': v, 'estimated_cpu_ms':
                  v / total * args.cpu_seconds * 1000} for k, v in cpu.most_common(10)],
              'allocation_sample_attribution': [{'method': k, 'sample_weight_MB_s': v / 1e6 / wall}
                  for k, v in alloc.most_common(10)],
              'sampled_allocation_weight_MB_s': sum(alloc.values()) / 1e6 / wall,
              'monitor_enter_ms': {k: v*1000 for k, v in locks.most_common()},
              'thread_park_ms': {k: v*1000 for k, v in parks.most_common()}}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()

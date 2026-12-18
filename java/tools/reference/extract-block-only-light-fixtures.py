#!/usr/bin/env python3
"""Project the pinned official Light probe into three unmodified sky-disabled test transcripts."""
import argparse
import json
from pathlib import Path


def fixture(upstream):
    cases = json.loads((upstream / 'cases/light/generated.json').read_text())['cases']
    expected = json.loads((upstream / 'expected/26.4.1/light.json').read_text())['hashes']
    lines = []
    included = []
    for case in cases:
        data = case['input']
        if data['sky'] != 0:
            continue
        label = case['id']
        included.append(label)
        lines.append(f"case\t{label}\t{data['min_y']}\t{data['sections']}\t{expected[label]}")
        for op in data['ops']:
            lines.append('\t'.join(','.join(map(str, value)) if isinstance(value, list) else str(value) for value in op))
    if included != ['nether', 'chaos-nether', 'churn-no-sky'] or len(lines) != 9882:
        raise ValueError('Unexpected 26.4.1 no-skylight oracle fixture set')
    return '\n'.join(lines) + '\n'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('upstream', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    args.output.write_text(fixture(args.upstream), encoding='utf-8')


if __name__ == '__main__':
    main()

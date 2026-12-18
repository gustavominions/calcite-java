#!/usr/bin/env python3
"""Extract whether each original 26.4.1 state uses its shape for invalidation."""
from pathlib import Path
import argparse
import runpy
import struct


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('upstream', type=Path)
    p.add_argument('output', type=Path)
    args = p.parse_args()
    helper = runpy.run_path(str(Path(__file__).with_name('extract-light-table.py')))
    flags = (args.upstream / 'src/world/block_flags.calx').read_text()
    palette = helper['first_list'](flags, 'let values')
    chars, digit = helper['lines_and_alphabet'](flags)
    it = iter(chars)
    value_flags = []
    for c in it:
        d = digit[c]
        value_flags.append(palette[d if d != 89 else 89 + digit[next(it)]])
    if len(value_flags) != 37840:
        raise ValueError('Unexpected 26.4.1 table size')
    data = bytearray((len(value_flags) + 7) // 8)
    for i, value in enumerate(value_flags):
        if value & 32:
            data[i >> 3] |= 1 << (i & 7)
    args.output.write_bytes(b'CLC1' + struct.pack('>I', len(value_flags)) + data)


if __name__ == '__main__':
    main()

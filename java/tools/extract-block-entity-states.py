#!/usr/bin/env python3
"""Pack the pinned state-level hasBlockEntity flag for the bounded saved lighting owner."""
import argparse
from pathlib import Path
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
    chars, digits = helper['lines_and_alphabet'](flags)
    digits_iter = iter(digits[c] for c in chars)
    values = [palette[d if d != 89 else 89 + next(digits_iter)] for d in digits_iter]
    if len(values) != 37840:
        raise ValueError('Unexpected 26.4.1 block state count')
    data = bytearray((len(values) + 7) // 8)
    for i, flags in enumerate(values):
        if flags & 256:
            data[i >> 3] |= 1 << (i & 7)
    args.output.write_bytes(b'BES1' + struct.pack('>I', len(values)) + data)


if __name__ == '__main__':
    main()

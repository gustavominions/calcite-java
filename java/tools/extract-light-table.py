#!/usr/bin/env python3
"""Regenerate the compact Java block-light lookup from the pinned Calcite Calx tables."""
import argparse
import pathlib
import re
import struct


def first_list(text, keyword):
    match = re.search(rf'{keyword}[^\n]*?\[([\d, ]+)\]', text)
    if not match:
        raise ValueError(f'Cannot locate {keyword}')
    return [int(v) for v in match.group(1).split(',')]


def lines_and_alphabet(text):
    lines = text.split('let lines: List<String> = [', 1)[1].split('    ]', 1)[0]
    chars = ''.join(re.findall(r'^\s*"([^"]*)",\s*$', lines, re.MULTILINE))
    return chars, {c: i for i, c in enumerate(re.search(r'let alphabet = "([^"]*)"', text)[1])}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('upstream', type=pathlib.Path)
    parser.add_argument('output', type=pathlib.Path)
    args = parser.parse_args()
    flag_src = (args.upstream / 'src/world/block_flags.calx').read_text()
    face_src = (args.upstream / 'src/world/light_faces.calx').read_text()
    flag_palette = first_list(flag_src, 'let values')
    face_palette = first_list(face_src, 'let palette')
    occludes = first_list(face_src, 'return')
    chars, digit = lines_and_alphabet(flag_src)
    flags = []
    it = iter(chars)
    for c in it:
        d = digit[c]
        flags.append(flag_palette[d if d != 89 else 89 + digit[next(it)]])
    chars, digit = lines_and_alphabet(face_src)
    indices = [digit[c] for c in chars]
    if len(flags) != 37840 or len(indices) != len(flags):
        raise ValueError('Unexpected 26.4.1 table sizes')
    if len(occludes) != 55:
        raise ValueError('Unexpected 26.4.1 face count')
    # Detached declaration overrides can re-enable CAN_OCCLUDE / SHAPE_FOR_LIGHT_OCCLUSION.
    # The original face index must already be zero where stock masks out either flag;
    # otherwise the compact effective table cannot serve as the template's original face row.
    if any(idx and f & 96 != 96 for f, idx in zip(flags, indices)):
        raise ValueError('Unrepresented raw template face row under a disabled light flag')
    entries = [
        ((f >> 16) & 15) | (((f >> 12) & 15) << 4) | ((idx if f & 96 == 96 else 0) << 8)
        for f, idx in zip(flags, indices)
    ]
    args.output.write_bytes(
        b'CLT1' + struct.pack('>IHH', len(entries), len(face_palette), len(occludes))
        + struct.pack(f'>{len(entries)}H', *entries)
        + struct.pack(f'>{len(face_palette) + len(occludes)}Q', *face_palette, *occludes)
    )


if __name__ == '__main__':
    main()

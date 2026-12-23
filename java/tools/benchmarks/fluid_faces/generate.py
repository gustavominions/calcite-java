#!/usr/bin/env python3
"""Generate the pinned native static fluid face table, preserving dynamic fallback."""
import hashlib
import pathlib
import re
import struct
import sys

source = pathlib.Path(sys.argv[1]).read_bytes()
shapes = pathlib.Path(sys.argv[2]).read_bytes()
assert hashlib.sha256(source).hexdigest() == '92e22e7f16d085ccc6b41520e1b46c83cad5d9d018b68de94088d55d24d7365b'
assert hashlib.sha256(shapes).hexdigest() == 'ffd8ab62e87601c401773316837ae726fbc33acf0ece86b5a02c9d67e4a81250'
s = source.decode()
def numbers(pattern):
    return list(map(int, re.findall(r'\d+', re.search(pattern, s, re.S).group(1))))
palette = numbers(r'let palette: List<u64> = \[(.*?)\]')
rows = re.findall(r'"([^"]*)"', re.search(r'let lines: List<String> = \[(.*?)\n    \]', s, re.S).group(1))
alphabet = re.search(r'let alphabet = "([^"]+)"', s).group(1)
digit = {ch: i for i, ch in enumerate(alphabet)}
indices = []
for row in rows:
    i = 0
    while i < len(row):
        k = digit[row[i]]
        i += 1
        if k >= 87:
            k = 87 + (k - 87) * 90 + digit[row[i]]
            i += 1
        indices.append(k)
covers = numbers(r'pub fn fluid_covers\(\) -> List<u64> \{\s*return \[(.*?)\]')
moving = sorted(numbers(r'pub fn moving_states\(\) -> List<u32> \{\s*return \[(.*?)\]'))
magic, count = struct.unpack_from('>II', shapes)
assert magic == 0x43474d31 and count == len(indices) == 37840
shape_ids = struct.unpack_from(f'>{count}H', shapes, 8)
by_shape = [set() for _ in range(336)]
for state, shape in enumerate(shape_ids):
    if state not in moving:
        by_shape[shape].add(palette[indices[state]])
assert all(len(group) == 1 for group in by_shape)
packed = [group.pop() for group in by_shape]
assert len(covers) == 576 and len(moving) == 52
for table, fmt, want in [
    (packed, 'Q', 'aed64b44b497d14b6a34d20e9b8b3d3d78cd6136d01dd02d3ad8511231b52755'),
    (covers, 'Q', 'e7842390fa25a1c03da327e4b700c757f683251dd9c394f15098e870b3377946'),
    (moving, 'H', '6e351fdc728785eec20bee238db48015b40bb32508c64ec67314bd76d8faf9f6')]:
    assert hashlib.sha256(struct.pack(f'>{len(table)}{fmt}', *table)).hexdigest() == want
print('package calcite.runtime;\n')
print('/** Generated from native fluid_faces.calx at 5560a62e, see tools/benchmarks/fluid_faces/generate.py. */')
print('final class StockFluidFaces {')
for name, data in [('FACES', packed), ('COVERS', covers)]:
    print(f'    private static final long[] {name} = {{')
    for i in range(0, len(data), 4):
        print('        ' + ', '.join(f'0x{v:016x}L' for v in data[i:i+4]) + ',')
    print('    };')
print('''    static boolean moving(int state) {
        return state >= 19465 && state <= 19476 || state >= 35683 && state <= 35722;
    }

    static boolean passes(int direction, int hereShape, int thereShape) {
        int a = (int)(FACES[hereShape] >>> (direction * 8)) & 255;
        int b = (int)(FACES[thereShape] >>> ((direction ^ 1) * 8)) & 255;
        return (COVERS[a * 3 + (b >>> 6)] & (1L << (b & 63))) == 0;
    }
}''')
assert moving == list(range(19465, 19477)) + list(range(35683, 35723))

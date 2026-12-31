#!/usr/bin/env python3
"""Compare native SaveTables' exact stock payloads and physical region bodies with Java."""
import argparse
import gzip
import struct
import subprocess
import tempfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--classpath', required=True, help='compiled Java 21 main+test classes and resources')
parser.add_argument('--native', required=True, type=Path, help='compiled stock_save_tables_fixture.calx')
parser.add_argument('--jar', required=True, type=Path, help='pinned vanilla server 26.4.1 jar')
a = parser.parse_args()
fixture = Path(__file__).resolve().parents[2] / 'src/test/resources/calcite/world/stock-save-tables-native.nbt.gz'
java = ['java', '-ea', '-Xmx600m', '-cp', a.classpath, 'calcite.world.StockPaletteSaveTablesTest']
with tempfile.TemporaryDirectory(prefix='stock-save-tables-') as d:
    path = Path(d)
    subprocess.run(java + ['emit', d], check=True)
    subprocess.run([str(a.native.resolve()), str(a.jar.resolve()), d], check=True)
    subprocess.run(java + ['verify', d], check=True)
    with gzip.open(fixture, 'rb') as expected:
        for i in range(8):
            row = (path / f'native-{i}.nbt').read_bytes()
            assert expected.read(4) == struct.pack('>I', len(row)) and expected.read(len(row)) == row, f'fixture drift at {i}'
        assert not expected.read(1), 'extra expected witness'

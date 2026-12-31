#!/usr/bin/env python3
"""Reproduce actual native stock decoration ranks, seed rows and FULL saves."""
import argparse
import gzip
import os
import subprocess
import tempfile
from pathlib import Path

p = argparse.ArgumentParser()
p.add_argument('--classpath', required=True, help='compiled Java main/test classpath and resources')
p.add_argument('--native', required=True, type=Path, help='compiled stock_decoration_schedule_fixture.calx')
p.add_argument('--assets', required=True, type=Path, help='verified stock 26.4.1 play assets')
a = p.parse_args()
resources = Path(__file__).resolve().parents[2] / 'src/test/resources/calcite/world'
with tempfile.TemporaryDirectory(prefix='stock-decoration-schedule-') as d:
    root = Path(d); witness = root / 'witness'; witness.mkdir()
    with (root / 'native.log').open('wb') as out:
        subprocess.run([str(a.native.resolve()), str(a.assets.resolve() / 'server-26.4.1.jar'), str(witness)], stdout=out, check=True)
    assert gzip.decompress((resources / 'stock-decoration-schedule-native.tsv.gz').read_bytes()) == (root / 'native.log').read_bytes()
    for dimension in ('overworld', 'nether', 'end'):
        assert gzip.decompress((resources / f'stock-decoration-full-{dimension}.nbt.gz').read_bytes()) == (witness / dimension / 'raw.nbt').read_bytes()
    env = dict(os.environ, CALCITE_TEST_PLAY_ASSETS=str(a.assets.resolve()))
    subprocess.run(['java', '-ea', '-Xmx1500m', '-cp', a.classpath,
                    'calcite.world.StockDecorationScheduleTest', str(witness), 'full'], check=True, env=env)

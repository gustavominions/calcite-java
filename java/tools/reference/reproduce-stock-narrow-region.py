#!/usr/bin/env python3
"""Native RegionChunk.of/reach and the real initialize-light physical writer."""
import argparse
import gzip
import os
import subprocess
import tempfile
from pathlib import Path

p = argparse.ArgumentParser()
p.add_argument('--classpath', required=True, help='compiled Java main/test classpath and resources')
p.add_argument('--native', required=True, type=Path, help='compiled stock_narrow_region_fixture.calx')
p.add_argument('--assets', required=True, type=Path, help='verified stock 26.4.1 play assets')
a = p.parse_args()
resources = Path(__file__).resolve().parents[2] / 'src/test/resources/calcite/world'
with tempfile.TemporaryDirectory(prefix='stock-narrow-region-') as d:
    root = Path(d); witness = root / 'witness'; witness.mkdir()
    with (root / 'native.log').open('wb') as out:
        subprocess.run([str(a.native.resolve()), str(a.assets.resolve() / 'server-26.4.1.jar'), str(witness)], stdout=out, check=True)
    assert gzip.decompress((resources / 'stock-narrow-region-native.tsv.gz').read_bytes()) == (root / 'native.log').read_bytes()
    for center in (0, 1, 4, 8):
        assert gzip.decompress((resources / f'stock-narrow-region-{center}.nbt.gz').read_bytes()) == (witness / str(center) / 'raw.nbt').read_bytes()
    env = dict(os.environ, CALCITE_TEST_PLAY_ASSETS=str(a.assets.resolve()))
    subprocess.run(['java', '-ea', '-Xmx800m', '-cp', a.classpath,
                    'calcite.world.StockNarrowRegionTest', str(witness)], check=True, env=env)

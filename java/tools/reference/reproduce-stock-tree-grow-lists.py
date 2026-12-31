#!/usr/bin/env python3
"""Run native Grow/finish and genuine ordinary taiga FULL, then compare Java."""
import argparse
import gzip
import os
import subprocess
import tempfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--classpath', required=True, help='compiled Java main/test classpath and resources')
parser.add_argument('--native', required=True, type=Path, help='compiled stock_tree_grow_lists_fixture.calx')
parser.add_argument('--assets', required=True, type=Path, help='verified 26.4.1 stock play asset folder')
a = parser.parse_args()
resources = Path(__file__).resolve().parents[2] / 'src/test/resources/calcite/world'
with tempfile.TemporaryDirectory(prefix='stock-tree-grow-lists-') as d:
    root = Path(d); witness = root / 'witness'; witness.mkdir()
    with (root / 'native.log').open('wb') as out:
        subprocess.run([str(a.native.resolve()), str(a.assets.resolve() / 'server-26.4.1.jar'), str(witness)], stdout=out, check=True)
    assert gzip.decompress((resources / 'stock-tree-grow-native.tsv.gz').read_bytes()) == (root / 'native.log').read_bytes()
    for kind in ('dark_oak', 'fancy_oak', 'oak', 'taiga'):
        assert gzip.decompress((resources / f'stock-tree-grow-{kind}-native.nbt.gz').read_bytes()) == (witness / kind / 'raw.nbt').read_bytes()
    env = dict(os.environ, CALCITE_TEST_PLAY_ASSETS=str(a.assets.resolve()))
    subprocess.run(['java', '-ea', '-Xmx1400m', '-cp', a.classpath,
                    'calcite.world.StockTreeGrowListsTest', str(witness), 'full'], check=True, env=env)

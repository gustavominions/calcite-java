#!/usr/bin/env python3
"""Run the actual native column/start/FULL fixture and scoped Java comparison."""
import argparse
import gzip
import os
import subprocess
import tempfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--classpath', required=True, help='compiled Java 21 main/test classes and resources')
parser.add_argument('--native', required=True, type=Path, help='compiled stock_structure_biome_columns_fixture.calx')
parser.add_argument('--assets', required=True, type=Path, help='pinned stock play assets including server-26.4.1.jar')
a = parser.parse_args()
resources = Path(__file__).resolve().parents[2] / 'src/test/resources/calcite/world'
with tempfile.TemporaryDirectory(prefix='stock-structure-biome-columns-') as d:
    folder = Path(d)
    witness = folder / 'witness'
    witness.mkdir()
    with (folder / 'native.log').open('wb') as out:
        subprocess.run([str(a.native.resolve()), str(a.assets.resolve() / 'server-26.4.1.jar'), str(witness)], stdout=out, check=True)
    assert gzip.decompress((resources / 'stock-structure-biome-columns-native.tsv.gz').read_bytes()) == (folder / 'native.log').read_bytes()
    assert gzip.decompress((resources / 'stock-structure-biome-full-native.nbt.gz').read_bytes()) == (witness / 'native-full.nbt').read_bytes()
    env = dict(os.environ, CALCITE_TEST_PLAY_ASSETS=str(a.assets.resolve()))
    subprocess.run(['java', '-ea', '-Xmx1400m', '-cp', a.classpath,
                    'calcite.world.StockStructureBiomeColumnsTest', str(witness), 'full'], check=True, env=env)

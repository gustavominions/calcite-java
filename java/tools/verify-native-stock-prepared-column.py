#!/usr/bin/env python3
"""Untimed native density/material oracle for prepared stock columns."""
import argparse,hashlib,json,runpy,subprocess,sys
from pathlib import Path

sys.dont_write_bytecode=True
from bench_oracle import adapter,digest,pack,run_frame


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--upstream',required=True,type=Path)
    p.add_argument('--native',required=True,type=Path)
    p.add_argument('--classes',required=True)
    p.add_argument('--surface-assets',required=True,type=Path)
    p.add_argument('--carver-assets',required=True,type=Path)
    p.add_argument('--output',required=True,type=Path)
    a=p.parse_args()
    sha=lambda path:hashlib.sha256(path.read_bytes()).hexdigest()
    assert subprocess.check_output(['git','-C',str(a.upstream),'rev-parse','HEAD'],text=True).strip()=='0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0'
    assert sha(a.native)=='563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d'
    assert sha(a.surface_assets)=='3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b'
    assert sha(a.carver_assets)=='8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e'
    # Reuse the already published signed-coordinate/extent stock material corpus.
    extra=list(runpy.run_path(str(Path(__file__).with_name('verify-native-stock-column-prefix.py')))['additional']())
    source=json.loads((a.upstream/'cases/terrain/generated.json').read_text())['cases']
    golden=json.loads((a.upstream/'expected/26.4.1/terrain.json').read_text())['hashes']
    assert len(source)==83 and len(extra)==56
    commands=['java','-ea','-Xms512m','-Xmx512m','-Dcalcite.referencePreparedStockColumn=true','-cp',a.classes,'calcite.oracle.Main','--surface-assets',str(a.surface_assets.resolve()),'--carver-assets',str(a.carver_assets.resolve())]
    rows=[]
    with adapter([str(a.native.resolve())],a.upstream) as (native,hn,_):
        with adapter(commands,a.upstream) as (java,hj,_):
            assert hn['probes']['terrain']==hj['probes']['terrain']==1
            for i,case in enumerate(source+extra,1):
                frame=pack(case,'terrain',i)[0]
                expected=run_frame(native,frame,i)
                if i<=len(source):assert digest(*expected)==golden[case['id']],('native sealed differs',case['id'])
                assert expected==run_frame(java,frame,i),('prepared candidate differs',case['id'])
                rows.append((case['id'],i<=len(source),len(case['input']['ops']),sum(map(len,expected[1])),digest(*expected)))
    a.output.write_text('case\tsealed\tops\tblob_bytes\tnative_sha256\n'+''.join('\t'.join(map(str,row))+'\n' for row in rows))
    print(f'{len(source)} sealed + {len(extra)} additional native terrain frames, {sum(n for _,_,_,n,_ in rows)} exact blob bytes (metadata and full blobs); {sum(len(c["input"]["ops"]) for c in extra)} extra stock columns')

if __name__=='__main__':main()

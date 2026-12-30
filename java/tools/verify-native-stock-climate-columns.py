#!/usr/bin/env python3
"""Actual stock multi-noise material, fused carve and decoration frames."""
import argparse,json,shlex,sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
import bench_oracle as b
SELECTED={
    'surface':['overworld-origin','overworld-far','amplified-origin','large_biomes-origin'],
    'carvers':['overworld-origin','overworld-near-1','large_biomes-origin','amplified-origin'],
    'features':['decorate-overworld-origin','decorate-amplified-origin']}
def main():
    p=argparse.ArgumentParser();p.add_argument('--upstream',type=Path,required=True);p.add_argument('--native',required=True);p.add_argument('--java',required=True);p.add_argument('--report',type=Path,required=True);a=p.parse_args()
    cases=[]
    for probe,ids in SELECTED.items():
        m={r['id']:r for r in json.loads((a.upstream/'cases'/probe/'generated.json').read_text())['cases']}
        cases.extend((probe,m[i]) for i in ids)
    result={}
    for name,cmd in [('native',a.native),('java',a.java)]:
        rows=[]
        with b.adapter(shlex.split(cmd),a.upstream) as (proc,_,_):
            for i,(probe,c) in enumerate(cases,1):
                frame,_=b.pack(c,probe,i);out,blobs=b.run_frame(proc,frame,i)
                if not blobs: raise RuntimeError(f'{name} {probe}/{c["id"]}: {out}')
                row=[probe,c['id'],b.digest(out,blobs),sum(map(len,blobs))];rows.append(row);print(name,*row,flush=True)
        result[name]=rows
    a.report.write_text(json.dumps(result,indent=2)+'\n')
    if result['native']!=result['java']:raise SystemExit('climate owner frames diverged')
    print(f'{len(cases)} native frames, {sum(len(c["input"]["ops"]) for _,c in cases)} operations, {sum(r[-1] for r in result["java"])} exact bytes')
if __name__=='__main__':main()

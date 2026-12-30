#!/usr/bin/env python3
"""Compare the native stock surface span owner on selected real rule/carver inputs."""
import argparse
import json
from pathlib import Path
import shlex
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import bench_oracle as b

SELECTED = {
    "surface": [
        "overworld-origin", "amplified-origin", "large_biomes-origin", "nether-origin",
        "end-origin", "caves-origin", "floating_islands-origin", "fixed-eroded_badlands",
        "fixed-frozen_ocean", "fixed-sulfur_caves", "checkerboard-2", "checkerboard-nether-in-overworld",
        "rule-overworld-iron_ore_vein", "condition-on_ceiling", "condition-under_floor",
        "simple-all-water-overworld", "simple-ceiling-secondary-nether",
        "simple-noise-3d-nether", "simple-bands-overworld", "level-one-section-overworld",
        "level-tall-nether", "simple-empty-sequence-nether",
    ],
    "carvers": [
        "overworld-origin", "overworld-near-1", "fixed-eroded_badlands",
        "fixed-frozen_ocean", "fixed-sulfur_caves",
    ],
}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--upstream",type=Path,required=True)
    p.add_argument("--native",required=True)
    p.add_argument("--java",required=True,help="quoted full local Java adapter command")
    p.add_argument("--report",type=Path,required=True)
    args=p.parse_args()
    root=args.upstream.resolve()
    cases=[]
    for probe,ids in SELECTED.items():
        by_id={row["id"]:row for row in json.loads((root/"cases"/probe/"generated.json").read_text())["cases"]}
        cases.extend((probe,by_id[i]) for i in ids)
    result={}
    for name,command in (("native",shlex.split(args.native)),("java",shlex.split(args.java))):
        rows=[]
        with b.adapter(command,root) as (process,hello,_):
            for i,(probe,case) in enumerate(cases,1):
                frame,_=b.pack(case,probe,i)
                output,blobs=b.run_frame(process,frame,i)
                if not blobs:
                    raise RuntimeError(f"{name}: {probe}/{case['id']} returned no data: {output}")
                rows.append([probe,case["id"],b.digest(output,blobs),sum(map(len,blobs))])
                print(name,*rows[-1],flush=True)
        result[name]=rows
    args.report.write_text(json.dumps(result,indent=2)+"\n")
    if result["native"]!=result["java"]:
        raise SystemExit("surface/carver divergence")
    print(f"{len(cases)} complete native surface/carver frames, {sum(r[-1] for r in result['java'])} exact bytes")
if __name__=="__main__":
    main()

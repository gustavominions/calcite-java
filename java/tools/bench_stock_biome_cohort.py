"""Launch interleaved fresh pinned JVM forks, retain exact artifacts and summarize.
Run only under CPU isolation, after the coordinator explicitly clears timing.
"""
import argparse,csv,hashlib,json,math,pathlib,statistics,subprocess
p=argparse.ArgumentParser()
p.add_argument("--classpath",required=True)
p.add_argument("--assets",required=True)
p.add_argument("--output",required=True)
p.add_argument("--cpu",type=int,required=True)
p.add_argument("--warm",type=int,default=3)
p.add_argument("--measured",type=int,default=3)
p.add_argument("--order",default="ABBAAB")
a=p.parse_args()
assert a.warm>=2 and a.measured>=2 and set(a.order)=={"A","B"} and a.order.count("A")==a.order.count("B")
root=pathlib.Path(a.output);root.mkdir(parents=True,exist_ok=False)
args=["taskset","-c",str(a.cpu),"java","-Xms384m","-Xmx768m","-XX:ActiveProcessorCount=1","-cp",a.classpath,"calcite.world.BenchmarkStockBiomeCohort"]
(root/"protocol.json").write_text(json.dumps({"command":args,"assets":a.assets,"warm":a.warm,"measured":a.measured,"order":a.order},indent=2))
metrics=["wall_ns","process_cpu_ns","thread_cpu_ns","allocated_bytes","cold_ns"]
forks=[];reference=None
for i,v in enumerate(a.order):
    out=root/f"{i+1}-{v}";out.mkdir()
    with (out/"trials.csv").open("w") as stdout,(out/"stderr.log").open("w") as stderr:
        subprocess.run(args+[v,str(a.warm),str(a.measured),a.assets,str(out)],check=True,stdout=stdout,stderr=stderr)
    full=(out/"full.nbt").read_bytes();packet=(out/"packet.bin").read_bytes()
    if reference is None:reference=(full,packet)
    assert (full,packet)==reference,("fork output differs",out)
    rows=list(csv.DictReader((out/"trials.csv").open()))
    assert len(rows)==a.warm+a.measured
    assert all(r["variant"]==v and int(r["steps"])==(319 if v=="A" else 344) for r in rows)
    samples=[r for r in rows if r["phase"]=="measured"]
    assert len(samples)==a.measured
    med={m:statistics.median(int(r[m]) for r in samples) for m in metrics}
    forks.append({"fork":i+1,"variant":v,"median":med,"samples":samples})
    print(i+1,v,json.dumps(med),flush=True)
summary={}
for v in "AB":
    group=[f for f in forks if f["variant"]==v]
    result={}
    for m in metrics:
        vals=sorted(int(r[m]) for f in group for r in f["samples"])
        result[m]={"median_of_fork_medians":statistics.median(f["median"][m] for f in group),
                   "p50_all":statistics.median(vals),"p95_all":vals[math.ceil(.95*len(vals))-1]}
    summary[v]=result
assert reference
data={"forks":forks,"summary":summary,"full_bytes":len(reference[0]),"packet_bytes":len(reference[1]),
      "full_sha256":hashlib.sha256(reference[0]).hexdigest(),"packet_sha256":hashlib.sha256(reference[1]).hexdigest(),
      "exact_trials":len(forks)*(a.warm+a.measured)}
(root/"summary.json").write_text(json.dumps(data,indent=2))
print(json.dumps(data["summary"],indent=2))

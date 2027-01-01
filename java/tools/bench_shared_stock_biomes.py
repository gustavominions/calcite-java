"""One isolated A/B of the actual two-worker structured ticketed fixture.
Only run when CPU timing is isolated. Compilation/reference generation is
outside the measured generation+Finish+physical cold interval.
"""
import argparse,csv,hashlib,json,math,os,pathlib,statistics,subprocess,time
p=argparse.ArgumentParser()
p.add_argument("--classpath",required=True)
p.add_argument("--assets",required=True)
p.add_argument("--output",required=True)
p.add_argument("--cpus",default="7,8")
p.add_argument("--warm",type=int,default=2)
p.add_argument("--measured",type=int,default=3)
a=p.parse_args()
assert a.warm in (2,3) and a.measured==3 and len(a.cpus.split(','))==2
order="ABBAAB"
root=pathlib.Path(a.output);root.mkdir(parents=True,exist_ok=False)
engine=["taskset","-c",a.cpus,"java","-ea","-Xms768m","-Xmx2048m","-XX:ActiveProcessorCount=2"]
main=["-cp",a.classpath,"calcite.runtime.StockStructuredScheduleWorkersTest","bench"]
keys=["a-full.nbt","a-packet.bin","b-full.nbt","b-packet.bin"]
asset_names=["server-26.4.1.jar","surface.json.gz","carvers.json.gz","features.gz","structures.gz"]
def sha(b):return hashlib.sha256(b).hexdigest()
def sha_file(path):
    with open(path,'rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
assets={n:sha_file(pathlib.Path(a.assets)/n) for n in asset_names}
(root/"protocol.json").write_text(json.dumps({"source":"514396431ab33536bb69d1bf7e26a83e17f9b782","engine":engine,"main":main,"assets":assets,"warm":a.warm,"measured":a.measured,"order":order,"jdk":subprocess.check_output(["java","-version"],stderr=subprocess.STDOUT,text=True).strip()},indent=2))
env=dict(os.environ,CALCITE_TEST_PLAY_ASSETS=a.assets)
metrics=["wall_ns","process_cpu_ns","all_thread_allocated_bytes"]
forks=[];reference=None
for i,variant in enumerate(order):
    out=root/f"{i+1}-{variant}";out.mkdir()
    args=engine+["-Dcalcite.referenceSharedStockBiomes="+("true" if variant=="B" else "false")]+main+[variant,str(a.warm),str(a.measured),str(out)]
    print(f"starting fork {i+1} {variant}",flush=True);start=time.monotonic()
    with (out/"trials.csv").open("w") as stdout,(out/"stderr.log").open("w") as stderr:
        subprocess.run(args,check=True,stdout=stdout,stderr=stderr,env=env)
    files=[(out/n).read_bytes() for n in keys]
    if reference is None:reference=files
    assert files==reference,("raw fork outputs differ",out)
    rows=list(csv.DictReader((out/"trials.csv").open()))
    assert len(rows)==a.warm+a.measured and all(r["variant"]==variant for r in rows)
    for r in rows:
        assert int(r["stages"])==1088 and int(r["finish"])==2
        assert all(int(r[n])==0 for n in ("leases","entries","references","inflight"))
        assert all(r[n]==sha(b) for n,b in zip(("a_full_sha256","a_packet_sha256","b_full_sha256","b_packet_sha256"),reference))
        if variant=="B":assert int(r["producers"])>0 and int(r["reused"])>0
        else:assert all(int(r[n])==0 for n in ("producers","reused","mismatched","direct"))
    measured=[r for r in rows if r["phase"]=="measured"]
    assert len(measured)==a.measured
    med={m:statistics.median(int(r[m]) for r in measured) for m in metrics}
    forks.append({"fork":i+1,"variant":variant,"median":med,"trials":rows,"total_process_wall_s":time.monotonic()-start})
    print(i+1,variant,json.dumps(med),flush=True)
summary={}
for v in "AB":
    group=[f for f in forks if f["variant"]==v];result={}
    for m in metrics:
        vals=sorted(int(r[m]) for f in group for r in f["trials"] if r["phase"]=="measured")
        result[m]={"median_of_fork_medians":statistics.median(f["median"][m] for f in group),"p50_all":statistics.median(vals),"p95_all":vals[math.ceil(.95*len(vals))-1]}
    summary[v]=result
pairs=[]
for i in range(0,len(forks),2):
    pair={f["variant"]:f for f in forks[i:i+2]}
    pairs.append({"forks":[i+1,i+2],"relative_B":{m:pair['B']['median'][m]/pair['A']['median'][m] for m in metrics}})
data={"source":"514396431ab33536bb69d1bf7e26a83e17f9b782","order":order,"cpus":a.cpus,"assets":assets,"forks":forks,"summary":summary,"pairs":pairs,"exact_trials":len(forks)*(a.warm+a.measured),"outputs":{n:{"bytes":len(b),"sha256":sha(b)} for n,b in zip(keys,reference)}}
(root/"summary.json").write_text(json.dumps(data,indent=2));print(json.dumps(summary,indent=2),flush=True)

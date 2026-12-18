#!/usr/bin/env python3
"""Alternately run an already-built pinned native harness and Java fixture; no network or mutations."""
import argparse, hashlib, json, platform, re, statistics, subprocess
from pathlib import Path

def digest(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()
def run(cmd, cwd):
    text = subprocess.run(cmd, cwd=cwd, check=True, text=True, stdout=subprocess.PIPE, timeout=90).stdout
    measurements = []
    for n, metric, value, checksum in re.findall(r"iterations=(\d+) (ns/call|elapsed_ns)=([\d.]+) checksum=(\d+)", text):
        n = int(n)
        if int(checksum) != 114 * n: raise ValueError("unexpected guest result")
        measurements.append((n,float(value) if metric == "ns/call" else float(value)/n))
    if [n for n,v in measurements] != [10000]+[100000]*5: raise ValueError(text)
    return [v for n,v in measurements[1:]]
def main():
    ap = argparse.ArgumentParser(description=__doc__)
    for arg in ["native", "java", "classpath", "module-dir"]: ap.add_argument("--"+arg, required=True)
    ap.add_argument("--forks",type=int,default=4)
    a=ap.parse_args()
    if a.forks < 2 or a.forks > 10 or a.forks % 2: ap.error("use an even number of forks, 2 through 10")
    native=Path(a.native).resolve()
    java=Path(a.java).resolve()
    mod=Path(a.module_dir).resolve()
    wasm=bytes.fromhex((mod/"fixtures/echo.hex").read_text())
    if (native.parent/"echo.wasm").read_bytes() != wasm: raise ValueError("native and Java guests differ")
    sidecar_hash=digest(native.parent/"libwasmtime.so")
    if sidecar_hash!="dbddebf759fa4779d4ea07529ff296d62c00f2e3ae492afeb462fab6e596c974": raise ValueError("wrong Linux x64 sidecar")
    observed = {"native":[],"java":[]}
    commands={"native":([native], native.parent),
              "java":([java,"-Xms128m","-Xmx128m","-cp",a.classpath,"calcite.plugin.wasm.ChicoryEndpointTest","--bench"], mod)}
    for i in range(a.forks):
        for k in (["native","java"] if i%2==0 else ["java","native"]):
            observed[k].append(run(*commands[k]))
    fork_medians={k:[statistics.median(r) for r in v] for k,v in observed.items()}
    med={k:statistics.median(v) for k,v in fork_medians.items()}
    print(json.dumps({"metric":"ns per 13-byte echo including UTF-8 log and output, in-process",
        "upstream_commit":"2246d8100a78d9ab7784a3907e5d95fb0e051c80",
        "fixture_sha256":hashlib.sha256(wasm).hexdigest(),"wasmtime_shared_object_sha256":sidecar_hash,
        "java_runtime":subprocess.run([java,"-version"],capture_output=True,text=True).stderr.strip(),
        "architecture":platform.machine(),"forks_per_runtime":a.forks,"warmup_calls":10000,"calls_per_batch":100000,
        "order":"alternating balanced pairs, new process each time","batches_ns_per_call":observed,
        "fork_medians_ns_per_call":fork_medians,"median_of_fork_medians_ns_per_call":med,
        "java_over_native_latency_ratio":med["java"]/med["native"]},indent=2))
if __name__ == "__main__": main()

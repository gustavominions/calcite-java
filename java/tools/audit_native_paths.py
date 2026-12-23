#!/usr/bin/env python3
"""List source-file traceability, not an implementation or parity score."""
import argparse
import collections
import csv
import pathlib
import re
import subprocess

def indexed_paths(native):
    head=subprocess.check_output(["git","-C",str(native),"rev-parse","HEAD"],text=True).strip()
    files=subprocess.check_output(["git","-C",str(native),"ls-tree","-r","--name-only",head,"src"],text=True).splitlines()
    return head, sorted(p for p in files if p.endswith(".calx") and not p.startswith("src/test/"))

def audit(native, java):
    head, sources=indexed_paths(native)
    java_files=sorted((java/"src/main/java").rglob("*.java"))
    citations=collections.defaultdict(list)
    # Match explicit source-path references, not generic words or imports.
    explicit=re.compile(r"(?<![A-Za-z0-9_/.-])(?:src/)?([A-Za-z0-9_./-]+\.calx)(?![A-Za-z0-9_./-])")
    keys={p.removeprefix("src/"):p for p in sources}
    for path in java_files:
        body=path.read_text(encoding="utf-8")
        for ref in {m.group(1) for m in explicit.finditer(body)}:
            if ref in keys:
                citations[keys[ref]].append(path.relative_to(java).as_posix())
    return head,java_files,[(p,p.split("/")[1] if "/" in p[4:] else "root",
                            "source-reference" if citations[p] else "review",
                            ";".join(citations[p])) for p in sources]

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--upstream",required=True,type=pathlib.Path)
    ap.add_argument("--java",default=pathlib.Path(__file__).resolve().parents[1],type=pathlib.Path)
    ap.add_argument("--output",required=True,type=pathlib.Path)
    a=ap.parse_args();head,java,rows=audit(a.upstream,a.java)
    with a.output.open("w",encoding="utf-8",newline="") as out:
        wr=csv.writer(out,delimiter="\t",lineterminator="\n")
        wr.writerow(("native_path","module","traceability","explicit_java_source_paths"))
        for p,mod,kind,refs in rows:wr.writerow((p,mod,kind,refs or "-"))
    print(f"native revision: {head}")
    print(f"native non-test .calx files: {len(rows)}; Java production files: {len(java)}")
    print(f"explicit source references: {sum(r[2]=='source-reference' for r in rows)}, other paths require source mapping; no percentage of implementation implied")
if __name__=="__main__":main()

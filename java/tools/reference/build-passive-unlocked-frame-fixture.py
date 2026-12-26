#!/usr/bin/env python3
"""Build the passive unlocked fixed-frame witness with the native clip trap.

Usage: python3 build-passive-unlocked-frame-fixture.py CALX-SOURCE output.calx
Place output at src/rig/port_passive_unlocked_frame.calx in an isolated copy.
"""
from argparse import ArgumentParser
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory

def main():
    here=Path(__file__).resolve().parent
    p=ArgumentParser(description=__doc__)
    p.add_argument("source",type=Path)
    p.add_argument("output",type=Path)
    p.add_argument("--base-generator",type=Path,default=here/"build-clipped-map-window-fixture.py")
    a=p.parse_args()
    with TemporaryDirectory() as directory:
        clip=Path(directory)/"clip.calx"
        subprocess.run([sys.executable,str(a.base_generator),str(a.source),str(clip)],check=True)
        trap=clip.read_text().split("pub fn main(){",1)[0]
    fixture=(here/"stock_passive_unlocked_frame_fixture.calx").read_text()
    imports={}
    def strip(text):
        body=[]
        for line in text.splitlines():
            if line.startswith("module "):continue
            match=re.fullmatch(r"import ([\w.]+)\.\{([^}]+)\}",line)
            if match:
                imports.setdefault(match[1],set()).update(s.strip() for s in match[2].split(","))
            else:body.append(line)
        return "\n".join(body)
    trap=strip(trap);fixture=strip(fixture)
    header="module rig.port_passive_unlocked_frame\n"+"\n".join(
        "import "+module+".{"+", ".join(sorted(symbols))+"}" for module,symbols in sorted(imports.items()))
    a.output.write_text(header+"\n"+trap+"\n"+fixture+"\n")
if __name__=="__main__":main()

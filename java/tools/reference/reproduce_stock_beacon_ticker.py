#!/usr/bin/env python3
from pathlib import Path
import hashlib,re,sys
root=Path(__file__).resolve().parents[3]
native=(root/"src/world/beacon.calx").read_text()
names=("beacon_tick","beam_block","base_levels","power")
body=[]
for name in names:
    start=re.search(r"^(?:pub )?fn "+name+r"(?:<|\()",native,re.M)
    if start is None: raise SystemExit("missing authored native "+name)
    # Native top-level closing brace is exactly at column one.
    end=native.index("\n}",start.end())+2
    body.append(native[start.start():end])
exact="\n\n".join(body)
template=(root/"java/docs/evidence/stock_beacon_ticker_fixture.calx.in").read_text()
target=root/"src/stock_beacon_ticker_fixture.calx"
digest=hashlib.sha256(exact.encode()).hexdigest()
if digest!="0b2a4e6f5ac4c62ac9830f14474feaaa482f65ee626c4e44457edbfa2845a5a3":
    raise SystemExit("native beacon body changed: "+digest)
target.write_text(template.replace("@NATIVE_BEACON_FUNCTIONS@",exact))
print("beacon native body sha256",digest)

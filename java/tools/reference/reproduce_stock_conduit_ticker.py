#!/usr/bin/env python3
from pathlib import Path
import hashlib,re
root=Path(__file__).resolve().parents[3]
native=(root/"src/world/conduit.calx").read_text()
body=[]
for name in ("conduit_tick","conduit_ambient","frame_count"):
    start=re.search(r"^(?:pub )?fn "+name+r"(?:<|\()",native,re.M)
    if not start: raise SystemExit("missing native "+name)
    end=native.index("\n}",start.end())+2
    body.append(native[start.start():end])
exact="\n\n".join(body)
digest=hashlib.sha256(exact.encode()).hexdigest()
if digest!="e8d9ddd8e3175530bfb0fe2da5399ababec8e9821bc7cf64616a95539edc66f0":
    raise SystemExit("native conduit body changed: "+digest)
template=(root/"java/docs/evidence/stock_conduit_ticker_fixture.calx.in").read_text()
(root/"src/stock_conduit_ticker_fixture.calx").write_text(template.replace("@NATIVE_CONDUIT_FUNCTIONS@",exact))
print("conduit native body sha256",digest)

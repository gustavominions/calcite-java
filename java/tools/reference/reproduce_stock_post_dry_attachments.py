#!/usr/bin/env python3
"""Run the unchanged pinned native post_process and liquid_of in a local dry owner."""
import hashlib, re, sys
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
post=source("src/world/post_process.calx","4056e1559ca86966f148f464878aa96b85454cf8136ca4471b74b147815411f4")
source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
source("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
source("src/worldgen/facts.calx","793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec")
flow=source("src/world/flowing.calx","a9454d399322e153ac663a6ca7d068982d0fbcf2bcb871519672dda42f798757")
def fn(text,name):
    return re.search(r"(?ms)^(?:pub )?fn "+name+r"\b.*?^\}",text).group()
exact=re.search(r"(?m)^pub const POST_PROCESS_FLAGS: i32 = 276$",post).group()+"\n"+fn(flow,"liquid_of")+"\n"+fn(post,"post_process")
template=Path(__file__).with_name("stock_post_dry_attachments_fixture.calx.in").read_text()
assert template.count("/* EXACT_POST_PROCESS_SOURCE */")==1
out.write_text(template.replace("/* EXACT_POST_PROCESS_SOURCE */",exact))

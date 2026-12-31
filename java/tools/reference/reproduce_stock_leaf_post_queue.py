#!/usr/bin/env python3
"""Original native dry leaf post-processing and live queue scheduling on a held local source."""
import hashlib, re, sys
from pathlib import Path
root, out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
post=source("src/world/post_process.calx","4056e1559ca86966f148f464878aa96b85454cf8136ca4471b74b147815411f4")
flow=source("src/world/flowing.calx","a9454d399322e153ac663a6ca7d068982d0fbcf2bcb871519672dda42f798757")
source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
source("src/worldgen/facts.calx","793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec")
source("src/world/ticks.calx","bf6a93a770a2ba715526b30b398a7dbc023a04d8d5fc492dafe30e4ddada3877")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
def fn(text,name):
    return re.search(r"(?ms)^(?:pub )?fn "+name+r"\b.*?^\}",text).group()
exact=re.search(r"(?m)^pub const POST_PROCESS_FLAGS: i32 = 276$",post).group()+"\n"+fn(flow,"liquid_of")+"\n"+fn(post,"post_process")
tick=re.search(r"(?ms)^    fn new_tick\b.*?^    \}",level).group()
template=Path(__file__).with_name("stock_leaf_post_queue_fixture.calx.in").read_text()
assert template.count("/* EXACT_POST_PROCESS_SOURCE */")==template.count("/* EXACT_NEW_TICK_SOURCE */")==1
out.write_text(template.replace("/* EXACT_POST_PROCESS_SOURCE */",exact).replace("/* EXACT_NEW_TICK_SOURCE */",tick))

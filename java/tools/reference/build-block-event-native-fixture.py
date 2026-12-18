#!/usr/bin/env python3
"""Generate the two detached Calx block-event fixture entry points from pinned trait signatures."""
import argparse
from pathlib import Path
import re
import subprocess

PINNED = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"


def split_witness(text, part):
    """Keep each reference compiler invocation small; combine its stdout afterward."""
    piston = text.index("    let piston=f.with_name")
    helper_start = text.index("    let rendered=if q.block==f.ids.piston")
    helper_end = text.index("    if rendered{", helper_start)
    if part == "notes":
        handler = """    let rendered=if f.class_name(q.block)=="NoteBlock" {
        note_block_event(f,mut world,s,q.x,q.y,q.z)!
    }else{
        assert((f.block_entity_kind(q.block) ?? String())=="minecraft:chest")
        q.b0==1
    }
"""
        body = text[:helper_start]+handler+text[helper_end:piston]+"}\n"
        return body.replace("import world.pistons.{check_if_extend,trigger_event}\n","")
    handler = """    let rendered=trigger_event(e,mut world,s,q.x,q.y,q.z,q.b0,q.b1,false,|p:BlockPos,going:bool,blocks:List<BlockPos>|{
        _=p;_=going;_=blocks;false
    })!
"""
    body = text[:helper_start]+handler+text[helper_end:text.index("    let note=f.with_int")]+text[piston:]
    return body.replace("import chat.component.{Component}\n","").replace(
        "import world.block_updates.{play_note,note_block_event}\n","").replace(
        "import world.containers.{Opening,Part,start_open,stop_open}\n","")


code = {"state":"return self.blocks.get(BlockPos{x:x,y:y,z:z}) ?? AIR_STATE",
        "openers":"return self.lids.get(BlockPos{x:x,y:y,z:z}) ?? Openers()",
        "set_openers":"self.lids.insert(BlockPos{x:x,y:y,z:z},o)",
        "open_count":"return (self.lids.get(BlockPos{x:x,y:y,z:z}) ?? Openers()).count",
        "block_event":"self.queue.push(Queued{x:x,y:y,z:z,block:block,b0:b0,b1:b1})",
        "drop_resources":'assert(f.codec.blocks.name(f.block(state))=="minecraft:torch")\n        self.drops.push(self.heard.len())',
        "play_sound":'self.play_sound_at(f64(x)+0.5,f64(y)+0.5,f64(z)+0.5,sound,volume,pitch)',
        "play_sound_at":'let seed=self.rng.next_long()\n        self.heard.push(Audible.Sound(Noise{name:sound,source:4,x:x,y:y,z:z,volume:volume,pitch:pitch,seed:seed}))',
        "play_seeded_sound":'self.heard.push(Audible.Sound(Noise{name:sound,source:source,x:f64(x)+0.5,y:f64(y)+0.5,z:f64(z)+0.5,volume:volume,pitch:pitch,seed:seed}))',
        "put_moving_piston":'self.pistons.insert(BlockPos{x:x,y:y,z:z},m)',
        "moving_piston":'return self.pistons.get(BlockPos{x:x,y:y,z:z})',
        "set_block_limited":'self.blocks.insert(BlockPos{x:x,y:y,z:z},state)\n        return true',
        "is_loaded":'return true',
        "in_height":'return y>=-64 and y<320',
        "in_border":'return true',
        "min_y":'return -64',
        "max_y":'return 320',
        "chunks_tick_around":'return true',
        "level_min_y":'return -64',
        "level_max_y":'return 320',
        "source_of":"return EventSource{}",
        "block_entity":"return facts.block_entity_kind(facts.block(try self.state(facts,x,y,z)))"}

def fallback(signature, name):
    if name in code: return code[name]
    if " -> " not in signature: return ""
    typ=signature.split(" -> ",1)[-1].split(" ! ",1)[0].strip()
    if typ.endswith("?"): return "return none"
    if typ.startswith("List<"): return f"return {typ}()"
    if typ in ("bool",): return "return false"
    if typ in ("f32","f64"): return "return 0.0"
    if typ in ("i32","i64","u64","usize","u32"): return "return 0"
    if typ=="String": return "return String()"
    return 'panic("unused fixture method '+name+'")'

def emit(root, witness, part):
    body = split_witness(witness, part).replace("module block_event_wire_fixture", f"module block_event_wire_{part}")
    for mod, iface in (("worldgen/access.calx","BlockAccess"),("world/block_level.calx","BlockLevel"),("random/source.calx","RandomSource")):
        src = (root/"src"/mod).read_text(encoding="utf-8")
        interface = src.split("pub interface "+iface+" {",1)[1].split("\n}",1)[0]
        body += "\nimpl "+iface+" for Flat {\n"
        if iface == "BlockLevel":
            body += "    type NoticeLevel = Flat\n"
        for line in interface.splitlines():
            if not line.startswith("    fn ") or "{" in line:
                continue
            name = re.search(r"fn (\w+)",line)[1]
            line = line.replace("Self.NoticeLevel","Flat")
            if iface == "RandomSource":
                arg = "seed" if name == "set_seed" else "bound" if name == "next_int_below" else ""
                statement = ("return " if " -> " in line else "")+f"self.rng.{name}({arg})"
            else:
                statement = fallback(line,name)
            body += line+" {\n        "+statement+"\n    }\n"
        body += "}\n"
    return body


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("upstream", type=Path, help="detached writable pinned upstream checkout")
    args = parser.parse_args()
    root = args.upstream.resolve()
    head = subprocess.check_output(["git","-C",root,"rev-parse","HEAD"], text=True).strip()
    if head != PINNED:
        parser.error("upstream Calcite checkout must be at "+PINNED)
    fixture = Path(__file__).with_name("block-event-native-base.calx.txt").read_text(encoding="utf-8")
    for part in ("notes","pistons"):
        out = root/"src"/f"block_event_wire_{part}.calx"
        with out.open("x",encoding="utf-8",newline="\n") as stream:
            stream.write(emit(root,fixture,part))


if __name__ == "__main__":
    main()

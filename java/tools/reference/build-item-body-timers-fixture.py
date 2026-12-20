#!/usr/bin/env python3
"""Read the pinned item portal tick alongside the native saved-body countdown."""
from pathlib import Path
import sys

source = (Path(sys.argv[1]) / "src/world/item_entity.calx").read_text()
at = source.index("        if self.body.portal_cooldown > 0 {")
portal = source[at:source.index("\n        let alive", at)].replace("self.body", "body")
print("""module item_body_timers_fixture

import nbt.tag.{Tag}
import server.log.{Entry}
import world.body.{Body}

fn emit(name: str, initial: JavaHashMap<String, Tag>) {
    var body = Body.made(300, 117, 0.0, 0.0, 0.0, 0.25f32, 0.25f32, 0.2f32, 0.04)
    var logs = List<Entry>()
    if not body.load_from(initial, mut logs) { panic("body did not load") }
    for tick in 1..4 {
        body.count_down_unhurt()""")
print(portal)
print("""        var saved = JavaHashMap<String, Tag>()
        body.save_into(mut saved, "minecraft:item")
        let Tag.Int(portal) = saved["PortalCooldown"] else panic("missing portal tag")
        var unhurt = -1
        if let value = saved.find("invulnerable_time") {
            if let Tag.Int(n) = value {
                unhurt = n
            }
        }
        println("{name} {tick} {portal} {unhurt}")
    }
}

pub fn main() {
    var positive = JavaHashMap<String, Tag>()
    positive.insert(String("PortalCooldown"), Tag.Float(3.9f32))
    positive.insert(String("invulnerable_time"), Tag.Long(4294967298i64))
    emit("positive", positive)
    var negative = JavaHashMap<String, Tag>()
    negative.insert(String("PortalCooldown"), Tag.Short(-2i16))
    negative.insert(String("invulnerable_time"), Tag.Int(-3))
    emit("negative", negative)
    emit("missing", JavaHashMap<String, Tag>())
}
""")

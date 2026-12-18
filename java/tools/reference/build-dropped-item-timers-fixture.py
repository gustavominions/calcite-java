#!/usr/bin/env python3
"""Extract item tick, pair-merge and save-field rules into a small Calx probe.

Run with the pinned source checkout as argument and place stdout under src/rig
of a Calx checkout. The probe uses stone stacks and no world, physics or server.
"""
from pathlib import Path
import sys
from textwrap import dedent

root = Path(sys.argv[1]) / "src/world"
item = (root / "item_entity.calx").read_text()
entities = (root / "entities.calx").read_text()
body = (root / "body.calx").read_text()


def between(source, start, stop):
    first = source.index(start)
    return source[first:source.index(stop, first)]


def fn(name, params, text):
    return f"fn {name}({params}) {{\n{text.replace("self.", "e.").rstrip()}\n}}"


print("""module rig.dropped_item_timers_fixture
import nbt.tag.{Tag}
import world.uuids.{uuid_of, uuid_tag}
fn min(a: i32, b: i32) -> i32 { return if a < b { a } else { b } }
""")
print(between(item, "pub const LIFETIME", "/// An item entity."))
print(between(body, "fn saturated_short", "/// The number saved as `key`, as `getByteOr`"))
print("""
struct Body { removed: bool = false, tick_count: i32 = 0 }
struct Stone {
    body: Body = Body()
    count: i32
    age: i32
    pickup_delay: i32
    target: (i64, i64)? = none
    dirty: bool = false
}

fn can_merge(e: Stone, max: i32) -> bool {
""".rstrip())
can_merge = between(item, "        return not self.body.removed and self.pickup_delay", "\n    }")
print(can_merge.replace("self.", "e.") + " and e.count < max\n}")
print(fn("before_move", "e: mut Stone", between(item, "        if self.pickup_delay > 0", "        self.body.xo")))
print(fn("age", "e: mut Stone", between(item, "        if self.age != INFINITE_LIFETIME", "        let any = self.body.update_fluids")))
print(fn("expire", "e: mut Stone", between(item, "        if self.age >= LIFETIME", "\n    }")))
print("""
fn due(e: Stone, x: f64, y: f64, z: f64, xx: f64, yy: f64, zz: f64) -> bool {
""".rstrip())
cadence = between(item, "        let went =", "\n    }")
for a, b in [("self.body.xo", "x"), ("self.body.yo", "y"), ("self.body.zo", "z"),
             ("self.body.x", "xx"), ("self.body.y", "yy"), ("self.body.z", "zz")]:
    cadence = cadence.replace(a, b)
print(cadence.replace("self.merge_due =", "return").replace("self.", "e.") + " and can_merge(e, 64)\n}")
transfer = between(entities, "        let most = min(codecs.stack_most(target.stack), 64)", "        self.give_back(target)")
transfer = (transfer.replace("codecs.stack_most(target.stack)", "limit").replace(".count()", ".count")
            .replace("target.set_count(have + moving)", "target.count = have + moving")
            .replace("source.set_count(offered - moving)", "source.count = offered - moving")
            .replace("target.stack_changed", "target.dirty").replace("source.is_empty()", "source.count <= 0"))
print(fn("transfer", "target: mut Stone, source: mut Stone, limit: i32", transfer))
print(dedent("""
    fn merge(a: mut Stone, b: mut Stone, limit: i32) -> i32 {
        if not can_merge(a, limit) or not can_merge(b, limit) or a.target != b.target { return 0 }
        if b.count + a.count > limit { return 0 }
        if b.count < a.count {
            transfer(mut a, mut b, limit)
            return 1
        }
        transfer(mut b, mut a, limit)
        return 2
    }

    fn timed(start_age: i32, delay: i32, n: i32, x: f64, xx: f64) {
        var e = Stone { count: 1, age: start_age, pickup_delay: delay }
        var due_count = 0
        var elapsed = 0
        for _ in 0..n {
            if e.body.removed { break }
            elapsed += 1
            e.body.tick_count += 1
            before_move(mut e)
            if due(e, x, 2.0, 0.0, xx, 2.0, 0.0) { due_count += 1 }
            age(mut e)
            expire(mut e)
        }
        println("time\t{start_age}\t{delay}\t{n}\t{x}\t{xx}\t{elapsed}\t{due_count}\t{e.age}\t{e.pickup_delay}\t{e.body.removed}")
    }

    fn pair(ac: i32, bc: i32, limit: i32, owners_match: bool, aage: i32, adelay: i32) {
        var a = Stone { count: ac, age: aage, pickup_delay: adelay }
        var b = Stone { count: bc, age: 200, pickup_delay: 2, target: if owners_match { none } else { some((1, 2)) } }
        let result = merge(mut a, mut b, limit)
        println("pair\t{ac}\t{bc}\t{limit}\t{owners_match}\t{aage}\t{adelay}\t{result}\t{a.count}\t{a.age}\t{a.pickup_delay}\t{a.body.removed}\t{a.dirty}\t{b.count}\t{b.age}\t{b.pickup_delay}\t{b.body.removed}\t{b.dirty}")
    }

    fn tick_pair() {
        var a = Stone { body: Body { tick_count: 39 }, count: 3, age: 100, pickup_delay: 10 }
        var b = Stone { body: Body { tick_count: 39 }, count: 5, age: 200, pickup_delay: 2 }
        a.body.tick_count += 1
        before_move(mut a)
        let took = if due(a, 0.5, 1.0, 0.5, 0.5, 1.0, 0.5) { merge(mut a, mut b, 64) } else { 0 }
        if not a.body.removed { age(mut a); expire(mut a) }
        b.body.tick_count += 1
        before_move(mut b)
        age(mut b)
        expire(mut b)
        println("ordered\t{took}\t{a.body.removed}\t{b.count}\t{b.age}\t{b.pickup_delay}")
    }

    fn main() {
        timed(0, 10, 40, -0.2, -0.1)
        timed(0, 10, 6, -0.1, 0.1)
        timed(5998, 1, 5, 0.0, 1.0)
        timed(-32768, 3, 40, 0.0, 1.0)
        timed(5999, 32767, 2, 0.0, 0.0)
        timed(1, -3, 3, 0.0, 1.0)
        pair(3, 5, 64, true, 100, 9)
        pair(5, 3, 64, true, 100, 9)
        pair(3, 3, 64, true, 100, 9)
        pair(40, 30, 64, true, 100, 9)
        pair(40, 30, 80, true, 100, 9)
        pair(3, 5, 64, false, 100, 9)
        pair(3, 5, 64, true, -32768, 9)
        pair(3, 5, 64, true, 100, 32767)
        tick_pair()
        var tag = JavaHashMap<String, Tag>()
        tag.insert("Health", Tag.Long(65543))
        tag.insert("Age", Tag.Double(5998.75))
        tag.insert("PickupDelay", Tag.Float(9999999.0f32))
        tag.insert("Thrower", Tag.IntArray([1, -2, 3, -4, 5]))
        tag.insert("Owner", Tag.ByteArray([1i8, -2i8, 3i8, -4i8]))
        let h = short_or(tag, "Health", 5i16)
        let a = short_or(tag, "Age", 0i16)
        let d = short_or(tag, "PickupDelay", 0i16)
        let t = uuid_of(tag, "Thrower")!
        let o = uuid_of(tag, "Owner")!
        println("save\t{h}\t{a}\t{d}\t{uuid_tag(t).to_snbt()}\t{uuid_tag(o).to_snbt()}")
    }
    """))

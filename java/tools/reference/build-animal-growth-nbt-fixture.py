#!/usr/bin/env python3
"""Extract saved growth fields from the pinned Mob codec into a small Calx probe."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "src/world"
body = (root / "body.calx").read_text()
mob = (root / "mob.calx").read_text()


def get(text, first, last, start=0):
    a = text.index(first, start)
    return text[a:text.index(last, a)]


print("""module rig.animal_growth_nbt_fixture
import nbt.tag.{Tag}
import world.uuids.{uuid_of, uuid_tag}

struct Age {
    age: i32 = 0
    forced_age: i32 = 0
    in_love: i32 = 0
    age_locked: bool = false
    persistence_required: bool = false
    kept: JavaHashMap<String, Tag> = JavaHashMap<String, Tag>()
}
""")
print(get(body, "pub fn int_or(", "// Whether `v` is neither infinite"))
print("""
fn flag_tag(on: bool) -> Tag { return Tag.Byte(if on { 1i8 } else { 0i8 }) }

impl Age {
    fn set_age(mut self, age: i32) { self.age = age }

    fn read(mut self, tag: JavaHashMap<String, Tag>) {
""")
first = mob.index('        self.persistence_required = bool_or(tag, "PersistenceRequired")')
print(get(mob, '        self.persistence_required = bool_or(tag, "PersistenceRequired")', "\n", first))
print(get(mob, '                self.set_age(int_or(tag, "Age", 0))', "\n            }", first)
      .replace('self.living.data.set(AGE_LOCKED, Value.Bool(bool_or(tag, "AgeLocked")))',
               'self.age_locked = bool_or(tag, "AgeLocked")'))
print(get(mob, '            self.in_love = int_or(tag, "InLove", 0)', "\n", first))
print(get(mob, '        if let u = uuid_of(tag, "LoveCause")', '        if let u = uuid_of(tag, "Owner")', first))
print("""
    }

    fn save(self) -> Tag {
        var t = JavaHashMap<String, Tag>()
""")
print(get(mob, '        t.insert(String("PersistenceRequired"),', "\n"))
print(get(mob, '                t.insert(String("Age"), Tag.Int(self.age))', "\n            }")
      .replace('self.living.data.flag(AGE_LOCKED)', 'self.age_locked'))
print(get(mob, '                t.insert(String("InLove"),', "\n"))
print("""
        if let cause = self.kept.find("LoveCause") {
            t.insert(String("LoveCause"), cause.copy())
        }
        return Tag.Compound(t)
    }
}

fn main() {
    var mixed = JavaHashMap<String, Tag>()
    mixed.insert("Age", Tag.Double(-0.25))
    mixed.insert("ForcedAge", Tag.Long(4294967306))
    mixed.insert("AgeLocked", Tag.Float(-0.25f32))
    mixed.insert("PersistenceRequired", Tag.Byte(1i8))
    mixed.insert("InLove", Tag.Float(13.75f32))
    mixed.insert("LoveCause", Tag.IntArray([1, -2, 3, -4, 5]))
    var locked = Age()
    locked.read(mixed)
    let t = locked.save()
    println("{t.to_snbt()}")

    var invalid = JavaHashMap<String, Tag>()
    invalid.insert("Age", Tag.Str(String("unused")))
    invalid.insert("AgeLocked", Tag.Int(256))
    invalid.insert("PersistenceRequired", Tag.Int(256))
    invalid.insert("LoveCause", Tag.Str(String("unused")))
    var baby = Age()
    baby.read(invalid)
    let a = baby.save()
    println("{a.to_snbt()}")
}
""")

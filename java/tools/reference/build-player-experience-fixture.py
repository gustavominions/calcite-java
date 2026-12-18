#!/usr/bin/env python3
"""Adapt the original experience methods to a synthetic player without a level."""
import sys
from pathlib import Path


def exact_replace(text, before, after):
    if text.count(before) != 1:
        raise ValueError(f"expected one original line: {before}")
    return text.replace(before, after)


source = Path(sys.argv[1]).read_text()
xp_start = source.index("fn xp_needed(level: i32)")
xp_end = source.index("\n}\n", xp_start) + 2
need = source[xp_start:xp_end]

start = source.index("    fn give_experience(mut self,")
stop = source.index("    // `giveExperienceLevels`:", start)
points = source[start:stop]
points = exact_replace(points, "fn give_experience(mut self, con: mut Connection,",
                       "fn give_experience(con: mut Connection,")
points = exact_replace(points, """let score = con.player.entity_data.number(SCORE)
        con.player.entity_data.set(SCORE, Value.Number(score.wrapping_add(points)))""",
                       "con.player.score = con.player.score.wrapping_add(points)")
points = points.replace("self.give_levels(", "give_levels(")

start = source.index("    fn give_levels(mut self,", stop)
stop = source.index("    // `send_heard`", start)
levels = source[start:stop]
levels = exact_replace(levels, "fn give_levels(mut self, con: mut Connection,",
                       "fn give_levels(con: mut Connection,")
# the level sound uses the server's clock and world, not the progression state
sound_start = levels.index("        let at = con.player.status.xp_level\n")
sound_end = levels.index("        con.player.status.sent_xp = -1\n", sound_start)
levels = levels[:sound_start] + levels[sound_end:]
levels = exact_replace(levels, "audible: bool", "_audible: bool")

print("""module rig.player_experience_fixture

import world.player_status.{Status}

struct Player { status: Status, score: i32 }
struct Connection { player: Player }
""")
print(need)
print(points)
print(levels)
print("""fn run(op: str, level: i32, progress: f32, total: i32, score: i32, delta: i32) {
    var c = Connection { player: Player { status: Status { xp_level: level, xp_total: total,
        xp_progress: progress, sent_xp: total }, score: score } }
    if op == "points" {
        give_experience(mut c, delta, false)
    } else {
        give_levels(mut c, delta, false)
    }
    let xp = c.player.status
    let before = progress.to_bits()
    let after = xp.xp_progress.to_bits()
    println("{op}\\t{level}\\t{before}\\t{total}\\t{score}\\t{delta}\\t{xp.xp_level}\\t{after}\\t{xp.xp_total}\\t{c.player.score}\\t{xp.sent_xp != xp.xp_total}")
}

pub fn main() {
    for level in [0, 1, 14, 15, 16, 29, 30, 31, 500, 238609314, 2147483647] {
        let required = xp_needed(level)
        println("cost\\t{level}\\t{required}")
    }

    run("points", 0, 0.0f32, 0, 0, 0)
    run("points", 0, 0.0f32, 0, 0, 1)
    run("points", 0, 0.0f32, 0, 0, 7)
    run("points", 0, 0.0f32, 0, 0, 1395)
    run("points", 14, 0.5f32, 269, 550, 55)
    run("points", 29, 0.875f32, 1380, 1485, 299)
    run("points", 15, 0.0f32, 315, 590, -1)
    run("points", 30, 0.25f32, 1400, 1400, -255)
    run("points", 4, 0.0f32, 10, 50, -100)
    run("points", 0, 0.25f32, 1, 3, -2)
    run("points", 0, 0.0f32, 2147483647, 2147483647, 1)
    run("points", 0, 0.0f32, 0, -2147483648, -1)
    run("levels", 7, 0.25f32, 80, 7, 0)
    run("levels", 7, 0.25f32, 80, 7, 5)
    run("levels", 7, 0.25f32, 80, 7, -7)
    run("levels", 7, 0.25f32, 80, 7, -8)
    run("levels", 2147483640, 0.25f32, 80, 7, 99)
    run("levels", 2147483647, 0.25f32, 80, 7, 1)
    run("levels", -2147483648, 0.25f32, 80, 7, -1)
}
""")

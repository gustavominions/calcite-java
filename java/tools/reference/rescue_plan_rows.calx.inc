const PLAYER: str = "players/data/0b4f7c5e-2c51-4d6e-9a43-3d2a5f1e6b70.dat"
const A: str = "dimensions/minecraft/overworld/region/c.-3.40.chunk"
const B: str = "dimensions/minecraft/overworld/region/c.0.0.chunk"
const C: str = "dimensions/minecraft/overworld/region/c.33.7.chunk"
const E: str = "dimensions/minecraft/overworld/entities/c.1.1.chunk"
const F: str = "dimensions/minecraft/overworld/entities/c.2.2.chunk"

fn row(tick: u64, key: str, payload: own List<u8>) -> Record {
    return Record { kind: KIND_FILE, tick: tick, key: String(key), payload: payload }
}

fn stream(hash: own String, batches: List<List<u8>>) -> List<u8> {
    var out = file_start(Header { level: "world", data_version: DATA_VERSION, id: "0011", level_hash: hash, started_ms: 1 })
    for batch in batches { out.extend(batch.copy()) }
    let sealed = read_journal(out.copy())
    assert(sealed.problem == none and sealed.torn == 0 and sealed.batches.len() == batches.len())
    return out
}

pub fn main() {
    assert(target_of(String(PLAYER)) != none and not spatial(String(PLAYER)))
    assert(spatial(String(A)) and spatial(String(E)))
    var journals: List<(String, u64, String)> = [(String("journal"), 2u64, String("journal-2.bin")),
        (String("entities-minecraft_overworld"), 1u64, String("entities-minecraft_overworld-1.bin"))]
    sort_journals(mut journals)
    assert(journal_name(journals[0].2.copy()) == some((String("entities-minecraft_overworld"), 1u64)))
    let baseline = level("world", 0)
    let base_hash = hex(sha256(baseline.copy()))
    let replace_level = level("world", 25)
    let first_player = player(UUID, 20.0)
    let last_player = player(UUID, 7.0)
    let a = chunk(ChunkPos { x: -3, z: 40 }, 85, 13)
    let b = chunk(ChunkPos { x: 0, z: 0 }, 90, 17)
    let c = chunk(ChunkPos { x: 33, z: 7 }, 99, 19)
    let e = entities(ChunkPos { x: 1, z: 1 }, "saver")
    let f = entities(ChunkPos { x: 2, z: 2 }, "remove")
    let entity_thread = stream(String(), [frame(1, 100, [
        row(60, E, entities(ChunkPos { x: 1, z: 1 }, "thread")),
        row(55, F, f),
        row(95, C, c.copy()),
    ])])
    let saver = stream(base_hash.copy(), [
        frame(1, 40, [row(35, PLAYER, first_player), row(39, B, b),
            row(92, A, a.copy()), row(40, "level.dat", replace_level.copy())]),
        frame(2, 130, [row(20, PLAYER, last_player.copy()),
            row(91, A, chunk(ChunkPos { x: -3, z: 40 }, 100, 42)),
            row(60, E, e.copy()), row(56, F, []), row(40, C, []), row(41, B, [])]),
    ])
    let bad_then_replaced = stream(base_hash, [
        frame(1, 20, [row(20, PLAYER, player(OTHER, 8.0))]),
        frame(2, 30, [row(30, PLAYER, last_player.copy())]),
    ])
    println("base={hex(baseline)}")
    println("level={hex(replace_level)}")
    println("player={hex(last_player)}")
    println("terrain-a={hex(a)}")
    println("terrain-c={hex(c)}")
    println("entity-e={hex(e)}")
    println("journal-2.bin={hex(saver)}")
    println("entities-minecraft_overworld-1.bin={hex(entity_thread)}")
    println("bad-player={hex(bad_then_replaced)}")
}

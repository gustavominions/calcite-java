# CAL-3243: saved lit retrogen

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/server/chunk_jobs.calx` treats a lit-only saved retrogen as upgrading.
`lit_as_saved` suppresses initial mobs for upgrading chunks; a FULL
LevelChunk has no retrogen. Valid saved light need not spread again;
the worldgen-only heightmaps fall away on becoming FULL.

The guarded ordinary stock noise Overworld owner admits the current
fully-authored lit LIGHT→SPAWN/FULL or SPAWN→FULL records. Its exact
stock generator/settings must match. It checks typed saved marker,
terrain and biome palettes, 24 interior sections, dimensions, final
heightmaps, light arrays, ticks, and ordinary supported post-processing.
It rejects entities/structure handoff, noise-only palettes, unlit input,
already-reached target, custom data packs/registries, foreign generator
and unsupported stages. It promotes by the existing physical CAS
save/POI/rescue owner, preserves final light, terrain/biomes, delays,
metadata and old living-world timestamps, and removes retrogen and
worldgen-only heightmaps. No generation or original-mob step is run.

`tools/reference/reproduce-lit-retrogen-spawn.sh` compiles actual
native `lit_as_saved` with minimal mock saved bodies: 16 direct
boolean rows, SHA-256
`ce79fa71515931658b3edca754eb4a1eec42bed657c6f9cda9bdece67eec8212`.
The prior native #1821 stage/target fixture independently distinguishes
LIGHT and SPAWN. This is not a whole native-server replay.

Extended `InterruptedBelowZeroRetrogenTest` establishes terrain and
FEATURES/INITIALIZE_LIGHT baselines and then physically authors each
lit prefix using the actual lit center, two nonzero delays/priorities
and persisted LastUpdate/InhabitedTime. Three real independent owner
promotions and three physical cold reopens match 50,270 FULL bytes and
46,260 packet bytes, exact both delayed tick rows and all 224 original
FULL neighbors. The cancelled ticket and foreign-generator cases leave
the original physical marker/body byte-for-byte unchanged.

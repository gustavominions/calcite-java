# CAL-3243: initialize-light retrogen restart

The #1821 delta in `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`
keeps the native below-zero Retrogen record until its target stage.
`src/server/chunk_jobs.calx:saved_of` classifies effective status
at/after FEATURES but below LIGHT as Saved.Decorated; the level-34
holder saves at INITIALIZE_LIGHT. The previous Java retrogen resume
owner accepted TERRAIN/FEATURES only.

Admit INITIALIZE_LIGHT as an already-decorated saved prefix using the
same exact stock Overworld constraints as FEATURES. Preserve all terrain
and biomes, do not rerun its own decoration or spawn jobs, recompute the
ordinary unlit prefix through its existing lighting owner, and clear the
retrogen on durable FULL commit only. No broadened partial-neighbor,
entity, structure, custom generator or already-lit admission.

Native source-extraction fixture `tools/reference/reproduce-retrogen-init-light.sh`
compiles the actual ChunkFormat status helpers against the generated
stock registry status order and projects the parked status/retrogen
decision. 12 rows SHA-256
`605c273aa97f96b7f10c40c3f422188f24bba961c79f6d6a45b9a953c1c35ff9`.
This is not a whole native-server execution.

The original physical `InterruptedBelowZeroRetrogenTest` now exercises
FEATURES/SPAWN-target, INITIALIZE_LIGHT/SPAWN-target and
INITIALIZE_LIGHT/FULL-target saves on independent cold opens. It checks
the real stock disk owner, zero extra own feature passes, preserved
224 FULL dependencies, all original metadata and byte-identical
50,146-byte completed center. Unsafe lit INITIALIZE_LIGHT and
unsupported LIGHT/SPAWN stages remain refused.

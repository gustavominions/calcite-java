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
LIGHT/SPAWN inputs remain refused by the unlit prefix path (see the
separate lit-retrogen completion owner for already lit inputs).

## Automatic withdrawal of the level-34 owner

The generator's `decorated_parts` and server's `saved_data` distinguish a
held INITIALIZE_LIGHT body from cold scheduler FEATURES parking. The actual
Java level-34 ticket now retains this intermediate document on withdrawal
when it completed an admitted stock Overworld terrain/features retrogen
for a SPAWN or FULL target, or a LIGHT target with the pinned stock empty
original-mob proof. The storage owner is the only writer, requires
the same generator settings and exact source/neighborhood before-image,
and declines a job withdrawn before completion, pending FULL work, POI
changes, rescue/provider inputs, and marker-free bodies outside the independently cold-admissible
old Overworld layout. The body,
retrogen marker, ticks, six heightmaps and unknown metadata are retained;
it is not a FULL packet and no initial-mob or lighting work runs while
parking.

The real ticket-graph case in `InterruptedBelowZeroRetrogenTest` withdraws a
completed level-34 cohort, compares the 17,047-byte document to the existing
INITIALIZE_LIGHT fixture, and closes/reopens the region. Completion then
replays no feature job and returns the same 50,146-byte FULL document, with
224 unchanged FULL neighbors. Stale center, changed halo, pre-completion
withdrawal and an unproved early target do not publish an intermediate document.
The guarded LIGHT case parks 16,942 bytes and cold-resumes to its exact
50,041-byte FULL baseline; a nonempty/unproved mob step refuses the same
admission.

## Targets reached before light

Native `src/worldgen/generator.calx:parked_with` only writes the below-zero
marker while the saved status is below its target. The INITIALIZE_LIGHT
holder must therefore remove it for FEATURES/INITIALIZE_LIGHT targets.
The resulting marker-free ordinary decorated stock body has its original
mob step still due; it is cold-admissible only for the matching unkeyed,
structure-disabled ordinary Overworld with the empty stock mob-seed proof.
The current slice requires the typed old 0..255 blending range, sides-only
UpgradeData or none, complete block/biome/noise-biome sections and all six
heightmaps, unlit, no entities or structures, and no unsupported old
pending work. It doesn't infer a new retrogen target or regenerate terrain.

Two actual level-34 withdrawals remove the reached marker, yielding the
same 16,788-byte ordinary INITIALIZE_LIGHT document, with all retained legacy
data. Those two cold opens and a FEATURES-stage ordinary cold open produce
exact 50,041-byte FULL results with no feature replay. Six malformed
metadata/structures/entity cases, foreign generators, positive seed and
unproved old work refuse. This does not port native save retry, generalized
marker-free legacy upgrade work, initialization lighting ownership or
general scheduler renewal.

Two additional real ticket-graph cases re-hold the marker-free saved
INITIALIZE_LIGHT source across successive level-34 epochs. Withdrawal
does not rewrite the already saved body; neither decoration-only epoch
publishes a FULL packet. The next level-33 request promotes to the exact
50,041-byte baseline, and a metadata-only intervening disk change is
retained rather than overwritten by the old detached border receipt.
This tests the ordinary stock ticket renewal and cold-read path, not
native scheduler object renewal or plugin queue migration.

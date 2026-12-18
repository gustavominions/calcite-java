# Saved chunks, owner edits and incremental light

`SavedLightingWorld` is an opt-in, owner-thread service over one already-lit
3×3 neighborhood. It loads existing 26.4.1 FULL chunks through the same
`SavedChunkFeed` decoder used for read-only packets. Missing neighbors return
no world; incompatible or unlit chunk data is rejected. It uses the pinned
vanilla state and biome registries, not a custom resource pack registry.

Initial saved layers, sections and light sources are handed to the Java
light engines in two publication phases, following the pinned Calcite
light-service initialization boundary: retain and install saved layers;
then enable installed columns and release retention. It does not propagate
new terrain or relight a save marked unlit during loading.

A caller may edit ordinary blocks in the center chunk, with all eight
neighbors present for propagation. The edited chunk and its heightmaps
remain owner-thread state. The result includes the accepted state change
and one incremental light packet value for each changed loaded column.
The current chunk snapshot and incremental light packet use the same
codec and current engine layers. Previous snapshots do not change.
Block entities and edits to neighbors are rejected; the owner has no
permissions, block placement, ticking, or game-specific block rules.

Neither initial loading nor edits write Anvil data. This service does
not install itself in the default listener, dispatch packets, coordinate
region actors or save edited chunks. That work needs integration with
the actual world scheduler and save lifecycle.

## Verification

The JDK 21 regression test writes a variant of a glass-only saved
neighborhood across four Anvil region files at negative coordinates.
It verifies missing/unlit handling, a registry mismatch, owner thread
checks, block entities kept out of ordinary edits, and unchanged disk
bytes. Five center-chunk edits place/replace/remove an opaque emitter at
the east boundary, observe skylight dimming and recovery, and verify the
light emitted to the adjacent chunk. Encoded incremental light values
are compared with fresh full-chunk snapshots.

The fixture's initialization counts, edit counts, sampled block/sky
levels and per-column light packet payloads total **435,400 bytes**.
They are byte-identical to both the receipt-verified original Calx
release rig at `2246d8100a78d9ab7784a3907e5d95fb0e051c80` and the original
Mojang 26.4.1 LightProbe against the SHA-verified server bundle
(`20079a472e74225dc17f924ae69eb7710b372f58`). No game server is launched.

```text
90c466ccc5bbfa79522d7ae2cefccd1ef80bc97b75354e1e01a08c6d41837bea
```

From `java/`, reproduce the independent comparison with prebuilt adapters:

```bash
python3 tools/reference/verify-saved-lighting-owner.py \
  --upstream PINNED_UPSTREAM --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --vanilla-command VANILLA_RIG_WRAPPER
python3 tools/extract-block-entity-states.py PINNED_UPSTREAM \
  src/main/resources/calcite/world/block-entity-states-26.4.1.bin
```

This is an additional owner-path fixture, not a newly completed published
oracle probe.

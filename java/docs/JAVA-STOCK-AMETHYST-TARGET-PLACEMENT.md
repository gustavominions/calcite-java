# stock amethyst chimes and powered target placement

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`server/network.calx:block_reacts_as` and
`world/sources.calx:source_placed_with_notice`.

The accepted stock snowball block-hit path now plays the native chime
for the complete `AmethystBlock` / `AmethystClusterBlock` class closure:
block ordinals 1078 and 1080–1084. This is a source-derived enumeration
of `world/block_facts.calx:block_classes,class_parents`. One float from
the dimension's already-bound level random gives pitch
`0.5f + nextFloat() * 1.2f`; the ordinary block sound publication
supplies its separate packet seed and volume 1 at the block center.
No draw for rejected, missed, border, entity or unrelated block hits.

For a powered target replacing a different kind, without an already
scheduled release, native `TargetBlock.onPlace` rewrites power to zero.
The live block editor now resolves the final state before saving and
publishing it. The public replacement flags remain 0–3; the internal
ordinary reset uses 18 (client publication, known-shape) and no
superseded powered publication. The 118 ordinals with non-plain native
removal classes are read from the pinned `removal_classes` table, whose
`BlockBehaviour` index is 37. Non-plain predecessors and saved block
entities retain the existing Java removal/notification behavior so the
normalization cannot silently remove the existing cleanup callbacks.
Full native non-plain removal hook ordering is not claimed. A target
already held in that cell (including loaded powered targets), or a new
target with a pending tick, keeps the requested power.

`StockAmethystAndTargetPlacementTest` checks the six native block
ordinals, seven raw sound packet fields with the exact level-float
draw sequence, nine actual accepted/vetoed block ray hits and a miss,
two physical saved surviving snowballs, and unchanged terrain from sound
only. It then exercises seven actual target state publications: new air
and stone placement with internal flags 18, same-block power, saved
power, a queued pulse, a non-plain old lever with existing cleanup flags,
and the latter queued target's release after cold Anvil reload. The
physical scheduled queue is exact and public flag 18 still rejected.

Existing target pulse, gone-source, saved sculk, simulation phase,
fixed-frame comparator, eyeblossom, shulker lid and container opener
tests also pass. This is a production Java owner/source-derived
receipt; no fresh native server was built. No claim for projectile
stats/advancements, arrows or full #1753 sensor/mount/cushion behavior.

# Fixed ordinary saved-data capture

Source: pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.
The native `server/network.calx` `save_all` holds the saver across
player saves, each dimension's saved data and spatial owners, and
`save_level`, then releases one generation. `save_level` takes the
complete typed saved images in its source order; `Saving.flush` in
`server/saving.calx` journals the held images before physical file
publication. The current Java online order has separate families,
and only the existing single-family journal receipts are available.

This is a foundational capture refactor for four **existing** owners:
ordinary wandering trader, empty-map per-dimension raids, initial
dummy scoreboard and plaintext boss bank. Each existing selected owner
can now capture its already-owned exact typed saved image without
creating a temporary, writing or appending to the journal, accepting a
file or clearing dirty state. The capture ties the immutable compressed
image to its original source identity, owning object, accepted ordinal,
journal identity and captured tick. It defensively copies its exposed
encoded bytes. It does not provide admission, directory creation or
an alternative save path for other files.

The same scalar checkpoint entry points consume that exact capture
rather than reconstructing a younger image. The private stage and
physical receipt use the original source and moved-inode checks.
No-op trader, raid and initial scoreboard cuts keep their prior
no-intent behavior; the native already-named positive boss cut
retains its existing typed intent. A scalar journal callback remains
mandatory for each actual intent. The accepted receipt belongs to the
exact capture and can be acknowledged only once. Stale ordinal/source
or scalar journal tick is refused before publication. The trader and
raid dirty generations advance only on native dirty-marking turns,
so a younger true dirty generation survives an older receipt and
a younger non-dirty raid turn does not invent a dirty checkpoint.
The initial scoreboard's existing logical command snapshot is not
changed, and the already bounded static boss bank retires only after
its exact receipt.

The native full save order, common journal append and asynchronous
multi-family ack/recovery owner are **not** introduced here. The full
union still needs capture-only level, player, maps, rules/clock,
ancillary, terrain and entity owners plus the actual coordinated
native order and durable generation, including journal-refused and
base-retirement semantics. No existing gates are weakened. No new
whole-revision closure, native execution or performance claim.

## Verification

Four modified physical-owner suites exercise their existing cut,
exact journal and raw file images, actual halt-before-move/foreign
stage identity refusal, and cold restore. New checks prove capture
alone leaves directories and journal unchanged, older trader/raid
bytes remain exact through younger state, the younger dirty generation
is retained, stale captures and changed scalar journal ticks refuse,
and accepted cold state is exact. Frozen native reference hashes for
689-byte initial scoreboard and 654-byte positive boss packed NBT
match the actual physical outputs. The four existing online factory
suites also pass the actual periodic/stop entry points with the same
stock assets, journal retirement and cold reopens. Captured logs:
`evidence/ordinary-fixed-saved-data-capture.txt`.

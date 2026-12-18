# Pinned block break callback comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`block_break_reference.calx` into the unchanged checkout's `src/`, then run:

```sh
calx build --release src/block_break_reference.calx -o /tmp/block-break-reference
/tmp/block-break-reference
```

The native fixture uses the real `HostBox`, export dispatch, and effect
collection, with the same pre-encoded shared compound passed as the original
`block_break` dispatch. It checks a committed priority mask (ABI 74), exact
input and rereads (6), signed XP and list edits (77), and cancellation
(75/76). It checks projected breaks, late breaks with previously spawned
drops or XP, observers, and negative-return rollback. The printed byte
vectors cover an original one-item spill, an edited signed XP amount, an
empty replacement list, and a rejected different nonempty list.

No item registry is lent: unchanged drops retain their original bytes,
clearing replaces them with an empty list, and an altered nonempty list
returns `WRONG_PHASE`. Native changes from the shared frame to the ordinary
frame after clearing, but still refuses a later nonempty replacement without
codecs. Java tests exercise the same statuses, native vectors and owner and
priority boundaries using audited simple-stack snapshots. They do not attempt
to validate richer stacks or reproduce the simulator's loot, rewards, spawning,
rollback, or XP clamping. No live event binding, plugin load, game, or network
is started for the comparison.

# ownerless ordinary arrow target pulse

Native `src/world/arrow.calx` hit_block/landed and `src/world/entities.calx` arrow_on
retain the captured pre-reaction state after the level handles the hit. Native
`src/server/network.calx` target_struck chooses target_strength and flags3; only an
unqueued target receives the 20-tick AbstractArrow release. Ordinary non-arrow
projectiles retain their existing 8-tick path.

The same already admitted ordinary arrow owner now accepts one held full-cube
target in its same-column cardinal swept shell. The target slice requires NO
owner UUID (so no shooter advancement or statistics), no nearby entity owners,
no event receivers and no other target cell. Existing collision cancellation
and recertification remain unchanged. It retains the original captured target
state as native's saved inBlockState, including the default short tag or a
nondefault power compound. Power changes do not invalidate this full-cube
embedded collision, so lifetime, shake and existing recipient/column gates
continue through release and a physical cold reopen.

The existing arrow sidecar commit then hands a private before/after/due receipt
to the physical target owner. Flags3 terrain publication precedes the hit sound;
the target's tick follows that publication and keeps its original absolute due
time. This reuses Java's established durable-first continuation rather than
claiming an atomic native entity/terrain file transaction. A refused target
write retains the exact receipt, emits no feedback and retries once; a stale
target is not recreated. Existing scheduled pulses are not refreshed and a
same-power unqueued hit still gets its release.

StockArrowTargetHitTest: four cardinal physical face strengths 8/12/4/1, seven
exact registered hit sound bodies, physical Anvil comparison and seven cold
target pulse releases, weak six-face output, pre-power saved state, no-refresh,
same-power, refused-write continuation and stale guard. Owned arrow, listener,
second-target and veto cases retain original bytes. These are source-derived
physical fixtures, not a native executable or official-client comparison.

Out of scope: player/mob-owned target hits, new hit shapes or flight, other
projectiles/targets, shooter awards/stats, plugin or recipient authority,
sensor propagation from a target hit, whole source revision completion.

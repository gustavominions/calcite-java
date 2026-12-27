# ownerless snowball bell contact

Native `src/world/block_use.calx` proper_bell_hit (height <= widened f32 .8124,
horizontal face, floor same axis / single and double wall opposite axis /
ceiling either), `src/server/network.calx` block_reacts_as BellBlock (CAL-491)
and shot_barred (absent owner returns false). Native on-hit and actual block
event's hear_bell independently restart shake; no change of powered state.

Uses the existing real saved snowball ray, existing impact cancellation and
recipient paths, no new projectile launch or permissions. Before an already
accepted collision can ring, its saved Owner must be genuinely absent (not a
malformed tag), the bell must be a canonical unique held row and the physical
proper-hit predicate must hold. The native living search neighborhood is
required to be present, with a two-block margin, no unknown sidecars or live
mobs and an empty admitted player roster. The radius16 held block-entity
footprint permits only canonical passive bells, not vibration receivers.
After the existing impact callback the ray and candidate are recertified.
The existing ring owner sends the registered block.bell.use sound 2.0/1.0 and
queued (1, actual ray face) event; ringing retains the block state and its
exact saved row. Transient shake restarts when the accepted event runs and
expires after 50 ticks. The existing snowball impact removal persists at the
normal entity owner's physical checkpoint.

StockSnowballBellHitTest covers 1,728 source-derived face/height/attachment
rows for all 32 states; 68 actual physical rays in the main fixture and five
additional guarded rays; 33 byte-exact registered sound bodies and 32
coalesced facing block-event bodies, unchanged powered and passive rows,
50-tick expiry, deferred-event restart, actual impact removals and cold Anvil
reopen. Owned or malformed Owner, canceled impact, online roster, unlisted
sidecar, listener, opaque bell and callback-caused facing change do not ring.
The prior redstone bell/target/stone paths retain their existing owner gates.

Out of scope: any owned projectile ring, player interaction, shooter awards,
generic PROJECTILE_LAND/BLOCK_CHANGE listener dispatch from snowballs, living
bell hearing/raider resonance/glow, new tickets or recipients, full native
executable or official-client proof. No claim of complete bell or projectile
parity.

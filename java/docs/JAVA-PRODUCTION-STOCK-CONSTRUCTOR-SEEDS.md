# ordinary stock production constructor seed ownership

Source: Calx `0a957126`, `server/network.calx::entity_seed`,
`server/counters.calx::Seeds.take`, `world/uuids.calx::seeded` (CAL-148 /
D54, prerequisite for the selected saved entity constructor slices).
Native's ordinary single-owner source takes one seed when it constructs
an entity. For an unseeded server the stream begins from the recorded
owner clock plus one only on the first draw, advances by GOLDEN and
mixes with Stafford13. The clock is not the world-generation seed, nor
one of the independent per-dimension level random streams. In a native
parallel actor turn the lent source can differ; this is not that owner.

The previously exercised `LiveItemEntities.bindBodySeeds` was fixture-only;
normal OnlineWorldFactory never bound it. Enabling that whole switch in
production would also enable fresh drop/AI/projectile lanes whose complete
behavior has not been demonstrated. The new actual clock-bound cohort
handoff instead passes the initial owner-millis receipt alongside the real
`StockEntityIds` allocator, before admission. On subsequent owner ticks
`handedMillis` supplies the current sample. The existing player placement's
saved-world constructor counter is shared by reference, under the same
counter monitor, with one constructor reservation owner across the three
ordinary dimensions. This preserves the single owner order and does not
sample a separate system clock or realm seed for residents.

Every actual existing resident constructor allocation takes one reservation
from this source. A narrow saved-root consumer claims only the matching
latest reservation, once, without drawing again. The older private random
paths for ordinary active mobs, fresh item drops, rockets, snowballs and
orbs remain unchanged. A stock stationary saved embedded arrow may retain
its post-UUID constructor stream; its flight/impact admission is still
not enabled. A canonical held headless empty-Brain NoAI creaking may enter
its already-proven saved-root residual owner, and the canonical below-world
cushion may silently retire. The support-break cushion lane requires a full
seeded new-item constructor and is deliberately not auto-enabled. These
owners still require their original geometry/identity/pending-write and
peer/audience gates; no new packet recipient, permission, ticket, dynamic
mob AI or generic plugin constructor path is introduced.

An unknown or otherwise unresolved saved constructor (including a nested
passenger root) never receives an invented ID or seed. Its discovery makes
subsequent exact saved-root receipt admission unavailable for that world
lease; already-implemented legacy allocations are not turned into seeded
AI. A regional loan cannot be mixed with this solo receipt owner. The full
fixture-only body seeding switch remains independent. A recorded/replay or
non-stock pack route follows the prior ID-only bind. The shared stock
constructor source does not touch the level sound/weather/loot random
banks. This deliberately does not assert native global seed-order parity
where native constructors, non-entity unique seed requests, actor forks,
plugins, or other source actions are not implemented by the Java owner.

Verification: `OnlineNativeConstructorBindingTest` ran against the full
actual ordinary OnlineWorldFactory using its stock play assets and pinned
registry SHA-256 `23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1`.
The physical Anvil fixture covers ordinary item → stationary arrow → actual
PlayerPlacement constructor commit (shared saved-world Seeds; its readiness
is a detached test fixture, not a live authenticated connection) → another
realm's NoAI creaking → physical re-admission → below-world cushion →
legacy stationary arrow after an unresolved boat root. Seven exact ordered
ID/seed reservations with the newest delivered first clock, no reset at a
later clock, source-derived private RNG snapshots and constructor yaw,
actual physical retirement, unchanged unsupported sidecar and no seeded
legacy item/uncertain arrow loop. A second cold actual factory exercises
admission immediately after its first binding receipt, before a later
handedMillis. Duplicate reservation/receipt and uncertain-order controls,
plus an actual recording-factory path, keep the old scope intact. The old
ID-only factory path (same real fixture with the old binding call) fails at
the first expected stationary arrow post-constructor RNG receipt because
it is absent. These are scoped source-formula and physical runtime tests,
not a full native binary/whole-server seeded replay result.

The exact selected constructor reservation also now supports the private
idle-ambient-only continuation of strict saved NoAI cow, pig, sheep and
mooshroom roots. It does not change their general legacy body random,
growth, AI, wool, combat or drop streams. Only the continuously witnessed
dry isolated idle path uses that private state, irreversibly retiring it
on interaction/contact/damage/unsupported turns for that body. Actual
factory physical and new-lease cold receipts are verified in
`JAVA-RESIDENT-IDLE-AMBIENT.md` (3,080 exact idle turns, 15 exact sound
bodies); broader active/fresh/recorded body seed admission remains absent.

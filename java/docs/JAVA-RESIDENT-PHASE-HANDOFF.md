# Resident admission and turn handoff

The source level's natural spawn state is prepared before weather/random
ticks and before ordinary entity movement. Java previously combined physical
entity-sidecar admission and motion in one `LiveItemEntities.tick` call,
with natural spawning currently later in that same call. To prepare the
real owner phase change without inventing new ordering or a worker, the
resident owner now exposes a bounded *admission cut*:

* `prepareResidents` copies the ordered ticking columns, holder listing
  stamps and relisted keys, then activates actual held sidecar columns in
  the existing order. This can admit saved bodies and allocate their IDs,
  exactly as the old call did. It does not move/tick entities or acknowledge
  the listing cursor. It does not create any speculative spawn.
* The owner receives one `PreparedResidents` receipt. Its active set is
  immutable; no mutable resident container or world is lent. A second
  outstanding cut, foreign thread, wrong receipt or reused receipt is
  rejected.
* `tickPrepared` checks the **current** owner ticking order and ordered
  listing stamps again before executing the same resident turn. A mismatch
  consumes the rejected receipt without entity motion or listing cursor
  advancement. Already admitted saved bodies remain ordinary held
  residents; a fresh cut may be captured from actual current ownership.
  The future caller must reread the level's actual ticking/listing cut
  after intervening work, not pass stale copies back as if current.
* A successful receipt acknowledges the listing after all callbacks run,
  as the old call did. A failure during the actual turn consumes it;
  the enclosing owner failure is not permission to replay partially
  applied gameplay effects.

The existing live `tick` overloads now delegate immediately to this cut
and its matching receipt, so default phase/RNG order has **not** changed.
This is a real owner preparation boundary, not a worker or a complete
natural-spawn implementation. The later owner phase refactor can admit
resident state before natural spawning/weather and recheck after ownership
changes; it still needs exact source-ordered due/head/holder, block/entity
phases and native spawn caps/read/constructor semantics before binding the
level RNG or enabling regional workers.

## Receipt

`ResidentPhaseHandoffTest` opens actual disposable entity Anvil stores,
admits two loaded columns with ordinary items and untouched custom rows,
checks no movement or repeated admission before the prepared turn,
rejects nested, reused, stale listing-order/withdrawn and foreign-thread
turns, re-captures a valid listing and runs the original unlisted API.
Each scenario compares the ordered movements, entity IDs/live views and
saved entity rows after close/reopen; compound field order is canonicalized
for cross-process comparison, ordered entity lists are not reordered.
The old compiled runtime's ordinary direct scenario, the new ordinary
direct scenario, and the new explicitly separated admission/turn scenario
are exact SHA-256:
`396db57396ed9022a2902cc1edda8ed2f93d297b19b706453add8d0a1cd5d978`.

Additional passing existing suites: ResidentItemRestTest (32 native
scheduling decisions), ResidentItemBodyTimersTest (9 native saves),
ResidentListedDespawnTest, ResidentPlayerTurnTest, ResidentItemMergeTest
(native ordered survivor behavior), and ResidentBodyRandomTest (3,584 native
constructor vectors and actual owner chicken/seed persistence). No claim
that this receipt alone ports the complete native world phase.

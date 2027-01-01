# Passive farm strict direct shape notification and recomputation

Source native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`server/network.calx::heard_now`, `renavigate`,
`world/entities.calx::renavigate_with_active` / `tell_navigations`,
`world/navigation.calx::recompute` / `should_recompute_at` /
`tick`, and `server/level.calx::now_at` / `open_region`.

A native direct block command calls the navigation dispatcher for
each real block sent. A changed collision shape within the sphere
from current feet to the last node (radius = remaining node count)
tells a running navigation. Where the game time is more than 20
ticks since the last recompute and the body can update, it takes
away the old path before the actual search, installs its result
from node zero, resets the timeout and numbers the new path.
Unlike move_along, it does not reset the earlier stuck-check
anchor, or change the retained speed modifier. A second notification
within 20 ticks instead sets the delayed flag. Navigation.tick
retries after the goals and before path following when the time
passes 20; later change notifications skip an already delayed path.
That can change the actual future body route after the block is
restored, even when the final terrain bytes are identical.

Port this ordered source cut for the existing strict direct
stock command owner. No change to command parsing, permission,
admission, mutation, item, container, feedback or player rules.
The actual retained FULL block body/version, one real committed
air/full-cube shape change, current time and same already-held
resident column are checked synchronously after publication.
The only shape states are air and the ordinary neutral stone,
dirt or grass full cube. No additional permission to edit or
load is introduced. A current closed headless passive cohort
must still satisfy its existing actual per-body goals and
current peer/receiver/terrain restrictions. The current holder
identity and all prior path fence rows are retained, changing
only the changed row's verified version. Other already owned
non-navigating and unaffected passive paths keep their clocks.
At most one current navigation may be told by any dispatched
shape edit; a combined multi-navigation search order has not
been independently accepted. Edited blocks within current
body shells, unknown sources, active/prepared/owed/foreign
turns, other holders, unsupported targets/vertical paths,
unsupported searches or multiple told navigations preserve
the existing exact-path refusal. General normal, batch,
clone, non-command, plugin and other edit sources still do
not get this direct strict receipt. In particular, no active
or cross-region dispatcher or vehicle navigation is claimed.

For immediate and delayed re-search, the target is checked
against its actual held neutral, air-over-full-support
surface. No changed/guessed target or absent holder substitutes
for the native search. The existing neutral A* must supply the
actual path, all at the already-proved supported height. The
native target getChunkNow and the search-region getChunkNow
sequence (x then z) are represented in the detached owner
read plan. Absent holders insert nothing and ask for no new
ticket; remembered NONE refuses a target. The native search
itself uses the existing separate held read region. The plan
is accepted only with the candidate actual current held
body state; the delayed form is part of that existing body
read receipt. Foreign code still uses the original path owners.

## Native and physical evidence

Extend the existing actual `stock_farm_cohort_fixture.calx` with
a real changed shape, observed by actual native
`Entities.renavigate_changed` (not invented path state).
It observes each immediate post-notification native path
snapshot, actual delayed/recompute state, and every subsequent
body turn. Reproduce with pinned compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`,
release x86-64-v3:

```
0 89 1785 0 60 repath
2 27 1785 0 60 repath
2 116 1785 16 60 repath
5 15 1785 0 39 repath
7 15 1785 0 39 repath
3 93 1785 16 60 repath-node 21
1 2 1785 16 60 repath-node 21
```

1,410 native body rows, 378 actual ordered cuts,
14 real strict-equivalent source shape edits and ten actual
sphere hits. Four immediate recomputes, including two real
horizontal detours blocking a retained path node, six new
delayed waits and five delayed retries in native Navigation.
SHA-256 `4fe909251ea346228f13dd5b6ca7efdfb7d4d58faa095183735a8d8987e7291a`.
The adult, mixed-age and preceding same-shape native
corpora regenerate byte for byte.

`StockFarmCohortOwnerTest repath` runs both existing precise
constructor paths, with the actual `LivePlayWorld.directStockReplace`
strict editor, same production resident callback, same current
source clock, actual held physics and physical Anvil block
and entity records. **2,816 exact accepted body frames**,
378 actual read-entry order cuts, 20 cold cohort reopens,
28 real strict shape edits and 20 sphere hits (cow 4,
mooshroom 4, pig 2, chicken 4, sheep 6); **8 actual immediate
recomputes (4 horizontal detours), 12 queued waits and 10
actual delayed retries**, 1,970 exact remaining nodes.
458 moves, 24 STEP, six EatBlock starts, eight natural growth
cuts, 348 still-young frames and 56 sounds. Actual body RNG,
goals, raw position/velocity, source clocks, complete retained
path snapshots, path id, cursor, target and watchdog compare.
The first native shape edit queues the pig's delay at turn 5;
the pre-dispatch Java version cannot do so. The chicken at
turn 21 and cow at turn 52 actually detour around a real
blocked retained route node. All real edit/cold terrain
receipts preserve no-new-UNKNOWN behavior.

Two young-body routes recompute in their delayed cut at
time 21, then their changed route reaches the pre-existing
adult-pig shell at turn 39. Four actual refusal cuts,
both constructors. The four earlier bodies' full native
frames still compare, and the rejected body is not counted.
No new push, growth or other admission. Actual strict edit
controls with an outstanding prepared resident cut or a
neighboring held column still commit the unchanged edit
but do not notify the retained route: its old receipt
withdraws, and the original bodies/holders are kept.

`stock_farm_repath_chunk_reads.calx` also executes eight
actual native ChunkReads.get/now sequences with region
x/z order, prior FULL/BIOMES/NONE/loading states and a
pending UNKNOWN. SHA-256
`e974b3f4972a4ab769867c2902e45c6e305daeb96e6495bf860d6efda36bbb49`.
The staged Java cache path agrees byte-for-byte and retains
existing pending rows without adding any; stale observed
absence and remembered NONE controls refuse, and a Now
step cannot admit a normal missing loading read.

Prior 3,520 adult, 4,060 mixed-age and 4,440 same-shape
cohort frames; 231 GroundFollow, 240 GroundAnimalPath,
1,200 Pig Stroll, 1,200 Chicken, 1,140 Breed, 2,192
FollowParent plus 640 isolated lamb and ResidentTurns pass.
The existing 32-frame item-missing-chunk native regression
with eight real UNKNOWN cohorts, two refusals and eleven
cold reopens also passes. Standalone full block-command
fixture requires optional CALCITE_TEST_FEATURE_FACTS not
present in this environment; no command permission code
was changed. This is a strictly bounded existing shape
notification owner, not full native dispatcher #1785,
whole-server playability or a performance claim.

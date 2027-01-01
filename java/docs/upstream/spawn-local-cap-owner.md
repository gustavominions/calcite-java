# Native local spawn mask owner

Native source at 0a957126: `world/natural.calx::SpawnState`,
`players_near_span`, `compute_chunk_local_mask`, `local_cap_gen`,
`local_span_for_chunk`, `local_eligible_mask_for_span`, `add_mob`
and `spawn_for_chunk_span_with`. Its local eligibility is the union
of under-cap category bits from players strictly within horizontal 128
blocks of the chunk center. A successful registration charges every player
near the **spawned mob's actual chunk**, not its origin candidate.
Generation advances once for each player crossing a category threshold.

The existing ordinary Java owner now keeps that state for its two existing
categories (native bits 0 monster and 1 creature). Initial population
counts, the global category filter, constructor ordering, supported spawn
types, inhabited-time callbacks, and the ordered candidate shuffle are
unchanged. An absent category stays absent. The owner checks the combined
mask once between generation changes within a candidate instead of
repeating each category's player geometry. No cached eligibility survives a
threshold crossing. An immutable membership receipt from the existing
regional proposal can supply the mask and subsequent charge span, but is
validated against the same layout, roster, ordinal and column; otherwise
the ordinary spatial scan remains. A successful spawn updates the actual
existing local counts and clears only newly saturated bits. Shuffling and
inhabiting non-spawning candidates is retained. Exact existing eligibility
and direct attempt behavior are not expanded.

The tick-local membership cache is bounded (4,096 columns/65,536 player
entries); an uncached span is computed from the same current immutable
player index. Ordinary uncached eligibility scans union masks without an
array allocation and stop at the known global target. Workers never receive
the mutable masks, counts, generation, RNG or resident owner. The numeric
generation pertains to the currently considered supported categories, not
unported categories, plugin override limits or worker-local caps.

## Evidence

The restored pinned Calx compiled and ran
`java/tools/native-witnesses/spawn_local_caps_witness.calx`, invoking
actual native SpawnState operations. The 21 snapshots cover a 12-player
active index plus one excluded spectator, negative/separated grid cells,
exact 128 boundary versus a just-inside player, overlapping memberships,
ordinary below-cap and above-cap increments, 24 threshold crossings and
final zero mask. Every snapshot includes both category counts per active
player, global two-bit mask, cap generation and twelve retained native
local-span masks. Java reproduces the raw fixture exactly:
`e24e8961d26e31d4d536ade565488e92423427188a931893802f6038f272082f`.

`SpawnLocalCapsTest` checks fresh geometry, reused immutable spans, and
reconstructed initial population masks against those rows and against
the previous scalar category checks. A separate physical exercise holds
50 real stock grass Anvil columns, loads 19 persisted living residents
with initial local counts 10/9, and compares the existing owner against
independent per-category scalar orchestration. Four supported creatures
spawn only under the second player's cap; both admissions and terminal
RNG and raw resident rows are identical. After physical saving, the
entity sidecars' serialized rows are identical to the owner output,
and the cold owner has 23 residents (10 in the saturated first region).
No new species or entity admission is used.

Existing suites additionally pass: 64 closed-origin tapes, 96 mixed
tapes with 1,359 actual admissions, sixteen retained-global-filter
13/14 population cases, 320 candidate shuffle tapes, 317 paired regional
mobs, 229 seeded/stride paired mobs and 31 ordered regional proposal
events. This is another existing ordinary source owner, not complete
regional spawning. No elapsed-time claim is made.

Native `SpawnTurn` continuation, `SpawnRead` ordering, independently
forked worker RNG/stride receipts, shared biome/terrain snapshots and
worker-local potential-charge ledgers remain separate prerequisites for
actually executing regional spawning. Those must not be introduced by
treating the current scalar callbacks as worker-safe.

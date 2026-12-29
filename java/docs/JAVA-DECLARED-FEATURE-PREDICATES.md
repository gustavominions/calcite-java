# selected declared feature block predicates

Native `worldgen/predicates.calx::read_pred/read_blocks/read_ids` resolves
`matching_blocks` against the actual block registry: a block name, list of
names, or required `#tag`. The separate `matching_block_tag` permits an
absent tag, which is empty. Native `Facts.in_set` compares the state's block
identity, not its vanilla template.

The selected detached feature owner's typed path now compiles precisely
these predicates against the bound declared state codec and immutable selected
pack tag snapshot, including offsets, composed existing predicates and the
existing vertical scan optimization. The original stock feature binder is
unchanged. The typed placement entry refuses a different registry (even one
with identical size), saved/imposter or retrogen regions before any placement
modifier reads IDs or consumes RNG.

Before the change an actual selected custom placement failed at parse with
`unknown block probe:target`. The new selected directory pack test covers one
block, a required named tag holder, a list of block names, the separate tag
predicate, optional tag declaration references, replaced stock tags, two
states of the same custom block, a different block with the same template,
missing tag-as-empty and required missing/invalid holders. Nine actual
callbacks run with exact shared RNG and write order; rejected predicates
leave the destination unmodified. A typed environment scan selects the
correct custom block, and the same-sized reordered registry guard preserves
the RNG before in-square. Eight stock and typed regressions pass, including
60,000 existing environment scans and 417,534 existing typed tag membership
checks.

Scope: these are block-name and block-tag membership predicates in the
already-selected detached owner. No claim for custom-state solid, replaceable,
fluid, survival, collision or other behavior predicates, live guest admission,
saved/imposter/retrogen generation, full feature schedule, or performance.

## Passive state predicates (CAL-2676)

The same selected fresh detached owner now binds `solid`, `replaceable`,
`matching_fluids` and `has_sturdy_face` for its declared state IDs. Previously
these paths read stock arrays with a declared ID instead of the bound facts.
Native `Facts.extra_facts` keeps legacy solidity (different from blocks-motion
heightmaps), replaceability, and the exact six FULL support bits. Collision
and support overrides remain independent. The bound state table compiles
these facts into two bytes per declared state; stock IDs still read the
original pinned facts. Native custom state flags clear positional OFFSET;
this owner has no live shulker-lid or moving-piston state.

`PluginRegistries.merged` resets the fluid level whenever a `fluid` name is
explicitly supplied (including the same name), then applies a same-row or
later `fluid_level` override. `fluid_bits` distinguishes source level 0,
flow levels 1..7, falling/amount 8 for levels 8..15, inherited template fluid
when no fluid name was supplied, and empty for unknown unregistered fluid
names. No new fluid IDs are admitted. The selected existing pack binds nested,
replacement and empty tags against the three stock fluid IDs only. Missing
tags, unknown fluid holders and nested holder syntax outside the native
reader's accepted shapes are refused.

`DeclaredFeatureStatePredicateTest` uses the reproducible native
`declared-feature-state-fixture.calx` transcript: 7 actual native registered
block declarations, 90 canonical states and 30 parsed predicates. All 2,700
real native region predicate decisions (including 2,070 additional native
flat-predicate comparisons) match Java's actual selected placement callbacks;
723 positive callbacks make the expected writes in order with exact RNG.
The direct flags and fluid rows match every state, all 37,840 stock state
facts remain unchanged, and 90 named states physically save to Anvil and
reopen under reversed declaration order with the same bound predicate facts.
Three malformed levels, three invalid fluid holders and three existing
region/registry admission guards are exercised. The earlier refusal fixture
continues to reject unbound conductor facts rather than now-supported
`fluid_level`.

Scope remains the selected detached feature owner; it is not live custom
block behavior, stock dynamic support parity, `would_survive` over arbitrary
custom neighbors, custom fluid registry/callbacks, new ABI or guest access.
No performance claim.

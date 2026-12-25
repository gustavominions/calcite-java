# selected detached feature with declared block registry

Native CAL-2676 `worldgen/custom_features.calx::Site` checks state IDs against the
current facts table, reads/writes 32-bit states in bulk section order, and checks
block-ID tags using the current block codec and its default state. The prior Java
selected feature entry could only lend fresh stock regions and used stock counts.

The explicit typed entry now binds an existing compiled `GeneratedBlockDeclarations.Bound`
to the selected custom callback and selected pack. Every fresh column must use the exact same
immutable block-facts table, as already required by `TerrainHandoff.requireRegistry`.
A differently ordered registry with identical count, stock-only region, saved proto or
imposter region, and retrogen region are refused without invoking the callback. Legacy
stock-only entry behavior is unchanged.

Block tags use the nested declarations from the verified stock feature facts as the original
pack layer, then the ordinary `ServerDataPacks`/registry tag binder resolves enabled pack
resources, nested references, replace, optional and missing required references against
the declared block-type order. The selected tag snapshot is immutable. A valid block ID with
an unavailable tag is false; an invalid block ID is absent. State writes validate all
rows before mutation, use the bound state count, preserve row order and 32-bit states,
and retain native bulk-section-only behavior (no shape, heightmap, block entity, POI or tick
side effects). No guest capability or permission changes.

Validation with verified feature/surface assets: all 417,534 stock block-tag memberships
against existing stock facts (including two nonmembers for each tag), selected nested pack
tags and replacements with an ignored disabled pack, exact placement and RNG, raw high
states >65,535 and unchanged primed height. Actual fresh generation handoff and physical
Anvil section save/reopen with reversed declaration order preserve named states, retained
noise biome and lamp light facts. The fixture compiles 28,674 declared mixed-radix states.
Existing stock custom feature, typed registry, wide storage/lighting, region and tag
regressions are separate from the directed placement test.

Scope is the already-selected Java callback in the existing detached placement/pack owner;
the normal stock server still passes no custom hook. It does not activate a live guest
ABI, custom biome schedule or live plugin registrations; custom block predicates and
on-placement side effects, imposter/retrogen loans, custom item/entity live admission,
and network remapping remain independent work. The Anvil test saves a generated section,
not a newly admitted playable custom-block realm. No performance claim.

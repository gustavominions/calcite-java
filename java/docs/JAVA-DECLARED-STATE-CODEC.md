# Declared custom-state codec (CAL-2676)

Source: Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/world/states.calx` (`with_blocks`, `same_prop`, state encoding
and value lookup), `src/worldgen/state_providers.calx` (`with_properties_of`),
`src/plugin/registries.calx` (`read_states`, `offset_of`, `each_state`,
`numbers_of`), and `src/worldgen/facts.calx` (quarter turn and mirrors).

`GeneratedStateCodec` models a generation registry's admitted block schemas.
The stock block/state prefixes are unchanged. Custom block types are ordered
as declared; the property names are sorted and the last changes fastest,
with each property's declared value order retained. Declared defaults must
use exact value names; omitted fields select the first choice. State
decoding uses default values for absent, invalid or non-string properties;
contiguous integer properties also use the existing integer value parser.
Default states encode to the block's ID; other states retain all canonical
property names and values. Full encoding contains properties even on the
default state.

For `with_properties_of`, stock shared property IDs keep their identity; two
different stock properties are not equal just because a value name is
shared. Where at least one property is custom, name and the complete value
set must match, and the value is mapped by its name, not its index. The
existing stock feature call delegates to the exact stock codec. Explicit
`turned`, `left_right` and `front_back` tables are validated for length and
range. Repeated turns follow the declared links; absent transforms are
identity. The native declaration imposes no additional bijection/group-law
requirement. Invalid public rotation or mirror enum values are rejected.

`GeneratedBlockRegistry.withDeclaredBlocks` checks the resolved facts in
canonical state order, combines the codec with the template-derived
section/lighting/shape rows, and retains their original state IDs. Existing
manual append callers retain their exact-name storage behavior; a schema
is not invented for arbitrary manually named rows.

`CustomStateCodecTest` verifies every one of 37,840 stock state encode and
command-text results, 264,880 stock rotation/mirror results, all authored
30 custom state round trips, reordered value sets, default/fallback rules,
non-bijective transforms, malformed declarations, template fact retention,
and 4096 cells physically written and reopened in Anvil. The saved test
reorders both block declarations and a 32,768-state value list so numeric
IDs cross 65,535 and change while canonical values remain exact.

This detached registry model does not claim complete native/plugin ABI
registration, callbacks, global live custom registry admission, custom
protocol negotiation, arbitrary custom block behavior, or full vanilla
client parity. The direct tests are source-equivalent Java tests, not a
new native server duel. No performance claim.

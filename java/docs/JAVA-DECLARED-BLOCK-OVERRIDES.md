# Declared block overrides into generated facts

Source: Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/plugin/registries.calx` (`read_states`, `matches`, `merged`,
`read_settings`, `boxes_of`, `state_templates`, `states_table`,
`template_state`, `spawn_templates`, `fluid_bits`),
`src/plugin/block_views.calx` (`matched_state`) and
`src/world/callbacks.calx` (`BLOCK_CALLBACK_NAMES`).

`GeneratedBlockDeclarations.bind` assembles the supported block facts from
a detached declaration compound. The existing declared-state codec
validates the schema, mixed-radix defaults and transform tables. Base
settings are merged with each matching state override in declaration list
order, retaining earlier settings not provided by a later override.
`when` compares exact names, using the native property text conversions
(string, integer, boolean byte); a well-formed unmatched value affects no
state. An omitted `when` applies the override to every state.

The per-state stock template starts from the template block's default,
then copies each exact shared property name and canonical value the
stock template has. This is the native `matched_state`, not
`with_properties_of`: compatible values transfer even if the declarations'
property sets differ, and integer aliases such as `+01` do not match a
canonical stock template value `1`. Missing/non-stock template blocks
fall back to stone.

Supported settings: air, random ticks, stock fluid presence, solid,
replaceable, collision, support, opacity, emission. Boxes are read in
sixteenths and then passed to the existing shape/heightmap/facts derivation.
Empty boxes replace inherited collision; omitted boxes inherit. The
random-tick callback bit and weathering declaration feed the existing
random-tick inheritance and explicit overrides. Bound data retains each
state's exact template ID (the same ordering as native spawn templates),
block-item references and callback name bit masks, without dispatching any
callback.

`GeneratedBlockDeclarationsTest` checks ten mixed-radix custom rows:
redstone lamp lit/unlit template inheritance, ordered light/collision/support
overrides with a nonmatching predicate, explicit solidity/random-tick
precedence, inherited water and explicit empty fluid, exact crop template
values, and missing-template fallback. All 37,840 stock IDs still inherit
themselves. A physical Anvil write/read covers 4096 cells, with block
definitions reordered on reopen; state identities, template IDs and light
emission remain equal. The tests are source-equivalent Java tests. Six
existing custom-state, geometry, wide-generation, wide-lighting and
stock-view regression classes also pass with assertions enabled.

This is only the existing detached generated registry boundary. Other
block/state setting fields (such as outline, custom fluid
IDs, redstone, movement, item/tool behavior and client view fields) are
not bound. The parser explicitly refuses unbound declaration fields
rather than silently pretending their effects exist. With no custom fluid
registry, an unknown fluid name resolves empty as native `fluid_bits`
does. Nonfinite geometry remains refused by the existing custom-shape
boundary. There is no live plugin admission, typed ABI expansion,
callback dispatch, vanilla-client prediction proof or performance claim.

The passive detached feature predicate owner additionally retains effective
replaceability and stock fluid ID/source/amount, including native `fluid_level`
0..15 and reset-on-fluid-name semantics. See JAVA-DECLARED-FEATURE-PREDICATES.md.

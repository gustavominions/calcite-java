# declared offline native light flags

CAL-2676 (#1746), pinned native 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:
plugin/registries.calx read_settings, merge_settings and states_table,
worldgen/facts.calx extra_state_flags, world/chunk.calx extend_light,
world/light.calx LightStates.with_table and differ.

The existing detached GeneratedBlockDeclarations owner now propagates
occludes and shape_occludes through ordered base/state overrides, through the
immutable GeneratedBlockRegistry rows and the actual offline LightStates used
to settle a FULL Anvil column. Native uses a template's face row but masks it
to zero unless CAN_OCCLUDE and SHAPE_FOR_LIGHT_OCCLUSION are both true;
invalidation depends on SHAPE_FOR_LIGHT_OCCLUSION independently even if
occlusion is disabled. Both flags use the native numeric-boolean semantics.
The compact stock face table remains byte-identical: the native source
extractor explicitly verifies that every masked-away stock face row is already
zero, so enabling either flag cannot require a hidden face row. All 37,840
stock property/shape values are unchanged.

The real native metadata fixture declares 29 states across the already
supported slab, stair and lamp templates, with overlap, later restoration,
false/true and inherited fields. It calls the original native declaration
reader, state table and LightStates, not a reimplemented equation. For every
declared state against all stock and declared states in both directions,
each of six faces, plus native light-property invalidation, it emits one
SHA-256 over 492,297 actual result bytes. Java reproduces all 29 row digests
(14,276,613 bytes), including exact emission/dampening/shape values.
Fixture TSV SHA-256:
b2cf7b16aa6a56b225bfed8cc791a6046184d6fa75a9197e0294833b3eb5aea4.
Regenerated pinned stock light table SHA-256 is unchanged:
353889576409581f41c129a97b44725e23d4e7166ffa66afce1487613ad190c6.

Four actual 3x3 generated FULL cohorts exercise a transparent-opacity slab
roof with inherited faces, independently disabled occlusion or shape, and
later re-enabled flags. A native-shaped roof retains sky/block level 0 under
it, while either native disability permits sky 15 and emitted block light 13.
The saved central 4,096-cell block and sky nibble layers match an independent
dense solver byte for byte. Each case is rebuilt in a different declaration
order, written to a physical MCA file, and cold-opened under both layouts.
All 122,952 compared durable light-field framing/payload bytes are identical
across reordered saves and cold rebind; the named terrain palette retains the
correct identity, stock-only packet projection still refuses. Existing
GeneratedBlockDeclarationsTest, WideFullLightingStorageTest,
DeclaredFeatureOwnerTest, WideLightStatesTest and LightVolumeTest pass.

No new custom admission, plugin binaries/guest loading, callbacks, live
lighting or network authority. The other native fields occlusion (also changes
SOLID_RENDER/world facts) and skylight (PROPAGATES_SKYLIGHT_DOWN) remain refused
because the corresponding complete fact owners are not bound. Unsupported
names/data are not accepted just because the offline light table could ignore
them. No general mod parity or performance claim.

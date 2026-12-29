# declared named player item persistence

Native CAL-2676 item definitions extend the named item registry and the item
defaults before `ItemStack.CODEC` reads saved stacks. The codec uses named IDs,
count 1..99 and persistent component patches; `against_defaults` drops patch
values equal to the item's own defaults and removals of absent defaults. Native
`Inventory.read` uses that ordinary/slotted equipment layout.

The existing production Java `StockPlayerSlots` delegates its strict current
slot/equipment persistence layout to one generic owner, without changing its
stock stack codec, bounds, selected slot or refusal to overwrite unsupported
prior data. An explicit detached `DeclaredPlayerSlots` owner reuses that
layout with a per-registry immutable named item codec. All 1,686 stock IDs
and stock stack serialization are unchanged. Custom stack values carry their
actual typed registry identity and cannot be passed as a stock wire stack.
A reopened named stack resolves its ID in the new registry; an old in-memory
custom value cannot be written by a different registry, even with the same names.

The custom saved codec accepts the bounded existing custom_data compound (or its
supported SNBT string), numeric max-stack/damage/repair fields and the default
dispense behavior. It also accepts the existing pinned stock enchantment maps
(including nonempty and stored enchantments, levels 1..255), passive
custom/item names and lore, model identifiers, rarity and all four bounded
custom model data channels. Native `bind_item_views` merges shared components
into each declaration; the supported shared lore and rarity defaults are [] and
common respectively. Explicit declaration values override them. Each value uses
the existing item-independent stock persistent codec (not a surrogate stock
carrier, which would have the wrong defaults); unsupported or partial component
reads are refused. Supported definition defaults are normalized once per registry. Persistent patch additions/removals normalize
against those defaults with explicit removals and duplicate-key checks. It
retains the existing Java ordinary inventory's strict effective max-stack and
damageable-item guard; unsupported component codecs/defaults, reserved item
marker, unknown item, out-of-range slot/count or foreign ownership fail rather
than losing a saved item. This is a narrow persisted named-stack representation,
not the full native component codec or native lenient damaged-save recovery.

Validation: independent pre-extraction and new production stock owner JVM runs
with a fixed named root/field order give identical named NBT SHA-256
`207ccbaea7c2a106ac7cb1a26427a63da8bb5b5d723cff7dbe2d05658609409f`.
The detached typed owner's stock path writes the same bytes. An actual
`PlayerSaveFiles` gzip load/checkpoint/publish/reopen preserves previous-file
bytes, unrelated fields, ordinary/equipment stock, typed saved names and
components. Reordering custom declarations changes local IDs but not the
saved NBT; wrong registry and unsupported/invalid patch/slot cases refuse.
The production stock live inventory still rejects that mixed custom save.

Six existing regressions pass, including typed fields, cosmetic inventory,
stock crafting/bundle, gzip roots and prepared local slot. The existing
StockSavedEquipmentTest's old assertion that the ordinary owner refuses real
equipment fails identically on the pre-extraction baseline and the candidate
(the current stock owner already supports equipment); no behavior was changed
to satisfy that stale assertion. SavedPlayerPoseContinuityTest requires the
unavailable verified registry snapshot.

DeclaredPersistentComponentsTest adds physical named checkpoint/reopen through
the real PlayerSaveFiles holder with all eight decoded component types, canonical
default elision, explicit shared default removal, non-default override and
custom registry reorder. It refuses duplicate aliases, unknown enchantments,
invalid levels, partial maps, unsupported/interactive text and components,
oversized lore, invalid model values and the reserved client-carrier marker.
Stock save bytes retain the prior digest; twelve regressions (including 56
official stock clientbound bodies, 207,378 default lookups and the six native
stock literal text vectors) pass. These are bounded existing persistent-codec
and physical Java owner proofs, not a newly executed native custom-item fixture.

No custom stack stream codec/marker view, reverse client mapping, new guest
registration, inventory gameplay, typed entity lifecycle, ABI/permission changes
or live custom admission claimed.

## All twelve native shared item defaults

The explicitly bound named persistence lane now reads the missing
attack/interact animation, attribute-modifier list, break sound,
tooltip display and use effects codecs using the existing bounded
item-independent stock representation. Together with its previous
six, this covers all twelve `shared_components` after native
`extend_items` initializers and `bind_item_views`' shared overlay.
A declaration can override each shared value; explicit equal values
are elided and explicit removals of a present shared or own default
are retained. Eight additional existing saved codecs (unbreakable,
waxed, glint override, dye/base/dyed color, tooltip style and note
block sound) are available in the same explicit detached named-data
owner, never a live item effect, attribute application or wire stack.

The pinned `declared_shared_item_fixture.calx` actually loads vanilla's
verified registries, binds two native named item defaults in a local
fixture, and runs ordinary native `ItemCodecs.stack_reporting` on 19
values. The Java test compares the complete typed saved outputs twice
for every row, including all twelve shared additions/removals, own
defaults, non-default explicit values and canonical aliases. Actual
`PlayerSaveFiles` checkpoint/reopen writes nineteen named slots and
one stock slot, preserves the prior gzip bytes and unrelated root
fields, resolves new registry-local IDs on cold reorder and refuses
cross-holder/cross-registry writes. Twenty malformed/unsupported input
controls remain refused. Six stock/declared regression suites pass;
the previous fixed stock named NBT hash remains exact, and the stock
wire owner is unchanged. No custom component registration, arbitrary
registry lookup, live inventory authority or gameplay effect added.

## Bound named nested templates and saved recipe descriptors

The ordinary native persistent codecs for six item-template families
(`bundle_contents`, `container`, `charged_projectiles`,
`use_remainder`, `sulfur_cube_content`, `pot_decorations`) now use
a separate immutable saved-name projection in the explicit declared
item owner. A child can name any actual stock or admitted declared
item in this same registry. Native `ItemStackTemplate` differs from
a real stack: a bare name or count-one input becomes a named record
with no count, and its explicit patch/removals are kept even when
equal to or absent from that child's defaults. Only the outer
`ItemStack` applies its own defaults and effective stack bound.
No child default is expanded or materialized. Container templates
validate each supplied record (including earlier duplicates) and
emit the last valid value per slot in ascending slot order, as
native `fromSlots/asSlots` does. The two item-independent recipe-key
and seeded loot-table descriptors also persist in their native forms;
nothing executes or resolves a recipe or loot table.

Existing stock depth two, root-inclusive 64-node, 16-template list
and 256-slot container bounds remain enforced over the complete
detached tree. Unknown or air names, malformed child fields, duplicate
component aliases, invalid counts, unbound child codecs, reserved
carrier markers, unsupported own defaults and malformed recipe/loot
descriptors refuse the complete named record. Stock roots containing
custom children remain refused by the ordinary stock save and wire
owner; custom roots still cannot produce a stock live stack.

The pinned `declared_nested_templates_fixture.calx` loads actual
native registries, binds three local fixture declarations and runs
nineteen complete `ItemCodecs.stack_reporting` inputs, including
outer default elision, retained child patch and removals, bare and
count-one templates, count-99 templates independent of live stack
capacity, nested mixed names, all six families, ordered recipe keys
and signed seed descriptors. Java matches every canonical typed
result twice, writes nineteen actual named slots and one stock slot
through `PlayerSaveFiles`, preserves the prior gzip and unrelated
fields, then reopens a reordered registry without changing any
nested name or value. Twenty-six malformed/bounded/live controls
and the exact 64-node limit pass. Five nearby named/item tests and
the official 56-body stock wire suite are green. The legacy detached
StockContainerProjectionTest and StockBundleProjectionTest end at
their prior unsupported-vs-diagnostic assertions identically on the
predecessor and candidate (all earlier vectors in each still pass);
this slice changes no stock diagnostic or wire behavior.

## Bounded stock gameplay descriptors in the detached named codec

The existing stock item-independent saved parsers now bind thirty
additional persistent component types for the same explicit detached
named owner: cooldown, resistance, weapon metadata, attack range,
enchantability, repairability, piercing, villager food; tool,
equippable, mob visibility, blocking and kinetic metadata; consumption,
death-protection effects; minimum charge, stock damage/transformer
names and glider/intangible units; compost/cooking/brewing descriptors;
food, potions, potion-duration scale, stew effect list and ominous
amplifier; and passive stock can-break/can-place selectors.

This reuses the existing bounded validated stock descriptor
representations (including pinned holder/tag checks) rather than
creating a new game effect, new permission, live item or stock
client-stack mapping. No custom holder registration, arbitrary
predicate/NBT authority, typed world entity data or materialization
is introduced. Unknown stock references and unsupported component
shapes fail the whole named read. As native templates require, a child
patch retains its explicit equal/default-removal values without
applying any effect. Native stew duration leniency and potion hidden
stage removal are kept exactly in their existing persistent codecs.

`declared_stock_tuning_fixture.calx` loads the actual native registries,
binds two local named item defaults, and runs 31 native typed stack
results covering the thirty new codecs, explicit own defaults and
overrides, all five consumption effect descriptors, stock holder/tag
sets, template-carried data and default/empty forms. The Java owner
matches every result twice, writes 31 named physical slots and one
stock slot with `PlayerSaveFiles`, retains the previous gzip and
unrelated fields, and cold-rebinds reordered registry IDs without
changing saved metadata. Thirty-five malformed/unbound/refusal
controls pass. Eleven earlier focused suites pass including the
previous native template/shared fixtures, unchanged fixed stock NBT
digest, 207,378 stock defaults and all 56 official stock wire bodies.

The two legacy container/bundle diagnostic assertions noted above
are now corrected test-only: `stock_nested_item_diagnostics_fixture.calx`
executes the original native `rig.items.run_items_cached` JSON probe
for precisely those two cases. The exact error text, partial=true
and zero result blobs already matched Java. The test assertions now
require that complete native result (never accept a lossy success or
any bytes), and both full legacy suites pass all eight/seven existing
wire/NBT/hash vectors. No stock production diagnostic was changed.

## Complete registered stock persistent type inventory (bounded data)

The explicit detached named-item owner now binds every one of the
120 registered **persistent stock component types** in the pinned
native 26.4.1 registry. The three remaining registered component IDs,
`creative_slot_lock`, `additional_trade_cost` and
`map_post_processing`, are transient; both explicit additions and
removals are refused by saved data. This is type-name coverage of
the bounded existing stock representations, not a claim to accept
every valid value of each native codec.

The last 54 types comprise 31 pinned named stock appearance/color
families, plus 23 passive data families: display profile, lock,
saved bees, writable/written books, map ID and markers, firework
data, bucket data, block state, lodestone/debug state, trim/material/
instrument/banner/song descriptors, both sign sides, and typed
stock entity/block-entity metadata. The existing pinned registry
lists, item-independent codecs and size/shape/refusal limits are
reused. They do not create entities or blocks, gather account
information, read maps, resolve locks, play an instrument or effect,
evaluate predicates, alter registrations, or obtain live item
authority. Exact/simple stock lock predicates are retained with
known stock references; a nonempty partial predicate is refused.
The normal bounded typed stock world metadata restrictions remain
in place; rich arbitrary NBT and custom holder/component declarations
remain unsupported. The reserved client-carrier marker is explicitly
refused throughout the added typed metadata lane.

`declared_remaining_components_fixture.calx` executes the actual
native item codec against its registered data component inventory:
123 IDs, 120 successful persistent-type removals, and all three
exact native transient errors. It independently emits all 290 named
values from the 31 stock enum/registry appearance families and 29
saved values from the other 23 codecs. Java matches every positive
typed NBT result and its second read, checks the complete component
name set and every named stock appearance value against the pinned
Java catalog, and refuses all three transient types. All 439 native
positive row inputs (including the successful inventory removals)
are persisted in 14 real `PlayerSaveFiles` players with one ordinary
stock slot each: prior gzip backups, unrelated fields, canonical
named rows and cold reordered registry-local IDs are exact. Sixty-three
malformed/unknown controls and three native-valid broader values
(rich entity/BE data and nonempty partial locks) remain refused.
The 290 named values are exhaustive for these pinned stock families,
not inline or arbitrary custom holders.

This closes the registered-stock-type inventory for the explicitly
bound detached saved item owner only. The full #1746 native mod
server lifecycle, guest and custom component codecs, arbitrary
custom registry or holder data, plugin callbacks, custom stack wire
projection, live player/inventory admission, gameplay, and broader
value shapes remain separate unimplemented ownership boundaries.

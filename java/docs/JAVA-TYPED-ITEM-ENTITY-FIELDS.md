# Detached typed item and entity fields

Source: original Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/plugin/registries.calx` (`ItemDef`, `EntityDef`, `read_def`,
`extend_items`, `read_held`, `entity_template`, `flags_of`),
`src/world/callbacks.calx` (item callback names),
`src/registry/components.calx` (custom remainder and placing references),
and `src/world/entity_facts.calx` (all 163 stock template facts, copied
as a generated TSV in numeric type order).

The detached declaration reader preserves new CAL-2676 item fields:
positive optional use duration, crafting remainder, swing and block-break
flags, and the six callback bits. It normalizes default component names,
refuses duplicate canonical names and the reserved custom-data key, reads
compound SNBT custom data, and adds the native extension default components
(max-stack override, enchantments, repair cost, dispense behavior, and
damage for unstackable durable items). The stock display item must exist
and cannot be air. Custom item and entity IDs append independently to the
existing stock registries (1686 and 163 respectively); duplicates fail.

The entity reader preserves sync velocity, no-gravity, no-physics, held
offset, saved, solo-rider, attached, pickable, ignore-rider-moves and
pick-item fields, native numeric/boolean coercions, callback bits, dimensions
and tracking validation. The stock template ID, raw width, height, eye
height and serializer layout come from the pinned native table, validated
against the existing Java entity registry. Without `modded_clients`,
template dimensions must compare equal; a display requires a template.
An absent custom data list is accepted; a nonempty list is expressly
unsupported until the typed slot codecs and writer are bound.

Detached item lookup resolves known custom crafting remainder names, stock
display IDs, dispenser callback flags, explicit block-item overrides and
the default state of a placed block through the declared state codec. A
missing/unbound name produces no resolved ID. Pick-item lookup also uses
the same item registry.

Tests verify all 1686 stock item IDs, all 163 entity template records,
dimension-gate positive/negative cases, raw float and serializer aggregate
SHA-256 20b3066323247103213848e1769ac904c7d192ec30a44d8e7419ae388cc62aa9,
native declaration defaults/coercions/rejections, callback flags, and
references between admitted custom items, entities and declared states.
The template table comparison is source-backed Java, not a new native
server trial. Existing stock defaults, scalar/extended item packet,
plugin core/admission/item-use and crafting statistic tests pass. The
separate replay-ID test requires the optional registry snapshot and was
not run successfully in this overlay.

This explicitly does **not** enable typed live ABI admission, custom item
packet serialization, item-use or entity callbacks, custom entity synced
data codecs, actual entity movement, spawning, tracking, saves or picking,
or modded-client negotiation. It models the declaration and detached
reference boundary; those later runtime consumers must still be ported.
No performance or full-server parity claim.

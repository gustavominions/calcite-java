# Native ordinary passive armor criterion

Source: `src/server/network.calx::record_criteria` (ARMOR ID 1,
floor/saturating integer, between AIR and XP), `player_own_tick`,
`worn_in`, `respawned_player`; `src/world/attributes.calx::equip`,
`stack_modifiers`, `broken`, `Instance.recompute`, `Attributes.value`,
`Attributes.apply`, `PLAYER_ATTR_BASES_40`;
`src/world/entity_facts.calx` (armor range 0..30);
`src/world/item_defaults.calx` (stock material rows); and
`src/world/effects.calx` (stock effect modifier attributes).

The native default player armor base is zero, with range 0..30. Stock
head/chest/legs/feet armor amounts, respectively:

- leather 1/3/2/1
- copper 2/4/3/1
- chainmail 2/5/4/1
- iron 2/6/5/2
- diamond 3/8/6/3
- gold 2/5/3/1
- netherite 3/8/6/3
- turtle helmet 2 (head only)

Every pinned ordinary piece contributes one unique per-slot integer
ADD_VALUE modifier; wrong slots contribute zero. Those small exact
integers give the same result in the native operation hash-map order,
then the same range clamp/floor. Native equip excludes broken pieces
when damage reaches max_damage, unless unbreakable, which is also
checked from the actual typed stack.

The passive reader observes actual selected/worn slots of
`StockPlayInventoryOwner`, not a guessed equipment inventory or the
combat damage result. Immutable stack/patch identity caches each slot's
proof; unchanged equipment does not allocate a detached map, redo
modifiers, or traverse a hash order. The existing stock observer now
records armor in its native position, preserving unchanged/no-backfill,
ordered changed-only tracked score publication and durable staging.

Only absent/default-zero saved armor attribute base (including explicit
zero and empty modifiers), ordinary matching stock modifiers, no
enchanted/custom attribute components, and no body/saddle gear are
admitted. Unmodeled saved nonzero/permanent attribute rows and
unsupported equipment are refused rather than approximated. The
refusal latches on that same actual body: native remove/replace history
could otherwise make a later apparently plain equipment projection
wrong. A replaced actual status body resets proof, as native respawn
constructs new recorded criteria. Other passive fields continue; no
new plugin/recording/supervised restart behavior, privileges, recipient
or generic attribute owner, and no change to combat/inventory mutations.
The actual accepted owner-turn projection still does not assert full
native doTick packet/equipment-phase ordering.

`StockPassiveArmorOwnerTest`: 4,782 actual stock inventory comparisons
(4,608 combinations of all seven materials/turtle/empty, 174 actual
wrong-slot placements), repeated immutable equipment cuts, real
wear-before-read break, max-damage/unbreakable cases, unknown custom/
enchanted/body/saved base controls, late objective creation and no
backfill, armor before XP, refused-history latch and real new body,
denied-write rollback/retry and real cold reopen. Nine exact
source-transcribed SetScore bodies, SHA-256
`b72e894960b275f0e014c015cd10dabad41b44e7734f71880079b27ad6e58924`,
14 exact current-byte physical journal records including setup.

The actual ticketed `StockPassiveScoreCriteriaTcpTest` now seeds
diamond full gear (20) and mixed golden helmet/iron boots (4) in two
ordinary real saved inventory owners. Eighteen exact raw passive
score bodies in native criterion order, including the same already
admitted peer audience, two exact physical scoreboard cuts, no repeats
during idle turns, hidden health and armor values after cold reopen.
These are real stock owner/source-derived comparisons, not official
clients, a freshly built native process, arbitrary attribute/enchanted
gear parity or complete #1787.

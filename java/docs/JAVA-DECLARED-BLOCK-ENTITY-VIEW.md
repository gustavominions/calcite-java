# typed block entity recipient FULL owner

CAL-2676 native `plugin/registries.calx::view_of` derives each custom block entity
type's stock representation from the actual block declarations that reference its
`block_entity` name, combining the stock type of every approved shown state. The
type declaration's own `blocks` list is distinct from those actual references.
A mixed, unreferenced or non-block-entity representation has no stock type.
The saved-world FULL owner (`server/level.calx::infos` and
`world/block_entity_updates.calx::block_entity_infos`) sends only custom types with
`sync` enabled; the update tag comes from their saved data or explicit client view.

- The detached block declaration compiler retains named `block_entity` references.
  Typed block-entity definitions bind names, declared allowed blocks, ticks and sync
  in registry order. The recipient view derives the actual owners from the block
  reference map, not from supplied type allowed-block lists, and still requires
  existing approved state representations.
- The existing configured client FULL reader omits known unsynced custom types
  before encoding their tag. Unknown custom types retain the existing refusal;
  mixed/unshown and unreferenced types retain the existing projection omission.
  Manual previously-approved type rows retain sync=true by default. Explicit
  stock permutations are still connection-local.
- The retained tick flag and allowed-block metadata are not live behavior.
  Native live block-entity creation, ticker dispatch, callback/sync update source,
  per-state placement effects and admission are not implemented by this slice.
  The passive delta projector keeps its existing behavior for an explicitly
  supplied packet; native ordinary unsynced changes don't emit that packet at all.

Validation: five declarations in exact custom entity order, deliberate differences
between allowed-block lists and actual associations, defaults and numeric bools,
unknown and malformed declarations, same-sized reordered registry refusal, native
mixed/nonentity/unreferenced omission and known unsynced exclusion. A physical
Anvil FULL with six stored block entities produces precisely two recipient entries
for each of two stock views, with client tag replacement and stock permutation;
all stored named states and NBT remain unchanged. Eight existing regressions pass,
including native FULL/deltas, custom update-tag branches, typed feature/storage,
block type configuration/writers and native generation entity save ordering.
No new guest ABI, registration permissions, active custom world or performance claim.

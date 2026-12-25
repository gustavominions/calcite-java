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

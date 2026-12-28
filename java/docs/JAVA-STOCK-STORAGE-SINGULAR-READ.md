# Command storage, singleton reads without retaining unrelated matches (#1788)

Native `b5778093ee09d079829d4fcfbd51837b30e50298` changes `src/nbt/path.calx`
`NbtPath::look` / `Search` to traverse the actual stored tags, count what is
found, and retain terminal values only for a reader that needs them.
The existing Java path owner already implements count-only/all-value search
and immutable staged edits. Its actual singular callers (storage `data get`,
existing player `data get`, function arguments, and numeric storage lens)
were materializing every matching value even though they only use a result
when **exactly one** is found. The additional Java singular retention mode
keeps the one possible logical tag and full cardinality, including the
native failure depth. Unfiltered terminal list/primitive-array nodes count
directly and only unwrap/box when the one value can be returned. Patterned
and deeper searches still perform the entire existing traversal and match
work checks, even after two matches. All-value edit sources and count-only
conditions preserve their paths; there is no mutation/rollback, version
stamp, cache authority, parser, permission, selector or journal change.

`StockStorageSingularPathTest`: 6,200 paired all/singular cardinalities and
logical values, root/object filters, negative indices, primitive arrays,
heterogeneous and literal empty-key wrappers, multi-parent paths, missing
prefixes. A repeated nested pattern deliberately exceeds the existing
1,000,000-match budget **after** early successes; full and singular modes
both refuse, including the numeric lens. No early traversal bypass.

`StockStorageSingularOwnerTest`: actual bound saved-data owner, a physical
65,536-cell integer array, singleton/empty arrays and compound rows.
Baseline and candidate both match 23 raw command packets against the
same-JVM full-path reference, 8 scalar reads, 6 storage macro reads,
4 existing player read packets and read permission/argument controls, and
one durable all-source append (all three source values preserved). Reads
leave physical namespace/journal unchanged; the single edit is present
on cold reopen. The raw file SHA-256 is
`602af9070b7f8a262a9edc4e9b2c5cb0d45148b8738d17eff65d2d6680102eab`
in both variants across fresh JVMs. The established `Map.of` error-wrapper
compound field order varies between JVMs even in the baseline; the test
requires exact raw packets against the full reference in **each** JVM,
then additionally hashes packets normalized only by recursively sorted
compound keys across processes:
`579415ebdda11aa341f3a8a3b4d387a9a2feebc493e0190ecb5e140a4262a0b8`.
The normalized hash is not a claim about independent JVM raw compound
key ordering. Existing native edit/path fixtures, actual selected loot
lens, namespace stamp/cache ownership, primitive and mixed lists, storage
string/pretty/copy/conditions/store/suggestions and cold/durability
regressions all passed.

## Separate A/B on actual existing numeric storage owner

Direct `StockDataCommands.storageNumber` through the actual committed
namespace reader, 65,536 integer-cell wildcard, exactly 100 reads after 40
warmup reads, no cached scalar, JDK 21 Linux, CPU 8, one active processor,
300 MiB heap, five independent A/B JVMs each. Both return empty with checksum
-100. The measured thread allocation excludes physical setup/boot.

| | all-value baseline | singular candidate |
|---|---:|---:|
| allocation bytes (each run) | 190,504,000 | 237,600 |
| median wall ms | 201.129 | 2.464 |
| wall range ms | 56.814–323.936 | 0.536–3.802 |

Scoped allocations fall 99.875%. The wall median is 81.6x smaller, with
substantial shared-machine timing dispersion; this is the deliberately
large wildcard failing a singleton check, not a server/TPS claim. The
previous stamp-lens 32,768-cell/40-turn A/B also now measures
95,040/93,120/93,120/95,040 bytes, so its old 10x allocation-ratio assertion
is obsolete. The semantic test still requires exactly 80 direct traversals
versus zero re-traversals on the unchanged cached stamp; stamps and durable
image receipt behavior remain tested.

Native arbitrary live regional lends, function entity selectors outside the
existing stock owner, and failing command partial in-place publication
remain separate unsupported semantics. No transactional fence was weakened.

# Native #1790 suggestion accumulator in the existing production routes

`command/dispatcher.calx::create/merge/as_hash_set/compare_shown` now has
its full changed collection behavior in the supported Java dispatcher:
UTF-16 widening before dedup (the number survives only its unchanged
range), exact identity including a bare translated tooltip's key and an
integer discriminator, Java-compatible tooltip/choice spread hashes,
first submission and default .75-capacity bucket order. Native merge's
intermediate hash set precedes the second creation/widening. A split
surrogate in a UTF-16 slice becomes the native `?`, not an invalid Unicode
scalar. Homogeneous ordering folds every distinct key once and sorts
stably; the mixed numeric/text comparator is nontransitive and retains
native step-by-step insertion. The exact modeled bucket/index sort uses a
stable counting scatter. Compact BMP text comparison is safe only where
both folded strings have no supplementary scalar; the other path uses
scalar ordering, not Java's raw UTF-16 ordering.

The existing single-range, plain text wire provider specializes the same
operation: deduplicate first, compute folded text and bucket once, stable
sort by folded text then bucket; a shared bucket retains submission order.
This is precisely homogeneous create's result and avoids constructing an
extra generic suggestion object/list for each plain wire option. Stock
response cap 1000 is after full ordering/dedup. Existing stat/objective,
trigger, recipe, team, stopwatch, game-rule, time and scalar named routes
retain their prior command authority and supplier scopes. The already
bounded guest output parser now uses this same plain accumulator after its
existing raw 256-option, size, authorization and UTF-16 `from` limits. No
new plugin endpoint or command is selected. Canonical sorted lowercase
resource suppliers can retain their equivalent preordered path; numeric
block properties retain their native integer order. Existing stock tick
literal/argument merges use the generic collector.

The generic accumulator now preserves the native simple tooltip identity
and range/hash, but unrelated generic selector/registry tooltip producers
and their wire projection, the full native combined plugin/stock command
tree and tab_complete event are **not** enabled here. The current guest
route already only owns disjoint authorized registered arguments, not a
new cross-tree merge or a changed permission. Those broader projection
and ABI gaps remain tracked independently of the #1790 collection change.

## Evidence

* Historical exact native `suggestion_ties_fixture` values, including
  2,667 choices and their full merge, mixed numbers, Unicode, range and
  capped-response hashes (`StockSuggestionOrderTest`), remain unchanged.
* `StockSuggestionAccumulatorTest`: 1,082 independent source-derived
  create/merge/plain response cases, 43,748 complete choice rows incl
  bare tooltip identity/hash, mixed insertion, split surrogate widening,
  load thresholds and intentionally colliding synthetic hashes.
* Actual locked saved `StockLargeSuggestionOwnerTest`: 2,673 persisted
  objectives, 18 exact response packets / 12,006 choices, cap1000,
  levels0–1 refused, levels2–4 correct, physical bytes/mtime unchanged and
  cold reopen identical. SHA-256 `73a433fd10cc9aa5c171d583cc5ac46113d9e65b42fcdf8faf92b3a7ff411ec6`.
* Actual encrypted local `StockPluginSuggestionsTcpTest` after the separate
  pre-Play census guard: two local clients and twelve requests (including
  two new Unicode scalar/UTF-16 split-surrogate replies), old guest fail
  and authorization/loan controls, request boundaries and healthy saves.
  Old guest output parser independently fails the supplementary/BMP order
  `[b, 𐐀, 😀, U+E000]` versus native `[b, U+E000, 𐐀, 😀]`; new route passes.
* Historical exact native regressions also pass: scalar39, named47,
  materials45, target40, slots36, scoreboard70 and holder84, tick55,
  rules52, teams61, trigger owner lifecycle and real stock recipe bundle.
  New source-derived fixtures do not claim freshly rebuilt Calx binaries.

## Scoped same-input Java collector measurement

`StockSuggestionOrderBench` is an optional source-compatible A/B harness,
not a timing assertion. Same 3,000 submitted native fixture choices,
2,667 distinct before cap1000, JDK21, `ActiveProcessorCount=2`, Xmx300m,
150 warmup +100 measured calls per JVM, unprofiled A/B/B/A. The final
plain-provider specialization produced these fork medians:

| Old A | New B | New B | Old A |
|---:|---:|---:|---:|
| 2.101 ms | 0.886 ms | 0.951 ms | 1.892 ms |
| 1,509,400 B | 300,200 B | 300,200 B | 1,509,400 B |

The four complete capped wire hashes matched exactly:
`a4110cf70aaaeffe0f725cd1266548ace402cbd2db87b315a92cbf4326ed8478`.
This is a scoped ~2.17x median and 80.1% less per-call thread allocation,
not a Calx comparative speed measurement or whole-server TPS claim.

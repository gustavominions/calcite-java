# In-place stock resident counts (#1789)

Native `0a957126`, `src/server/network.calx::condition_count` and
`src/world/entities.calx::count_accessible_kind` count live item rows
without projecting them, while `passed_over` performs the type/tag
prefilter against an existing body. The Java stock owner's already
admitted plain item and pig conditions now use their existing physical
indexes instead of reading every unmatched entity or rebuilding the
same immutable saved tag membership for every command.

- Item counts reuse the owner-thread column index and scan the smaller
  column cut. Each candidate still checks `removed`, even during a turn.
- All admitted pigs are ageable and already indexed by their species and
  section. Count through those rows or fall back to the owner map when
  its size is smaller than the section table. Position/accessibility and
  `Health>0` remain live checks. No new movement index or counter needs
  to be maintained.
- Pig tags are lazily validated for that immutable saved root and read
  in place. Duplicate/empty/inverted membership is unchanged. A malformed
  or over-limit list remains uncertain for **every** tagged query; a
  plain untagged query can still count the alive body. Query tag/inversion
  parsing is hoisted out of the per-body scan. A future mutable native
  tag owner must retire or update this private derived membership.

These are the existing exact condition routes only. Opaque, missing,
withdrawn or nested owner cuts still refuse the whole count and never
allow an uncertain `unless`. Command grammar, privilege, recipients,
other entity types, new tickets, saved bytes and general native selector
order are unchanged. No generic selection, falling-block fast count,
custom entity projection or native hidden visibility is newly implemented.

`StockAccessibleItemCountTest` reads 2,564 item rows, 640 pig rows and
512 nonmatching cow rows from real Anvil sidecars, tests four cuts and
nine independently calculated source tag predicates on two cold owners,
withdraws/re-admits the East owner and verifies unchanged physical rows.
It retains the real two-level terminal/redirected command, permission,
partial/full pickup, lethal-hit Alive and opaque/rider controls, and now
also checks repeated malformed/1,025-tag refusal and a physical item and
pig seam crossing with cold reentry. No new generation or dirty rows are
caused by queries.

Optional `StockAccessibleItemCountTest --benchmark-index`: same fixture,
JDK 21 `ActiveProcessorCount=2 -Xmx400m`, A/B/B/A separate JVMs, 150
warmup and 100 measured batches of 30 read-query pairs, each mixing narrow
and full cuts, no profiler or elapsed-time acceptance assertion. Baseline
medians 1.756/1.906 ms per batch; candidate 0.752/1.038 ms (2.05x on
averaged medians); 124,504/124,503 allocated bytes per pair versus
224/232 (-99.8%). All runs returned the same independently checked
13,880,000 total count checksum. This is a scoped Java A/B on the proven
stock condition path, not a Calx timing comparison or server TPS result.
#1789 remains partial pending the complete native selector owner.

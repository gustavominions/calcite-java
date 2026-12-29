# Owner-confined stock timer index

Native `world/scheduled.calx` at `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (source SHA-256 `16d317ec9d57b3c47e317498371eeb96139e84275b94f92bb5d4ef26f3f8cf44`, compiler `d41d6e119a66`) uses an ordered physical timer heap and a separate name/time table. Its overdue behavior is intentional: `next_due(now)` removes the **current** time from the name table, not the delivered event's own time. A stale table key, or a physical event whose key disappeared, can therefore exist. A callback can reinsert that key, producing two physical timers with the same name and time. `remove` counts table keys but removes every physical event matching those keys; sorting ties uses unsigned insertion order. A tombstone keyed only by name/time would silently break these cases.

The existing Java owner now holds indexed heap entries and an intrusive list of physical entries per name, beside that same separate table. Clear/replace does not traverse or rebuild unrelated queue rows; it removes only matching physical entries, without retained tombstones. Heap positions are updated on every move. Overdue name rows retire only when both table and physical list are empty. Saved ordering, callback ownership, permission, dirty flag, partial parsing, rescue admission and publication have not changed.

The direct native fixture `stock_schedule_index_fixture.calx` calls actual `ScheduledEvents` methods. Native TSV SHA-256 `2016931c11234e915ec7b26f8158985c325aa7f3b2c18e4f73fdc09b57f7639b`: 453 operation rows, 18 full logical packed snapshots, 229 due references, duplicate suppression, ties, negative/signed-extreme times, overdue stale keys, reentrant duplicates and clear. `StockScheduleIndexOwnerTest` passed unchanged on both Java implementations, including actual op2 `StockFunctionCommands`, 67→64 physical queue rows, 4 ordered actual stock function storage effects, two exact schedule journal images and cold reopen. Physical SHA-256 first `4fc6c18ba6e18eaaeb56f3e05ac324f80dc31dc163cc47f9a674de94ef71e6fb`, final `bb3d823863cecd39b2ae17df5904942a6d8597fc1bc2ab03220bc407e9919074`, storage `e70226a84af4745403890381ff85202ef40b0327e7969891a96b88b7acf74e1e`. The tests also preserved the non-op control. Four focused existing regressions passed: partial schedule codec/cold recovery, function suggestion and physical scheduled callback owner, timed schedule recovery including 23 refusals, ServerFunctionsTest. This is an exact native direct queue witness and Java physical A/B, not a full live native-server parity claim.

## Scoped benchmark

`tools/benchmarks/scheduled_function_index/ScheduledFunctionIndexBench.java` calls the real production queue. Independent alternating A/B JDK21 forks (3 each, 3 warm and 3 measured rounds/fork), affinity CPU6, `-Xms128m -Xmx512m -XX:ActiveProcessorCount=1`. Medians of nine samples per version; time excludes pack hashing. Workload is 16,384 individually named pending timers, 4,096 selective remove/reschedule operations, due drain, and independent 8,192-event shared-name clear. The raw samples are in `samples.tsv`.

| Phase | Previous CPU ms | Indexed CPU ms | Previous wall ms | Indexed wall ms | Previous allocated bytes | Indexed allocated bytes |
|---|---:|---:|---:|---:|---:|---:|
| Initial admission | 3.7571 | 3.2129 | 7.1848 | 6.4422 | 4,955,504 | 5,496,328 |
| Selective replace | 926.1213 | 2.7724 | 975.2529 | 7.2324 | 5,661,728 | 1,245,224 |
| Due drain | 13.8452 | 6.3218 | 20.7672 | 8.9513 | 393,256 | 393,256 |
| Shared-name clear | 1.0279 | 0.7644 | 1.0439 | 0.7638 | 198,736 | 40 |

Selective replacement is 334.1× CPU / 134.8× wall in this deliberately large active queue, 78.0% less allocation; initial admission allocates 10.9% more for the physical index. All packed hashes and ordered drain checksums match across A/B. No general TPS, worldgen or Calx/Java elapsed claim follows from this isolated queue benchmark.

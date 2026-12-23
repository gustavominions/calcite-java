# bounded chunk admission ordering

The owner still accepts completed FULL work before new work. For few free
slots and an unordered list, heapify current candidates and poll in the
same total order (player distance, loading level, registration order).
If the list is already ordered, no sort is needed. Failed attempts do not
spend a slot; continue until the same number of successes or exhaustion.

360 synthetic traces match full stable sorting, including ties, zero
slots, reverse order, and all-failure cases. The stock withdrawal, halo,
readiness and player view tests passed on the same classes.

JDK 21, Linux pinned CPU 2, 200 warmups, 250 rounds per fork, three
alternated forks per variant; each round copies the candidate list and
admits eight successful candidates. Exact trace checksums agree.

| candidates | input | original CPU ms | new CPU ms |
|---:|---|---:|---:|
| 1,000 | unordered | 38.479 | 3.113 |
| 1,000 | ordered | 6.112 | 1.665 |
| 10,000 | unordered | 526.858 | 23.402 |
| 10,000 | ordered | 41.051 | 10.893 |

These are ranking/admission microbenchmark figures, not chunk generation
throughput or server TPS. Run with the same compiled production classes:
`javac -cp "$CP" -d "$BENCH" ChunkAdmissionBench.java`, then
`java -cp "$BENCH:$CP" calcite.runtime.ChunkAdmissionBench false 10000 250 8 false`
and repeat with the first argument true.

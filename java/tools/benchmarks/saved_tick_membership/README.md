# Parked saved tick membership

The native `world/ticks.calx` at reference 3184491e defers indexing saved
tick positions until the first mutation or unpack. The Java path now does the
same, including a read-only scan for membership before the index exists.

Compile this driver against either build and run with that build's classes.
The workload registers 1,000 non-ticking chunks with 64 saved ticks each,
looks up one saved position per chunk, then unloads them without unpacking.
Every returned list is compared to the original, including order and delay.

Local JDK 21, CPU 8, 256 MiB initial/max heap, five warmups and eight
measurements per fork; three forks per variant, A/B/B/A/A/B. No profiler.

| Variant | Median elapsed | Median thread allocation | Digest |
| --- | ---: | ---: | --- |
| eager (72ac6d33) | 11.215 ms | 6,310,968 B | e762b8fb2e201b80 |
| lazy | 7.436 ms | 1,631,708 B | e762b8fb2e201b80 |

Allocation is 74.1% lower in this workload. Timing is noisy, with
overlapping individual measurements, so this is not a server tick-rate
claim. Repeated membership queries before unpack now scan the saved list;
the tradeoff is specifically for parked chunks, not active tick scheduling.

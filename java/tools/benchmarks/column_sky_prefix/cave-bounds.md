# omit work under exact stock cave bounds

Only the pinned unblended ordinary terrain owner admits these bounds.
The old blend cannot change the deep cave branch or its saturated
terrain-dependent term when the finite prefix is strictly greater than
4.36. Use the same cave computation at a representative positive
terrain value; the raw old blend API retains its original evaluator.

For shallow caves, the actual thickness supplies a lower bound on the
spaghetti contribution. If the current minimum is strictly below this
bound, the omitted noise arms cannot change it. Ties use the original
path, preserving signed zeros and all rounding. The generic sampler and
custom paths remain unchanged.

The pinned amplified+overworld pair admitted 971 old-noise omissions
and 4,026 shallow spaghetti omissions. 61,440 independent raw graph
values for each proof, 50,610 threshold values, 560 column witnesses
and all 83 sealed terrain cases matched exactly.

Calx 3184491e, JDK 21, CPU 8, f53 reference against the combined two
cave proofs and column material cut. Median adapter round-trip ms:

| warmup/rounds/forks | f53 | candidate | Calx |
|---|---:|---:|---:|
| 150/60/3 | 22.284 | 21.026 | 10.982 |
| 300/100/3 | 21.516 | 19.739 | 11.142 |

The longer run's p95 was 41.391 versus 43.083 ms and p99 was
59.893 versus 108.528 ms. Tail latency and CPU are not claimed
to improve consistently. These are exact terrain adapter workloads,
not server TPS or an assertion of a complete feature port.

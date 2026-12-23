# stock inventory hot path

This benchmark exercises the production container-zero inventory, not a standalone
codec. Eight local stock owners are seeded with 36 ordinary valid slots (blocks,
materials, food, damaged tools, a potion, and fireworks). Each pair is a correctly
predicted pickup and return through the branch's production click ingress. Every
16 pairs an owner makes a complete content packet. Final content and every original
slot are checked; properly predicted pairs must emit zero correction packets.
Input generation and warmup are outside measurement. No actual network or TPS
is measured. The selected slots vary by owner across the prepared inventories.

## candidate

A: reuse a private enum lookup array rather than cloning it on each input.
B: avoid the component round trip and empty patch collections for patchless stock
stacks, after the original count, registry and patch-limit checks. The structured
component route is unchanged. C combines A and B.

A separate profile (JFR profile settings, 150,000 pairs x3) on java-port found
allocation samples attributed to input enum values (~1.14 GB weighted),
stock stack reads (~596 MB), hashed-stack construction (~498 MB),
normalization (~248 MB) and normalized hashing (~75 MB). These are
weighted sampling estimates, not directly measured bytes. The timing below
does not enable the profiler.

## evidence

Linux, logical CPU 5; Microsoft OpenJDK 21.0.13.1+2-LTS,
`-ea -Xms256m -Xmx512m`. Two JVMs per variant, four 400,000-pair measured rounds
per JVM, a 200,000-pair warmup per JVM.
Allocations are current-thread bytes via ThreadMXBean; medians are across all eight
rounds. All 48 measured outputs yielded exactly 25,008 packets and 5,151,648
body bytes with framed-output SHA-256
`dfe29dcfb2be5db07c385ae0731e720655b4123ec8ef907e54b9679983cdd2a4`.
An independent 8,192-pair trace has 520 packet bodies (107,120 body bytes)
with big-endian 4-byte length prefixes. All six traces compared byte-for-byte
and have SHA-256 `b9aec453ac5d2facbf6a8d1989f57f5d1c690f6ac9ccd4da80d937415e626c88`.
The stock item regression checks 3,370 valid built-in non-air item/count rows
(count 1 and declared maximum) against exact wire, saved NBT and visible hashes.

### java-port

Source baseline 05817dcc0b6fd91c43535ffda4d5113cc58efd0e. Original versions of the three changed source files were recompiled and matched the baseline class bytes. Sequence base/A/B/C/C/B/A/base.

| variant | median ms | min–max ms | allocated B/pair median | range B/pair |
|---|---:|---:|---:|---:|
| base | 1102.87 | 912.56–1220.98 | 7662.0 | 7415.1–7908.9 |
| a | 1051.67 | 969.17–1294.44 | 7164.9 | 7140.9–7188.9 |
| b | 993.41 | 863.88–1221.11 | 6038.9 | 5997.4–6080.4 |
| c | 932.25 | 847.42–1053.04 | 5312.4 | 5312.4–5312.4 |

Raw round times (ms), first fork / second fork:

- base: 1124.426, 1220.981, 1081.315, 1037.728 / 1218.550, 948.696, 1148.258, 912.559; allocation 7908.9, 7415.1 B/pair
- a: 1079.961, 1047.750, 969.175, 1005.170 / 1055.594, 1294.439, 1015.144, 1103.262; allocation 7140.9, 7188.9 B/pair
- b: 1055.546, 942.017, 909.312, 863.875 / 1009.798, 1221.108, 977.025, 1106.406; allocation 6080.4, 5997.4 B/pair
- c: 939.831, 847.423, 888.475, 1033.844 / 933.573, 1053.036, 930.923, 927.767; allocation 5312.4, 5312.4 B/pair

Combined median time -15.47% (1.183x scoped throughput), allocated bytes -30.67%. The time ranges overlap; the allocation decrease is consistent across forks.

### perf-hot-paths

Separate source snapshot e0d63994; native branch has an older ingress entry point. Same valid workload through its existing container-zero owner/ingress; only that call spelling differs in the benchmark. Original changed classes recompiled and matched the baseline bytes. Sequence base/C/C/base.

| variant | median ms | min–max ms | allocated B/pair median | range B/pair |
|---|---:|---:|---:|---:|
| base | 1059.44 | 916.74–1169.82 | 7430.6 | 7377.9–7483.3 |
| candidate | 892.01 | 786.77–1200.61 | 4936.7 | 4936.7–4936.7 |

Raw round times (ms), first fork / second fork:

- base: 1169.822, 1081.852, 1081.239, 926.127 / 1050.615, 957.330, 1068.256, 916.740; allocation 7483.3, 7377.9 B/pair
- candidate: 1200.608, 788.091, 957.745, 786.766 / 1084.327, 796.662, 1082.126, 826.268; allocation 4936.7, 4936.7 B/pair

Combined median time -15.80% (1.188x scoped throughput), allocated bytes -33.56%. Time ranges overlap; this reports a scoped measured result, not a whole server speed claim. Both branch comparisons are within their own source/tree, not comparisons between branches.


## reproduction

Build baseline and candidate production classes from the respective branch in
separate directories using the same compiler/JDK. Set BASE and CAND to those
class directories, and use this branch's benchmark source. If building with a
class-only compiler call, include the normal production resources on the classpath.

```sh
javac -cp "$BASE" -d /tmp/stock-inventory-bench java/tools/benchmarks/stock_inventory/StockInventoryBench.java
for variant in "$BASE" "$CAND" "$CAND" "$BASE"; do
  taskset -c 5 java -ea -Xms256m -Xmx512m -cp "/tmp/stock-inventory-bench:$variant" calcite.runtime.StockInventoryBench 400000 4
done
taskset -c 5 java -ea -Xms256m -Xmx512m -cp "/tmp/stock-inventory-bench:$BASE" calcite.runtime.StockInventoryBench --trace /tmp/stock-base.trace
taskset -c 5 java -ea -Xms256m -Xmx512m -cp "/tmp/stock-inventory-bench:$CAND" calcite.runtime.StockInventoryBench --trace /tmp/stock-cand.trace
cmp /tmp/stock-base.trace /tmp/stock-cand.trace
```

Profile only the reference in a separate run with
`-XX:StartFlightRecording=filename=/tmp/stock-inventory.jfr,settings=profile,dumponexit=true`.
No changes to admission, component acceptance, menu prediction meaning, stack
bounds, or item identity are intended.

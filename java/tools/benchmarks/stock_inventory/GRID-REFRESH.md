# grid-only crafting refresh

Follow-up to the stock inventory and empty hashed snapshot optimizations.
The combined first candidate's JFR had ~221 MB weighted allocation attributed to
PlayerCrafting.snapshot and 15 execution samples. The existing full menu
snapshot is required when taking a result: inventory transfers, remainders,
receipts and actual resulting slot changes use it. Preview matching only uses
the 2x2 or 3x3 grid. Read those cells in their existing order, lazily making a
small snapshot only if a nonempty cell exists. Do not alter the actual result
take transaction, recipe order, matching, owner scope or refresh/replace rule.

Same ordinary production inventory owner benchmark, now with an additional
`--active-grid` variant. The active variant keeps two oak logs in the crafting
grid and verifies that the four-plank preview and original two logs remain
unchanged after the measured ordinary pickup/return pairs. The empty variant
retains the previously measured workload. Actual stock personal and table
hotbar swaps exercise a late occupied cell (slot 4 or 9), result generation and
clearing against both reference and candidate. Existing stock craft and menu
regressions also run separately.

Both branches separately compare D (previous empty-hash candidate) against E,
which adds only this production refresh change. CPU 5, Microsoft OpenJDK
21.0.13.1+2-LTS, `-ea -Xms256m -Xmx512m`, no profiler during measurement.
Each workload separately runs ABBA with two forks/variant, four 400,000-pair
measured rounds per JVM after 200,000-pair warmup.

Every timed output in each workload matched all its reference and candidate
versions, 25,008 packets each. Empty-grid outputs have 5,151,648 body bytes
and framed-output SHA-256
`dfe29dcfb2be5db07c385ae0731e720655b4123ec8ef907e54b9679983cdd2a4`.
Active-grid outputs have 5,326,704 body bytes and SHA-256
`421ddcb3d147ca3464f32a8fa70397dceb873740dc71fa9ef21cf0de6bdc9d4c`.

The eight separate traces contain 520 packet bodies each, and are byte-identical
within each workload across both branches. Empty-grid trace: 107,120 body bytes,
framed trace SHA-256
`b9aec453ac5d2facbf6a8d1989f57f5d1c690f6ac9ccd4da80d937415e626c88`.
Active-grid trace: 110,760 body bytes, SHA-256
`3708ba9ed35eec9694cd054e4c626411034aaeb45ef13d6f32907f16ddc3263e`.

## java-port 05817dcc + C/D

### empty grid

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| D | 903.867 | 808.075–959.998 | 4107.20 | 4075.2–4139.2 |
| E | 756.572 | 698.815–1145.200 | 3655.60 | 3620.8–3690.6 |

Raw times (ms), first fork / second fork:

- D: 932.012, 898.753, 808.075, 959.427 / 907.945, 889.481, 899.788, 959.998; allocation 4139.2 / 4075.2 B/pair.
- E: 993.651, 908.928, 734.963, 714.829 / 1145.200, 778.180, 729.152, 698.815; allocation 3690.6 / 3621.0 B/pair.

Additional allocation reduction 11.00%; median elapsed-time reduction 16.30%. Elapsed-time ranges overlap. These are scoped observations, not server TPS.

### active grid

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| D | 955.475 | 832.393–1140.654 | 4255.75 | 4247.8–4263.7 |
| E | 833.730 | 776.104–1339.649 | 3943.70 | 3943.7–3943.7 |

Raw times (ms), first fork / second fork:

- D: 1032.794, 973.041, 860.828, 939.499 / 1140.654, 860.572, 832.393, 971.451; allocation 4247.8 / 4263.7 B/pair.
- E: 857.512, 1339.649, 776.104, 804.322 / 968.313, 913.284, 785.615, 809.949; allocation 3943.7 / 3943.7 B/pair.

Additional allocation reduction 7.33%; median elapsed-time reduction 12.74%. Elapsed-time ranges overlap. These are scoped observations, not server TPS.

## perf-hot-paths e0d63994 + C/D

### empty grid

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| D | 931.170 | 862.873–1144.030 | 4146.35 | 4139.2–4153.5 |
| E | 667.516 | 589.042–1117.309 | 3529.00 | 3242.3–3815.7 |

Raw times (ms), first fork / second fork:

- D: 1144.030, 876.106, 948.220, 1008.908 / 922.714, 939.627, 862.873, 913.812; allocation 4139.2 / 4153.5 B/pair.
- E: 1117.309, 831.443, 668.502, 603.757 / 666.530, 716.695, 589.042, 663.813; allocation 3815.7 / 3242.3 B/pair.

Additional allocation reduction 14.89%; median elapsed-time reduction 28.31%. Elapsed-time ranges overlap. These are scoped observations, not server TPS.

### active grid

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| D | 879.330 | 723.848–1023.529 | 4057.35 | 4030.0–4084.7 |
| E | 754.554 | 655.330–976.283 | 3619.00 | 3537.3–3700.7 |

Raw times (ms), first fork / second fork:

- D: 886.564, 974.287, 777.641, 1023.529 / 1007.995, 731.189, 872.096, 723.848; allocation 4030.0 / 4084.7 B/pair.
- E: 754.980, 754.129, 655.330, 675.048 / 976.283, 766.237, 873.629, 682.890; allocation 3700.7 / 3537.3 B/pair.

Additional allocation reduction 10.80%; median elapsed-time reduction 14.19%. Elapsed-time ranges overlap. These are scoped observations, not server TPS.

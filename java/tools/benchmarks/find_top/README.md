# find top

Bring the source-backed stock FindTop column program from java-port to the
performance branch. Pure X/Z inputs are evaluated once per column, Y-dependent
nodes retain their exact operations and descending search. Unknown graphs and
blended contexts keep the original evaluator.

44,982 raw density comparisons passed across Overworld, Amplified and Large
Biomes. All 83 sealed terrain adapter cases passed against Calx 3184491e.

Two terrain-case persistent adapter A/B: pinned CPU, JDK21, 512 MiB heap,
30 warm sweeps, 60 timed sweeps, 3 alternating forks each, sealed hashes
checked before and after. CPU median 59.833 → 51.833 ms (-13.37%).
Wall median 60.510 → 52.019 ms (-14.03%). Raw observations in cpu-ab.json
(base = stock column candidate now published as 41881409; n0 = FindTop).
No server TPS conclusion.

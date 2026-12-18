# Java player statistics

The 26.4.1 Java port implements the base-game statistic registry names and stream IDs,
current counters and checked award/reset operations, the scoreboard award/reset queue,
and the dirty snapshot used to send a player's statistics. Counter additions saturate at
the upper `int` bound and wrap at the lower bound, matching the pinned implementation.
The persisted representation has deterministic stat-type and per-type entry order.

`PlayerStatisticsFiles` is an owner-local disk API for
`players/stats/<verified-UUID>.json`. It opens no network connections and does not
participate in live login, stats-request packets, gameplay credit, custom registries
or logout. Connect it only after the owner has established a verified player ID and
serialized save/reconnect. It accepts current data version 5141; unlike an unconditional
native save, this boundary does not overwrite malformed, unknown-registry or
outdated files. Historical username migration, old-version data fixes and full
live lifecycle wiring are outside this increment.

The `stats` oracle uses the production counter and document decoder directly.
It exposes partial decoding and exact diagnostic text independently of the safer
on-disk replacement policy. All 31 original native Calx frames and published
Vanilla hashes match against the pinned Calcite revision
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. In the Vanilla recording the test adapter
puts group types into deterministic registry order; per-type ordering is not
normalized. The datasets do not establish parity for old-version fixes,
custom statistics or invalid messages outside the sealed fixture set.

Reproduce the table from the pinned source:

```sh
python3 tools/extract-stat-registries.py /path/to/pinned-calcite \
  src/main/resources/calcite/runtime/stat-registries-26.4.1.txt
```

`./build.sh test` checks 11 pinned fixture hashes plus real scratch-directory
create/reopen/replace, reconnect dirty snapshots, malformed input and symlink refusal.
To rerun all 31, build the original rig locally and use
`tools/parity_inventory.py --probe stats --gate native-slice` with its receipt and
the pinned checkout. The slice is not complete-server parity.

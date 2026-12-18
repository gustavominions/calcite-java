# Live tick rate snapshot

`TickRate.snapshot()` reads the target rate, frozen flag and exact remaining
step count under one lock without changing the state. These are the three
fields sampled together by pinned Calx `Network.level_info`. The flag is
not the previous tick's `runs` result, and the remaining count is not the
boolean result of `stepping()`. Thawing or starting a sprint can change
the frozen flag while a step count remains.

`TickRateSnapshotTest` samples the real Java `TickLoop`/`WholeRegions`
boundary and compares 17 lines, including raw float bits, to
`tools/reference/tick_rate_snapshot_fixture.calx`. That fixture uses
original `TickRate` and `Regions.tick_whole` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`; it does not run the full server.
A rejected attempt spends no step; accepted steps count down to zero.
Trace SHA-256:
`d49d9fd4004d63cb0a2c9202406439f9185a43c2563521d6c49ceca8f753c852`.

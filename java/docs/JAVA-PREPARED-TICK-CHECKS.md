# Noted chunk tick preparation

`PreparedTickChecks` takes the owner's ordered chunk notes, retaining the
first occurrence of each position. It snapshots and clears the notes before
checking them so notes from a callback survive for a later check. In the
first pass, every newly FULL chunk gets both prepared queues before the
second pass begins. A FULL chunk may have an empty pair. An unready chunk
is not registered.

The second pass calls the owner's preparation hook for each noted sendable
chunk, then unpacks its two saved queues at the current game time. This
order matters: early preparation can schedule work into a later FULL
neighbor, even before that neighbor becomes sendable. Executing due ticks
still requires the separate simulation, ticking-body and entity gates in
`LevelTickReadiness`.

`PreparedTickChecksTest` compares 19 lines with the original pinned
`LevelTicks` at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, in
`tools/reference/prepared_tick_checks_fixture.calx`. It projects
`Level.check_ticks` on synthetic FULL/sendable facts and a preparation hook,
not on the actual server or generation path. Cross-chunk scheduling keeps
its original trigger at 41 and runs once at 42. The neighbor's pending
two-tick saved delay starts at 42 and runs at 44. SHA-256:
`2f2f5da44e6fb12b38243d63a33cfb09c6cd383502ce9b528ef8d65ce6ed53f7`.

The owner should call the check after committed promotions in settled
maintenance and before each running queue pass. This component neither
produces readiness facts nor performs post-processing, lighting, generation
or host integration. It does not consume the existing after-marks token.

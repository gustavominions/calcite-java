# Current-health player contact gate

Calx 0a957126, CAL-3051 (#1785), `server/network.calx::player_inside`:
the inside walk starts only if `player_alive(con)`. The native
`test/cal_3051.calx::pushed` checks that the route of a dead player
pushed by a dragon does not read blocks, unlike that of the living
player.

The Java body-alive movement snapshot can lag current vitals: the
actual vitals turn can apply a lethal Wither effect after the
coordinator's earlier death check and before environmental sampling.
The existing environmental and accepted-move gates now also require
positive current health. They return before any environmental read
when the body is awaiting death settlement; the already-dead body,
loading, teleport, and live movement rules are unchanged. The player
tick takes its existing dead-body cleanup path.

`DeadPlayerInsideGateTest` drives a real lethal Wither vitals turn
with a still-alive loaded movement snapshot, a held water column
and descending motion. Before this correction the downward path
made nine block-access probes; the independent tick probe changed
Air from 200 to 204 after death. After the correction there are
zero such probes and no dead air/fire updates or emitted contact
packets. The same living movement still reads contacts and samples
the real water endpoint; a settled dead movement body remains
an independent gate. This is a real source-backed stale-state
correction, not a native dragon or recent-read-ticket-cache port.

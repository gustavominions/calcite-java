# Two independent prepared local peers

`PreparedLocalCohort` runs exactly two explicitly supplied, distinct local
pose-only peers. It owns one world lock, one pacing loop and one serialized
storage lane. Their prepared Overworld chunk cohorts must not overlap; this
is checked before either peer begins admission. The peers have one
authoritative entity-ID sequence but no shared tab list, chunk holder,
entity tracking, weather, inventories or terrain writes. It is not a TCP
listener or a default server mode.

Every owner turn services peers in acceptance order. An ordinary clean
departure retires only that peer and queues its pose after its writer has
drained. At explicit stop all active owners are closed in actual join
order, then remaining non-joined reservations are stopped, before waiting
on writers. The world lease is held while they drain and the resulting
pose writes finish. Each clean pose is separate: a failed peer does not
authorize overwriting its previous save.

The native ordering comes from `Network.tick_connections` using
`by_accepting`, `Network.leave_with` retiring the departing player, and
`Network.stop` using `by_joining` for disconnect/removal, in
`src/server/network.calx` at both `2246d8100` and `faf2c24c2`.
The original runs a richer stop path and can queue saves while sockets
are still closing. This route keeps the stricter already-established
Java pose safety rule: never submit a shutdown pose until writers drain.
It does not claim byte parity for normal server sessions or full stop.

`PreparedLocalCohortTest` checks an actual reversed join sequence, independent
departure and save while the other peer remains active, a failed reader
that cannot overwrite its old pose or stop the other peer, coordinated
stop with a blocked writer, and pre-admission rejection of overlapping
cohorts.
It uses temporary saved worlds and no optional assets.

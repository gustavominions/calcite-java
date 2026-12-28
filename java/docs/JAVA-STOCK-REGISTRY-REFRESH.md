# same-registry stock listener refresh

Calx `0a957126`, `src/server/network.calx`: `start_registry_configuration`,
`registry_clients_pending`, `release_registry_joins` and `resume_registry_play`.
The client replaces its Play listener; the server does not admit, remove, or respawn that player.

The direct loopback ticketed cohort supports a one-shot refresh requested by trusted
local Java between ticks. It is off by default. Only the sole admitted, alive,
loaded player in their original realm with a closed scalar inventory qualifies.
The socket must have completed the ordinary verifier and must reuse the very same
unprojected pinned vanilla configuration object; the client cannot initiate this.
A new accepted connection may complete LOGIN while the listener is switching but
its first configuration waits for the active peer's completion or departure.

The new listener uses a fresh chunk sender over the same ticket graph/frontier, keeps
the selector admission and entity, reads current permission, commands, board, difficulty,
time, weather, selected slot, effects and inventory. The original verified player-save
lease remains responsible for disconnect. On resume, level information precedes
tracker pairing; active effects follow pairing, before post-effects and inventory.

`StockRegistryRefreshTcpTest` uses real encrypted TCP, a physical flat saved world
and the production cohort and ticketed world factory. The workload reopens one Play
listener, compares all 49 resent chunk bodies (SHA-256 by coordinate), changes the
board and operator level while in configuration, checks inventory/pose ownership,
and admits a second authenticated connection only after the first finishes. Both
players save successfully. `PlayerReconnectTest` also checks the exact entity-bound
active effect fields and their packet order on its encrypted orb-pairing path.

This is not registry-changing plugin registration, a guest permission, boss-bar or
custom-pack restoration, signed chat session recreation, a whole-roster hot reload,
or the native handoff/restart controller. No public operator command was added.

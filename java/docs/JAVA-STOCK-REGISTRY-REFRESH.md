# same-registry stock listener refresh

Calx `0a957126`, `src/server/network.calx`: `start_registry_configuration`,
`registry_clients_pending`, `release_registry_joins` and `resume_registry_play`.
The client replaces its Play listener; the server does not admit, remove, or respawn that player.

The direct loopback ticketed cohort supports successive refreshes on its existing verified peer,
requested by trusted local Java between ticks. The ordinary public server does not
enable it. Alive, loaded players in their original realm with closed scalar inventories qualify.
The held local, existing stock server without custom packs, plugins, recording or
signed chat accepts the explicit stdin line `refresh-registry`. No wire command is added.
The socket must have completed the ordinary verifier and must reuse the very same
unprojected pinned vanilla configuration object; the client cannot initiate this.
A new accepted connection may complete LOGIN while the listener is switching but
its first configuration waits for the last switching peer's completion or departure. A pending initial configuration prevents
starting the next round. The real local holder retains a queued restart until the roster
is empty; explicit stop still interrupts it.

The new listener uses a fresh chunk sender over the same ticket graph/frontier, keeps
the selector admission and entity, reads current permission, commands, board, difficulty,
time, weather, selected slot, effects and inventory. The original verified player-save
lease remains responsible for disconnect. On resume, level information precedes
tracker pairing; active effects follow pairing, before post-effects and inventory.

`StockRegistryRefreshTcpTest` uses real encrypted TCP, a physical flat saved world
and the production cohort and ticketed world factory. The workload reopens two Play
listeners, compares all 196 resent chunk bodies (SHA-256 by coordinate), changes the
board and operator level while in configuration, checks each peer’s current tab roster
including the other configuring player, and admits a third verified connection only
after the last old listener finishes. All three players save successfully.
`HeldConsoleRestartTest registry-wait` separately exercises the real holder stdin,
queued restart interlock, locked physical world, successor process and cold save. `PlayerReconnectTest` also checks the exact entity-bound
active effect fields and their packet order on its encrypted orb-pairing path.

This is not registry-changing plugin registration, a guest permission, boss-bar or
custom-pack restoration, signed chat session recreation, registry-changing hot reload,
or the native process handoff controller. No public operator command was added.


## Trusted Java SPI replacement

The held local loopback server may instead run a single already trusted, dependency-free
Java SPI plugin. The explicit stdin line `reload-plugin` reopens its existing JAR at a
world-owner cut only when **all** admitted peers meet the stock refresh criteria. A partial
roster or a concurrently onboarding peer refuses the change before any plugin is unloaded.
The same manifest ID, capabilities, dependencies and permission registrations are required;
the replacement cannot use a different path or add a new trust grant. The original
classloader, listeners, scheduled tasks and local owner tokens are retired through the
actual PluginHost unload lifecycle. Saved plugin data is flushed first; new load writes
and listener registration remain staged until permissions pass validation. Failed new
activation leaves the old generation revoked and still requests the listener refresh,
rather than leaving a half-live old authority. No guest upload, native registry registration
or remote command is introduced.

The integrated encrypted TCP fixture now loads and reloads a real ServiceLoader JAR,
verifies two consecutive classloader replacements on the same authenticated connections,
old generation revocation and persisted generation state, rejects a partial roster,
observes no false player leave during configuration, and checks that widening a permission
default on a subsequent local load fails closed.


## Successive verified legs

The unprojected VerifiedPlay binder alone may rearm its same-stock machine.
On the owner thread a subsequent round must name the exact Result object
returned by the last completed leg; old admission objects, failed or pending
legs, projected registries and ordinary one-shot binders cannot rearm.
The player save lease remains bound to the original verifier receipt, while
the machine uses the current verified client options and a new empty brand/mod
epoch, known-pack result, liveness state and packet budget. Every round
retains the original entity and graph and consumes the next teleport ID.
The pack baseline advances atomically with the emitted transition snapshot,
so an unchanged pack is not offered twice and removal pops the current offer.
No network message grants the capability to reopen a registry leg.

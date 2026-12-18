# Same-player registry reentry on the bounded owner

The verified socket reader can pre-bind one `RegistryReconfiguration` and
supply `PlayRegistryResume` to the opt-in `BoundedPlayTranscript`. Only the
coordinator can request the transition after the player is active. The default
listener remains status-only. This is neither a reboot nor a new login.

Once the owner queues `start_configuration`, ordinary Play updates, chunk
output and tracking swings to this connection stop. The authenticated wire
machine discards old Play input until the strict transition ACK, serves the
registry sync on the same encrypted/compressed transport, and resumes only
after Configuration Finish acknowledgement. The small owner transcript has a
15-second total reload deadline; it does not run the upstream world/player or
Configuration keep-alive loop during the pause. The target stays admitted and
the other owner sessions keep running.

For the supported clean resume the host supplies current metadata, joined
entity ID, and a reader for chunks projected under the installed registry. The
coordinator verifies that the profile and entity remain the same. It sends
the resumed login and initial metadata, one combined tab list, an absolute
retel to the current authoritative coordinates and angles, then level,
view and inventory data. Server-side velocity is retained while the absolute
teleport's transmitted delta is zero. The original gameplay owner and menu
remain; an installed container-zero route closes its clean inventory menu
and emits a full snapshot with an advanced state ID. Old sender/view state is
discarded and actual saved chunks can be published again. A malformed ACK
does not run the world resume callback.

The pinned comparison is `start_registry_configuration`,
`resume_registry_play` and `teleport_by` in `src/server/network.calx` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The supported order omits
custom packs, optional attributes/effects, scoreboard/boss bars, entity
tracking re-pair, signed-chat caches, health/food/experience refresh and
other world systems. External menus, a nonempty cursor or crafting grid
are not supported in this bounded resume. The owner does not hot-replace
the server's complete registry or expose a production listener.

`calcite.runtime.PlayerReconnectTest` exercises two real encrypted,
compressed TCP peers against an injected authority and synthetic reload
registry. One player keeps the same entity, moved pose, server velocity
and changed inventory over the transition; receives the saved Anvil chunk
again; then continues moving on the same socket. In-flight old Play
motion/clicks do not apply. The second peer moves while the first is
configuring and later gets isolated when it sends a malformed reload ACK.
There is one verification and one entity allocation per peer. The native
registry/packet byte tests live separately in the wire suite.

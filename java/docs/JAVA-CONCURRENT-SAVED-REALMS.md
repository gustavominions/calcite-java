# Concurrent saved-realm transfers on existing Play sessions

`calcite.world.ConcurrentSavedRealmTransferTest` runs two independently
verified fixture profiles in a single exclusively leased saved world. One
starts in its persisted Nether-like realm, the other starts in its persisted
Overworld. The coordinator authorizes both opposite transfers at the same
owner barrier. Each client keeps its own encrypted TCP connection, entity
identifier, held-slot selection and portal cooldown. The actual saved
realm and Anvil packet are checked for both destination views.

The clients acknowledge independently. The test withholds the first
player's new teleport acknowledgement while the other player activates and
moves in its target realm. The second acknowledgement cannot clear the
first player's barrier, and queued old movement cannot turn or move either
player there. Once the first acknowledges it receives its own target
terrain and moves separately. A subsequent disconnect leaves the other
session running; both finally drain and release their leases.

This is one shared coordinator with two concurrent socket sessions, not
proof of transfer scheduling across different region actors. It adds no
production code, default listener, external authority calls, or player/world
save writes. The fixture uses the already verified local official registry
export via `CALCITE_TEST_REGISTRY_SNAPSHOT`; without the optional export
this TCP test does not run.

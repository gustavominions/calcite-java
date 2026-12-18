# Bounded same-connection transfer between saved realms

A world coordinator can explicitly move an already admitted clean Play
session into a second ready realm under the same saved-world lease.
`SavedWorldStart.prepareLanding` reads the target's 7×7 FULL, lit Anvil
cohort off the owner thread, binds it to the verified profile, and checks
that the requested centered landing fits its actual blocks. It exposes
the detached chunk packets and one owner-confined collision context
derived from those columns. Unsupported entities or missing terrain fail
before any transfer.

The optional `PlaySavedRealmTransfer` uses the same protocol connection,
profile, entity ID and movement controller. The owner checks the active
profile, realm anchor, mode, abilities and living on-foot state; builds
the ordinary respawn/transition packets before mutating; retires the old
chunk view; and issues the next absolute teleport against the new
saved-terrain collision. It does not open a second login or recreate the
player. Old realm movement and chunk ACKs are discarded during the target
teleport barrier, and the bounded transcript waits for the correct target
teleport ACK before publishing the first target chunk batch. This
ACK-before-view behavior is deliberate for this bounded owner, and is not
a claim of identical server tick scheduling. The barrier times out after
15 seconds. The clean route excludes attached container/custom inventory,
held input, dig and orb services.

The packet ordering uses the separately native-verified
`PlayDimensionTransition` plan for Calcite's ordinary
`change_dimension_core`. It does not exercise portals, death respawn,
entity/plugin/waypoint tracking, world-wide ticks, dynamic collision,
vital refresh or full gameplay across dimensions. No default listener
enables it, and transfer commands are not accepted from network input.

With the verified local `CALCITE_TEST_REGISTRY_SNAPSHOT` export,
`calcite.world.SavedRealmTransferTest` prepares and joins a temporary
saved Nether-like realm over encrypted/compressed TCP, rejects an
obstructed landing and an attempted wrong-entity transfer, then applies a
local-authority Overworld move on the same socket. It verifies stable
entity identity and the expected metadata, rejects stale old-realm input,
checks the exact persisted target chunk, and demonstrates that the actual
target stone wall blocks the next movement. The scoped owner drains
normally; all sampled world/player file bytes are unchanged. The
authentication authority is a deterministic fixture, with no external
service call.

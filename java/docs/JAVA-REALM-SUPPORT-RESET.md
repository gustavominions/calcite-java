# Destination support when changing dimension

Original Calcite eb901da24 (CAL-3249, #1817, D2681) forgets the old
supporting block when a player changes dimensions in ordinary gameplay.
Vanilla retains it until the teleport accept's zero-length move, which
can request the old coordinates in the new dimension unnecessarily.
Native rig-gate intentionally keeps the vanilla comparison behavior.

Java's existing AuthoritativeMovement.changeRealm clears supportingBlock
and the ground flags before teleport, so no production correction is
needed for its ordinary realm-transfer path. RealmSupportResetTest
exercises the actual motion owner and MovementCollisionWorld from
FAR=(1600.6,-60,1600.5) to HERE=(8.5,100,8.5), checks the real StockLanding
support selection before client accept, checks zero-length accept and
records destination geometry reads, all in chunk (0,0). It also checks
the source is not consulted and the same-dimension pre-accept support
behavior remains unchanged.

This proves the supported ordinary movement owner boundary, not the whole
native online/rig-gate chunk-ticket regression. The Java port has no
rig-gate exception added by this test.

# Bounded saved-world chunk distance owner

The default Java listener and the existing unbound Play transcripts do not change behavior. A local owner can opt one clean, fixed-realm session into the live chunk-distance graph using the cohort proven by that player's committed saved placement. This path neither generates nor rewrites terrain; it does not start a scheduler, open an account service, tick real entities, implement far view reads or transfer the lease between dimensions.

## Owner phases

1. The owner enters the player's ticket at the genuine committed placement, never at an unvalidated packet coordinate. Validating/correcting motion is unchanged: ticket membership follows each resulting owner snapshot, including the removal/addition at accepted chunk crossings, not the client's requested position.
2. Membership changes are not graph updates. As in original Calcite's chunk_move_with and Level.pump/drain, the coordinator finishes Play, then updates graphs, drains dispatcher jobs, and executes at most one main task before the next graph pass. It uses the original Level.PLAYER_LOADS value (256), not the detached vanilla-oracle default of 4. Pre-existing fully qualified 5×5 neighborhoods can complete entity futures in registration order. A holder outside those proven neighborhoods can wait even while its own FULL packet is sendable.
3. The view sender keeps its established cache-center/forget/batch order and acknowledgment window. Its bounded read queue can request and publish only a preloaded immutable Anvil packet whose settled loading level is FULL or better. Packet publication and simulation eligibility are separate. The owner does not call a loader to manufacture a ready entity future.
4. Close drops the view and removes the player anchor on the same owner. Settling and explicitly reclaiming unloaded read-only holders drains the derived graphs, with no disk write or orphaned ticket. Registry reload and realm transfer are deliberately not attached to this fixed-realm path.

## Validation

With CALCITE_TEST_REGISTRY_SNAPSHOT set to the verified local Minecraft 26.4.1 export, SavedWorldDistanceOwnerTest exercises actual local authenticated-fixture X25519/AES, compressed Configuration → Play, a true saved Level.dat/Anvil cohort, exact saved chunk packet bodies, an authoritative movement across the negative-x chunk boundary, all seven forget frames in order, no initial read before settlement, movement visible before its new levels settle, and clean disconnect/reclaim. All save bytes remain unchanged. The earlier unbound saved-world and world-transfer fixtures still use their original paths.

The read-only tools/native/saved_distance_owner.calx witness can be compiled in a scratch copy of the pinned Calcite tree (2246d8100a78d9ab7784a3907e5d95fb0e051c80). It invokes the original distance manager, dispatcher and main queue at the same phased boundary with the same fixed proven terrain, checking twelve loading/simulation observations (including a missing entity neighborhood and unloaded state). It does not claim that a complete native server and Java active transport share timings or all world/entity behavior.

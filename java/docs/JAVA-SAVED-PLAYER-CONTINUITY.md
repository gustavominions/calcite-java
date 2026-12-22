# Saved player continuity under one held world lock

`SavedWorldStart.openWithPlayerPoseContinuity` opts a bounded, already-authorized host into serializing verified player pose writes with readmission. The default saved-world opener and default TCP listener are unchanged. This is not an authentication adapter, public Play activation, automatic saving, or the original live-duplicate kick protocol.

The host calls `reservePlayer` with the login verifier's result before dispatching `PlayerSession.prepare` to its storage lane. The resulting `Prepared` still uses the usual configuration bridge and committed placement. At actual Play installation the owner binds the exact placement's `Prepared.realmAnchor`; from that point closing the reservation cannot clear a live or pending save. As with the ordinary bounded host, construct/validate other session state before requesting the realm anchor. Hand the returned anchor to that connection's Play session, then feed `Host.closed`'s exact result and close snapshot to `PlayerSession.drained` on the owner. At this point the view and membership have already closed, but the same verified UUID cannot reload its old file. `flush` runs on a storage lane and releases admission only after the one-shot write succeeds under the original world lock, or a known failed Play close has been finalized without a write.

Unstarted or cancelled configuration releases its lease without saving. The opt-in world rejects unmanaged `prepare` and direct `detachPose`, stale/foreign owner snapshots, and same-UUID reservations with any name until the lease ends. An unsuccessful storage write fences **only that UUID** until explicit world reopen/revalidation; it never silently grants a read of uncertain data. New attempts receive an I/O refusal rather than kicking the previous connection or parking a socket. File writes update the existing verified player's Dimension, Pos, Rotation, UUID and DataVersion and preserve unrelated fields and the old primary as `.dat_old`. There are no statistics, inventory, advancements, autosave, terrain, or journal writes. Hosts needing unimplemented player state persistence should not use this scoped pose-only path as a complete save.

## Evidence

`PreparedWorldPlay` lets a headless caller compose the placement bridge and
the Play tick on one owner, with a separate local peer and storage lane.
It accepts one supplied admission to an ordinary survival Overworld. The
caller supplies the bootstrap and pre-chunk tail. The owner checks the cached
center, static border, unadjusted spawn and saved clock values before handing
both sequences to the local peer, then streams only already prepared terrain.
The join's time packet reports the stored age, not an active world clock.
The adapter does not open a listener, run authentication or Configuration
exchange, or take over saving world data.

`calcite.world.PreparedWorldLifecycleTest` runs without sockets, authentication,
or a required registry export. A cancelled local ACK allocates no entity and
releases its claim. A successful ACK sends 22 join bodies before the prepared
Overworld's first Anvil batch. The time, spawn and center bodies match
`tools/reference/prepared_join_level_info_fixture.calx` from pinned Calcite.
Movement runs on four fixed Play ticks. The local storage lane cannot flush
while the writer is still draining or if it fails. The fixture holds the
writer after both a pose change and an edit, then checks that either a
clean drain permits a save or a writer failure leaves both files unchanged.
Reopening restores the pose under a fresh entity ID and checks the preserved
slot and unrelated player data, the old player backup, and unchanged level
and terrain bytes.

Pinned original `2246d8100a78d9ab7784a3907e5d95fb0e051c80`: `src/server/network.calx`'s `verify` waits for an in-world duplicate's departure; `finish_kicked_session` finishes a listed-out player's pending quit before another one reads their save at join where the hook applies. `take_out` passes the live verified profile to `save_player_as`, `player_saves`, `saved_player`, and `player_tag`. The original saves more than this projection and has a wider login policy. The scoped Java fence preserves the relevant invariant that readmission cannot read an earlier verified player's pose before that departure's store settles. It does not emulate the network kick, journal service or full quit ordering.

With `CALCITE_TEST_REGISTRY_SNAPSHOT` pointing to the locally generated official 26.4.1 registry export, run `calcite.world.SavedPlayerPoseContinuityTest`. The fixture uses real X25519/AES loopback, compressed Login → Configuration → Play, simulated local profile authority and real Anvil files copied into a disposable world. It does not contact authentication servers. After one player moves and closes the socket, another encrypted attempt with that verified UUID cannot reach Finish Configuration, allocate an entity or enter Play until the explicit storage flush. Meanwhile an independently verified second player retains the original holder, crosses the chunk boundary and receives the genuine frontier Anvil packet. The first player then rejoins at the saved coordinates and angles with a fresh entity ID. Bad later closes do not rewrite saves; tickets drain to zero. An additional isolated case tests stale-save rejection, the per-UUID failure fence, wrong owner and opt-in API bypass. All unrelated files are checked byte-for-byte.

For pinned interoperability evidence, point `CALCITE_TEST_PLAYER_CONTINUITY_EXPORT` at a fresh empty directory, then compile `tools/native/saved_player_continuity_pose.calx` against the pinned original and run it on that directory. The original compressed NBT reader and original `saved_position` decoder validate both Java-generated files:

```
fixture:deep: -0.3, 64.0, -0.55; 35.0, 7.0
fixture:deep: -0.5, 64.0, -0.5; -45.0, 12.0
```

## Packaged local lifecycle

`PreparedLocalService` is a separate headless supervisor, not a mode of
`ServerMain`. A trusted caller hands it the preparation factory and local
peer; there is no command-line profile, credential or listener path. It
holds the selected world lease while the storage lane prepares, feeds
monotonic milliseconds to Play from the owning `TickLoop`, and stops the
owner before waiting for the peer/writer to drain. Only a clean stop reaches
the storage flush, before the world lock is released.

`PreparedLocalServiceTest` can be run with the packaged JAR on the classpath
and the same JAR as its argument. When supplied, it verifies the manifest
and that production classes actually loaded from the artifact, with only
fixture classes/resources on the rest of the classpath. The test stages
one local edit then checks the saved terrain, stock and pose after reopening.
A tick-driver failure after the in-memory stock debit leaves both files
unchanged. This verifies the JAR's internal lifecycle, not an official
client session or a new `java -jar` launch option.

## Verified spawn preparation seam

`PreparedWorldPlay.verifiedPreparation` is a one-shot adapter for the
existing `LoginConfigurationSession` spawn preparation callback. A public
`Result` value on its own is not a verified admission and the adapter
refuses it. The session's internal preparation scope supplies the opaque
receipt after its existing verifier and supplies a separate finished receipt
after the Configuration ACK. The owner uses the first receipt to reserve
and prepare the same player, and the finished receipt's options for its
join presentation. Closing before the ACK releases the reservation without
allocating an entity or saving.

`LoginConfigurationSession.runWithPreparedPlay` explicitly hands the same
prepared handle the private Play channel only after that session writes the
whole bootstrap and tail. The callback reader stays on its lane and the
bounded Play writer owns all subsequent writes; neither writes the join
again. The caller must supply a prompt, connection-specific input stop that
unblocks reads without closing the output. The transport still needs its
own deadline and lifetime policy. Public `PreparedWorldPlay.flush()` requires a
successful writer drain and a separate storage lane. An owner shutdown
snapshot alone does not authorize this standalone caller to write.

The stock multi-player service owns a separate disconnect policy. As in
`src/server/network.calx` (`stop` and `take_out`, revision `c431579e`),
losing the connection does not undo an admitted player's last accepted
movement. The service waits for transport completion and can publish the
verified, detached snapshot on its storage lane under the held lease. It
does not save an unadmitted peer or a failed world owner. The encrypted
`PreparedCohortTcpTest` resets one socket after movement and verifies the
saved pose while other clients continue playing.

`PreparedVerifiedSpawnTest` drives just the internal post-verifier scope with
in-memory framed streams. It checks late client options, native
time/spawn/center bodies in the 22-body prelude, pre-ACK cleanup, the first
chunk batch, movement and persistence after input shutdown, and no write on
output failure. This is not wired to the default server or a network
listener and does not test authentication or official client admission.

`runWithPreparedLoopback` binds this same session to an already accepted
loopback socket. The caller must validate the protocol 779 LOGIN handshake
without reading ahead, set a finite socket read timeout, and drive the owner.
The adapter takes ownership of the socket and shuts down only its input on
owner stop; the writer stays alive through drain, and the adapter closes the
socket on return or failure. The caller still needs a connection deadline.
`PreparedLoopbackTransportTest` checks the read stop and final Play frame
over a same-machine connection. There is no new listener or login default.

For a separate library caller, `PreparedLoopbackLauncher` can bind exactly
`127.0.0.1` or `::1`, accept once and read only the protocol 779 LOGIN
handshake before using that adapter. It never changes the normal server
listener. The caller supplies the existing direct verifier session and its spawn
preparation, drives the same owner and handles storage under the same save
lease after the connection drains. A launcher close aborts socket I/O; for
an orderly shutdown first stop the owner. This is not a gameplay CLI flag
or an official client session.

`PreparedWorldPlay.prepareDryWalking` explicitly enables the existing
on-foot input binding on the same pose-only owner and save lease. The
fixed FULL/lit collision cohort must have zero nonempty fluid states,
including waterlogged blocks. The counts come from the decoded Anvil
palettes and pinned 26.4.1 block fluid predicates, not a caller flag.
The initial standing box must be clear and have support immediately
below it in the same collision view. This does not prove every path in
the terrain is traversable or cover swimming, hazards or vehicles. The
original `handlePlayerInput` retains flags before the loaded packet but
does not crouch until a new loaded input. The prepared-world fixture
checks that order, crouching while walking, release to standing, and
the resulting saved pose. `PreparedDryWalkingTest` rejects saved water
and waterlogged stairs away from the spawn column and an unsupported
starting pose. The ordinary and editable preparation defaults and the
packaged launcher are not changed.

## Fresh join presentation

`PreparedJoinDisplay.freshSolo` supplies `server_data` and the tab entries
for a caller-owned fresh solo join. It projects the actual advertised
description and validated PNG without reencoding the image, and it checks
the placed UUID against the final configuration result. The tab keeps the
verified profile's properties, placed game mode, owner's initial latency and
the final client hat bit. This is presentation only, not admission, chat,
recipes, commands, weather or the rest of the join.
`PreparedJoinDisplayTest` compares four packet bodies emitted by pinned
Calcite in `tools/reference/prepared_join_display_fixture.calx` with a
nonempty literal, a PNG, an initial empty others list and both hat states.

`PreparedJoinPresentation` composes the existing detached `JoinPackets`
interface with the committed placement and its own saved-world border,
spawn and initial clock state. The owner supplies an exact tick snapshot,
advertised status, measured initial latency, an ordinary permission level
and snapshots for recipes, effects, weather and inventory. The initial
recipe book has to be a replacing book; its contents and the recipe update
remain the recipe owner's responsibility. There is no default catalog,
effect state, weather or inventory. This does not attach to the launcher.

Weather joins use the supplied Overworld levels: dry sends no weather
bodies; rain sends start, rain level and thunder under rain before the
chunk-loading event. `prepared_join_weather_fixture.calx` verifies those
bytes, including the original threshold. The test's complete supplied
presentation uses the local pinned registry export and compares selected
native packet bodies; its recipe inputs are representative, not a complete
vanilla catalog. A live host still needs the actual recipe/book catalog,
weather and effect owners, as well as gameplay support for the state it
advertises. This does not load or save weather, advance world time, or
enable commands or authentication.

## Prepared loopback service

`PreparedLoopbackService.run` is a library composition for one pose-only
session. It takes an already bound `PreparedLoopbackLauncher`, the existing
direct verifier, a pinned registry export, and explicit connection, tick
and presentation policies. The launcher validates the handshake and the
existing session runs verification. Only its verified preparation receipt
can schedule the player's storage read and publish the owner. The join
provider must report the state of the same tick driver. This pose-only
owner refuses active effects rather than advertising effects it cannot tick.

An orderly owner stop closes the receive direction and waits for the
connection's writer to drain. Storage writes only a detached clean pose,
under the original world lock, after successful owner and wire completion.
Closing the launcher directly aborts the connection instead. No save is
inferred from an ACK or an early EOF; no data save follows an owner or wire
failure. The caller owns the supplied verifier and its request deadlines.

With the pinned registry export, `PreparedLoopbackServiceTest` checks the
public loopback edge ending before login, then uses the existing in-memory
post-verifier fixture for movement, blocked-writer shutdown, storage commit
and reopen. It also checks that a failing writer leaves the save unchanged.
There is no CLI option, edit ingress, official client run, or built-in
recipe, weather, inventory or effects provider. The stock command tree
is presentation metadata, not a working command dispatcher on this path.

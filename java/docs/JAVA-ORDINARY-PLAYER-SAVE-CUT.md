# ordinary player family journal and physical receipt

Pinned native 0a957126: `server/network.calx::save_player_as` and
`server/saving.calx::Saving.entry` / `write_save`, which retain the
player, statistics and advancement snapshots of the actual player
generation. The existing Java pending player lane already preserves the
live capture tick, current owner and queue order.

The actual reserved ordinary resident checkpoint and ordinary first
terminal departure now share a detached exact physical family cut:

* The cut binds the single incumbent player's primary and previous
  checkpoint source, existing prepared progress sources, compressed
  candidate body, optional changed statistics/advancement bodies,
  world/UUID and original capture tick. The first departure keeps its
  original unnamed root while using the stronger prior primary/backup
  exact-bytes CAS.
* Only the actual primary-stage callback, after its own physical source
  recheck and both progress source compares, can create a journal-ready
  witness. It submits the immutable ordered rows, not a newly encoded
  mutable player. The current journal/base generation issues the typed
  durable receipt from the real append. This conservative path forces
  its exact captured rows rather than treating CRC-only duplicate
  metadata as a receipt; byte-identical progress files still emit no
  record or rewrite. An identical primary may emit another exact record.
* As before, the primary/previous pair is published before statistics
  and advancements; an individual storage failure keeps the journal
  rather than inventing multi-file atomicity. The entire selected
  family must physically publish and verify its exact primary/backup
  and selected progress bytes before the new baseline is accepted.
  The strictly ordered writer and original failed-owner gates remain.
  A foreign cut or repeated receipt cannot accept another generation.
* The ordinary nonjournaled path uses the same complete physical
  acceptance. Coupled guests, edits, orb/provider paths remain on their
  existing separate writer. No new player admission, networking,
  account/authentication, mixed save API or permissions are enabled.

## physical checks

`OrdinaryPlayerSaveCutTest` uses a disposable synthetic local player,
an actual exclusive world lock, real primary/previous and progress files,
and the real stock rescue writer. Capture leaves every file unchanged;
foreign target/world and stale backup controls refuse. It verifies
three ordered native-format journal records at owner tick 29 even
after the current journal tick reaches 31. Its unchanged-progress
checkpoint at 33 writes only the exact primary record and retains both
physical progress times. The third cut's three durable records at 34
precede an actual changed statistics source during publication; primary
advances physically but the complete receipt is refused and the old
baseline cannot be accepted. Independently rewound physical files
recover through the actual cold rescue owner, all three exact bodies.
Rejected foreign and repeated receipts remain refused.

The existing local authenticated-reservation fixture tests
`PlayerDisconnectFamilyTest` (two actual disposable child JVM cuts),
`CompletePlayerCheckpointTest` (direct/queued predecessor and terminal
writes, held owner generation and no-journal four-file cold check),
`PlayerCheckpointFilesTest` and `ResidentPlayerCheckpointTest`
all pass. The optional encrypted CONFIG fixture was not selected.
This is the ordinary scalar source owner and physical receipt,
not a new mixed family dispatcher, an aggregate completion,
or a measured speed gain.

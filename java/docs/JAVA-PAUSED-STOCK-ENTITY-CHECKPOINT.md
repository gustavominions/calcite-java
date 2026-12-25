# Paused stock entity checkpoint

Source review: 0a957126, CAL-3074 (#1775), native
`test/cal_1902_late.calx::pauses` and `reloads_in_a_pause`.
After a resident has changed columns, a pause must not require another
normal entity tick before reaching the save journal, nor lose other
entity rows in either world.

The Java owner already flushes dirty resident columns in
`MultiDimension.checkpointEntities` independent of pending
inventory transfers, and drains the resident stores on close. This
regression uses the actual multi-dimension owner and the existing
storage/rescue journal implementation, not detached callbacks:

* Prepare held, entity-ticking stock columns in two saved dimensions
  with no external generation.
* Let an ordinary normal owner tick move an existing item into the
  neighboring FULL column. Its source and destination are dirty but
  `pendingTransfers` remains false.
* Pause; an actual paused tick advances neither game time nor the
  item's state. Checkpoint both dimensions, verifying one identity
  at the destination and the unrelated unknown entity untouched.
* Mutate loose items in both dimensions while paused and checkpoint
  with no entity tick. Add one further mutation with no checkpoint;
  closing the actual owner drains it as well.
* After the world and journal owners release their locks, simulate
  loss of the two entity-region files inside the disposable fixture.
  Reopen through the actual stock rescue owner; four exact saved
  compound roots, five unique entities and the untouched row must
  be restored. No extra normal tick or terrain generation is needed.

Verified against the unmodified 05356a51 Java source basis and the
current integrated Java overlay. No production change was required.

Scope: already-supported **held** stock columns, ordinary physical
item moves and drops, paused explicit entity checkpoint and clean
close followed by journal replay of lost entity-region files. The
original native command teleport into an unrequested/unloaded
destination, runtime plugin world unload and datapack reload
themselves are not implemented or validated by this fixture; it
does not claim the entire native test, late external-provider
responses, or a torn journal crash.

# Ordinary native PREGEN descriptor cadence

Native sources: `server/pregen.calx` (`Task.step_with`, `set_paused`,
`saved`, `saved_tasks`, `saved_data`, walk termination), and
`server/network.calx` (`save_pregen`, `pregen_step_opt`,
`PREGEN_SAVE_EVERY = 30000000000`, autosave, local commands and stop).
The storage owner is the existing exclusive ordinary local unjournaled
stock PREGEN descriptor, not another generation/read/command API.

A complete existing current descriptor for the already admitted stock
dimension may use the native 30-second (nanoseconds) periodic checkpoint,
rather than rewriting the descriptor on every increment of its contiguous
durable prefix. Completion of each task, existing local start/pause/
continue/cancel publication, ordinary autosave of a touched descriptor, and
stop retain their immediate native cuts. The cadence resets at those cuts.
Task time is accumulated at native nanosecond precision, converted to whole
milliseconds only in the saved row, including elapsed remainder across
running/paused intervals. Pause and continue keep the native prior-turn
clock semantics. The actual native `Task.saved` hash order is reproduced,
and terminal `tasks` is an empty type-0 list. A logically unchanged but
physically differently ordered canonical task is still encoded at the
native cut; the existing physical writer's equal-byte no-op remains.

Selection is limited to the existing local no-plugin/no-replay/no-rescue
ordinary stock policy: exact known two-field current envelope in native
root order, bounded exact NBT, recognized task fields/types/bounds,
canonical stock dimensions, and no observed peer or managed owner.
Older, unknown, unsupported and noncanonical inputs retain the previous
scalar progression/save behavior. A roster transition permanently returns
to the former scalar path, handing off any deferred contiguous prefix;
the existing give-way checks are not relaxed. Existing no-rescue and
exclusive save/path gates, FULL durability fence, actual ticket bounds,
worker/admission and local command restrictions are unchanged.
There is no new provider, journaled PREGEN, peer access, or generation
authority, and no new between-tick native fast-refill claim.

## Evidence

* `StockNativePregenCadenceTest`: actual physical stock Nether task
  with 18 positions and a missing middle halo. Two contiguous FULL
  columns (and 15 total ready) are physically durable while the original
  descriptor remains byte-identical through 29.999999999 s. At 30 s the
  native prefix of two and 29,999 ms is saved. Immediate pause/continue,
  actual source autosave, stop and cold completion are checked. An
  actual separate JVM halts before the periodic cut; the two durable
  FULLs survive, the old descriptor remains unchanged, and cold rewalk
  with the halo completed finishes without calling generation.
* `stock_native_pregen_cadence_fixture.calx` runs the pinned native
  `SavedFiles.load`, `Task.step_with`, `Task.saved/saved_data` and
  actual unjournaled `Saving.Save.Data` at the same explicit clock cuts
  and represented ready prefix. All six complete decompressed physical
  NBT envelopes match byte-for-byte: periodic, pause, continue,
  autosave, stop (230 bytes each), and terminal (43 bytes), 1,193 bytes
  total. Stored elapsed ms: 29,999 / 29,999 / 30,000 / 30,001 / 30,002.
  The terminal envelope is an empty native list (no stored elapsed
  value); no native worker/scheduler elapsed-time claim is made.
* `OnlineStockPregenTaskTest` runs the actual Java factory's paused
  saved task and real ordinary autosave hook. The logically unchanged
  task is re-encoded from nonnative row order; existing local continue
  then completes the real retained FULL and physically saves the native
  empty-list terminal form.
* Existing `StockPregenTasksTest`: all 36 shape/pattern walks,
  legacy bounded double window and give-way, periodic/shutdown saves,
  cold real FULLs, and giant task streaming checks passed.

This removes the eager prefix checkpoint from the admitted canonical
ordinary owner; no unsafe durable data is discarded. A crash may redo
the last unsaved walk prefix, exactly as native; its completed columns
are still retained. No whole-server speedup is inferred.

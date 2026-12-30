# Managed provider generated chunk handoff

Source: Calx `96295cf039b39d3ba3f7f5887b8bb604e9363f6a` (#1769), D2648
(CAL-2890/CAL-2985). This is part of the already authenticated private managed
provider owner, not a general plugin storage or world registration API.

The provider queue can now receive an opaque receipt made by the actual
detached stock generator on its own persisted, pinned normal-noise dimension.
The exact nine-column INIT_LIGHT cut uses the native-shaped partial writer
(including ordered native pending block entities/ticks) independently verified
against Calx in the managed normal partial pipeline. Arbitrary caller NBT is
not a generated handoff. Both the captured physical source absence and the
provider/world pin are checked; ordinary already-admitted FULL saves retain
their authority and cannot be replaced by a late generated source. Existing
ordinary explicit deletion and direct provider APIs remain unchanged.

D2648 changes reproduced by this local owner:

* A distinct generated queue joins the next ordinary checkpoint immediately,
  with a one-second wake of its own and the 192-waiting threshold.
* Read-through returns the newest retained copy while waiting packed, or the
  exact journaled/physical body after acceptance. A newer handoff replaces the
  older same-key copy; acknowledgement is for that precise retained owner.
* An authoritative ordinary FULL replaces a waiting generated partial, and a
  still outstanding earlier source cannot put the FULL back to partial.
* The half-room policy uses **all** currently held bytes. The current Java
  private owner retains its existing 64 MiB packed and 32 MiB journal caps
  (half 32/16 MiB for generated saves), instead of silently changing its
  existing limits to native 128/256 MiB. Existing bounded 8 MiB drain batches
  and the ordinary adaptive checkpoint groups remain in use.
* A permanently broken or advanced generated source is expendable. An actual
  temporary provider refusal is held and a flush/close refuses until the exact
  journaled or packed body can be accepted and made durable. A permanent
  broken source logs one warning for this open queue and does not block flush.

The source-cut regression `ManagedProviderGeneratedPartialTest` uses the
existing trusted SPI fixture and verified vanilla 26.4.1 assets, not a fake
saver or authored generated NBT. Two real seed-0 stock cuts (centers 3,1 and
4,1, including actual dungeon pending chest and spawner) retain five overlapping
newest rows until the timer; the physical adapter writes only those five.
Three later rows accompany an ordinary exact FULL save in a single provider
flush, and a late previous partial is discarded. Three actual provider
refusals remain durable and recover exact source bytes. One physical malformed
base is discarded without overwrite or failed flush. All eleven accepted rows
are read byte-for-byte from the provider after a cold reopen; the unrelated
root seed 99/time remain unchanged. Half-room and 191/192 are exact boundary
checks, **not** a physical 192-column/32 MiB stress test. Re-run with
`CALCITE_TEST_PLAY_ASSETS` pointing to the verified stock asset directory.

Remaining native scope: the general concurrent IO-to-saver owner, dynamic
guest world/provider registration, arbitrary generator stages (including
unrequested generated FULL), subsequent edits to already present generated
records, pin/direct section variants, same-key revision chains and the full
server stop/unload/hot-restart barriers. Queue close and cold reopen are genuine
local lease boundaries, not a claim of native concurrent hot restart.

The existing private queue additionally admits independent authentic absent
source keys into the **same complete pinned journal** while an older provider
batch remains refused. This is a native CRC frame append/force, not a new
journal or provider operation. Current payload (including old held rows) and
the current row count are bounded by the existing local half/forced budgets.
No same-key mutation is appended, no incomplete final tail is reopened for
append, and no memory copy is acknowledged until the exact frame is durable.
Recovery remains the existing read-only canonical verifier applying the
complete named file; no native asynchronous provider/public authority is added.

`ManagedProviderGeneratedAppendTest` is an actual child-process crash cut of
two independent seed-0 generated cohorts. It keeps a first refused three-row
journal unchanged, appends three new independent rows to the same file and
preserves its exact prefix and identity. All six read through the journal.
A same-key older source and a future incomplete tail cannot add a mutation;
the additional actual source stays memory-only. The child halts without
cleaning up its refusal. The physical provider has refused all six bodies at process loss; cold recovery
actually writes all six once. Recovery and reopening verify six exact physical
rows, an absent memory-only seventh, the untouched root seed and retirement of
the real journal. This does not claim complete native D2648 production parity.

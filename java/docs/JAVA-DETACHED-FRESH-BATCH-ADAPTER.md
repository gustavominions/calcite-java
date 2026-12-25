# Preparing the live fresh-batch boundary

This is an isolated adapter and input gate, not a new default runtime
path. The anchor-reuse kernel is package-private main code with a narrow
opt-in, pure `StockWorldGeneration.beginFreshBatch` capability.
No existing ticket worker calls the adapter; the adapter still does
not supply a live atomic storage-capture provider.

## Exact generation-owner inputs

`StockWorldGeneration.freshBatchInputs()` is a package-private
capability. It accepts only a noise generator in the exact stock
Overworld realm and dimension type, stock Overworld noise setting,
height -64..319, skylight enabled, structures disabled and existing
verified template assets. `ClimateBiomeSource.stockOverworldSource()`
checks the actual built-in Overworld parameter-tree/depth-index and
pinned biome registry identity, not merely the multi-noise type flag.
Written/custom points, alternate presets and custom realms/shapes are
declined. The capability binds the actual generation owner, source,
assets, templates and already verified feature facts; the detached
kernel no longer recreates an apparently equivalent source when using
this adapter. This also preserves the identity component of the
entering/outgoing climate-history keys.

The adapter accepts 2..25 distinct positions fitting within 5x5, all
with distinct live original permit objects. Every center's complete
terrain closure must be inside the world boundary. Game time is carried
per lane, not recomputed after waiting. Unsupported/partial capture
declines the entire speculative trial.

## Missing storage capability (do not fake it)

`TicketedStockChunks.Storage.captureFreshReadSet` captures one lane
under the real stock save-owner monitor. The detached adapter requires
an explicit trusted `AtomicCapture` provider. A future owner-bound
implementation should offer an all-or-none capture of that ordered
lane list in one `SavedWorldStart` monitor/lease transaction. Verify:

- the actual generator and storage use the same saved settings,
  dimension bounds, sky, tick codec and exclusive current owner;
  restrict to stock data (reject world-changing packs or foreign
  bindings until proved);
- all lanes were already requested and admitted by the scheduler,
  with their original distinct permit identities;
- every lane's exact required terrain closure and old/blend read set
  is fresh, including terrain/entity/POI center slots, the original
  version stamps and any absent region files;
- the returned opaque stamps belong to this storage owner and exact
  permits, in the original request order, from one observation.

An independent sequence of calls to captureFreshReadSet is **not** a
substitute for that all-lane observation. Do not infer atomicity by
comparing public positions or private tool records. Capture should
eventually coalesce redundant region scans under the lock, but only
if the full per-lane read footprint and ordinary refusal behavior
are preserved. Until the capability is implemented, the live runtime
must decline this adapter.

## Strict durable outcomes

The prototype's ordered publisher drains results in request order
even when the detached kernel returns them in another order. It calls
only `Storage.publishFresh` using the captured stamp. A READY body is
the actual storage receipt, not the speculative row. A withdrawn lane
has no body. A STALE lane becomes ORDINARY_REQUERY; every later still
demanded lane is also sent to the ordinary path rather than allowing
speculative writes to overtake that required reread. Never call
publishIfAbsent with speculative bytes. Observe the storage owner's
own permit check under lock; the adapter's preliminary check cannot
authorize publication.

The existing strict region versions intentionally invalidate adjacent
siblings on a successful first publication. This is correct; merely
capturing all lanes atomically cannot turn those sibling results into
live durable chunks. There is no 2x live throughput claim. An
ORDINARY_REQUERY disposition means discard its speculative body and
return to the ordinary load/resume, current neighbor read, generation,
light and durable publication path with the original ticket/time.
A separately discovered stale old-area cache classification when an
ordinary edit introduces blending metadata was corrected in 520a71.
That fix is an ordinary-path prerequisite; this adapter still does not
implement or newly prove saved/blended fallback itself.

A sealed same-snapshot group would require a proven legal upstream
observation order before permitting sibling publications: in particular
the scheduling capacity must allow all relevant lane reads before
any write that would affect them. It cannot simply exempt neighboring
writes or refresh a whole stamp. Any future capability needs exact
tracking of successfully created sibling writes (not existing/no-op,
failed, or canceled writes), external mutations, lease retirement,
sidecar conflicts and conservative version-log eviction. Whether a
group may be committed in that order is a separate correctness proof;
the current strict semantics are untouched.

## Missing runtime wiring

Today `TicketedStockChunks` submits independent per-position jobs:
load/resume, detached neighbor read, advance generation with permit
checks, finish lighting, publish, then prepare the existing halo. The
owner later installs the halo, settles live lighting, assigns ready
order and exposes a sendable holder.

The tested engine has been extracted into the main generation package,
with no dependency from main code onto benchmark classes. A future
opt-in still must select a legal bounded cluster before submitting
its individual jobs. Keep each lane's original demand and
permit, game time, completion handle and owner-side ready/lighting
path. A group result must never mutate the live holder or send a packet
from a worker. Cancellation must remain cooperative between jobs; the
current detached engine may continue private computation of a canceled
lane, although strict publication prevents it writing. Bound its
working set and stop when no live lane can benefit. Do not retry
speculation indefinitely after a stale result.

Required real tests before enabling: atomic all-lane read-only capture
on an exclusive save; changed-region/ordinary edit/sidecar races;
withdrawal before capture, during generation and inside save lock;
foreign stamp/owner/codec and lease-close/reopen; stale fallback's
fresh neighbor classification; owner admission/ready order and lighting
against the ordinary worker schedule; exact packet, save, ticks and
sidecar bytes on the actual grouped save/reopen trajectory; latency,
capture scans, stale rate, memory and throughput under representative
demand. Existing strict read-set tests cover one-lane storage fences,
not this new group admission contract.

## Implemented checks

On tree 5d8bddf60b2a6162c4a3eb8ec1a60d9aee7145fb (6925c45), with
its compiled main/test classes and official bundle exports:

- `StockFreshBatchShapeTest`: stock predicate accepted; 11
  incompatible shape/source/asset cases refused.
- `DetachedFreshBatchAdapterCheck`: lane uniqueness, span, border,
  withdrawal, unordered callback buffering, strict stale handoff,
  changed-permit race inside the fake owner lock, wrong stamp order or
  output position, unsupported capture and one-shot execution.
- Actual verified generator owner → capability → exact source →
  full-height two-center anchor-reuse output: **2/2 raw packet, terrain
  NBT, entity/POI sidecars and saved tick queues match ordinary
  independent generation**. The fake strict owner returns one READY
  receipt and one ORDINARY_REQUERY, not two promoted chunks.

The last check exercises a simulated atomic-capture owner and
publication state machine: it performs no real Anvil publication.
The existing real-storage `StockFreshReadSetTest` and the unrelated
`StockMemoEndGuardTest` also pass with the new unused generation
capability on the original 6925c45 test classpath. That does not
establish group capture or live integration.

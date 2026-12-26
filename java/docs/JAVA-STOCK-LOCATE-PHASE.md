# known locate reply phase

CAL-3075 (#1749). The real stock level now creates a single-use pending
receipt from its two-pass positive known-start proof, retaining the
level's owner and topology epoch. A distinct owner phase accepts it at
the pinned dimension slot, either immediately (Asked/Found) or late
(Asked/Late). The native packet-phase ordering is explicit: pending
Reads are polled before Answered; removal compacts each queue index, and
an answer completed in the latter loop can only take its Reads part on
the next cut. The phase exposes request identity and an answer only once.
The caller is responsible for any presentation and for source lifetime;
a reply completion installs its scans regardless of whether a player
would still receive its message. Stopping abandons waiting receipts,
without synthesizing an answer or a read.

Each accepted part installs the actual saved-start scans on its own
level. A new known-only proof starts with these retained observations;
a held full chunk takes priority. The scan cache counts raw keys, not
loaded geometry, until a full column replaces that observation. The
bounded implementation conservatively invalidates pending receipts on
FULL publication/withdrawal or a level save, and refuses an unsupported
or changed proof rather than pretending to complete it. This is not the
native full loaded-start index across unloads.

Recording writes tag 80 at the actual ask/phase API call. Replay reads
the matching stage and mutable index, never calls the live readiness
predicate, validates the known-only payload against that level's proof
(ignoring diagnostic nanos), and refuses a different completion. No
legacy synchronous search, generated STRUCTURE_STARTS read, provider,
new authority or raw arbitrary recorded answer is admitted.

The general live locate command scheduler and whole-server tag-80 replay are still absent.
The detached positive saved-start worker described below is a distinct bounded prerequisite.
See JAVA-STOCK-LIVE-KNOWN-LOCATE.md for the subsequently bound narrower
ordinary live cached-only subset, whose second receipt has no reads to
apply. The whole-server tag-80 guard remains in place. This explicit
phase API is tested with controlled eligibility, not a claim about
actual asynchronous worker timing.

## actual owner fixture

StockKnownLocateOwnerTest keeps its existing six real Anvil observations
and native placement witness. Four requests now exercise the live phase:
two late, the second answered first, an immediate third, its reads
retired before the first answer, both outstanding reads retired with
compacted index zero, and stop with the fourth answer pending.
Nine tag-80 records over four ticks are checked for exact stage/index
order. Replay on a newly opened actual stock Nether owner follows those
same cuts with no live eligibility calls. The answer's retained scans
and the map-stage retained scans become visible only at their respective
cuts. Subsequent known proof has no scans. No generated chunk reads,
tickets or region writes occur; the original six physical observations
remain the source. Stale generation, wrong-thread level/phase access,
wrong recorded coordinate and repeated/premature receipt consumption
are refused.

## detached physical saved-start scan

An explicit phase API can now snapshot actual held-start names and accepted saved-start cache
entries on the level owner, then submit a single-use read task to its storage worker. No mutable
holder, player or generator queue is shared. The detached search uses the real stock generator's
known-start placement proof and, where the captured start view lacks a candidate, the world's
actual read-only `Storage.locateStarts` against Anvil. The storage read cannot create a ticket
or publish a generated body.

The phase keeps at most eight worker requests. Poll is nonblocking; when a Future really completes,
the original holder epoch **and** accepted-start cache version must still match before the proof
can enter the existing single-use Asked/Reads/Answered receipt owner. Concurrent cache or holder
changes refuse the result, even if the detached computation was positive. Shutdown cancels waiting
scans. Missing, early-proto or otherwise unknown starts still produce no acceptance. This is not
a negative search result, and the live cached-only command's behavior has not been changed.

The fixture holds a real worker behind a latch, verifies the owner poll returns pending, releases
it, and checks the six ordered physical Anvil scans and the two actual positive stage receipts.
A freshly reopened world and independent detached worker reproduce those same receipts without
using a captured answer as a substitute for the search. Concurrent cache and holder changes,
unknown structures, in-flight bounds and cancellation are exercised; no candidate is promoted
and the physical region images remain unchanged. This is not proof of native asynchronous command
arrival timing. In particular, native unknown candidate generation probes a particular structure
set and the map pass can require a real STRUCTURE_STARTS ticket/read; the detached saved-start worker
does not admit that stage. No synthetic generated read or public replay activation is added.

## explicit level-44 stock starts stage

The next bounded prerequisite admits an actual `UNKNOWN` ticket at
native `PROTO_LEVEL=44` through the existing level graph. An independent
holder/starts epoch survives stronger loading demands without changing the
FULL and ticking epochs. The level owner launches the worker only on an
explicit starts request or poll, subject to the existing flight budget and
a separate cap of 32 stage entries. A detached worker first reads the
actual Anvil slot; present older/unknown/legacy rows are refused, not
treated as missing. A missing current stock Nether slot can generate a
real starts body using the same pinned `StructureStarts` and
`StructurePlacements` algorithms as ordinary generation, without noise
terrain, carvers or decoration. The native `started_data` save shape
contains single-air/plains sections, empty refs, ticks, heightmaps and
postprocessing, and no light data. There is no FULL/editable/lighting or
POI admission from this stage.

Only a completed worker for the same uninterrupted demand is accepted.
While held, its actual start names precede the saved-start cache and disk
lookup; accept/retire invalidates affected locate proofs. Withdrawing a
pending worker revokes it and preserves its occupied flight slot until
it really returns. An accepted freshly generated stage parks on
withdrawal/stronger-stage transition or close through the real terrain
region, rechecking the absent physical slot and permit before the
compressed write. It cannot replace a newer existing stage; read-only
saved starts are not rewritten. Uncertain writes fence the same storage
owner, and close still attempts the independent established FULL drain.
Current unkeyed stock data only; changed packs, rescue, older/unsupported
rows and non-Nether generation are outside this explicitly admitted cut.

`StockStartsStageOwnerTest` uses the actual stock Nether generator with
seed 42, fixed nether_wastes, 0..256 and actual structure/Jigsaw assets.
The native 0a957126 `structures/starts` oracle gives three nonempty
witnesses: (0,0) 6,872 bytes, (19,30) 42,790 bytes, (13,-18) 962 bytes.
The Java accepted inner starts **network NBT bytes** match all three
native SHA-256 witnesses (50,624 bytes); a physically parked/reopened
starts document preserves these and the complete Java body. The test
also exercises an actual queued withdrawal, an early saved stage refusal,
a newer physical FULL winning the park CAS, owner shutdown park, isolated
starts epoch changes, and no FULL promotion. The saved document shape is
source-backed; this is not a native complete proto document bytewise
oracle or evidence of generic stages/POI consistency.

The stage has not been activated in the ordinary locate command or
whole-server input replay. The explicit API refuses diagnostic tapes, and
a tape cannot be bound after an explicit starts admission. The native
unknown search's set-specific candidate probes, stage lifetime/ticket
renewal across the ordered map-pass read receipts, exact worker
publication timing and general structures remain unported. Existing
cached-only and detached saved-start paths are unchanged under their
ordinary default. No arbitrary answer or output bytes are played back.

## private ordered map read cut

Native `nearest_spread/generating_at` (worldgen/locate.calx) collects the
map search's chunk reads in its existing ring edge order (x outer, z
inner), not the distance-sorted `nearest_structure` answer order.
`network.starts_read` subsequently processes those coordinates in
order, testing `starts_known` again just before each `read_at`.
This slice adds a separate private map pass and sequential owner for this
bounded stock-Nether, single-set, single-name path. The nearest-answer
probe is deliberately not replaced by this map pass.

The detached worker takes an immutable held/cache snapshot; then actual
saved-start scans precede generation. A physically absent slot is
`Made` for this purpose: it adds a read only if actual generate-starts
contains the sought structure. A current physical `structure_starts`
row requires a load before the generator is consulted (the scoped
`Saved.Load` branch), even if generated starts don't contain the target.
Known later saved keys and held starts bypass generation. An ambiguous
physical input, earlier unimplemented proto, unavailable/custom
context or search without a positive selection is refused. The retained
physical scans are the ones actually observed, not reconstructed from
an answer; only known saved keys can update the cache.

The owner accepts a single-use future on the captured epoch/cache
version and processes at most one read admission/receipt per poll.
Each coordinate rechecks known held or saved starts, including a
separate starts-stage acceptance that retired since selection.
Otherwise it requests the real level-44 stage, retaining its actual
holder/epoch until the worker result is accepted. A stronger known
holder may satisfy the read, whereas a stronger unresolved holder,
withdrawn demand, refused stage or expired private deadline fails
closed. Only a real accepted stage or actual already-known check
produces a local receipt. A capped (131,072) membership of accepted
explicit starts retains the already-known test after ticket expiry;
overflow refuses this private phase rather than silently dropping a
known member. Close abandons the detached selection and does not
observe an unaccepted stage; an admitted ordinary UNKNOWN ticket
keeps its normal expiry.

StockMapReadOwnerTest uses the actual stock Nether generator/Anvil
owner, seed 42, fixed nether_wastes, 0..256, origin (415,64,415).
Searching the map pass for bastion_remnant produces the source-defined
ring-edge read list (0,0), (-15,-17), (-21,47); the first two are
physical saved starts-only non-targets, (-5,12) is a known later
saved non-target, and (-21,47) is actually generated. The three ordered
receipts consist of two real worker admissions and one already-known
skip after an independent actual stage admission and ordinary expiry.
Four independent 0a957126 native `structures/starts` witnesses
(70,825 inner starts bytes) match SHA-256; saved rows stay bytewise
unchanged, generated target physically parks at expiry, and no FULL
promotion occurs. A subsequent physical FULL containing the native
target keys is found without loading or writing it. Stale worker
selection and a present earlier unsupported row are refused.
The ring/order behavior is source-backed; the native SHA witnesses
are structure-start bodies, not a native server locate timing oracle.

The map pass is intentionally bounded to the existing 26-sector
positive proof. It is not a general unknown-candidate nearest-answer
probe, no_starts_stored cache port, cross-dimension locator,
map-reference claiming or native main-thread pass timing port. This
private dependency is not called by live locate dispatch or public
replay, and no tag-80 generated-read acceptance is enabled. Ordinary
cached-only/physical positive search and replay guards remain intact.

## private command-to-nearest and deferred map-read owner

The narrow unknown-candidate nearest pass now probes the actual weighted
nether_complexes set, separate from the map pass's full generate-starts.
This is the source `starts_at` / `start_of_set_idx` route: placement
eligibility first, the same seeded weighted retry loop, then the actual
structure start. Ordinary fortress generation is unchanged; Jigsaw's
explicit probe validates the initial piece (pool, connector, bounds,
padding, biome and depth) and stops before child assembly, as native
`w.probing` does. A probe is not a generated/parked document and never
enters the generator's starts cache. The bounded stock one-set nearest
pass sorts candidate distances with x/z ties and stops when a later
ring cannot beat the result. Map-read collection instead uses the
existing ring-edge order and actual complete starts.

A private ticket-level command owner accepts the same direct verified-name
operator parser and finite Nether source coordinates as the ordinary
cached-only command. It submits one detached worker with the actual
known-start snapshot and a shared physical look cache across both passes.
Known physical/held starts bypass the set probe; only actual absence or
the supported physical starts-only row permits generation. A cached
physical observation is not emitted as another read in the second pass.
No unknown raw save or forged start is accepted. The owner refuses
invalid/stale/unsupported selections, duplicate commands, wrong
permission/dimension, nested or unverified names, and diagnostic
record/replay. A successful actual nearest result is accepted once and
can be rendered by the existing native-format command response. A
later explicit owner cut consumes its real map selection through the
ordered level-44 stage owner. There is no map read ticket at answer
acceptance. No captured output, synthetic structure body or arbitrary
coordinate is inserted. The worker now hands its actual nearest answer back before computing
the second map-read pass, as described in the separate arrival proof
below. No native packet-loop timing is implied.

StockLocateCommandOwnerTest runs the actual stock fixed Nether seed 42,
operator source (415.5,64,415.75), direct bastion_remnant command.
Independent 0a957126 native `structures/starts` witnesses cover six
candidate columns (114,577 inner starts bytes). All full start hashes
and the set-specific probe's selected members agree (including two
real bastions and four fortresses; non-placement returns no start).
The actual nearest candidate is (19,30), response (304,~ ,480),
horizontal distance 128, while the map pass's target is (-21,47).
With a blocked worker the answer and reads are pending; after actual
completion the nearest answer is accepted once, then the three deferred
reads (0,0), (-15,-17), (-21,47) enter the stage owner in source order.
The nearest-only candidate has no ticket or save; the generated map
target parks at normal expiry, existing physical rows remain bytewise
unchanged, and no FULL promotion is made. The fixture exercises the
existing exact-format feedback helper (the separately pinned native
component test remains green), early-proto refusal and audit guard.
The nearest/map search order is source-backed and the six actual start
bodies are native witnesses; this is not a native whole-command/server
arrival oracle or a direct official-client test.

Public packet command dispatch remains the earlier cached-only subset,
with no tag-80 generated-read replay activation. Complete POI/legacy and
provider arbitration, generalized structures/placement, native
independent reply timing and full recording/replay of actual
level-44 jobs still require separate proof.

## paired physical POI read and starts-stage acceptance

Native `ask_proto/proto_read` pairs the actual terrain/start and POI
reads before the proto can become held, and checks disk terrain
sections against POI data when the proto was read with blocks. The
explicit level-44 worker now prepares both reads before acceptance.
It uses the existing `StockPoiUpdates.load` consistency/upgrade
algorithm against the actual saved sections, producing an ordinary
POI checkpoint plan without installing it or writing anything.
The detached search-only `readStartsStage` remains a pure physical
read; no search observation can queue a repair.

The worker's single-use acceptance carries exact terrain and POI
before-images and the existing pending-plan identity. Only the owner
accepting the unchanged actual holder/epoch may consume it, and stale
physical terrain/POI or pending plan refuses the stage before its
starts or repair become visible. An existing ordinary pending repair
is retained rather than replaced by a new scan. The accepted plan is
queued with the same real POI checkpoint owner used by ordinary full
loads; checkpoint performs its existing write CAS and uncertain-write
fence. A completed but withdrawn worker cannot install a repair.
A fresh missing terrain slot with no POI has no disk consistency scan;
an actual orphan POI sidecar or pending orphan plan is refused instead
of inventing live POI state. A later physical orphan also prevents
a fresh starts-only body from parking.

StockStartsPoiOwnerTest uses actual fixed-Nether saved starts
documents with stock cartography-table terrain and physically invalid
POI section records. A completed worker's repair is absent from the
owner and disk until the matching real stage acceptance. The exact
cartographer record/valid section is then available in the ordinary
pending checkpoint, physically committed and cold-reopened, without
rewriting the original terrain. Separate actual slots exercise newer
POI and newer terrain CAS refusal, a completed but withdrawn repair,
an orphan on initial read and one arriving after a fresh stage is
accepted before parking. No unintended terrain/POI write or FULL
promotion occurs. Existing starts-stage, map-read, private-command
and stock POI NBT/edit fixtures remain green with assertions enabled.

This is the bounded source-backed paired-read/repair prerequisite,
not a native live POI-manager scheduling or independent POI-Future
timing oracle. General empty/proto compatibility, orphan live POI
state and public command/replay timing remain outside this cut.

## separate actual nearest and map worker arrivals

Native `GenTask.Locate` in chunk_jobs.calx sends `found` before the
subsequent `locate_reads` computation, retaining that same saved look.
The bounded private worker now completes its nearest future immediately
after the real set-probe search; the executor's separate actual map
future is the result of the later map pass on the same immutable
captured known view and physical-observation cache. Neither future is
filled with captured output or a generated substitute for the other.
The owner can accept/render the actual answer while the map worker
is still running, but the second owner cut remains pending until that
actual map future arrives. Only then may it apply known scans and
enter the sequential real level-44/POI stage owner. A failed map
selection does not retract the already accepted answer or invent an
empty successful read list.

The command fixture now holds the actual worker at its physical
map-only lookup of (-21,47). The nearest response (304,~ ,480)
and existing component formatter complete while that lookup is
blocked, and second-poll/actual ticket admission remain pending until
release. The later source order of three actual stage admissions and
all six independent native starts witnesses are unchanged. Separate
runs change the source holder epoch by accepting and retiring a real
unrelated stage while the map lookup waits, or close the command
while it waits: each interrupts the actual worker and accepts no
map read/ticket. A present unsupported map-only row also preserves
the actual nearest answer but refuses the later read selection
without writing the row or making up a successful map completion.
This proves independent arrival on the private actual owner, not
native packet-loop arrival/timing or whole replay. Public dispatch
and recording/replay guards remain unchanged.

## private actual generated-locate tag 80 cut

The private direct command owner can explicitly take an ordinary
record/replay tape, separate from the stock FULL/view/Play diagnostic
tape. This bounded fixture forces late command admission (one actual
verified operator command at queue index zero). It records the actual
late Asked at the pinned dimension slot, real Answered only after its
nearest worker arrival, and real Reads only after its separate map
worker arrival. A replay asks the actual parser/source owner to submit
the same command and computes both source results from the physical
world and generator again. At a matching recorded cut it compares
every result field except diagnostic elapsed nanos, including scans
and the ordered read coordinates. It returns the actual independently
generated answer; a recording never supplies a structure answer,
map selection, packet body, chunk or POI repair. A later recorded
cut cannot be made visible early even if the actual worker completed.

Only a matching tag-80 arrival allows the private phase to proceed.
If the recorded arrival precedes actual completion, a ten-second
bounded wait is permitted solely on the already submitted real nearest
or map future, never another command or arbitrary recorded coordinate.
After the matched Reads it enters the existing actual ordered
level-44/POI stage owner. Native SavedLook's clean absent-slot behavior
is also preserved: it neither keeps that observation nor emits a scan,
so the next pass actually checks that missing slot again.

StockLocateCommandTag80Test records a real parsed late operator
bastion_remnant command on physical seed-42 fixed Nether, then reopens
two independent pre-command world snapshots. The first replay has
actual results eager before their permitted cut; the second deliberately
holds both real arrivals until the recorded cut, exercising both
actual bounded waits. Three tag-80 records over four private fixture
ticks are consumed in native Asked(dim 1), Answered(0), Reads(0)
order. Both reconstructed command response buffers are 381 bytes,
byte-for-byte equal and zero tape packet-hash differences. Both run
three actual ordered level-44/POI stage admissions; ordinary expiry
parks the exact same 45,196 decompressed document bytes, including
43,295 native-oracle inner start bytes. The original physical slots
remain unchanged and the nearest-only candidate never receives a
ticket or save. A wrong recorded nearest position and a wrong
recorded map-read coordinate each refuse before any stage is installed
or generated body is written. These are negative test stimuli, not
accepted replay data.

These are private actual component/owner cuts, not an official client
or full TCP replay. The fixture uses sent(17,actualResponse) to compare
the actual formatter hash under a fixture connection label; no socket
is opened. It explicitly invokes the same parsed command in each
world, with no recorded raw command packet. Its ordered read turn
drains actual jobs inside one fixture tick; native general main-thread
packet-loop waits, level-44 asynchronous timing within a full stock
recording, arbitrary interleaved commands and generalized contexts
remain unproved. The ordinary stock-view diagnostic tape is refused
by this owner and the general replay driver still identifies and
refuses tag 80. Public cached-only locate dispatch is not expanded.

## private real encrypted TCP locate capture and owner replay

The explicitly enabled test-only stock-locate audit now joins the real
stock TCP recorder's actual verified Play command and the existing
private whole-owner replay. The ordinary recorder still refuses
generated locate, the ordinary live command still uses its cached-only
route, and the public replay entry still refuses stock readiness audit
tapes before materializing a world. Even the previous general private
stock-audit entry refuses tag 80; a distinct package-private locate
fixture entry must be explicitly chosen and requires both stock audit
input and recorded locate answers.

The recorder uses the existing short-lived CommandAccess checks
(same direct command, current connection/entity/UUID/dimension/source
pose and operator permission), with a deferred response only for the
explicit private owner. The replay attaches the same direct parser,
current actual peer and operator permission to the recorded Play
command. No default command permission or signed-chat verification is
relaxed. The private owner processes its map-read queue before a newly
accepted nearest answer, sends the actual nearest component to the
same current peer with existing system-chat visibility handling, and
processes the subsequent actual matched tag-80 read cut. This fixture
supports one pending direct Nether locate; no arbitrary nested,
cross-dimensional or general concurrent command route is claimed.

The private read cut waits only on a real stage job admitted by the
existing holder/epoch, permits and flight cap; the ordered level-44
and POI reads finish within this cut before another normal owner turn
can observe a pending starts Future. The explicit stage ticket
admission is refused outside that cut while the stock view tape is
bound. This is intentionally a verified isolated fixture, not the
native general managed-block/source-pass implementation: normal
interleaved border generation may occupy all flight slots, and the
owner refuses rather than bypass that limit or fake a completed job.
The test starts with actual saved player FULL and light-border ring
columns (radius 5), waits actual demanded FULL bodies sendable and
eight stable owner ticks, and leaves the unknown nearest candidate
outside that physical region. Natural mobs are disabled explicitly
for this fixture, not in the live default.

StockLocateAuditTcpTest used real local encrypted TCP clients Alex
(actual level-2 operator) and Steve (actual level-0 non-operator)
with fixed Nether seed 42 and source near (415,64,415). The same
native tag-80 late Asked slot 1, actual Answered 0 and Reads 0 are
recorded; read body contains the ordered coordinates (0,0),
(-15,-17), (-21,47) and arrives after the actual answer at (304,0,480).
Steve's unauthorized locate is actually refused. The actual client
receives the 381-byte response for the bastion; the two physical
starts-only rows are read, the generated map target parks in its
actual region, and the nearer probe-only candidate never parks. The
whole private owner replays actual recorded Play events, stock
readiness/work/completion/Play receipts, tag-80 arrivals, and terminal
shutdown without playing back captured packets. Two independent
captures/replays completed:

* 48 ticks, 162 actual outbound packets, zero packet/log differences;
  both saved-player NBT tag trees equal.
* 51 ticks, 157 actual outbound packets, zero packet/log differences;
  both saved-player tag trees and both raw saved player files equal.

In both, the exact decompressed 45,196-byte parked target is identical
across recording/replay, with the native 43,295-byte inner starts
SHA-256 witness, original three physical rows unchanged and no
nearest-probe save. Raw whole region timestamps/sector images are
not asserted identical; the player semantic comparison never
normalizes output or rewrites files. Public and ordinary private
replay guard refusals happen before copying the world.

This proves a complete private **captured TCP session → actual owner
replay** of one bounded generated direct locate under the isolated
configuration above. It is not an official Minecraft client or
general native timing/POI/managed-pass oracle, not public/default
generated locate, and not whole-server/source parity outside this
fixture. The diagnostic flag is created only by the explicit private
test entry and does not change normal stock admission or authentication.

## bounded real target-level source pump prerequisite

Native read_at/main_pass (network.calx) can wait inside the tick while
the target level's chunk source progresses, rather than advancing
another ordinary game tick. Its full pass also handles light/terrain
arrivals, dispatch, post-process waiting and entity visibility, and
has native pass recording/resumption rules. The private stock TCP
fixture above deliberately avoided contending normal generation.

A separate explicit **unrecorded private** managed-starts owner now
provides a bounded physical prerequisite to that broader source pass.
It requests the actual UNKNOWN level-44 demand and retries that
target before unrelated new centers. If its actual job cannot yet
be admitted or is still pending, an owner pump settles the existing
level graph, polls the actual already admitted FULL work through the
ordinary PlayerChunkWorkQueue at start budget zero, polls existing
actual LIGHT_BORDER work with canStart=false, and settles again before
retrying the same target. A completed real FULL can therefore
become sendable through its existing lighting/holder owner, a
completed saved border hint can retire without FULL promotion, and
their freed flight slots can admit the genuine starts worker. The
pump does not give unrelated new centers a job, advance a normal
simulation tick or age the requested ticket; it does not manufacture
a readiness result. A changed holder/epoch, unsupported stronger
demand, refused stage, unrelated worker error or bounded timeout
fails closed. Close abandons the private reader with ordinary UNKNOWN
expiry, without removing other requests' shared ticket.

ManagedStartsSourceOwnerTest physically saves the real stock FULL
neighbourhoods and uses the actual storage/worker owner with one
worker and two flight slots. In the first run two actual saved FULL
jobs occupy both slots (first actual read held by a latch); the
requested starts stage remains pending. After release, ordinary
owner polling installs a real existing FULL and the requested
level-44 stage proceeds. A third actual PREGEN demand is never
launched by the managed pump. The next run exercises the actual
saved LIGHT_BORDER probe and a separately launched real FULL job
occupying the two slots; polling retires the real completed border
read hint without promoting it, and the next starts stage proceeds.
Two independent native 0a957126 starts witnesses (6,872 and 42,790
bytes) match exactly and park only on ordinary expiry. Existing
physical FULL/border slots remain unchanged, supplied game time is
unchanged, the target is never FULL, withdrawn demand is refused,
and an ordinary stock diagnostic tape cannot enter this owner.

This is the real target-level existing-work reception prerequisite,
not a complete native managed pass: new normal dispatch/priority
policy, post-process/event/visibility cross-cut ordering, and native
pass stepped recording and replay remain to be integrated. The
private TCP synchronous read cut is unchanged. No public locate
activation or replay-guard change is made.

## private recorded target-level PASS/PASSED source steps

The separate explicit managed-starts owner has a private recorded mode.
Native link.pass_step/link.pass_end use tags 34/35; we admit only their
empty-body, no-plugin-terrain form, at the actual incomplete/reached
decisions of this bounded target-level pass. The requested live
UNKNOWN-44 demand exists before stepping. Each incomplete cut records
a PASS before the ordinary real existing-work reception: settle the
actual target graph, poll existing FULL and LIGHT_BORDER jobs at zero
new-center budget, settle again and retry the actual target stage.
PASSED is emitted only for the reached real stage. On replay the
terminal marker is also checked before making the actual stage or
its detached POI plan visible. This owner does not fabricate a step,
job, readiness, holder, POI, generated body or completion from tape.

The existing private stock work/actual Future receipt codecs extend
their enums at the end for POLL_BORDER and STARTS. The former observes
the real existing border owner only, with canStart=false. STARTS is
issued/admitted against the actual level-44 holder serial and
uninterrupted starts epoch, and its genuine Future is owned by the
existing stock completion audit. Pending, succeeded/failed and
withdrawn observations use that audit instead of direct wall-time
readiness. Thus an early actual Future on replay remains pending
until the recorded owner observation; a recorded terminal observation
waits only for the already admitted actual job. The actual pass
uses these observations and verifies step/end markers, not a
recorded substitute for a worker result. Ordinary private synchronous
stable TCP locate capture is unchanged and does not acquire this
recorded managed-pass mode.

RecordedManagedStartsOwnerTest physically starts the same saturated
saved FULL fixture and the separate mixed existing LIGHT_BORDER/FULL
fixture, with real worker gates and a real starts demand in each
pass. A fresh snapshot replay deliberately has the original actual
workers ready early, yet consumes the same owner pending cuts,
POLL_BORDER and STARTS identities, and actual pass-step count. Three
independent captures/replays completed with 22, 20, and 22 actual
PASS steps, respectively, each with exactly two PASSED ends and two
actual STARTS issue/admissions with distinct holder/epoch identities.
The two physical parked starts documents are bytewise identical
(53,464 decompressed bytes total, including 49,662 native-oracle
inner starts bytes); existing FULL/border files remain unchanged,
no unrelated new center or normal simulation time is advanced, and
the real empty-peer terminal owner drain completes. Earlier PASSED,
nonempty PASS terrain payload, and a nonempty actual terminal PASSED
all refuse without exposing/parking a target. In particular the
late malformed end is rejected before installing the detached stage
or POI acceptance. A separate ordinary private whole-driver guard
rejects recordings containing native managed-pass tags before
materializing any destination.

This is private recorded **existing-work source reception** inside
one explicit managed pass cut, not a native complete managedBlock or
Play/TCP managed replay. It does not record actual plugin terrain,
general dispatch/priority changes, arbitrary interleaved commands,
post-process/event visibility or native source-pass callback timing.
Public/default managed locate scheduling remains disabled, and all
whole-driver entries continue rejecting managed-pass tape tags.

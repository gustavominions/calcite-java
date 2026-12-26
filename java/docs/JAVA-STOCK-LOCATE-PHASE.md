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
set and the map pass can require a real STRUCTURE_STARTS ticket/read; the Java FULL ticket owner
still does not admit that stage. No synthetic generated read or public replay activation is added.

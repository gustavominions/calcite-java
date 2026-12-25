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

The live packet/command dispatcher still has no locate worker and no
invocation of this phase. Do not claim the user-facing locate command,
production packet-phase schedule, or general native/Java replay is
implemented. The whole-server tag-80 guard remains in place. The explicit
phase API is tested with controlled eligibility (the same kind of cut the
native CAL-3075 tests hold/release), not a claim about actual worker timing.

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

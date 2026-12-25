# saved-start observations and bounded locate proof

For CAL-3075 (#1749), the stock ticket owner now has a read-only start
observation alongside its pre-existing geometry lookup. This mirrors the
important distinction between an observed raw saved start and a loaded
valid start. A physical scan at exactly `structure_starts` has
`stored=true` but no known structures, because native `has_references`
is strictly later than `has_starts`. A later saved status exposes its
actual structures compound, including raw compound start keys whose
pieces would be dropped when loaded. An empty starts compound is a
known empty set; a missing slot, missing starts compound, or earlier
status is not. Held full columns use their decoded valid-start index
before consulting storage. The receipt does not create a holder, write
the region, or take a ticket. An old/relocated/malformed physical chunk
does not silently stand in for native partial datafix.

The actual stock Nether generator/level can consume these receipts to
prove a positive result for the pinned unkeyed `nether_complexes`
placement, fortress or bastion, individually, in that dimension. The
proof follows Calx's two passes: nearest-sector search ordered by
(distance, x, z), stopping at its geometric lower bound, then the
vanilla map search in edge order. Both passes share the same read cache
as the native generator worker and keep their ordered physical scans
separately as tag 80 answer/read payloads. If either pass must probe an
unknown start, or reaches this slice's smaller bounded search cap, no
positive proof is returned. No fallback dimension, negated result,
structure tag, protected seed, non-stock registry, timing claim or
generated read is supplied. `nanos` remains zero on these proof payloads.

This is not a live player command yet: the production scheduler still
needs to install the delayed second receipt at the actual recorded tick,
apply any new STRUCTURE_STARTS reads on the owner, and retain native
per-level known-start scans across commands. The existing command
permissions and dispatcher are unchanged. The whole-server replay guard
from tag 80 remains in effect; this proof does not loosen it.

## focused physical receipt

`StockKnownLocateOwnerTest` uses genuine stock Nether assets, a leased
real saved world and physical disposable Anvil regions. Given native
seed 42, source (415,64,415), empty centre and a saved fortress, the
answer is (304,0,480). The answer stage observes (0,0), (19,30); the
separate map stage observes (-15,-17), (-5,12), (-21,47), (13,-18),
with no new chunk reads. The actual tag 80 owner records and consumes
the two receipts at distinct ticks. The unchanged Anvil images, no
new tickets or FULL holders, strict stage boundary, raw dropped
start, ignored noncompound key, known empty, unknown absent storage,
real held valid start and wrong-thread refusal are tested. Searching
for a different structure requiring unknown reads refuses. Existing
unheld-structure geometry remains independent of this stricter scan.

`java/tools/reference/locate_nether_cells.calx` independently emits the
nine placement cells using the pinned native WorldgenRandom unkeyed
seed method and legacy bounded draws (compiler ff3db0faa, source
0a957126, exact coordinates above). It can be built in a small disposable
source tree with native random, hash and java modules. It is not a
native server replay or a whole generator run.

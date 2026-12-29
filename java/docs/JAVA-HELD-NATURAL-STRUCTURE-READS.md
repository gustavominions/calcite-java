# held natural-spawn structure reads

Source: `src/server/level.calx::structure_mobs_for`,
`read_references`, `read_starts_of`, and `src/world/chunk_reads.calx`.
The ordinary stock natural-spawn owner now shares the four native last-read
slots with the FULL/BIOMES/STRUCTURE_REFERENCES holders. A reference lookup
on its current FULL column asks for STRUCTURE_REFERENCES (rank 36).
For a relevant override whose complete ordered start set is already
published as physical FULL, the owner asks for each STRUCTURE_STARTS
(rank 44). It reads the already-held structure index without draining
inhabited state or taking a generation lease, and continues reading
starts even after finding the first matching geometry. Irrelevant
categories do not ask for their starts. A failed nether-brick fortress
route rereads references before general overrides, as the native route
does, including when four starts displaced its former reference slot.

The shared pending cache retains independent ranks 33/36/44 at one
coordinate, ordered by physical source read. Cached hits never promote
or renew; stale holder generations cannot issue deferred reads. The
complete-start test only uses published physical FULL documents, never an
unheld proto or detached disk lookup. Existing saved geometry fallback
still works when a referenced start is unheld, but a partial set cannot
synthesize rank-44 receipts. Recorded and split-region owners remain
outside this scoped read lane. No new spawning rule, permission,
generation path, location-advancement predicate, or remote admission.

`HeldNaturalStructureReadTest` uses seven real held FULL columns and an
unheld saved proto in one physical Anvil file, with stock spawn tables
from the pinned server data. It checks two ordered fortress starts (even
after the first geometry match), three ranks coexisting at the source,
non-promoting repeated hits, expiry, unqualified generations, category
control, and both nether-brick branches. The failed branch evicts the
reference slot with four starts and must reacquire rank 36 after the
original ticket expired. The mixed-held/disk geometry remains correct
without a new rank-44 ticket or FULL demand. Physical region bytes are
unchanged. The previous Java runtime fails the first actual read-order
comparison. The existing unheld-start, 180 stock-structure selections
and natural spawn RNG/room gates also pass.

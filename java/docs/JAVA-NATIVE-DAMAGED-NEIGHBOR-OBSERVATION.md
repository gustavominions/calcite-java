# Independent newer terrain beside a damaged MCA neighbor

Native CAL-3208 / D2678
[ce8dc187](https://github.com/ellipog/calcite/commit/ce8dc187)
makes `saved_chunk` treat an actually readable selected record as
readable even when a different region header slot reports a problem.
The native `cal_3208.newest_left_out` case keeps chunk 70 (physical
`LastUpdate=50`, readable journal fallback time 10) despite chunk 71's
location pointing beyond its MCA, and restores the other older and
entity records. An oversized newest record does not by itself make
the readable older journal record authoritative over a strictly newer
saved terrain slot.

The existing ordinary unmarked mixed oversized stock entity/terrain
recovery owner now permits that precise independent observation. The
current MCA must be an existing bounded (at most 64 MiB) regular
private file with complete 8 KiB header and exact physical identity.
Every other invalid allocation must point wholly beyond the physical
file; all actual in-range allocations must be valid and disjoint.
No truncated header, overlap, partial allocation, missing/damaged
selected location, external/orphan sidecar, or broader salvage is
allowed. Every selected terrain record in this particular observed
MCA must have a newest oversized journal image, a readable prior
fallback and a typed inline current body strictly newer by
`LastUpdate`. A normal readable latest journal record or a selected
slot needing restoration in this damaged MCA is still refused.
The usual healthy-region/entity owner continues without new authority.

The existing checksummed `mixed-terrain` witness family identifies
this precise observed source by `damaged:` plus a complete
domain-separated SHA-256 of the whole raw MCA and the selected
physical header/time/body. Old normal witness bytes are unchanged.
Only that existing mixed-terrain family recognizes the typed digest;
a formerly damaged read-only selection cannot later appear as an
already-applied ordinary fallback. Every observation uses a held
read-only descriptor and verifies identity, exact extent, signed raw
header/body and modification time; the entire raw digest is checked
again at held callbacks and completion. Archive the original whole
MCA before any other healthy publication; current and kept raw
witnesses must match on actual resume and retirement. A missing
observed archive is reconstructed only from the exact still-current
source. No write, padding repair, matched-record reissue or data
force is issued to the damaged world MCA itself. This is a
conservative read-only boundary, not authority to repair damaged
regions or reissue arbitrary unknown terrain.

Actual test adds native-shaped independent chunk 70/71 to the
previously proved mixed source with real `ItemEntityAnvil`
journalled original entities. Exact original ordinary journal
prefix remains unchanged. One retained observed independent MCA
and nine actual healthy replacements; private copy and ordinary
cold startup agree, original MCA bytes/inode/mtime and signed slot
header are exact. JFR observes no FileWrite or FileForce to the
damaged world MCA. Two actual halted JVMs stop after the observed
archive and after all healthy region publication, then exact cold
recovery archives the same whole original MCA and complete source
journal. Seven negative original-source controls (selected target
damaged, allocation overlap, partial out-of-range, truncated header,
current not newer, orphan external, ordinary latest readable)
refuse without changing healthy entities or source journal. Three
actual stale cuts change a different raw header during the
before-image callback, repair the observed header and substitute
the readable fallback before resume, or alter the kept raw MCA.
Each refuses; restoring only the isolated fixture mutation permits
the same exact journal to finish cold. The callback failure occurs
before any healthy region publication.

The native source and fixture semantics were compared to the exact
upstream revision, not a new full native server execution. The
ordinary unmarked mixed stock owner is the existing verified scope;
pure-terrain/mixed timed cases, damaged selected slot or MCA needing
actual writes, independent orphan/external sources, arbitrary
provider and native plugin-file tombstones remain outside this
change. No whole CAL-3208 closure asserted.

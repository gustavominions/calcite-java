# Native timed written-past recovery: stock command storage

Source CAL-3247 / #1838 at native 0a957126:
`storage.rescue.older_than_world` compares an existing nonempty world's
ordinary file's modified milliseconds strictly greater than the timed
mark's own modified milliseconds. `world.command_storage` describes the
actual stock namespace file as `data/<namespace>/command_storage.dat`,
with saved `contents` mapping resource paths to compounds.

Admit this canonical current-version GZIP saved-data envelope only,
with exact resource namespace filename, root DataVersion/data,
data.contents compound, and valid resource-path compound entries.
The pending journal record and actual current readable regular primary
must both validate. A namespace with empty contents is still a
nonempty valid file; a missing/empty file is not an admitted timed
source. No generic saved-data/level/progress, historical migration,
plugin/provider, external-record, mark-all metadata or multi-journal
origin is accepted here.

The existing exact timed attempt selection and before-image checks
generalize to this stock file family. The force-synced timed-past.bin
adds a canonical sorted command-storage-sha256 section containing
each original file's raw digest. Previously admitted player and
terrain-only/mixed sidecars are byte-identical when the new family
is absent. On resume, retained files must match their original raw
bytes and replaced files may only match the original or intended
journal image; where already changed, the kept original must match
its digest. No recomputation from later mtimes, no recovery if
the witness or before-image is missing or changed. A mixed command
and ordinary inline terrain cut retains the existing distinct signed
region timestamp threshold and physical slot witnesses. The exact
level identity, world lock, staged writes, force, archive and provider
fences remain the existing stock recovery owners.

The disposable JDK21 test creates two real successive stock
CommandStorage writes in each of three namespaces, with their six
actual journal frames. It makes the earlier committed current files
visible at 98,000 / 99,000 / 100,000 ms against a timed mark mtime
99,000; earlier/equal replay, later is retained. The equal file's
last compound is removed by the real owner, retaining a valid saved
empty contents compound. Actual preview, private copy, cold load
by the stock command-storage owner, exact archive, a resumed cut
with resurfaced old bytes and later mtime, and an interrupted mixed
cut after actual command publication and before inline region save
verify exact bytes and journal/witness. Twelve malformed/policy/
unknown-image and before-image controls refuse. This is a source-
derived physical Java fixture, not a native binary or power-loss claim.

Follow-up: [stock stopwatches](JAVA-NATIVE-TIMED-STOPWATCHES.md) admits its exact canonical saved map in the same guarded timed cut; other generic saved data remains refused.

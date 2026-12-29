# physical selected world pack ZIP directory

Upstream source `0a957126`, `pack/repository.calx::stamp_zip_captured`,
`zip_cd_bounds_in_bytes`, and `pack/resources.calx::Pack.in_archive` / `finish`:
a ZIP pack is read from a complete central directory. A local-header reader
alone is not that owner, and can return entries from an incomplete archive.

The physical Java `ServerDataPacks.archive` capture previously used only
`ZipInputStream`. Its captured resource maps could include an archive whose
final directory was missing. The detached virtual `DirectoryPackProbe`
already required the central directory, but did not protect this physical
owner.

The ordinary ZIP32/ZIP64 directory is now read in order through positional
reads of the same held NOFOLLOW file channel as the existing local stream.
Each central row has bounded extents and a corresponding local header;
the existing payload reader checks the actual size, compression method,
CRC and member identity before a captured resource can be retained. Finish
requires matching counts and a complete directory. Only one central row
is held at once. The immutable resource map is still published only after
successful capture, and reader call sites never reopen the pack.

The same entry/file/total-byte limits and path checks remain. Empty
directory entries and ZIP64 directory counts remain supported. Duplicate
names in an ordinary archive retain the final central/local occurrence as
native `finish` does. Central/local order disagreement, unknown compression,
multi-disk, missing/truncated or inconsistent directories are refused in the
physical owner; this is not a claim of all native unusual ZIP formats or
native diagnostic/log continuation. No data is extracted, no host path
authority or pack/registry admission is widened.

The native `physical_pack_zip_directory_fixture.calx` generates two actual
archives, supplies them to `Pack.in_archive` and `Resources.list`, and proves
a truncated fixture has no valid native ZIP. Java writes the fixture bytes
in private physical world folders and captures both and saved-left-only
selections. The exact five ordered winning rows match the native archive
and pack owner: stored/deflated bodies, duplicate names, overlay priority,
and filtering. The already-held capture survives a changed fixture file;
a new capture refuses it and a repaired cold capture restores the same rows.
A standard descriptor ZIP with an ignored UTF-8 entry and an ordinary
65,536-entry ZIP64 end/count both retain their existing supported behavior.
The prior compiled physical owner fails the truncated-fixture refusal.

Regenerate the independent reference in the pinned Calx checkout:

```
calx build --release src/physical_pack_zip_directory_fixture.calx -o /tmp/physical-pack-zip-directory
/tmp/physical-pack-zip-directory > java/src/test/resources/calcite/pack/physical-zip-native.tsv
```

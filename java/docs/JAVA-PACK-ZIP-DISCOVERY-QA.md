# local ZIP and folder discovery oracle regression

The old `DirectoryPackProbeTest` expected an ordinary `.zip` file and a
folder whose name contains a space to be outside its supported slice.
The existing captured pack owner now discovers both, matching pinned Calx
`src/pack/repository.calx::world_packs_live` and its real `rig.packs` probe.
These are stale test expectations, not production defects.

Replace only those two obsolete negative expectations. Native
`pack_zip_discovery_fixture.calx` runs `rig.packs::run_packs` against the
pinned official 26.4.1 server archive, using actual per-case private world
folders and native-produced stored ZIP bytes. The five input cases are:
malformed nonempty `p.zip` (the original JSON bytes), zero-byte `p.zip`,
valid empty ZIP, the original folder `bad name`, and a valid ZIP beside a
folder pack with a current-format overlay and both shared and unique
resources. The witnesses store only generated test input ZIP bytes, native
transcript lengths and SHA-256; no official archive resources are copied into
the repository. The malformed and empty inputs additionally check the
actual decoded error and missing-metadata warning text, and ensure neither
appears in discovered packs, enabled packs or disabled packs. The complete
native valid ZIP/folder transcript includes discovery, selection, resource
owners and bytes, including the compatible overlay winner.

The original twelve sealed transcript hashes and all remaining deliberate
negative cases still execute unchanged and pass on Linux with JDK 21. Both
the original compiled Java main classes and the passive metadata candidate
pass the corrected test with all five additional native transcript hashes
and exact lengths. No production code, file access rules, archive limits or
validation gates changed. Regenerate from the pinned Calx source with the
native compiler and local pinned official archive:

```
calx build --release src/pack_zip_discovery_fixture.calx -o /tmp/pack-zip-discovery
/tmp/pack-zip-discovery /path/to/server-26.4.1.jar > pack-zip-discovery-native.tsv
```

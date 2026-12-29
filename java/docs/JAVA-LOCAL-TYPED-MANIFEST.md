# Ordinary typed local plugin manifest metadata

The earlier selected-source asset mode and pinned detached bundle data
mode now share the same bounded ordinary typed manifest decoder. It
admits the normal bare-key string and typed declaration family from
native `plugin/manifest.calx`:

- literal ID/name/version/API, Minecraft pin, protocol integer or array,
  relative main path, boolean reloadable;
- ordered de-duplicated capability requests and query/act/undo service
  names, native data-folder name and paired request;
- hard and soft dependency tables with native version requirements,
  no self or duplicate dependency;
- ordinary directory strings, tags and commands arrays, description and
  translation asset names, typed compatibility row arrays, and ordinary
  port metadata and credits.

The lexical subset accepts decimal signed 64-bit integers, booleans,
plain single-line basic/literal strings without escapes, flat arrays
with comments/trailing commas/multiline layout, and the above explicit
tables. It is intentionally not general TOML: general dotted/quoted keys,
escaped/multiline strings, inline tables, dates/floats, nested arrays,
nested client-mod metadata, and other unsupported grammar are refused.
The source document is capped at 1 MiB, with bounded values, arrays and
rows. No user-provided paths are opened based on manifest fields;
description/translation page names only filter fixed assets already
selected under the local root. All capability/service fields are
declarations, never grants. The native Version/VersionRequirement and
relative main validation owners are reused.

The existing local packer also accepts a non-first literal ID from the
complete typed family. Its previous minimal first-literal-ID path remains
available (packing incomplete metadata still is not directory approval).

A separate actual local command inspects the same checked bundle bytes
as the canonical directory structural preflight:

```sh
java -jar calcite.jar --inspect-plugin-metadata LOCAL_CALCITE
```

It reads the existing bounded manifest bytes from their verified
size/CRC in the physical ZIP, with the same archive digest and structural
limits; it does not reopen a mutable alternate manifest. It checks
ordinary typed metadata, native strict directory release semver (unlike
loader versions, three numeric components; build metadata omitted),
reserved directory ID, manifest Minecraft/protocol compatibility pins,
duplicate ordinary rows, and page-file existence and byte ceilings.
This is not full directory listing/content validation, loader acceptance,
security/trust inspection or store approval. The existing structural-only
command keeps its former meaning and never demands a valid manifest.
No remote page is fetched and no plugin or guest is loaded.

Native witness: build `local_typed_manifest_fixture.calx` within
the pinned native repository. Run `LocalTypedManifestTest NATIVE_REFERENCE`.
The fixture calls original `Manifest.parse`, `listing_of`,
`release_version`, actual source `snapshot` and `merge`. The ordinary
manifest row output matches Java (13 rows); the native stored 338-byte
ZIP is identical (SHA-1 `0661da8439793fb54978530ec19c3cd427061bac`).
The test also uses the actual selected-source CLI, canonical local
bundle builder/metadata inspection, and pinned detached native bundle
data pack owner; normal world startup remains unchanged. Malformed
typed declarations and incompatible directory release/protocol facts
are exercised separately.

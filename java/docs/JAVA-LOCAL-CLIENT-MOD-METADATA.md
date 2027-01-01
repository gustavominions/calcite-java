# Native local client-mod listing metadata

At pinned Calcite `0a957126`, `plugin/directory_listing.calx` accepts
compatibility rows describing which client mod/version and loader/version
players install, plus an optional ordered table of client mod names and
versions. The prior Java bounded local manifest reader refused these
ordinary documented nested table spellings before the read-only directory
listing inspector could see them.

The explicit local metadata inspection now reads `[directory.compatibility.players]`
and its `[directory.compatibility.players.dependencies]` table, or an inline
players/dependencies table in the same exact location. The fields belong to
the most recent compatibility row; multiple rows retain independent mod
fields and ordered dependencies. Quoted dependency names, including visible
spaces and literal dots, are descriptive text, never a path. The only added
nested value grammar is this fixed two-level metadata schema; normal
bounded value/key/table counts, decoded duplicates, type and Unicode checks
remain in effect. The native diagnostic order for missing/wrong fields,
unknown mod keys, invalid dependency names/values, incompatible row pins and
duplicate canonical rows is preserved. Absent players and `no_client_install`
retain their original meanings. Client dependencies remain distinct from
the manifest's hard server dependencies; soft dependencies do not appear
in the compatibility member.

This is **explicit read-only metadata inspection only**. The prior
`LocalAssetManifest.inspect` selected-asset/identity family still refuses
client-mod declarations, including detached data-pack identity, loose
selected-source assets, pinned-bundle resource assets and the non-first-ID
packing fallback. The existing minimal first-literal-ID bundle writer can
already pack the inert manifest for inspection, not approve it. No client
negotiation/loading, download, runtime permission/capability, guest ABI,
store upload, new path lookup or external connection is introduced.

`local_client_mod_metadata_fixture.calx` actually invokes native
`Manifest.parse`, `listing_of` and `listed_members` using compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`, LLVM 23.1.5. The 29 native fixture
rows are checked by `LocalClientModMetadataTest`:

- 9 valid listings with byte-for-byte equal compact canonical compatibility
  JSON projections, including both table forms, no/empty dependency table,
  independent mod rows, quoted names and distinct client mods on otherwise
  identical server rows;
- 16 exact ordered native diagnostics (including reordered-dependency
  duplicates, missing/wrong fields, hidden/blank names, wrong types and pins);
- 4 native lexical refusal cases for table collision or duplicate decoded keys.

Three actual checked canonical local bundle artifacts round-trip the same
client metadata under separate table spellings; repeated cold inspection
returns the same artifact digest and typed rows. Loose and pinned resource
selection and the existing detached pack identity gate remain refused for
all three, with no resource archive published. A fourth ordinary
`no_client_install` bundle still produces the unchanged 354-byte selected
resource ZIP, SHA-1 `a005d78e74b2f3623cc248eca02999621958cdee`.
The prior Java explicit metadata inspector fails the first valid nested
fixture. Existing 41-bundle listing and typed-manifest regressions pass
under `-ea`, without rerunning their separate older native comparators.
This is a local bounded metadata schema owner, not general TOML, directory
service, client compatibility negotiation, or whole revision parity.

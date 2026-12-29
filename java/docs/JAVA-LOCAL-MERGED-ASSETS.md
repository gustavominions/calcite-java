# Native local resource asset merge

The operator may preselect asset-only staging trees and use their desired
load order:

```sh
java -jar calcite.jar --pack-resource-assets merged.zip one=/local/selected-one two=/local/selected-two
```

Each root is a real already selected staging directory. Only its fixed
`assets/` tree is inspected, with namespace files beneath it; direct
children like `assets/about.md` are not client files. Staging mode refuses
a root containing `plugin.toml`. For explicitly selected local source roots
with ordinary literal manifests there is a separate opt-in:

```sh
java -jar calcite.jar --pack-resource-plugin-assets merged.zip one=/local/source-one two=/local/source-two
```

Source mode reads only the fixed bounded `plugin.toml` and `assets/` tree.
It requires a matching literal id, version and api_version. The shared
bounded ordinary typed manifest reader also accepts boolean reloadable,
decimal protocol/pin lists, capability/service arrays, dependency tables,
ordinary `[directory]` and `[[directory.compatibility]]` rows, and the
ordinary port credits table. Arrays may span lines and contain comments.
Escaped or multiline string literals, general dotted/quoted keys, nested
client-mod tables, inline tables and other unsupported TOML grammar fail
closed before output. See [local manifest metadata](JAVA-LOCAL-TYPED-MANIFEST.md). The native
`description_file` and `translations_file` page paths are excluded by
exact name, never opened based on manifest text. The manifest digest
and selected asset receipts are rechecked before publication. A source
with page files only makes no ZIP. No executable, code, remote input,
plugin loader or guest authority is used.
A local preselected bundle can also supply its ordinary assets:

```sh
java -jar calcite.jar --pack-resource-bundle-assets merged.zip one=SHA256=/local/one.calcite two=SHA256=/local/two.calcite
```

Each archive is explicitly SHA-256 pinned and must have the matching
typed literal manifest. One private snapshot copy is hashed and checked
with the existing bounded bundle inspection. Selected namespace asset
entries (not page references or direct root assets) are inflated exactly
once into a flat private spool with exact length and CRC. Archive names
are never extraction paths and code/native libraries are not loaded.
The original archive copy is retired immediately after capture; the
immutable spool holds the selected content, independent of the caller's
mutable bundle. Bundle entries retain native central-directory order for
conflict reports. The programmatic selected-input owner may mix source,
staging and bundle inputs in explicit order. A separate 500 MiB local
aggregate selected-bundle spool ceiling bounds this adapter; native
per-bundle/entry and merged limits still apply. All private copies are
retired when building returns or fails. The final stored ZIP still
flows through the same existing explicit pinned publication worker.

The labels are provenance only. For each exact name, the last explicitly
selected owner wins and every overwrite is reported in load order. Names
are portable, case/folder conflicts fail closed, absent assets make no ZIP.

The stored ZIP32 encoding follows native `plugin/resource_assets.calx` and
Calx `std.zip.Writer` level 0: generated plugin assets metadata first,
sorted winners, date 1980-01-01, UTF-8 flag, Unix mode 0100644, exact CRCs,
and no data descriptors. Data is streamed through one 64 KiB buffer into a
private staged ZIP, and the SHA-1 is computed over the final bytes. The
native per-source 16,384-file/128 MiB individual/250 MiB raw limits and
merged 16,384-file/250 MiB raw ceilings are checked; the complete stored
ZIP must also fit the current pinned download owner's 250 MiB limit.
This local adapter bounds selected roots to 64 and total observations to
65,536. An occupied output is never replaced.

The resulting exact artifact and printed SHA-1 are accepted by the
existing explicit local holder's `--next-local-plugin-pack ZIP
--next-local-plugin-pack-sha1 SHA1` worker. Ordinary trusted local stdin
`refresh-registry` remains the only publication trigger; no auth, guest,
remote, custom registry or automatic plugin reload authority is added.
On a successful committed change a clean same-holder successor carries
the immutable served copy, not mutable operator input (see
[JAVA-LOCAL-PLUGIN-PACK.md](JAVA-LOCAL-PLUGIN-PACK.md)).

Native witness: build `java/tools/reference/merged_local_assets_fixture.calx`
within `src/` of Calx 0a957126 and execute it with a new output path.
Native SHA-1 `a37171c815857ab2c046673d20495832943abce9`; native SHA-256
`da4c3dc9c8fac8476a8d663d81c9f03cf03c674a03dd1a10b7686c3ab3a8c544`.
The 734-byte result is compared in full by
`calcite.world.LocalMergedResourcePackTest NATIVE_ZIP` (the pinned hash
is checked even without the external fixture). With
`CALCITE_TEST_PLAY_ASSETS` the same test drives actual holder JVMs,
pinned worker publication, old 404/new exact HTTP bytes after original
input mutation, and cold successor durable shutdown.

Independent native source witness `local_source_asset_manifest_fixture.calx`
calls actual `snapshot` for three source artifacts with literal manifests,
excludes description/translations and root page files, and calls native
`merge` for the two contributing sources. 622 bytes, SHA-1
`ee5f378b82bc191d107b68f0a8adc070fb1ee6e6`, SHA-256
`1c850b70852dc307fb0100b5bc530accb4dd3a3a8660daf93a46d5fee6edf402`.
`LocalSourceAssetManifestTest NATIVE_ZIP` compares the exact bytes,
positive/negative manifest cases, page-only omission and actual pinned
worker/clean holder successor when full stock assets are present.

Independent actual bundle/source snapshot witness:
`local_bundle_assets_merge_fixture.calx` invokes native
`read_bundle/snapshot/merge` over two local archives (including
non-lexical central record order) and one source tree. Native bundle-only
ZIP SHA-1 `f1eb83490fff88257ab49fe5f573b0284677214c`; mixed ZIP SHA-1
`3e49bfe51b5f1cd38cf7df31a562fe48ae4dfbd1`.
`LocalBundleAssetSnapshotTest NATIVE_DIR NATIVE_TSV` checks both byte
images, actual native input archives, exact conflict order and model
winner, typed page-only omission, private pin/source mutation and an
actual 128 MiB selected asset under 150 MiB heap. With stock play
assets it also drives real local publication and a clean cold restart.

#1747 remains partial for automatic plugin discovery, dynamic loader
ordering, general TOML and live plugin owner tracking. The model-owner
map is provenance only, not a rendering grant.

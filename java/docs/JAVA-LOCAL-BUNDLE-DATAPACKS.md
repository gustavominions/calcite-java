# Detached local native bundle data packs (D2686 / #1833)

The existing local bundle writer and structural directory preflight are
unchanged. A separate explicit local projection uses the real
`ServerDataPacks` resource selection and stacking code:

```sh
java -jar calcite.jar --inspect-plugin-datapacks WORLD sample=SHA256=/local/sample.calcite
```

Every artifact is named and pinned by the operator; the order of the
arguments is the selected plugin order. The detached inspection reads
only the supplied world's existing `datapacks/` and the bounded local
bundle. Its initial selection is vanilla; the programmatic inspection API
can also supply existing saved enabled/disabled names. Nothing modifies the
world, its saves or plugin configuration. This command is not a loader,
plugin discovery, trust grant, registry install, online activation or upload.

The existing `LegacyBundle` inspection verifies names/clashes, the archive
and manifest limits, and computes native sorted name/CRC/size data hash.
The same narrow complete literal manifest family used for explicit
source assets verifies the selected ID; unsupported manifest forms
are refused. An entry for the current native platform must be present,
but its contents are never loaded or executed. The archive's SHA-256 is
verified before and after capture, each selected data file's length and
CRC are checked, and only `data/` and root `pack.mcmeta` enter the detached
resource owner. No extraction to disk or mutable path remains. The
existing resource owner retains its 32 MiB per-data-file and 512 MiB
aggregate limits; root bundle metadata has the native 1 MiB bound.

Missing root metadata yields the native default compatible plugin pack;
without data files there is no such pack. Existing invalid/missing pack
object diagnostics omit the pack. A boolean true at
`calcite.below_world` places the selected plugin immediately above
vanilla, with other low plugins in selection order, and high plugins
after the world's packs. String "true" is not true. Explicit reselect
continues to keep the caller's exact order. This also updates the shared
`PackOrder` boot/reload ordering helper. Ordinary world startup makes
the existing no-bundle call, so this cannot automatically admit a plugin.

Independent witness: compile
`java/tools/reference/local_bundle_pack_order_fixture.calx` in native
Calcite 0a957126, then run with a new scratch directory. It creates
five inert native-shaped artifacts, uses original `read_bundle`,
`extract_tree`, `extract_entry`, `pack.repository.discover/select/open`,
and prints data hash, selected IDs and winner. Do not execute the dummy
library bytes. `calcite.pack.LocalBundlePackOrderTest` builds separate
physical Java artifacts and compares all five source-derived rows;
with the native TSV and directory arguments it also reads the native
artifacts directly. No native plugin code runs in either fixture.

The five native data hashes distinguish absent, ordinary, below-world,
string-typed, and invalid metadata. Metadata below-world gives
`vanilla,plugin/sample,file/own` and the actual world recipe wins;
the ordinary and default metadata give
`vanilla,file/own,plugin/sample` and the plugin recipe wins. Invalid
metadata omits the plugin. Live native loader/cache activation,
trust/authentication, general manifests, directory store acceptance
and external upload remain separate.

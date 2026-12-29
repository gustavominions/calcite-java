# Data-pack selection

`PackOrder` takes descriptors in repository order. It ports startup selection,
explicit reselection, reload reconciliation, new pack ordering, and default
insertion from `src/pack/repository.calx`. It returns selected descriptor
indices, enabled and disabled IDs, the union of active feature flags, and
the startup diagnostics in order. Safe mode skips ordinary pack selection
but still honors forced feature flags on an existing world, as pinned Calcite
does. Explicit reselection keeps repeats and does not force vanilla.

This is an in-memory port. Discovery, reading pack metadata and contents,
registry loading and the server lifecycle are not exercised. These standalone
checks do not count any complete `packs` oracle case as passed.

## Native comparison

`PackOrderTest` compares 30 rows and `PackSelectionTest` compares 18 rows
against Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80` with compiler
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`. The fixtures build synthetic
descriptors using the public in-memory reader, then call the original
selection functions.

To regenerate, copy `java/tools/reference/pack_order_fixture.calx` and
`pack_selection_fixture.calx` into `src/` in a disposable copy of the pinned
source. Only in that copy, append this test-only constructor to
`src/pack/repository.calx` so the selection fixture can construct a repository
with an empty archive list:

```calx
pub fn fixture_repository(packs: own List<Found>) -> Repository {
    return Repository { packs: packs, archives: [] }
}
```

From the disposable source root:

```sh
calx build src/pack_order_fixture.calx -o /tmp/calcite-pack-order-reference
calx build src/pack_selection_fixture.calx -o /tmp/calcite-pack-selection-reference
/tmp/calcite-pack-order-reference > pack-order-native.tsv
/tmp/calcite-pack-selection-reference > pack-selection-native.tsv
```

## Format compatibility

`PackFormat` validates already decoded pack and overlay declarations against
the pinned data pack format (129.0). It reports the resolved lower and upper
bounds or the original diagnostic, and classifies a valid range as too old,
too new, compatible, or unknown. The JSON codecs, fallback descriptions,
feature metadata and filter parsing are separate.

`PackFormatTest` matches 32 exact bounds, compatibility values and errors
from pinned `pack.meta`. To reproduce, append
`java/tools/reference/pack_format_cases.calx` to `src/pack/meta.calx` in the
disposable pinned source checkout. The appended fixture calls the original
validator with in-memory values and doesn't change it.

```sh
calx build src/pack/meta.calx -o /tmp/calcite-pack-format-reference
/tmp/calcite-pack-format-reference > pack-format-native.tsv
```

## In-memory metadata decoder

`PackMetadata.decode` reads the first JSON value from supplied text. It
decodes format declarations, identifies known feature flags, selects overlays
for the current format in declaration order, and preserves the warning
order. If the format declaration fails but the supported description is
readable, the pack keeps that description and reports unknown compatibility.

The supported description family comprises literal strings, literal and
translated objects, passive keybind labels, atlas sprites, and component
lists. Explicit matching `type` is allowed, with native canonical output
omitting it. Atlas identifiers and fallback components remain text metadata
only; the default blocks atlas is omitted. Translation arguments can be
components, booleans, or exact signed-64-bit integer-valued numbers. Color,
boolean flags, font and insertion text preserve the existing component owner;
shadow color supports native signed ARGB integer and four finite bounded
float channels (`Mth.floor(channel * 255f)` and low eight bits). No component
is evaluated. Score/selector/NBT/profile, click/hover events and non-integral
translation number formatting remain outside the supported scope. Existing
metadata input bounds and depth-16 description bound are unchanged.

`PackMetadataTest` compares 40 original and 14 additional native rows against
pinned Calcite `read_meta`, including canonical description JSON, flags,
overlays and full diagnostics. Newly supported passive descriptions are used
by the existing ordinary `ServerDataPacks.open` reader, not just a detached
codec. An actual temporary folder and ZIP pack both load, the ZIP's compatible
overlay wins, and a second saved-config selection disables the ZIP and
returns the original folder bytes, with pack files unchanged. This adds no
plugin loading, execution, trust, registry mutation, or remote input.
In the disposable pinned source checkout, copy
`java/tools/reference/pack_metadata_fixture.calx` to `src/`, then run:

```sh
calx build src/pack_metadata_fixture.calx -o /tmp/calcite-pack-metadata-reference
/tmp/calcite-pack-metadata-reference > pack-metadata-native.tsv
```

The sealed packs probe still cannot run solely on in-memory descriptors.
Every `pick` performs discovery (including bundled metadata) and emits its
diagnostics. The three cases without explicit file setup also perform either
resource listing or registry loading. The component-level comparison above
does not change the end-to-end score.

## Indexed resource stacks

`PackResourceStacks` accepts in-memory resource identifiers and opaque
references that a caller has already indexed. Within a pack, its active
overlays cover its base and the last declared overlay has priority. Across
packs, a higher pack can hide lower resources but not its own. Namespace and
path can match separate rules within one higher pack; matches from separate
higher packs don't combine. Stacks are returned by path, then namespace, with
surviving pack references from low to high. The plain listing takes the last
reference of each stack, and both forms leave out resource metadata entries.

`PackResourceStacksTest` compares 12 exact native scenarios (both stack and
plain listings), and also checks that decoded metadata selects the expected
already indexed overlays. It does not implement filter JSON decoding, resource
discovery, opening or reading, filesystem diagnostics, or registry codecs.
No sealed `packs` case is counted as completed.

To generate the vectors, append `java/tools/reference/pack_stack_cases.calx`
to `src/pack/resources.calx` in the disposable checkout of the same pinned
source. The fixture supplies ordinary resource descriptors to the unchanged
`finish` and `Resources.stacks/list` functions, with no archives and no reads.

```sh
calx build src/pack/resources.calx -o /tmp/calcite-pack-stack-reference
/tmp/calcite-pack-stack-reference > pack-stacks-native.tsv
```

## Captured folder overlays

The opt-in `--packs-directory-slice` witness lists `dimension_type` and
`worldgen` resources from ordinary captured directories and the pinned
26.4.1 bundle. It indexes active directory overlays under their own
`data/` roots; missing roots contribute no resources, and the last active
overlay covers earlier layers and the base. An invalid metadata directory
name still produces the pack metadata diagnostic. The witness never
maps captured names onto the host filesystem; world ZIP packs, filters,
links, and registry loading remain outside this slice.

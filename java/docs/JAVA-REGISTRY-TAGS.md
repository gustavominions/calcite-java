# Registry tag declarations

`RegistryTags` takes already decoded tag declarations in pack order or
resource stacks of those declarations. A higher declaration with `replace`
clears the earlier entries of that tag, including when its replacement list
is empty. The declaration walker keeps entries in first-seen order. The
resolver uses an already supplied set of registry entries and skips missing
optional references. Missing required references prevent resolution. It
tracks only the active recursion path when resolving nested tags, so an
optional back edge does not prevent independent references from resolving.

The loader that reads tag JSON, dependency sorting and diagnostics for
binding tags to a live registry, and pack discovery are separate.
No complete sealed pack case is measured by these tests.

`RegistryTagsTest` compares 15 fixed outputs for both `tag_entries` and
`tag_entries_present` against pinned Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` with Calx
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`. The fixture applies the original
loader's replace/append rule to synthetic declarations to prepare
`TagFiles`, then calls the unchanged resolvers. A separate Java check
composes indexed pack stacks with the tag merge.

To reproduce, append `java/tools/reference/registry_tag_cases.calx` to
`src/registry/tags.calx` in a disposable pinned source checkout:

```sh
calx build src/registry/tags.calx -o /tmp/calcite-registry-tag-reference
/tmp/calcite-registry-tag-reference > registry-tags-native.tsv
```

## Numeric binding snapshot

`RegistryTags.bind` uses the caller's entry order as numeric registry IDs.
It visits required dependencies before considering optional ones, rejects
cycle-closing dependency edges, and returns tags by identifier order with
first-seen member order. A missing required element prevents a built-in tag
from binding. In a synchronized registry the same missing element is
returned as unbound, so a future registry lifecycle can report it. A missing
required nested tag fails binding in both cases. Errors name the pack that
supplied each unresolved reference. Nothing mutates a server registry.

`RegistryTagBindingTest` compares 18 snapshots and ordered diagnostics with
unchanged pinned `build_tags`, and verifies source labels propagate from
in-memory resource stacks. To regenerate the comparison, append
`java/tools/reference/registry_tag_binding_cases.calx` to
`src/registry/tags.calx` instead of the merge fixture and run:

```sh
calx build src/registry/tags.calx -o /tmp/calcite-registry-tag-binding-reference
/tmp/calcite-registry-tag-binding-reference > registry-tag-bindings-native.tsv
```

## Built-in fluid projection

`FluidTagProjection` connects already decoded pack metadata and indexed
fluid tag declarations to the pinned `minecraft:fluid` registry
(`empty`, `water`, `lava`). It picks packs, applies active overlays and
filters, binds numeric tag values, and constructs the one-registry
`update_tags` projection. It only encodes bytes; it doesn't route or send
a packet. No other built-in registry is inferred from this test.

`FluidTagProjectionTest` compares seven cases with pinned Calcite's
`read_meta`, `Repository.select`, `load_tags` and `update_tags`, including
full unframed packet bytes. The Java input holds typed declarations and
filters. The reference uses fixed synthetic buffers for each declaration to
exercise the original tag loader without opening any resources. Pack
discovery, file formats, Java tag JSON and filter decoding, and the other
registries are out of scope. No sealed pack cases are claimed.

In a disposable pinned source checkout, append
`fluid_projection_repository_fixture.calx` to `src/pack/repository.calx`
and `fluid_projection_resources_fixture.calx` to `src/pack/resources.calx`.
Copy `fluid_projection_fixture.calx` into `src/`. All three fixtures are
under `java/tools/reference/`.

```sh
calx build src/fluid_projection_fixture.calx -o /tmp/calcite-fluid-projection-reference
/tmp/calcite-fluid-projection-reference > fluid-projection-native.tsv
```

### Hash traversal order

The registry listing sorts valid identifiers by path, then namespace. The
hash tables that produce dependency diagnostics and the fluid wire tags are
different: after Java-style hash spreading and growth, equal hashes in tree
bins compare by namespace, then path in the pinned Calx compiler. A
separate map key keeps that tie order without changing the sorted listings.
The fixtures cover equal hashes across namespaces and resizing beyond a
default table's threshold. The collision packet and error-order checks fail
without the key distinction.

## Supplied tag declarations

`RegistryTagDeclarations.decode` accepts raw bytes already supplied by a
caller, without opening any source. It reads complete JSON using the pinned
Calcite tree policy (last key wins, no leading BOM, at most 64 containers,
lossy UTF-8 and escaped-surrogate replacement). Plain strings are required
references; object entries can make them optional. Optional `replace` and
`required` values use the original null/default behavior.

`collect` consumes stacks of those supplied buffers. Invalid JSON records a
diagnostic without creating a tag; valid JSON with the wrong declaration
shape records the same diagnostic but does create the tag if none existed.
The wrong shape never clears or appends to an earlier valid declaration.

`RegistryTagDeclarationsTest` compares 32 decoder cases and one two-pack
stack case against pinned `parse`, `read_file`, and `load_tags`. For the
stack fixture, append `fluid_projection_resources_fixture.calx` to
`src/pack/resources.calx` in a disposable pinned checkout; the helper
provides only in-memory buffers, with no archive and no fallback paths.
Then append `registry_tag_declarations_fixture.calx` to `src/registry/tags.calx`.
Both fixtures are in `java/tools/reference/`.

```sh
calx build src/registry/tags.calx -o /tmp/calcite-registry-tag-declaration-reference
/tmp/calcite-registry-tag-declaration-reference > registry-tag-declarations-native.tsv
```

This adds no discovery, resource fetches, runtime registry activation,
or sealed pack case coverage.

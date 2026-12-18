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

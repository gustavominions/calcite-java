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

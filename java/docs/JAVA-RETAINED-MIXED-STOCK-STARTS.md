# Native mixed retained stock structure starts

The existing terminal saved-stock loader is exercised here with a
naturally mixed native source, rather than one old structure family
per fixture. This is a proof-only extension; no production
admission or active retrogen/structure placement behavior changes.

The actual native stock Overworld jungle source, seed 20261110, generates
both a jungle pyramid and a mineshaft at chunk (-10,-27), and a second
mineshaft at (-12,-29). `create_structures`, `reloaded_start` and
`load_start` are the original source calls, with independent persisted
reference counters 1, 2 and 3. The native loaded `StartMap`, not a
fabricated combined box, supplies `create_references` and
`beardifier_for` on the mixed center. Both structures have NONE terrain
adaptation. The mineshaft reference list has the actual native ordered
keys (-12,-29), (-10,-27), and the pyramid has (-10,-27). Java checks all
312 saved piece tags and their ordering, both registry names, both
reference lists and native absent beardifier.

Build `java/tools/native_retained_mixed_stock_starts.calx` as
`src/native_retained_mixed_stock_starts.calx` inside the native source
with pinned Calx d41d6e119a66 --release and the locally verified 26.4.1
bundle at `oracle/jars/server-26.4.1.jar`. The raw transcript:
35,191 bytes SHA-256
`a3da5bf3af367a1d5985c139e0ae9fa2cf75e6e284de1f8d981dc88771872607`.
The compound-key canonical transcript has the same size, SHA-256
`0388d21a109be83c37ceffd17912360ee0cff6a1e170d3f57a8bd69159074a3a`.

`RetainedMixedStockStartsTest [native-transcript]` uses the verified
`CALCITE_TEST_PLAY_ASSETS` directory and actual old generated stock
terrain, with the native mixed reference metadata, in the complete
physical 17×17 retained source. A different current seed cannot predict
the old structures. The native ordered key list reversed is refused
without changing the physical source. The existing terminal marked and
marker-free LIGHT and INITIALIZE_LIGHT paths then preserve all four
complete FULL results (49,220 bytes each) and packet (27,775 bytes),
including cold Anvil reopen and 288 physically unchanged neighboring
slots checked for each promotion. No new placement or entities, active
TERRAIN or below-zero source, custom structure, plugin/provider access,
or general live-world parity is implied.

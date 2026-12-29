# final selected timeline marker validation

Native baseline: Calx `0a957126`, `registry/load.calx::check_markers`, after
successful holder freeze. The ordinary local world now validates the same
synchronized timeline NBT that it would publish, including stock and just the
winning layers. The detached directory probe shares the validator. A marker
name may occur on separate clocks; on one clock it must be unique. Native
keeps the last duplicate marker encountered in each offending timeline and
reports all offending entries in registry order. A pristine authenticated
stock snapshot needs no repeat scan. A nonpristine inherited table is not
implicitly trusted, even in a world without pack changes.

The fixture loads the real pinned stock server JAR and ten authored pairs
of folder packs through native `load_registries`. Four accepted selections
cover separate clocks, distinct markers, upper-layer repair, and a stock
marker on a different clock. Six refusals cover alias normalization,
duplicates before and after a stock entry in registry order, multiple
markers/elements, equal paths across namespaces and an upper-layer
replacement. If the custom path sorts before `minecraft:day`, native
reports the stock element, not the custom entry.

In a disposable native checkout, with a release compiler and the local
26.4.1 stock JAR:

    python3 java/tools/reference/timeline_marker_fixture_inputs.py "$inputs" > "$result"
    cp java/tools/reference/timeline_marker_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/timeline_marker_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" "$inputs" >> "$result"
    cmp "$result" java/src/test/resources/calcite/pack/timeline-marker-native.tsv

`FrozenTimelineMarkersTest` opens an initialized local world from disk twice
for each successful selection. It checks 2,748 native NBT bytes across full
and compact responses, exact multiline native errors on first bind and
retry, identical full/compact/tags on six cold repairs, untouched pack bytes
and worldgen settings. It also checks a conflicting inherited table when
the world supplies no overrides. Before this change ordinary admission
incorrectly returned a registry for the native-refused same-clock inputs.

This does not implement arbitrary clocks, the live timeline manager, guest
registry or protocol changes, or the rest of the synchronized registry
validators. No new value, codec family, clock command or client is admitted.

# Native stock template bounds

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, `worldgen/template_pieces.calx` and `Template.bounding_box` in `worldgen/template.calx`.

Native postProcess rebuilds the piece's bounding box from the selected template and its actual placement transform. The shipwreck's height pass uses the raw template size and the ocean ruin's floor pass uses its transformed corner. The Java owners instead inferred sizes from the retained piece box, then copied its horizontal bounds and height. Ordinary canonical boxes happened to give the same result; an older/stale box could leave an incorrect persisted geometry or move the actual structure vertically.

The same three existing detached stock template owners (igloo, shipwreck, ocean ruin) now use the verified template dimensions and the native non-mirrored corner transform. This changes neither the caller's existing initial intersection/authority filter nor the writable chunk area, template selection, rotation, source assets, block entity processing or entity admission.

The native fixture invokes the real `template_piece` owner on the pinned stock `igloo/top`, `shipwreck/rightsideup_fronthalf` and `underwater_ruin/warm_1`. Each has a canonical control and a deliberately stale but in-owner input BB. The latter simulates retained metadata rather than inventing a template or broadening access.

- Previous: all three canonical cases exact; three stale result boxes incorrect; 194 shipwreck and 215 ocean ruin states differed (409 total).
- Current: all six canonical BBs, TPY and height-adjusted flags, placement RNG continuations and 147,456 block states exact.
- All six actual generated columns go through the normal feature handoff, lighting, Anvil write and cold read, checking the native piece BB in the physical structure-start child and all block states. No default performance claim.

Native reproduction:

```sh
java/tools/reference/reproduce-native-stock-template-bounds.sh /path/to/native /path/to/calx /path/to/server-26.4.1.jar | gzip -n -9 > calx.bin.gz
```

Java suite: `calcite.world.NativeStockTemplateBoundsTest`, pinned `CALCITE_TEST_FEATURE_FACTS` and `CALCITE_TEST_JIGSAW_BUNDLE`.

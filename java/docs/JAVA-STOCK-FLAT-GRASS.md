# Native dry stock flat grass/mycelium spread cut

Reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, native compiler `d41d6e119a66983359184bdde464281da7c4debb`, Minecraft 26.4.1. Native `RandomTicks.spread` includes a flat-layer no-target shortcut after survival and light, for an interior X/Z cell with the existing flat-around-holder proof. Java now has that source branch: it checks target rows from Y−3 through Y+1, and the row above each dirt candidate, using exactly the ordinary survival and water exclusion predicates. When no row can spread, it consumes all four X/Y/Z draw triples without consulting candidate block positions. Where any row can spread, on the edge, or if any read/holder proof is unavailable, the scalar four attempts remain. Nylium's decay branch does not use this shortcut.

The live path reuses the current strict dry-flat receipt in `TicketedStockLevel.dryFlatAround` and current `WorldChunk.stockUniformRow` (a mixed row cannot certify the shortcut). No new mutable cache, generation feature, loading request, terrain write authority, water behavior, permission or dynamic type is added. The existing holder remains ineligible after a real edit, even if later edits restore its exact bytes. A new cold holder can qualify through the existing proof. The native source can establish flat status in more contexts; this port deliberately only uses the existing ordinary verified stock dry receipt.

Reproduce executed native source `spread`, `stays_alive` and `stays_alive_under` using native stock `Facts`, exact native `LightStates` and stock tags:

```
python java/tools/reference/reproduce-stock-flat-grass.py <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

Uncompressed native witness SHA-256 `df3395ad09ae67ebc673ecbed13bdd8270448772523b387ce2aae93a00b1935d`. `StockFlatGrassNativeTest` compares 768 complete turns: 288 no-target cuts, 96 possible-target flat fallback, 96 edge scalar, 2,008 ordered position reads, 2,016 ordered flat-layer reads, 6,912 RNG draws and final seeds, 184 flag-3 writes, 96 opaque decay results. Native source placement on the fixed stock dry plots, not synthetic replacement of the runtime result.

`StockFlatGrassPhysicalTest` exercises nine actual local selected turns on real generated `StockWorldGeneration` FULL flat grass/mycelium holders: 108 exact draws, four physical spread writes, fresh eligible flat cut, actual saved edit invalidation, sticky refusal after physical byte restoration, a positive pristine flat lower-dirt candidate that must use scalar attempts, successful exact cold re-admission and 1,024 checked cold row cells. The existing `LiveTerrainSpreadTest` independently passes ordinary snowy propagation, flowing-water exclusion, light/decay, cross-column and native stock nylium cases. No speedup claim is made; this ports the missing source optimization and validates the existing tighter physical receipt.

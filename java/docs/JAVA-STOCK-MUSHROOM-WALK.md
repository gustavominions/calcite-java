# Ordinary stock mushroom source walk

Reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, native compiler `d41d6e119a66983359184bdde464281da7c4debb`, Minecraft 26.4.1. The ordinary `world.random_ticks.spread_mushroom` and `can_spread_mushroom` source is distinct from `spread_vine` and tree/feature generation. Its density loop reads all 243 cells in X/Y/Z order before the cap of four, rather than stopping at the fifth mushroom. On ordinary support, it reads the candidate and the initial soil, then light, then `sturdy_there` rereads the soil. The existing live Java path now shares that complete, scalar, source-ordered decision kernel. Only the selected species counts; each candidate draws X, Y+, Y-, Z in order, unsuccessful candidates keep the walk's base, and only the final valid candidate is written (flags 2). The four official light-override block types bypass both brightness and center-support checks.

Reproduce the actual native witness from the scoped source functions, exact stock registry/facts and pinned compiler:

```
python java/tools/reference/reproduce-stock-mushroom-walk.py <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

The uncompressed witness SHA-256 is `f8f805a4b607d0e4849ff9cdb89e5b8ee8ff9034fa2bb62a1fe4f49139f1c38d`; the committed gzip SHA-256 is `eac62fe5f6aa70da858e6c213b8c7a134c868c9f4bb1c924b980be559b518460`. Native stock `sturdy_there` is executed with real facts for static soil geometry. `StockMushroomWalkNativeTest` verifies 512 decisions, 118,592 ordered state/light reads, 8,632 exact draws and subsequent RNG seeds, 148 flag-2 growth writes, 58 complete density-cap scans, 58 bright refusals, 32 bright override writes, 32 center-only fence writes, 26 opposite-species writes and 48 missed initial draws.

`StockMushroomWalkPhysicalTest` selects actual held ordinary dry random ticks through `LiveRandomBlockTicks` and `StockLevelRandom`: 42 actual ticks, 10 exact flag-2 growth receipts, two cap refusals, two bright refusals, two bright overrides, two center-only fence writes, two opposite-species writes, and every one of 172,032 cold Anvil block cells equal to native expected final state. The existing `LiveMushroomSpreadTest` independently covers the cross-column final write, rejected candidate base retention, actual glowing neighbor, center-only support, opposite-species density and unheld density refusal.

This is an ordinary local stock random tick correction, not a generation feature or performance result. Existing held FULL reads, current write ownership, physical height refusal, unknown/dynamic support refusal, existing shape, water, loot and unheld-column behavior remain unchanged. At world height bounds the existing live fence refuses the out-of-range candidate; the source-executed transcript covers only in-range held static cells, not native loading or custom geometry.

# Stock ordinary berry, wart and cocoa age source

Reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, native compiler `d41d6e119a66983359184bdde464281da7c4debb`, Minecraft 26.4.1. The three selected branches in `world.random_ticks.RandomTicks.block_tick` independently implement sweet berry bush, nether wart and cocoa. Java resolves the complete 20-state stock slice (4 berry, 4 wart, 12 cocoa age/facing states) into compact contiguous typed state tables at initialization. The existing age result/flags/event writer is unchanged. A quiet selected dry-age turn is terminal, just as the native mutually exclusive dispatch is.

The age table keeps immutable same-state and grown-state results, without reconstructing command text, property maps, strings or NBT per selected age transition. Berry/wart stop before drawing at maturity; cocoa draws before the maturity check. The berry chance draw precedes its undarkened light threshold, which tests the sky first and then block light only if necessary. Cocoa's facing is preserved. Only a grown berry emits the existing `block_change` receipt with the new state. The existing held physical write, failure/retry, vibration and fallback gates remain intact. Other plant families and their existing dispatch/source are untouched.

Reproduce the actual native three branch bodies, native stock registry/state projection and native `SpawnLevel.raw_brightness_at_least` default light predicate:

```
python java/tools/reference/reproduce-stock-dry-age.py <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

Native source fixture SHA-256 `4bc7dfd5ed9c8e22c2b5ea4572791ce2cead20bc8b861410ac5276f28e5ecf63`; committed gzip SHA-256 `61db57a69d287a34bec5f31f60f298be54098d75ffe75c9aec961f55d18a180c`. `StockDryAgeNativeTest` checks 6,400 complete decisions across the 20 stock states: 5,760 ordered RNG draws and final seeds, 72 light reads, 212 flags-2 writes (36 berry, 48 wart, 128 cocoa), 36 berry events, 640 mature berry/wart no-draw cases, 1,280 mature cocoa chance draws, 24 bright-sky short-circuits, 24 block-light fallbacks, and 37,820 non-owner states untouched. It independently compares every dry decision and final RNG seed with the previous Java age path and checks 34 immutable result projections are actually reused. This is a typed source/refactor completion, not a claim that earlier dry-state output was incorrect.

`StockDryAgePhysicalTest` exercises 45 actual dry held selected random ticks across all 20 states, with real saved soil/oriented cocoa support and undarkened sky or block light: 17 exact flags-2 writes (6 berry, 3 wart, 8 cocoa), six ordered berry events, 28 quiet turns, 41 exact draws and every one of 184,320 cold Anvil cells checked. The existing `StockCropUndarkenedTickTest` independently passes 18 physical day/darkened-sky and no-sky cases, and `StockBerryGrowthVibrationTest` passes six physical owner cases including failed-save retries, maturity and light/chance refusal, six vibration visuals and three sensor arrival sounds.

The exact native source trace uses the stock default raw-brightness predicate; physical proof uses the existing correct local Java sky/block light source, not every native flat or regional lighting optimization. No timing-based speed or broad world parity claim is made.

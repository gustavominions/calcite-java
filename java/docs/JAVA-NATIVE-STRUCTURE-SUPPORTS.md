# Native stock structure supports

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`: `worldgen/drawing.calx`'s `replaceable_by_structures`/`fill_down` and `worldgen/template_pieces.calx`'s `mansion_after`.

A liquid block (including bubble columns) is not the same thing as a state containing a fluid. Structure-piece supports extend through air, liquid blocks, glow lichen and seagrass; a mansion foundation extends through air and liquid blocks only. The former swamp/desert support passes missed bubble columns, while the mansion pass went through waterlogged solids and aquatic plants. The stock owner now shares the native predicates/column rules. Existing mining/painter support users use the same predicate, with the original piece-area check and detached region write gate retained. The mansion after-pass retains its different bottom fence and piece-footprint test.

Native fixture calls the actual full swamp hut and desert pyramid piece routines including the latter's archaeology after-pass, and the actual mansion foundation after-pass. It provides two orientations/scenes per family, mixed waterlogged slabs, bubbles, ordinary water and lava, plants, stone, and piece-footprint controls. No dynamic provider or admission added.

- 37,840 stock state classifications exact.
- 98,304 placed block states and eight ordered postprocess marks exact; six native piece RNG continuations exact.
- Former hut/pyramid methods differed in 1,876 states. Replaying the prior mansion stop predicate on its same two bottom planes differed in another 2,880 (4,756 total).
- All six ordinary detached generation outputs pass the existing feature handoff, 3x3 lighting, physical Anvil write and cold read; 13,845 structural block placements, zero differences. No performance claim.

Native reproduction:

```sh
java/tools/reference/reproduce-native-stock-structure-support.sh /path/to/native /path/to/calx /path/to/server-26.4.1.jar | gzip -n -9 > calx.bin.gz
```

Java: `calcite.world.NativeStructureSupportTest`, using pinned CALCITE_TEST_FEATURE_FACTS and CALCITE_TEST_SURFACE_ASSETS.

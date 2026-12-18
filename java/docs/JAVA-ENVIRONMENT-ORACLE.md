# Detached environment oracle (Minecraft 26.4.1)

The Java framed adapter implements the pinned `environment` v1 dimension-value sampler.
It applies dimension constants, clock timelines, then optional rain and thunder layers.
It preserves binary32 interpolation, wrapping clock ticks, float-alpha defaults,
colour channels, Boolean modifiers and final attribute ranges. It accepts the built-in
dimension types or the supported plain attributes in a supplied attribute/timeline map.
It does not implement biome blending, general datapack validation, the non-plain
attribute kinds, or the live world's environment integration.

The probe is **not advertised by default**. Pass the original official Mojang 26.4.1
bundler JAR via `--vanilla-bundle PATH` to the framed Java adapter or the parity
inventory. The loader verifies its 64,187,408-byte length and SHA-256
`ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96` and checks
the nested server archive independently. It then reads selected built-in dimension,
world-clock, timeline, and timeline-tag resources without executing the archive.
Neither the JAR nor extracted Mojang data is distributed with this port.

From `java/`, with a full JDK 21 and the pinned Calcite checkout at `$UPSTREAM`:

```sh
./build.sh test
python3 tools/parity_inventory.py --upstream "$UPSTREAM" \
  --classes target/jdk-build/classes --probe environment \
  --vanilla-bundle "$LOCAL_26_4_1_BUNDLE" \
  --native-adapter "$PINNED_CALX_RIG" --native-receipt "$PINNED_CALX_RECEIPT" \
  --gate native-slice --report /tmp/calcite-environment-parity.json
```

The probe matched all 92 published cases on both axes: exact output of original
Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, and recorded Vanilla
26.4.1 digests. The global denominator remains 85,976. With the bundle flag
omitted, all 92 are classified as Java-unimplemented, not matches.

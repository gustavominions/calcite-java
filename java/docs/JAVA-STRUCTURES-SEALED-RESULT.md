# Pinned detached structure oracle

The Java structure adapter is **off by default**. It advertises `structures` v2
only when the caller explicitly supplies all three verified local inputs:
`--structure-assets`, `--surface-assets`, and `--vanilla-bundle`. It does not
register a live world-generation, decoration, save-write or game-server hook.

The authenticated stock bundle contributes 245 template pools (including the
empty fallback), 1,291 template connector palettes and template dimensions.
The port assembles starts using the pinned Calcite RNG, ordered aliases, weighted
fallbacks, collision and expansion bounds, piece and junction NBT, and the
structure-reference terrain adjustment kernel. Nothing distributes Mojang
templates, pack JSON, game binaries, or user world files. The bundle is scanned
in memory and the isolated archive NBT limits do not change normal save or
network decoder limits.

With all three inputs, all **89 of 89** sealed Minecraft 26.4.1 structures cases
at `2246d8100a78d9ab7784a3907e5d95fb0e051c80` match both independently
executed native Calcite and the recorded Mojang goldens. These cover placement,
stronghold rings, structure starts and bearded terrain. This does not imply
structure block placement, arbitrary custom packs, or whole-server parity.
Case-by-case Java-only branches still explicitly defer unported input shapes.
Three additional, newly located positive camp, village and trial-chamber
fixtures matched fresh Mojang and original Calcite outside the sealed counts.

The SHA-256 of the exact generated structure export is
`216f0bb8545af54ca8d950d7f5c25e674068b326492007ae2030ec2955e73fb1`; the decoded
payload SHA-256 is
`46909c9ad2f3626583f1fa45951104f8664a0b07d9970cad6271d5784c95746a`.
The loader separately verifies the surface export and both archive layers.
Partial dependencies and tampered assets are rejected before sending a
successful Hello. Registry snapshots, carver assets and command flags remain
independent.

From `java/`, with JDK 21:

```sh
python3 tools/extract-structure-assets.py "$VANILLA_BUNDLE" "$STRUCTURE_ASSETS"
./build.sh test
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$PINNED_NATIVE_RIG" --native-receipt "$PINNED_NATIVE_RECEIPT" \
  --structure-assets "$STRUCTURE_ASSETS" --surface-assets "$SURFACE_ASSETS" \
  --vanilla-bundle "$VANILLA_BUNDLE" --probe structures --gate native-slice \
  --cases-per-session 8 --progress --report /tmp/calcite-structures-parity.json
```

The report's recorded Mojang and native slice gates are distinct. They are not
the full server gates. Omit the structure asset flag to measure the
non-advertised default without enabling the oracle.

The optional `--cases-per-session 8` is scoped to this independently
replayable structures probe. It starts fresh adapters between fixed batches
and verifies their identity, Hello and native executable fingerprint. It
does not retry failed cases, skip cases, change goldens or relax either gate.
The default long-lived scorer remains unchanged when the flag is omitted.

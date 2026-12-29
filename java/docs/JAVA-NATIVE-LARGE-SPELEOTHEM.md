# native large speleothem length

At Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, `worldgen/caves.calx` uses
`spike_height` and `place_drip`, and `worldgen/providers.calx` uses
`float_between`. The latter computes the binary32 difference of its endpoints,
not the decimal 0.2 rounded independently. The same legal 24-bit random word
can therefore truncate to different integer column heights if that subtraction
is omitted.

Java now uses the native subtraction and multiplication order in the real
registered `minecraft:large_dripstone` feature. It also uses the native
multiply-by-one-third in the logarithm term; the shape, write order,
random draws, live admission and all existing bounds remain unchanged.

Reproduce the checked native fixture:

```sh
bash java/tools/reference/reproduce-native-large-speleothem.sh \
  /path/to/pinned/calcite /path/to/calx | gzip -n -9 > /tmp/native-large-speleothem.csv.gz
```

The fixture contains 764 directional columns for six stock-provider profiles
and 1,200 additional binary32 scaling rows. The former implementation disagreed
with 290 of the checked shortened lengths. The Java test places the actual
registered feature in a stone chamber using those legal random words, with the
current stock registry, RNG order and the ordinary FULL lighting/Anvil path.

Six cold-reopened FULL chunks (589,824 states): before, 1,943 dripstone blocks,
27 wrong states; after, 1,916 dripstone blocks, zero differences. The candidate
SHA-256 of every physical state is
`a774d1edaa054883d7fc22a29f90441b5e41c7282ee09c6fe3f532b24bbc0c32`.
The existing FeatureSupportShapeTest also passes. This is a functional parity
correction, not a performance or whole-server claim.

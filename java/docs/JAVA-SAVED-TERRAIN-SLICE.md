# Saved terrain cross sections (CAL-2497)

Ported the saved-world portion of native `aa6bfadf165584efabb4c01f1cea9ef131914d57`
(`#1744`), `render/slice.calx` and the saved-world command path in
`render/command.calx`, on Java port base `05356a51`.

```sh
java -jar calcite-java.jar --render WORLD --slice -32,-32,31,31 --out slice.png
java -jar calcite-java.jar --render WORLD --slice 31,0,-32,0 --y 90,60 --scale 4 --view biomes --out biomes.png
```

Both endpoints are included; the line's first end is left. Length is the rounded
Euclidean distance plus one, and integer interpolation rounds halfway upward,
including negative coordinates. The low block is bottom. Scale samples every
nth horizontal and vertical block starting from the ordered first endpoint and
low height. `--y` accepts one height or two in either order. If omitted, the
first finished, readable sampled chunk establishes the range. The image cap
remains 67,108,864 pixels.

Block slices use the unshaded native map colors, leaving clear blocks
transparent. Biome slices retain biome color behind solid blocks and make clear
blocks 60% closer to white, using native integer color interpolation. Outside
the known chunk layers is transparent. Missing, unfinished, wrong-slot,
unreadable or newer-version chunks are not drawn. As with the existing map, old
chunk palette formats use the read-only historical upgrader. The region
inventory reads available headers, then only sampled chunk records along the
line need decoding. At most one read-only region handle and one decoded chunk
are retained by the slice path. No world lease, server or journal replay.

Validation (JDK 21): the seven literal native line cases, endpoints and first
5,000 steps where the line is long, four line geometries × four scales × block/
biome views, 20,348 independently checked pixel comparisons including mixed
saved statuses, the native 90×16 and 16×8 PNG fixtures, exact scale and reversed
height arguments, malformed/missing/newer/wrong-slot handling, vertical range
and invalid-combination refusals, and unchanged saved-world file bytes.
Existing map rendering tests are retained.

This change does not implement CAL-2493's detached server-driven
`--render-generator`/`--check-generator`, GPU compute, arbitrary custom
generator registration, 3D camera rendering or additional native map filters.
No worldgen math or performance claim is changed.

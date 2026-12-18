# Map item data wire (779)

`PlayMapPackets` encodes and decodes the 26.4.1 clientbound `map_item_data`
body (ID 53). The fields are the map ID, scale, locked flag, optional ordered
decoration list, and an optional row-major pixel rectangle. An absent decoration
list retains existing markers; a present empty list clears them. Width zero
represents no patch. A patch carries unsigned width, height and origin, then a
byte array containing exactly width × height colors, all inside 128 × 128.

Decoration IDs remain in the given connection's `map_decoration_type` namespace:
the codec cannot translate between registries. Coordinates and rotation are
wire bytes, and labels are optional text NBT. The Java decoder refuses negative
decoration IDs, malformed rectangles/lengths, oversize or truncated input,
trailing fields, and unsupported top-level label tags. It does not validate
each nested text field, or promise to reproduce the official decoder's failure
on malformed data. A decoded `ColorPatch` can update a caller-owned plane without
reallocating the plane.

## Evidence

- `tools/reference/map_wire_fixture.calx` drives the original
  `world.maps.MapData` and projects its markers/patch through the original
  protocol writer, pinned at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
  It witnesses holder and serial gates, a restored named banner, full first
  views, changed rectangular and single pixels, decoration-throttle boundaries,
  a player becoming off-map, an explicit clear, and a locked copy. It does not
  run a live session.
- Independently constructed Java messages match all seven native bodies in
  `src/test/resources/wire/map-wire-779.hex.gz` byte-for-byte, and Java tests
  verify geometry, sentinels, post-patch pixel values, and malformed input
  refusal.
- Mojang's independently bound 26.4.1 Play codec decodes and re-emits those
  same seven Java outputs byte-for-byte. Its actual `applyToMap` runs against
  three disposable in-memory client maps, with checks for retained/replaced
  markers, explicit clear, and correct untouched or changed pixels. No retail
  client or server is launched, and the checksum-verified official bundle is
  not included.

Run from `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-map.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

For a Java 25 JRE instead of a JDK, add `--ecj /path/to/ecj.jar`.
To regenerate the native fixture, copy `tools/reference/map_wire_fixture.calx`
to `src/` of a disposable checkout of the pinned upstream, then run
`calx build --release src/map_wire_fixture.calx -o /tmp/map-wire-fixture`.
Pipe its stdout through `gzip -n` to replace the fixture above.

No Java map world sampling, saved map ownership, held-item routing, live Play
integration, or comparative performance claim is included.

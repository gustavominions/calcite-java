# Numeric saved MapIndex at actual allocation

The source `Maps.read_index` reads the existing `map` field through
`Tag.number_int`, as `Codec.INT` does. Signed byte/short, int, the low
word of a long, and finite float/double truncation/saturation are not
required to be a physical IntTag. The next normal saved index is
written as an IntTag.

The exclusive Java saved-world map allocator now accepts those six
ordinary finite numeric representations for the existing index.
The absent value still starts at -1. The nonnegative ID range,
exhaustion refusal, occupied map protection, captured index image
verification, and index-first map family journal are unchanged.
Invalid/nonfinite and values below -1 still fail closed; this cut
does not enable negative map IDs or replace existing occupied
physical maps on a stale decoded counter.

`StockMapNumericIndexOwnerTest` writes ten real saved index forms,
then calls the actual ordinary map creation owner twice and once
after cold reopen. It checks the canonical physical index and map
NBT, real filled map item wire, old map preservation, seven refused
invalid/exhausted forms, and the existing collision guard on a
wrapped index. The source native fixture
`stock_map_numeric_index_fixture.calx` uses `Maps.read_index`,
`Drawn.alone`, `next_map_id`, `MapData.fresh`, `Maps.take_saves`,
`MapData.read` and the native item codec, including cold index
reload. It verifies index-first save order and canonical integer
index bytes.

Native stdout and the Java `--native-table` output match for 30
actual allocations across the ten forms: 40 lines, 2,992 bytes,
SHA-256 `9756b5f9c1316ab60ef987fa92af40c3e4d88e385841c2167509b561464017da`.
Six focused regressions passed, including the actual grouped map
family recovery/readonly/stale witness and the real empty map use
insertion owner. This is existing stock map index decoding, not
new allocation authority or a global counter/barrier port.

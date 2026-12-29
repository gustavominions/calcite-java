# native parked identities for stock non-mob template anchors

Native `template.place_entity` transforms the official stock cushion
and armor-stand anchor rows, removes the template's UUID and
Passengers, and leaves these non-mob rows raw (not finalized by
WorldgenMobs). The generator's `with_own_uuids` later assigns the
native `place_uuid(chunkX,chunkZ,index)` until the server takes the
parked chunk in. Previously Java assigned a random UUID directly in
the template placer. Its raw and cold bytes were not deterministic.

The existing Java detached jigsaw owner now inserts only those two
stock non-mob types through its dedicated raw template lane.
The chunk privately tracks the appended row's ordinal, only when such
a row exists. At the already existing entity sidecar validation it
materializes the native parked placeholder into a copied NBT compound.
All non-template rows, seeded mobs and saved rows retain their
existing identities. The exact chunk/ordinal UUID formula already
used by the saved-proto crystal witness is shared with the new
detached handoff. This is a parked identity only, not an implementation
of native live UUID reassignment or new resident species admission.

The shared/imposter owner refusal and existing positional check
remain in place; a marked row in a saved input is refused. No
arbitrary unmarked NBT receives a template identity, and the raw
detached row stays without UUID after handoff. A mixed region with a
real seeded camel followed by the non-mob anchors verifies that the
camel is unchanged and subsequent placeholder ordinals are 1 and 2,
not 0 and 1. A supplied UUID and wrong entity class are refused by
the new narrow insertion. Existing fences are not widened.

`java/tools/native_stock_nonmob_templates.calx` enumerates the
authenticated official archive and independently selects every
cushion anchor in its abandoned-camp templates and the two armor
stands in the taiga armorer template. This is 118 actual stock
templates: 224 cushion plus 2 armor-stand anchors. Native
`place_in_world` uses the real entity anchors with their block
palettes omitted to isolate the entity owner and attaches the native
WorldgenMobs instance. The native proof then parks each raw row via
the actual public generator.place_uuid. The Java
`StockNonmobTemplateParkingTest` executes full real jigsaw template
placements, including blocks, with the same anchors; then checks the
existing private generated entity handoff.

Across 12 cases (three signed chunk coordinates and all four
rotations), all 2,712 placed rows, 216 raw/parked entity lists, actual
template names, native placement outcomes and region RNG words
agree byte-for-byte: 1,504,131 bytes, SHA-256
`31fe7221d1ae94917fc8da5c03858b5150e80717b83f84d3d6932bd344bac9ef`.
12 actual entity sidecars written to private MCA, closed and
reopened, 781,416 bytes including length prefixes:
`dbd2f3c1d6022f9c5e0331fa48b11e19a6710563112f130d2e5b1871d0f53e38`.
The raw and parked lists are native byte evidence; the sidecar bytes
are a Java physical round trip and match across fresh JVMs, not a
native file-layout assertion.

Native source is Calx `0a957126`. Use CALCITE_TEST_FEATURE_FACTS and
CALCITE_TEST_JIGSAW_BUNDLE for the Java test. The raw native transcript
may be provided as the sole test argument; without it the pinned
transcript SHA is checked. The native witness is built and run from
the original checkout containing its pinned official bundle in
`oracle/jars/server-26.4.1.jar`.

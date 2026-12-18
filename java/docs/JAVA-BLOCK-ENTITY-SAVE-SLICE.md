# Detached block-entity saved-data slice

The library projects supported saved block-entity values through the matching
load/save field codecs and optionally reports the original ordered load
problems. It does not instantiate a game block entity, open an interface,
execute command text or click/hover events, change a block, or accept a live
packet. It is **not advertised as the complete `block_entity` oracle**.

There are 154 sealed cases of 348 in the 21 implemented type groups: jigsaw,
structure block, test block, conduit, end gateway, creaking heart, potent
sulfur, comparator, daylight detector, bell, ender chest, end portal, sign,
hanging sign, banner, skull, enchanting table, command block, beehive, moving
piston and beacon saves.
The Java results match the pinned Calcite executable and recorded Mojang
hashes, as well as a freshly executed original Mojang harness in every one
of those 154 cases. Six additional richer text cases, six static cases,
and three typed cases matched both executed references outside that count. Other sealed cases
remain outside this slice and must not be credited. A type's implementation
does not imply complete support for arbitrary future inputs.

The key boundaries include raw getter numeric conversion versus typed codec
conversion; canonical four-line sign text and filtering; reported partial
color/text decoding; literal/translation/object names; profile names and
supported skin metadata without lookups; false/default field handling; and
round-tripping recognized inert events; bee occupant slots and partial entity
data; validate-only piston block-state properties; and allowlisted beacon
effect IDs. No stored action is run; these codecs do not model occupation,
piston motion or beacon functionality. Named banner patterns require an
authenticated registry name lookup supplied by the caller. Inline banner
records, unsupported profile properties, locks and text codecs, nonempty global
block component maps, and other unported shapes explicitly refuse. Mojang
assets, compiled oracle references and fixture outputs are not distributed
by this implementation.

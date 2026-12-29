# ordinary fixed stock mob appearance registry replacements

Native `registry/variants.calx::variant_codec`, `registry/codecs.calx`
modelled/asset fields and `registry/network.calx` describe six further
stock mob appearance families whose data-pack synchronized registry
codec Java did not support: wolf, pig, frog, cow, chicken and zombie
nautilus. This implements only their existing stock texture presentation
owner at native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`; cat's separate
previously admitted codec is unchanged.

The admitted set is exactly the 23 pinned stock IDs, models and
one-selector facts (9 wolf, 3 each pig/frog/cow/chicken, 2 zombie
nautilus). `java/tools/stock-appearance-rules.py` checks the pinned
official 26.4.1 outer and nested SHA-256 and emits just those model, stock
index and biome-selector identifiers; no official textures or original
asset bodies are copied. `SavedStockAppearance` checks every row against
the existing `StockAnimalVariant` holder, preserves its exact stock
model and one native priority/biome/tag selector, and projects only the
asset identifiers (including the wolf's adult/baby wild/tame/angry
textures and the ordinary baby textures when present) to NBT. Native
normal model is omitted; server-only spawn conditions are not sent.
The actual `ServerRegistryEntries` file owner binds each local
replacement to its **named** stock fact before the codec runs. It requires
the pristine verified stock snapshot with exactly the original names and
numeric ordinals. The shared biome/tag prerequisites run once per open:
custom biome definitions or tag inputs and any filtered stock biome tags
remain refused, including nested existing tag names. No new variant ID,
changed model/priority/condition, arbitrary spawn condition, mob AI,
texture downloader, loader, permission, or client wire admission is
introduced. This is a synchronized visual data projection, not a custom
mob or server spawn selector implementation.

`stock_appearance_registry_fixture.calx` loads the actual native
registries from the locally pinned official archive, reads the original
variant rules independently and replaces only texture identifiers with
authored `fixture:` asset names. It runs the full native `network_codec`
for every stock variant. All 23 native NBT bodies (3,284 bytes) match the
Java codec byte-for-byte. A real temporary ordinary flat stock world
loads all 23 authored replacements, then reopens through the real
`SavedWorldStart` owner twice; all six registry ID orders remain identical
to stock and full/compact replacement NBT matches native (13,136 bytes
compared across modes and cold reopens). All twelve registry packet bodies
remain identical across reopens, and input files/generator settings are
unchanged. Eight physical refusal cases preserve the pristine source:
non-pristine registry, new ID, changed biome selector (even another stock
selector), model, priority, custom biome tag, custom biome definition,
and filtered stock biome tag. No actual client connection or gameplay
variant selection is claimed. Prior ornament and biome projections remain
unchanged.

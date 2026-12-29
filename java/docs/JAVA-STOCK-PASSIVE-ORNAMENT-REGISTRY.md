# ordinary stock ornament registry and passive labels

Native `registry/network.calx` / `registry/codecs.calx::registry_codec`
at `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` reads `trim_pattern`
(`asset_id`, `description`, always encoded `decal`, default false) and
`trim_material` (`palette_id`, `description`) from data packs. The ordinary
Java registry reader had passive named ornament item projections and
inline saved-item codecs, but no data-pack registry replacement codec for
these two groups. Install precisely these visual metadata schemas through
the existing `ServerRegistryEntries` loader, with an explicit existing-ID
fence: every pinned material/pattern name must match its existing
`StockItemOrnaments.Named` ordinal, every replacement must already be in
that exact stock registry, and the previous filtered-stock rejection
remains unchanged. No new holder identity, ID allocation, item decoder,
permission, client packet admission or live slot capability is added.

Native text component descriptions for the ornament registries, and
existing painting titles/authors and jukebox descriptions, now share the
previously tested passive pack metadata parser, on its new registry-NBT
projection. Old supported style/translation behavior remains first; the
passive fallback adds explicit native component type, keybind labels,
atlas/sprite fallback, shadow ARGB, insertion text and exact integral and
Boolean translation arguments, with the smallest native signed numeric
NBT widths and native field ordering. The registry's existing depth-16 /
width-256 bounds apply; dynamic selector/NBT/profile, interactive
click/hover fields, and nonintegral translation-number formatting remain
unadmitted. Existing notice and item codecs still use their old
`savedLabel` reader; no new script, sound playback or music content is
reconstructed or invoked.

The real pinned native `stock_ornament_registry_fixture.calx` uses
`registry.network::network_codec`, the loaded local official registry
snapshot, and `Writer.nbt`. Eight authored inputs yield 1,111 exact bytes
in Java, and two missing-required-field diagnostics agree exactly. In a
real temporary ordinary stock flat world, seven authored pack files
replace existing named trim materials/patterns and one existing painting's
visual metadata. Across two `SavedWorldStart` cold opens and actual full
and compact registry packets, 3,800 replacement bytes agree with native.
All three registry ID orders are unchanged, only replaced compact entries
carry data, all six packet bodies remain exact across cold opens, and
input pack files and world generator settings remain unchanged. Each of
the 29 stock trim holder IDs still equals its existing item ordinal; the
existing detached stock-model codec roundtrips the same eight-byte item
packet, while the restricted live-map codec still refuses the trim patch.
A new otherwise valid local `fixture:new` trim pattern explicitly refuses
with its original file unchanged. Five passive-label refusal cases also
remain fenced (selector, click, hover, player, fractional argument).
No live trim equip/smithing/guest authority or full custom-registry
feature claim is made. Previously verified pack metadata (54 rows),
biome (1,813 bytes), dimension/timeline (2,336 bytes plus cold), and pinned
registry oracle regressions still pass with the shared label parser.

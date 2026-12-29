# ordinary stock biome passive registry projection

The ordinary `SavedWorldRegistries` biome reader previously accepted only
five hexadecimal RGB visual attributes and hexadecimal effect colors. Valid
installed stock data packs using the native `Biome.NETWORK_CODEC`'s additional
passive forms could not open through the existing `ServerRegistryEntries`
owner. This ports the relevant `registry/codecs.calx` rules (`biome`,
`attribute_entry`/`unwrap_override`, `rgb_color`, `argb_color`,
`make_string_rgb_color`, `hexed`, `attribute_range`) at native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, without adding a registry loader.

Effects and the ordinary positional passive visual RGB/ARGB attributes now
accept exact fixed hexadecimal strings, integral signed/unsigned 32-bit
colors, or three/four finite float channels in the native red-green-blue-
alpha order. The admitted vector magnitude is bounded to 1,000,000; channel
conversion is native `floor(f32 * 255) & 255`, and the network writes the
canonical lowercase six/eight hex digits. RGB high bits are discarded. Bare
passive visual float attributes and music-volume scalar retain native ranges
for distances and unit values, and the sky-occluder flag uses the existing
Boolean codec. Native explicit `override` with exactly its argument unwraps
to the bare encoded value. Negative-zero JSON scalar normalization remains
unchanged (verified native +0 raw bits). Moon-phase and sun-angle overrides
stay refused because the native server also consumes them for local
simulation/difficulty and daylight. Gameplay attributes, non-override
modifiers, unknown or duplicate attributes, ambient/particle/music assets,
custom generation and live environment evaluation remain outside this
bounded network projection. No new plugin, remote, registry trust, admission,
or world-generation authority is established.

`stock_biome_passive_codec_fixture.calx` uses the actual pinned native
registry codec, `load_registries` and locally supplied verified Mojang 26.4.1
archive. Five authored biome rows yield 1,813 native NBT bytes; all exact
against Java. The Java fixture then creates one ordinary flat stock world,
opens it through `SavedWorldStart` twice, installs five authored overrides
of existing stock biome names, and asserts those same bytes in the actual
full and compact registry packets (7,252 compared override bytes across both
cold opens/modes). The established registry count is still 68; only five
compact entries have changed provenance/data, the immutable base snapshot
and input pack files are unchanged, and the whole native-derived Java biome
packet is exactly stable across cold opens. Nine controls refuse bad ranges,
bad vector length, shadowed duplicate attributes, gameplay and unsupported
modifier/solar/lunar fields. This is native network payload parity for the
supported ordinary existing stock registry owner, not custom biome behavior,
whole-server portability or official-client acceptance.

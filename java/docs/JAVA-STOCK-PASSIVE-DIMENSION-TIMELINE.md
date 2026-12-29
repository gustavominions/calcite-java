# ordinary passive dimension and timeline registry data

The ordinary `SavedDimensions` owner could already read a dimension type's
geometry, stock holder/clock references and a timeline's period/time
markers, but refused any nonempty dimension attribute map or keyframe
tracks. Native `registry/codecs.calx` (`dimension_type`, `synced_field`,
`attribute_entry`, `attribute_track`, `keyframe_track`, `check_timeline`,
`synced_tracks`, `hexed`, `make_easing`, `check_bezier`) defines the same
passive visual projection shared by dimension types, biome data and
synchronized timelines at `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

Move the already verified biome passive attribute codec into one shared
`SavedVisualAttributes` owner. The dimension loader now uses precisely that
existing bounded RGB/ARGB/float/Boolean visual subset: no other attribute,
modifier, gameplay value, sun angle or moon phase is admitted. The timeline
projection admits default/explicit `override` tracks of those same passive
visual values only, with 1–1024 ordered exact nonnegative integer keyframes
per track and the native repeated-tick rule, existing period/marker bounds,
known named easings and four finite cubic Bézier floats (x1/x2 in [0,1]).
The network representation omits default `linear` and `override`, keeps
nondefault eases, canonicalizes RGB/ARGB keyframe vectors, and rejects a
keyframe beyond its declared period. No new simulation/clock evaluator,
tracked gameplay path, plugin loader, authority, authentication or wire
negotiation is introduced; the established registry/file and world owner
gates remain unchanged. The existing format and size bounds remain active.

`stock_visual_dimension_timeline_fixture.calx` exercises actual native
network codecs using the pinned local official archive and loaded native
registries. Ten authored rows give six successful exact native NBT payloads
(2,336 bytes) and four native failure reasons (ordering, period, unknown
named easing, duplicate tick limit). The Java test verifies rejection and
matching reason, not claim of full identical invalid diagnostic reporting.
Thirteen extra controls reject gameplay, solar/lunar, non-override, out of
range, empty tracks, invalid cubic x2 and duplicate attribute/track forms.

A real temporary flat stock world first admits ordinary inactive local IDs
`fixture:preview` and `fixture:visual` with existing dimension/time-marker
metadata and empty visual maps. The test then updates those same two local
pack files with native verified passive visual data and reopens the real
`SavedWorldStart` owner twice. Existing IDs, registry sizes and actual
realm roster are unchanged; only one already admitted entry in each compact
registry has data, both full/compact native entry bodies match (3,704 bytes
compared across two cold reopens), all four registry packets are exactly
stable and the world settings and input files are unchanged. The former
biome fixture still gives its exact 1,813 native NBT bytes and both cold
registry modes through the shared codec. No broader custom-world behavior
or official-client playability is claimed.

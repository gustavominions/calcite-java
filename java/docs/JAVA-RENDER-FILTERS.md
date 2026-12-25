# Block filters for maps, slices and 3D scenes (CAL-2498)

Port of `render/filter.calx` and the filtered palette from
`render/world.calx`, native `f1d87082f` (#1767), following the Java saved
and generated render milestones.

```sh
java -jar calcite-java.jar --render WORLD --only glass --out glass.png
java -jar calcite-java.jar --render WORLD --slice 0,0,15,0 --without water --out dry.png
java -jar calcite-java.jar --render WORLD --assets DIR --look 180,90 \
    --only '#logs,stone' --without birch_log --out logs.png
java -jar calcite-java.jar --render-generator vanilla --assets DIR --seed 42 \
    --look 45,30 --only 'stone,#logs' --without birch_log --out generated.png
```

Both flags accept comma-separated names and `#tag` names. No namespace means
minecraft. Without wins over only; only absent means all other blocks. Missing
stock block names or tags are refused, but names from non-minecraft namespaces
are accepted exactly because a world can contain them. Without a filter the
prior 2D and 3D paths retain their respective palettes. With a filter they
share the actual native selected-block palette across maps, slices, saved
scenes and generated pictures.

Named-block filters do not need external assets. Local verified stock
`features.gz` (the existing Java generation export) is required to resolve
tags, so saved-view CLI accepts `--assets DIR` when a tag is given. All 318
block tag definitions in the pinned export have values lists byte-for-value
identical as parsed JSON to all 318 tags in the local official 26.4.1 bundle;
aliases and nested tags use existing `FeatureFacts` holder resolution.
This is stock tag selection, not arbitrary plugin or world datapack tag
negotiation. Density rendering refuses both flags, as in native.

The native water rules are included: if excluded solid blocks are waterlogged
but water is still selected, the water remains visible; excluding water removes
kelp, seagrass and bubble columns' water representations even where the named
plant was selected. Excluding the plant alone can leave its water. Only a
selected clear-map block with a native alternate color, such as glass, becomes
visible in a 2D map. A hidden unknown custom named block is clear; other
unknown custom names retain their native hashed name color. The 3D camera
fits the filtered visible blocks rather than the unfiltered scene.

Validation on JDK 21:
- Native filter rule fixtures for names, actual stock `#logs`, missing and
  malformed names/tags, custom names, glass, waterlogged partial blocks, kelp,
  seagrass and bubbles.
- Existing saved-world fixtures: only-glass maps and slices, removal of water,
  waterlogged hidden blocks, exact filtered 3D log bounds, actual CLI output
  and invalid flags leaving output and source Anvil bytes unchanged.
- Actual stock generated 3D CLI `--only stone,#logs --without birch_log`,
  seed 42 at (-33,31), 96×80 image. All 7,680/7,680 pixels matched the
  independently generated Calx raw center witness reconstructed into the
  separately tested scene renderer. The witness is pinned to `0a95712650`,
  compiler `ff3db0faa`, SHA-256
  `774f63cc2041445f928450e9ebd851346391830db41a5064e1ee077df1ca788c`.
  This is an independent generated-body picture comparison, not an
  independent native renderer comparison.
- Existing map, slice, scene and generator planning/density/CLI regression
  tests continue to pass. No world writes, network, authentication or
  performance claim.

Native structure box overlays and named structure selection remain separate.

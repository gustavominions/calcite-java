# custom feature placement: detached CAL-2676

Reference: upstream Calx `0a95712650`, `src/worldgen/custom_features.calx`,
`src/worldgen/features.calx`, `src/test/custom_features.calx`, and the placement
chain in `src/test/plugin_live_features.calx`. Java port base `05356a51`.

The explicit `CustomFeatureHook` accepts a map of already selected Java callbacks
and optionally the existing selected-pack `ServerWorldgenBindings` snapshot.
The ordinary `PlacedBlockFeature` constructors remain unchanged in behavior;
`withCustomFeatureHook` is a separate detached entry. Selected custom definitions
may be inline or named `worldgen/feature/<name>.json` and
`worldgen/placed_feature/<name>.json` in enabled ordinary directory packs.
A named pack placed definition binds its actual selected custom configured type,
not a guessed replacement from stock assets; stock-kind overrides and unknown
types through this explicit selected config route are rejected. Existing placement
code owns modifier ordering and RNG.

The callback receives the little-endian op=0, x/y/z, minY/height input header
followed by compact configured JSON. Object order and number lexemes are preserved
for unique-key input parsed as a component or selected pack document. Existing
selected pack readers collapse duplicate keys; this port does not claim native
duplicate-key or arbitrary malformed JSON equivalence. The temporary site is valid
only on the placement thread, and expires on return/failure. It exposes:
- the top 1..32 bits of one draw from the actual placement RNG;
- block-ID tag membership via stock generation facts;
- all six heightmaps;
- inclusive Y/Z/X little-endian section state boxes, up to 33 blocks per side,
  with 0xffffffff outside the region/world;
- order-preserving all-or-none bulk section writes, with native pure Site
  result codes 0/1/2. Valid writes update section storage/counts only, without
  heightmap, shape, POI, block entity or tick updates. Previously admitted writes
  and RNG draws survive callback failure/false.

The original stock detached entry accepts fresh stock-registry regions only.
The separate declared-registry entry described in
[JAVA-DECLARED-FEATURE-OWNER.md](JAVA-DECLARED-FEATURE-OWNER.md) binds the
exact declared facts and selected block tags for fresh detached regions.
Saved, imposter and retrogen generation regions remain unbound. The callback
map represents a selected provider, not claim negotiation. No live plugin
manager, native/Wasm ABI dispatch, host-operation/status projection, live
`/place`, custom biome feature schedule, or live wider-registry capability is
implemented by this change. The normal stock server passes no hook.
No performance claim.

Validation: `CustomFeatureHookTest` mirrors the seed 77, height 64 native
`custom_features` fixture with height/box/sentinel/result, valid and rejected row,
and RNG assertions for both random sources. Directed tests validate selected
custom input/known stock rejection, bit widths, tag IDs, 33-side bounds,
atomic rejection and ordered rows, unchanged primed height, partial success
preceding callback fault and thread/expiry guards. An actual selected directory
pack executes four count/in-square/heightmap placements, checking ordered
positions, exact compact JSON lexemes, final RNG, raw section writes, and
selected stock-kind override refusal. Existing boundary, height, selector,
provider fallback, placed-feature and wide-region regression tests also pass.

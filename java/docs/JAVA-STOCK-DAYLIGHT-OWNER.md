# stock saved daylight detector owner

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/block_entity_ticks.calx:update_signal_strength,DAYLIGHT_TICKER`,
`math/mth.calx:table_cos`, and `worldgen/facts.calx:signal_tables`.

The actual held stock block-entity traversal now updates saved daylight
detectors once per 20 game ticks, only in sky-light realms with
the verified stock world environment. The dimension's effective clock
and weather are supplied by the same live environment owner already
used for sky darkening and resident weather. The pinned Mojang
26.4.1 inner JAR contains 157 biome JSONs with no sun-angle attribute
override; its only sun-angle timeline uses the overworld clock.
Custom world packs are not enabled for this slice.

The owner's ordinary local sky light is reduced by sky darkening;
the non-inverted branch uses the native binary32 radians/easing order,
quantized 65,536-step cosine, and Math.round; inversion uses 15 less
effective sky. Output is clamped 0–15 and a changed block publishes
with flags 3. Daylight detectors give weak power in every direction,
no direct strong power. One observation is shared by all eligible
rows on the same tick, using the existing station/block-entity row
order rather than a second scan. No ticking, skyless or unknown
column, missing/wrong block entity or stale non-detector may draw
that observation or generate a replacement.

`StockDaylightOwnerTest` checks 184,832 source-derived results:
sun degrees 0–360, local sky and dark 0–15, both inversion modes.
Independent binary32/table-index evaluation yielded output-byte
SHA-256 `5ebb7ab84e6358c3d0e4048b7bc198954fc7305accf0f870942e2491e1728f8a`.
It verifies real local light 15 and 0 (a fully enclosed detector),
three timed observations on the actual block-entity owner with an
ordinary adjacent lamp's scheduled release, nine ordered state
publications, no extra draws, frozen/non-ticking/skyless safeguards,
cold Anvil reopen and unchanged saved block entity rows.
With the authentic bundle and registry fixture arguments, it also
runs the complete stock recipe-bound traversal and checks 112
bit-exact sun-angle and sky-darkness observations against the
existing independently invoked environment oracle. Eight related
stock regressions passed.

This is source-derived and asset-backed Java validation, not a new
native server execution. No player-inversion ingress, daylight
detector placement, custom biome attributes, full native ticker
scheduling parity or performance claim.

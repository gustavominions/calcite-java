# Stock trial spawner registry, passive save owner

Against Calx 0a957126 / native compiler d41d6e119, the
`registry/providers.calx::trial_spawner_config` codec and
`registry/load.calx::read_trades` produce 28 entries in the non-synchronized
`minecraft:trial_spawner` reloadable registry. The canonical private
`server/boot.calx::write_registry` record is 9,767 bytes, SHA-256
`312a1d6fa7b0542198a545b4746ab930902ab6f55c81e11bac38d07d4f9e3461`,
CRC32 4193899819. All raw compound NBT types, weights, default counts,
spawn ranges, intervals, loot and entity/equipment data are retained.
There are no tags or alternate full entries for this registry.

Java's existing verified environment reader now reads the complete registry
from the same authenticated stock JAR and checks the native record digest
before keeping its unchanged command-name set. The detached block-entity
save codec and generated-template save path have no archive parameter: they
use the bundled 28-row current stock data projection, compiled by the same
codec and digest, instead of a parallel hand-written set of ID names.
The historical 1.21 config conversion table in HistoricalTrialSpawner is
intentionally separate, as it contains historical source forms rather than
current registry contents. No arbitrary selected-pack or saved NBT inputs
are used to construct the stock registry.

The native actual template save test identified a separate byte-order bug:
the existing template loader recycled the original input map's capacity for
trial spawners. The fresh save map has the native holder order. For the
stock breeze template the original 114-byte saved body had SHA-256
`1681298dfb991dd69cd2054f495633a86fb15c9b17ec48e7030b074498bbbbbb`;
the native body is
`ca5a79018498815a495a885d0ee63675f83f1a23a116efd3072c3b621506b9b1`.
Returning the already built fresh trial save map fixes the binary order
of all 14 actual stock spawner templates (one per normal/ominous pair).
No other block entity save-map owner changes.

Native fixture: `docs/evidence/stock_trial_spawner_registry_fixture.calx`.
It uses the authenticated Mojang archive, actual native reloadable registry,
`world.trial_spawner::TrialConfig` and
`worldgen/block_entities::loaded_reporting_with`. The Java standalone test
checks all 28 native NBT bodies and typed values, 56 stock named-save lookups
(qualified and bare), two unknown IDs, the complete 3,898-byte save
transcript (SHA-256
`ec01687b5eff82552f3563e500e73fb5d611409615c5175597e7f3ae70dbed8a`),
missing/changed source refusal and immutable bytes. It reads the actual
14 stock templates and compares each native normalized body byte-for-byte,
then uses the real FeatureRegion template block-entity handoff, ordinary
light/storage finalization, and two cold read-only MCA reopens of the same
11,240-byte FULL chunk. All 14 physical block entities and states remain
exact within the saved document; no RNG is drawn by the template owner.

Scope: actual stock reloadable data and existing passive template/save
holders only. No generic provider, live trial-spawner actor, mob admission,
new registry IDs, command permissions, pack activation or network authority.

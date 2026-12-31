# ordinary configured stock preset case (CAL-3119)

Native source at 0a957126:
`src/server/properties.calx::ServerProperties.from` lowercases
`level-type` with the root locale before `src/calcite.calx::preset_of`
selects a world-preset holder. `storage.world_gen::WorldGenSettings.new_world`
constructs the seven ordinary stock generators. `server.play::parse_seed`
chooses the configured deterministic numeric value or Java text hash.
Saved worlds, including a world with only its previous level name, use
their saved generator rather than the creation properties.

The existing `StockCreationProperties` mistakenly parsed the original
case, so a newly configured `MINECRAFT:FLAT`, for example, took the
normal noise fallback. It now applies the native locale-independent
case normalization for the authenticated seven stock names only, using
the same qualified/default-namespace parsing and existing generator
builder. The existing unknown and invalid fallback, foreign pack
refusal, seed and structure flag parsing, flat settings, current
level/previous-name precedence, metadata-first publication and
exclusive startup owners are unchanged. This is not a pack-registry
resolution expansion or a new recovery route.

## native and physical evidence

`tools/reference/stock_configured_preset_case.calx` uses the actual
native properties parser, ServerProperties.from, parse_seed,
Identifier.parse and WorldGenSettings.new_world with default flat
settings and the same bonus-chest selection as the ordinary creation
caller. Compiled using pinned Calx d41d6e11. The 28 rows comprise all
seven presets with four name forms (qualified and lowercase, fully
uppercase qualified, uppercase unqualified, uppercase empty
namespace), signed/overflow numeric and Unicode/text-hash seeds, both
structure flags and bonus-chest options. Native source witness SHA-256
`cfaa9110583e6b0503a13774615c9fc51dc2c3338bd4a3a005b83ee238eb00f1`.

`StockConfiguredPresetCaseTest` runs under a Turkish default JVM locale
to verify root-locale independence. All 28 typed NBT trees equal the
18,060 decoded native witness bytes. Eight normal/default-flat rows are
also identical raw NBT. The existing derived builders for the other
five presets have a different compound iteration order but identical
typed fields and encoded lengths; no claim of raw parity for those
20 rows or new serializer changes is made.

All seven uppercase-qualified inputs create real metadata-first local
worlds through the existing owner, then two independent cold ordinary
opens of each confirm the authoritative selected seed before normal
spawn initialization. A changed creation request is refused on each
existing level, and the exact primary metadata and generator physical
bytes and file times remain unchanged. The ordinary unknown/invalid
fallback and lower-case foreign pack refusal are additionally checked.
The original decoder selected noise for uppercase flat; the scoped
candidate selects flat with the same seed. The existing
`FirstConfiguredPresetRecoveryTest` also passes its five lower-case
preset metadata pairs, fifteen cold generators, actual debug spawn and
all-flat dimension layers, interrupted-prefix/retry controls and missing
saved settings refusal.

#1751 and #1839 broader recovery remain partial: native damaged/I/O
fallback and replacement, permissive random seed when an existing
world's generator is unreadable, multi-file migration and provider
handoffs are not changed by this pure configured preset source.

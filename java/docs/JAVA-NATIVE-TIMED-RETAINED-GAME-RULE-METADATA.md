# native timed written-past: retained level and ordinary vegetation rule cut

CAL-3247 / #1838 at native 0a957126. The native
`older_than_world` ordinary-file test compares a nonempty current
file modified milliseconds strictly greater than the timed mark's
own modified milliseconds.

This separate retained-primary slice accepts a complete current
ordinary marked journal containing precisely the level-first pair
level.dat and data/minecraft/game_rules.dat in every batch. No
mixed clock/weather/rules, other metadata, foreign path, reversed
or partial pair. The already-later exact current latest level
image is retained only, with all immutable metadata unchanged and
the existing level.dat_old exactly the preceding actual journal
level or single-pair header-known prior. No differing level or
backup publication, no broadened world identity, migration or
permission access. The same exact current primary and read-only
backup are checked immediately before the sole differing bank
publication, after its before-image hook and through retirement.

Native `world.game_rule_map.GameRuleMap.pack` writes a compound
of the full canonical registered game rules. Its ordinary stock
feature set has 58 entries; the minecart experimental rule is
absent. Only the current GZIP DataVersion/data and exact
StockGameRules ordinary-feature round trip (no initial default
fill, coercion, unknown fields, disabled feature rules or alias
normalization) are admitted. The paired level's ordinary vanilla
feature set remains unchanged; explicit custom features refuse.
Of those already-existing rules, only the three vegetation
controls may differ in this slice:
`minecraft:random_tick_speed`, `minecraft:spread_vines`,
`minecraft:max_snow_accumulation_height`. All other rules,
including command block work, movement checks, administrative,
player and other gameplay controls, must be exactly equal in
every journal generation and the current physical rules image.
No command execution or authority is gained by the validator.

A new independently checksummed sorted game-rules SHA witness
section binds the initial raw game_rules.dat, with the existing
shared level+backup witness. Previous witness formats remain
unchanged when this file is absent. The existing exact original
raw image, kept before-image, retained-original or exact intended
journal body and exclusive lease/known level/marker fences are
unchanged. The paired metadata's differing raw bank is checked
again after its before-image hook before replacement; a concurrent
authority-field edit cannot be overwritten.

The physical JDK21 fixture materializes the full ordinary game
rules and clean canonical clock bank under their actual save
owner, and an existing global weather file. Actual stock
StockGameRuleCommands on the live stock dimension rules owner
modify random tick speed 7 -> 0, vines false -> true and snow
height 3 -> 8 through real grouped StockClockSave checkpoints.
The non-op authority-related attempt and out-of-range snow
command leave the owner unchanged. A separate real single
header-prior pair mutates speed 17 and snow 0. Each complete
pair's journal body and order are exact. Clock and weather
remain clean and their physical bytes and timestamps unchanged.
Actual earlier/equal/later rule file mtimes prove private and
cold stock-owner state, exact retained primary and immediate
prior backup body (backup mtime unchanged in-place), unchanged
other metadata and region. Actual interruption after rule bank
publication and resurfaced earlier raw body with later time
preserve the exact kept record, journal and witnesses.
Forty-three malformed/schema/feature/range/authority drift,
pair/scope/provider, missing/unknown-current, before-image
and witness refusals, including level, backup and a protected
rule changed during the before-image callback, preserve the
physical input and journal. This is source-derived physical
Java proof; no native binary or power-loss claim.

Separate #1814 remains partial: the local PluginDataStore is a
Java-only CJP1 records-v1.bin snapshot. Removing its owned
record changes that snapshot on flush; no native per-plugin
file/tombstone rescue journal owner exists. No generic arbitrary
plugin-file/provider deletion or recovery was added in this
stock metadata slice.

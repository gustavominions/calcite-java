# Ordinary direct player-victim hurt receipt

Only the existing current primary paired player attack may select the
ordinary victim receipt. After the existing shield and damage/refusal
gates, plain stock armor wear precedes the actual armor/resistance/
absorption reduction. The victim's native DAMAGE_RESISTED,
DAMAGE_ABSORBED and DAMAGE_TAKEN refer to the amount actually removed
at their respective steps, not the requested incoming damage. Armor
breaks report their native equipped slot event/stat. The committed
health-loss event is the victim's own ENTITY_DAMAGE, using the existing
verified ordinary player source and isolated sensor owner.

A whole accepted hit sends the damage event to the victim and its
existing tracked viewers, the native table-atan2 yaw to the victim alone,
the registered PLAYERS hurt/death sound to other nearby players from the
shared independent sound sequence, and the native widened-float default
knockback velocity to the victim while retaining the server's previous
motion. Excess hits retain health/stat/event settlement without another
whole-hit presentation; ignored hits publish no victim receipt. The
direct combat interval emits enter/strict 300-tick timeout/death recheck
only for the known direct sequence, and leaves prior unsupported source
history unclaimed until the quiet interval resets it. Health continues
through the existing tick owner; no second speculative health packet is
added.

The existing ordinary shield, totem, coincident unproved player body-RNG,
sweep bystander, special knockback/mace/enchantment, replay, provider,
and mixed-source combat-history behavior remain on their previous
owners. No new target lookup, permission, arbitrary component or
constructor admission is provided. Death-message/credit and the full
mixed-source combat tracker remain separate.

Native fixture `java/tools/native/stock_direct_player_hurt.calx` uses
native stock attributes and armor wear, actual reduction/cooldown/
knockback/CombatTracker/Stats/Status functions, table atan2, particle
listener codec and native packet encoders. `StockDirectPlayerHurtTest`
covers 48 direct victim profiles: 48 whole, 3 excess and 6 ignored hits,
48 health-loss receipts, 9,339 exact native bytes, 48 independent cold
player/stat files and the exact native victim-source listener from a
physical Anvil sensor. Reactive armor break, absorption, resistance,
invulnerability, lethal and strict timeout cases are included.

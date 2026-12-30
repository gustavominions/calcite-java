# Ordinary direct player melee completion

The existing authorized player-versus-player attack receives a completion
receipt from the actual target's health before and after the accepted hit,
rather than using incoming damage or trusting a client. The same current
plain stock primary weapon (ordinary damage field or existing typed
sharpness) and verified vanilla level own this receipt. An ignored
cooldown/shield/invulnerability hit hears the native no-damage sound, but
does not award stats, wear a weapon or exhaust the attacker.

The accepted receipt uses the shared independent level sound sequence,
plays the sweep sound before the existing sweep callback, emits its
native forward visual, and sends the critical/magic animation through
the attacker's existing tracked audience. Strong/weak/crit and no-damage
sounds are the registered PLAYERS event at the attacker. The observed
main-hand weapon gets its ITEM_USED, wear, native break event/stat where
applicable; then DAMAGE_DEALT is the rounded actual health difference,
with damage-indicator particles and 0.1 food exhaustion where not
invulnerable. The source arithmetic follows native float charge/damage
and sweep strength ordering.

The native fixture `java/tools/native/stock_player_melee_receipt.calx`
uses the native `equip`, sharpness `enchanted_amount`, `cooldown_rule`,
`durability_change`, `PlayerStats`, `Status` and wire encoders with the
native swing/completion expression order. `StockPlayerMeleeReceiptTest`
checks the actual admitted combat owner, vitals, held inventory and
stats across 48 profiles (39 accepted, 12 refused attacks), 9,726 exact
bytes of charge/damage/feedback/stat/RNG receipts and 96 cold player
and statistic roots. The ignored/denied, creative, absorption, wear
break and sharpness paths are included.

`StockPlayerMeleeTcpTest` separately drives two actual encrypted
ordinary stock peers, through the existing paired player target owner.
A fully charged iron sword sweep takes six health, emits both native
sweep/damage-indicator visuals, and an immediate second hit is refused
with no-damage feedback; only one wear, DAMAGE_DEALT 60 and .1 exhaustion
persist in the real player/stat files.

The old target hurt presentation, special mace/sprint/post-attack
enchantments, full resident attack and bystander selection/knockback,
replay and custom/provider behavior remain separate. No new combat
target, permission, input class or general component admission is
provided. No official-client or whole combat transcript claim.

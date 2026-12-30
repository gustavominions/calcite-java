# stock player durability owner

The existing player hand and armor wear paths use the native stock
Unbreaking `remove_binomial` value effect. The `enchantable/armor` holder
set is an item requirement, not the slot being worn: 29 items in the
pinned 1,686-item registry. Its stock armor and other-item fractions
retain f32 evaluation order. Small amounts draw a float per point,
larger eligible distributions use native's floor-mean, sqrt-variance,
Gaussian, rounded/clamped drop count. Actual ticketed players lend the
existing dimension level random. The ordinary hand observation gate and
the no-change/no-draw, unbreakable and missing-damage refusals remain.

Armor wears feet to head before reading attributes. Already-admitted
stock equippable damage-on-hurt and default fire-resistance conditions
are respected; the existing damage-source owner supplies the source.
A preview does not mutate gear or consume random. A committed hand
durability change retains the same stack identity until a real break,
with the native clamped damage patch.

The native fixture uses the actual Calx `item_filtered_value` and
`durability_change` on the verified stock definitions, checking their
agreement and each post-draw word. 2,560 hand cases (eight actual
damageable items, five levels, eight amounts, eight seeds), 192 four-slot
armor hits, 558 broken items and 320 zero-wear outcomes match. Every
stock item ID's armor membership matches. Twelve actual player-file
save/reopen paths and ordinary hand inventory packets preserve outcomes.
The equipment hot-path, passive-armor and orbital-mending suites pass.

No new item, permission, creative, plugin or actor admission is made.
Broader named/custom damage-type resistance, full plugin wear/break
callbacks, and break-event/statistics ordering outside these existing
owners remain separate. Stock fire-source mapping is intentionally the
already-admitted ordinary damage source set. The unrelated direct-use
admission fixture's paper callback assertion fails identically on the
unmodified baseline and is not changed here.

Build the pinned native `stock_player_durability.calx` witness with the
existing `stock_loot_empty_level.calx` module and pass the stock server
JAR. Its TSV is consumed by `StockPlayerDurabilityOwnerTest`.

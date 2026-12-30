# stock orb mending owner

The existing ordinary experience-orb pickup invokes the real player inventory
owner. It now lends its existing gameplay/replay RNG rather than taking
a separate direct ThreadLocalRandom draw. Select damaged, damageable,
not-unbreakable stock equipment with mending in native equipment order.
Singleton picks still draw. Use stock mending's constant multiply-by-two
value effect, float-to-int conversion and integer experience debit, keeping
odd one-point repairs even when they spend no XP. A same-stack mainhand
repair retains its watch epoch. Restore the stock default damage component
by removing the patch, as native with_damage does.

The repair receipt distinguishes a physical change from XP consumed. The
existing orb pickup publishes inventory content even when a repair leaves
all the orb's XP for the player. No new player, item, equipment or command
acceptance is granted.

Native `world.digging.is_damaged`, `mends_in`, `with_damage`, and the actual
stock `world.loot.item_filtered_value` implementation supply the fixture,
with the native network repair loop's slot/draw and debit ordering. Eight
shapes, eight saved seeds, seven XP values: 448 exact results and next
player RNG words, including 56 physical changes with no XP debit and 112
no-draw cases. The native stock value effect does not consume the level
random. Eight physical player file save/reopen paths and ordinary inventory
content packet decode preserve the results. The existing orb tracker,
orb body RNG, equipment hot path and passive armor owner suites pass.

This is exact seeded stock mending, not a claim that the whole live
server's per-player native RNG constructor or plugin wear/experience
callbacks are already ported. The existing gameplay/replay RNG owner
remains authoritative; no new stream is globally introduced. The existing
orb transfer and menu ordering outside this repair path are unchanged.

Build `java/tools/native/stock_orb_mending.calx` using the pinned Calx source
and compiler, and the existing `stock_loot_empty_level.calx` module. Pass
the stock server JAR to regenerate the TSV used by
`StockOrbMendingOwnerTest`.

# ordinary held player breathing effects

Pinned source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`, stock 26.4.1 facts. This is a continuation of
the exact held ordinary player water body in
[JAVA-STOCK-PLAYER-DROWNING.md](JAVA-STOCK-PLAYER-DROWNING.md).

## owner and order

`Network.player_base_hurts` consults the actual active
`WATER_BREATHING` or `CONDUIT_POWER` entry **before**
`player_tick_effects`. While the ordinary player's eyes are underwater,
either effect replenishes up to four air (capped at 300), including its
last active turn. In particular, an effect with one tick remaining at
air -19 prevents that turn's bubble/reset and damage. Counting it down
before the base air decision loses that last turn.

The existing `LiveConsumableEffects` chain owns the saved/active and
hidden effects, countdown, promotions and ordered notifications. For a
current already-proved stock held body, only a nonempty breathing-only
chain without pending notifications, attribute modifiers or removal
observers is deferred. After the current held read plan, particle and
splash, the wet body's actual eye result commits air. The existing
effect chain then ticks once and emits ordered effect notifications
before the body loan; its presentation is flushed after the temporary
view and snap. The existing deferred stock food owner settles once
after travel. A dry continuation uses the same base ordering; the
initial already-supported dry full-air anchor does not invent a wet
predecessor. Unsupported profile/terrain/observer paths retain the
existing fallback, settling deferred effects/food once. No extra RNG
draw or new callback is introduced.

Only the pristine stock source, ordinary on-foot living player,
empty inventory/equipment, proven history/current held geometry,
existing quiet and local receiver gates, and existing stock effects
are used. No new client movement or authentication acceptance, input,
terrain loading, region owner or plugin authority is introduced.
Respiration gear/oxygen attributes, the nautilus effect, bubble
columns, custom source/tag/effect, mixed effects, external effect
removal and heal observers, peaceful regeneration and lethal
continuations remain outside this source. Existing legacy behavior
for refused cases is retained; no general effect/tracker or
official-client/full-server parity is claimed.

## direct reference

`java/tools/reference/stock_player_breathing.calx` calls the pinned
native fluid, current, Living travel, collider/inside, pose/food and
`PlayerEffects.add / act / end` owners in the network source order.
It uses the native packet writer for exact effect update/removal,
drowning and health packets and the existing registered sound
stream. This is an independent native source fixture, not a complete
running native network session. Java
`StockPlayerBreathingTest` drives the actual current held environment,
effect owner, registered sound publisher, body views and physical
player files. Each scene runs a continuous ordinary dry anchor then
336 wet and six dry ticks across both signed held columns. The chain
comes from actual effect additions: water breathing at air -19 with
one tick remaining, periodic conduit duration update, overlapping
conduit with a promoted hidden water-breathing effect, and infinite
water breathing. No synthetic air setter or guessed RNG cursor is
used.

2,736 native and Java rows are byte-identical (SHA-256
`71b5684575d5fa448fb9c1cfe6f7295cae4b6abd64d06170e48d8047ddfff3d3`).
They include 150 active-effect submerged and 24 active-effect dry
turns, eight effect removals, two hidden promotions, two exact
periodic duration notifications, two later actual unprotected full
drowning hits, 48 dry air recoveries, 96 physical cold player saves,
2,872 actual temporary/snap views, and 30 actual issued/expired
UNKNOWN tickets. The last-dose cases recover from -19 to -15 at
turn 320 with the removal packet emitted after the air update, before
any body view; unprotected drowning occurs only at turn 325.
The Java-only existing effect-removal observer control refuses the
exact body without invoking a new callback. Physical terrain stays
unchanged, with no additional terrain loads, unchanged client
authority counters and no private player random draws except the
existing genuine splash source.

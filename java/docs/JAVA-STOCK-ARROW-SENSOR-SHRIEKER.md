# Stock saved arrow sensor-to-shrieker receipt

Pinned Calx `0a957126`: `world/arrow.calx` `Arrow.landed` posts
PROJECTILE_LAND at the hit block's center; `world/block_entity_ticks.calx`
uses the arriving vibration's source; `world/sources.calx`
`sculk_activate` posts its tendrils event after activation and neighbor
notifications; `world/game_events.calx` stores the eligible shrieker's
selector; the ordinary receiver and shutoff are described in
[JAVA-STOCK-SHRIEKER-ARROW-RECEIVER.md](JAVA-STOCK-SHRIEKER-ARROW-RECEIVER.md).

The actual saved ordinary sensor can now consume a physically proven
PROJECTILE_LAND (frequency 2) from a canonically admitted current or
retained ordinary arrow while its real owner is in the existing online
roster. Its saved event center must touch that arrow's remembered
stationary stone contact cube, and the actual hit block must still be
stone. This checks existing carried material; no fresh impact or flight
is reconstructed. The retained contact remains runtime-only.

The bounded positive dispatch admits exactly one ordinary sensor and one
ordinary non-summoning, inactive shrieker in their same held column,
within eight blocks of one another, with the full source region held
and no wool, other listener or adjacent resonance block. The target
must have an empty canonical selector/listener. The sensor atomically
commits its arrived listener, frequency 2, active state, and the
shrieker's frequency-zero native tendrils candidate, with sensor-center
position, distance, actual arrow UUID and proven owner UUID, selected
at the current game tick. Following the physically committed image,
source particle, flags3, +30 sensor tick, neighbor notices and native
click run once. A refused write does not emit particles, sounds,
notifications, consume RNG or schedule a deadline; retry retains the
same publication continuation. This is a durable-first same-column
receipt, not native volatile write order or a general emitter.

The ordinary shrieker's receiver also accepts that exact pair across
cold reopen if its source sensor is physically active with saved
frequency 2, emptied listener and actual pending active tick. The
source identity must still be resolved by the existing arrow owner;
a removed runtime source cache is not resurrected from a saved UUID.
Native selection is later than its chosen tick, followed by ordinary
travel, 3007 and +90 shutoff. Calibrated sensors, wool ray variants,
other targets, busy candidates, generic projectiles, wardens, arbitrary
listener routing, and first contact/airborne arrows remain out of scope.

`StockArrowSensorShriekerTest`: eight physical owner modes, including
retained arrow expiry before sensor arrival, a live source and selector
on physical cold reopen, injected column failure and exactly-once retry;
frequency 2 / power 8, frequency 0 / source+owner selector, 30/10/90
deadlines, native-format 3007 packet and quiet cold shutoff; five
conservative refusal modes (unrelated stone contact, missing source,
wool, summoning target, busy target). This source-rule physical fixture
is not an official client or native-server session replay.

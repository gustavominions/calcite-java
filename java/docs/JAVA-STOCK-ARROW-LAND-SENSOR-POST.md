# Actual ordinary arrow land post

Pinned Calx `0a957126`, `world/arrow.calx` `Arrow.landed`: an actual
physical block hit posts PROJECTILE_LAND at the hit block's center,
with that arrow UUID and its saved owner UUID, after its hit sound.
`world/game_events.calx` admits candidates in the event radius 16,
ordinary sensor listener radius 8, and selects a saved candidate only
after the tick at which it was chosen.

This extends the preceding strict ordinary first-stone-hit owner:
the same empty current player roster, one held axis-straight air/stone
sweep, border, entity-sidecar proof and existing impact cancellation
gate are unchanged. The native event footprint may contain exactly one
ordinary inactive same-column sensor instead of no block entities.
The actual recipient preparation repeats the existing physical receiver,
radius, held/ticking, no-wool and isolated listener checks. Busy,
unavailable, unsupported or stale sources/receivers are not substituted.
The candidate's event center is the actual proved hit block's center,
frequency 2, with the actual arrow UUID and optional saved owner UUID;
no synthetic source or arbitrary emitter is admitted. The existing
projectile hit gate and geometry are checked before and after the
preparation. The target selector retains its original tick.

The actual hit produces a private receipt. The stock owner forces its
entity-sidecar checkpoint within that resident turn, before the normal
block-entity phase; only after that physical commit is the exact
expected sensor listener row committed separately. Then the native
hit sound is published once, before any subsequently chosen/received
sensor particle or activation. A known terrain listener-write refusal
retains the pending receipt for retry without repeating the already
committed arrow hit or pitch draw or emitting sound. A stale sensor
row never receives a fabricated candidate. The actual production
entity save fence covers only the entity sidecar write; the listener
is a separately fenced terrain receipt.

These are **two durable stages**, not an atomic transaction spanning an
entity sidecar and terrain. A crash between them can lose the
unpublished runtime receipt; no cross-file atomicity or runtime receipt
reconstruction is asserted. Durable-first physical installation of
the listener precedes outward sound, rather than the native volatile
sound-before-post order; no outward vibration receipt is emitted
until its normal later owner turn. Empty-recipient first hits keep
their previous behavior. Generic projectile routing, additional
listeners, online-player flight, pickup/combat, arbitrary source
creation and new packet recipients or authorization remain unported.

`StockArrowLandSensorPostTest`: five physical modes, exact source and
owner PROJECTILE_LAND selector at hit center and tick1, actual
first-hit entity row checkpoint, one sound after its listener receipt,
a known injected selector-write refusal and one successful retry
without duplicate draw/sound, a stale listener CAS refusal, wool/busy
guards, physical cold source and selector open, next-tick selection,
three travel turns and native frequency2/power10, +30/+10 ordinary
activation/cooldown turns. This is source-rule physical evidence, not an
official client or native server session.

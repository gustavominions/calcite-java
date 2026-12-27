# Stock saved ordinary shrieker receiver

Pinned Calx `0a957126`: `world/vibrations.calx` event table (tendrils index
38, frequency 0), `world/game_events.calx` carried select/countdown and
arrival, `world/block_entity_ticks.calx` shrieker branch,
`server/network.calx` `shriek_heard`, `try_shriek`, `shriek`, and
`world/block_updates.calx` scheduled ordinary shutoff.

The actual held Java block-entity tick now admits only a canonical
non-summoning shrieker carrying the specific
`minecraft:sculk_sensor_tendrils_clicking` event. Zero frequency is
admitted only by this receiver; regular sensor event admission is
unchanged. The stored source UUID must resolve through the physical
ordinary arrow owner's current or retained (<100 ticks) source cut
against the already admitted online player roster immediately before the
stock world turn. A stored projectile owner, when present, must agree
with that actual source. A saved owner field alone is not a source
witness. No identity, gameplay ingress or packet recipient authority is
added. The same frozen online roster goes to every owned dimension.

The ordinary held receiver selects and counts down the canonical saved
listener, with the existing surrounding ticking/isolated listener fence,
then atomically publishes shrieking=true, the cleared listener, and
warning_level=0 in one physical column image. The native outward order is
preserved after that durable commit: any due particle, block flags2, the
scheduled block tick +90, and level event 3007/data 0. The existing
ordinary scheduled shutoff restores shrieking=false with flags3 and no
warden response. The existing durable publication continuation retains
the deadline/feedback across a failed column save. This is durable-first
Java ordering, not a claim of native volatile write ordering or an
atomic disk transaction spanning the scheduler.

The narrow admitted receiver does not synthesize sensor tendrils events
from new arrows, emit generic downstream SHRIEK, run warden behavior,
or resolve arbitrary saved player/entity sources. Out-of-scope or
unknown, expired, offline, mismatched sources, non-tendrils events,
summoning shriekers and unproved geometry remain untouched. Thus the
unknown-source refusal is a conservative unsupported boundary, not a
claim of the native generic receiver's consume-without-shriek behavior.

`StockShriekerArrowReceiverTest` uses real held stock terrain, actual
physical ordinary arrow expiry, real persisted shrieker block-entity
and scheduled tick owners. It checks age-1/99 arrival, canonical selector
selection, strict age-100 refusal, six refusal modes, a real injected
physical column-write refusal and one successful continuation, state/
listener/warning atomicity, the 3007 packet, particle/flags2/event
order, +90 saved deadline, and quiet flags3 shutoff after cold reopens.
No official client or native server session is asserted.

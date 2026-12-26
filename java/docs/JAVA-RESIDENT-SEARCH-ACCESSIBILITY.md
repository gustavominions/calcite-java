# Accessible ordinary resident searches (CAL-3171)

Native source Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

`world/entities.calx::alert_others` (CAL-3171/#1785) queries
`found(near, id, 8)` for the hurt mob's neighboring recipients.
`found_over` visits local entity sections only when their columns
pass `chunk_accessible`, the visibility maintained by
`set_accessible`. Its narrower species-filtered kin query
`kin_found` calls `push_mobs_in`, which similarly rejects
inaccessible section columns. The alternate `kin_near` calls
`found` directly. Already-held parent/partner identities and
`mob_followed` direct ID reads are distinct from acquisition:
neither is changed here.

The Java ordinary alert previously iterated every admitted living
resident. Its current Anvil owner can retain a withdrawn column
until a later save/unload. The old kin acquisition also used a
terrain `full()` read which may retain a pinned stale holder and
drain pending inhabited saves. Neither of those is equivalent to
current entity visibility. The ticketed physics owner now
provides a dedicated read-only sight of the current published FULL
holder (`TicketedStockLevel.fullResident`, which checks the
current demand identity and published ready order). Both existing
candidate queries test this, not terrain retention. No data load,
ticket acquisition, pending write drain, movement/goal ordering,
authority/selector or direct target semantics are added.

`ResidentSearchAccessibilityTest` uses actual held stock
terrain and physical Anvil resident rows:
- ordinary zombie wounded by the existing resident fireball
  damage callback really takes the living attacker as its target
  and calls a nearby held zombie. A same-type NoAI recipient in
  a withdrawn, still-admitted entity column does not receive the
  alert, both with ordinary withdrawal and with the terrain body
  expressly pinned for owner retention;
- the absent holder's actual row and loaded resident column set
  are unchanged by the search. Its row survives normal flush
  and unload, and the same physical recipient is eligible in a
  subsequent cold owner with a fresh FULL holder;
- a pinned old holder survives its own FULL withdrawal and a
  new adjoining holder's demand. Its physical terrain can still
  be read, but the old holder is not published for the new
  demand. The existing baby pig parent search and cow partner
  search each choose the farther held candidate over the closer
  inaccessible candidate; no replacement work starts, and the
  denied rows remain exact through flush/unload. The fixture
  provides an explicit stock acquisition body turn on a real
  held column, not a native ticket-eligibility trace.

Before the change, the first withdrawn alert wrongly assigns
its retained recipient a target; independently the pinned
kin fixture selects the inaccessible closer parent. Both old
behavior probes fail and the corrected owner passes. This
covers these currently supported ordinary stock recipient
and acquisition queries, not native remote-region ordering,
hidden custom entities, undisclosed rider/AI states,
native full goal scheduling, or official-client playability.

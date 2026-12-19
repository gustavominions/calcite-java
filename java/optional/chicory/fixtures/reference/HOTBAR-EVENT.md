# Pinned hotbar event projection

`CalciteV1HotbarDispatch` accepts a trusted region-owned player snapshot,
the current/requested hotbar slots, and predeclared responses for the active
event routes. It rejects a wrong region or departing player. A same-slot or
out-of-range request has no callback. Valid changed slots carry the
`player_slot_change` (55) ABI event in priority then plugin load order.
The old/new slots and player are read-only. A negative return drops a
cancellation or reversal; an observer can't write, and a skipped writable
route vetoes the client request only after later routes have run.

The outcome describes whether the owner would keep or apply the slot, its
correction, activity, and whether changing slot would advance the hand
epoch or stop main-hand use. No inventory, player, connection or game
state is updated. The adapter does not load plugins or execute Wasm.

## Reference comparison

Copy `hotbar_event_reference.calx` into `src/` in a disposable copy of
Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80` and use Calx
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/hotbar_event_reference.calx -o /tmp/hotbar-event-reference
/tmp/hotbar-event-reference > hotbar-event-native.tsv
```

The native fixture reproduces the three field inserts from the original
`PlayIn.SetCarriedItem` and `client_player_event` sites and writes six
unnamed NBT frames through the original `Tag.write_any`. It does not run
HostBox or the original Play handler. The Java test compares those exact
bytes through ABI 6 and separately replays the owner/cancellation rules
through the existing isolated core on a synthetic regional actor. The
active hooks, item-use, movement, event registration and core checks remain
separate fixture coverage.

## Registration acceptance

The Java test also registers event 55 through the existing ABI 74
GLOBAL load loan rather than constructing a plan. It observes the
little-endian subscription handles, commits Early and Observe, drops a
failed load's Normal subscription, and passes the committed result to
the synthetic regional replay. The observer sees the earlier veto and
the outcome keeps the slot. The already compared native frame is reused.

The lightweight `hotbar_registration_reference.calx` fixture compares the
original generated ABI metadata, field flags, call-gate statuses and
handle packing. Copy it into the same disposable source checkout:

```sh
calx build src/hotbar_registration_reference.calx -o /tmp/hotbar-registration-reference
/tmp/hotbar-registration-reference > hotbar-registration-native.tsv
```

It does not execute a host, guest, loader, or regional dispatch.

## Authored guest at the selection owner

The optional Chicory test runs only the exact `hotbar-guest.wat` fixture and
its three `calcite_v1` imports. The guest registers event 55 in a GLOBAL load,
then reads the native reference frame and proposes cancellation in a REGION
loan. The real `PlayerHeldInput.select` method keeps the previous slot and
sends its correction before activity is marked, without advancing the hand
epoch or stopping item use. A normal allow and a veto followed by a negative
return both apply the requested slot. Invalid or unchanged slots do not enter
the guest. The test uses a small owner adapter, not the default server or a
public guest loader; the normal Chicory endpoint does not gain these imports.

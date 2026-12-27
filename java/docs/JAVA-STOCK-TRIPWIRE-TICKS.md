# Stock attached tripwire ticks

Pinned native `0a957126`, `src/world/sources.calx`: `source_tick`,
`tripwire_check`, `tripwire_pressed`, `update_source_with_notice`,
`calculate_state_with_notice`, `emit_state`. The weak/strong signal follows
`SIGNAL_FACING` in `src/worldgen/facts.calx`; the native tests in
`src/test/sources.calx` cover the tripped hook output.

The actual live saved block tick consumes the ordinary already-attached
line, up to 41 blocks, with opposite-facing, matching-powered hooks on
stone, continuous armed straight wire, and a held one-cell passive
neighborhood (stone, air, lamp). Unsupported or unavailable cells are not
substituted with air. Scheduled hook turns calculate signal from the
whole admitted line; powered wire turns sample the native attached contact
box using the existing held-body query when it is bound. A released wire
publishes with flags3 before scheduling the source hook at +10, updating
the opposite hook, notifying it and its support, emitting the opposite
then local hook's sounds and source-less events, updating the local hook,
and notifying it and its support. The wire itself rechecks at +1 on release
or +10 while held. Stable hook state still notifies both endpoints.
Hook weak output is 15 while powered; its strong output is 15 only in
the facing direction.

`StockTripwireTickOwnerTest` uses real scheduled ticks and physical Anvil
chunks, checked after two cold reopens: high/low hook edges, source-less
event callback order and native pitches, lamp activation and release,
held contact, disarmed refusal, and saved wire/hook deadlines. The
registered vibration listener is bound on the existing live simulation
owner. The test checks its callback, not a physical sensor receiver or
native server replay. This is not complete tripwire support: new placement
and first contact, destruction, disarm, crossing, unsupported feedback
neighborhoods, provider/guest behavior and detached lines remain unported.

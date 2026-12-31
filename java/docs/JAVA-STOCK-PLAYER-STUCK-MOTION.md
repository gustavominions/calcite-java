# reusable stock player stuck movement receipt

Calx source 0a957126, compiler d41d6e11. A collision-owner-scoped protected
receipt has the exact four stock transient multipliers from
`Body.make_stuck`, `Living.web`, `Living.berry_bush`, and `Body.powder_snow`.
There is no packet-supplied or generic arbitrary multiplier API.

The existing movement validator still performs its original packet speed,
collision and final-target tests. Nearby hard colliders are collected on
the requested leg as Network.client_move does, then a pending receipt
scales the simulation leg before edge backoff and collision. Consumption
zeros previously kept velocity, including a jump, even for a zero-length
move, and clears the pending state. A later rejected simulated movement
does not roll the consumption back. No-physics or missing movement facts
do not consume the source, and a too-quick packet rejected before simulation
does not consume it. Fresh body reconstruction does not restore the
transient receipt from player NBT.

The source fixture calls the original native stock stuck setters,
Living.jump_from_ground, Living.move_self and native collider/new-collision
predicates in a held flat/stone-wall terrain. Java exercises the actual
client Position packet path on an unchanged physical Anvil world,
including rejected moves with actual teleport acknowledgements, retained
no-physics state, its later consumption, grounded jumps, zero displacement,
and cold reconstruction through the stock saved motion owner. All 192 TSV
rows match, including predicted position/velocity/collision flags and
retained source, actual acceptance and final position.
SHA-256 `84c15e66662fc22b69a356f8dfb28a1de561ccfebf65e53d4823eee25bc00642`.

This is deliberately infrastructure only. No new live feet-powder, cobweb
or berry-bush block source is enabled. Native player_travel_and_steps can
consume the multiplier before another packet, and that server-side travel
owner is not proved here. Its future caller must bind the receipt at the
actual source effect, reset fall there, preserve the server travel boundary,
and carry its real impulse/snowflake handling. No broader movement,
permission, contact, or playability parity claim.

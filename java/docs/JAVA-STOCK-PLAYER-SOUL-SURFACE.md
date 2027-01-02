# Held ordinary player soul-sand and soul-soil material body

Pinned Calx: `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

The existing ordinary dry static shape body now uses the actual two stock
material identities. Soul sand is the native 14/16-high collision shape and
0.4f movement speed factor; soul soil is a full cube with the ordinary 1.0f
factor. Admission checks the pinned exact collision box, friction, speed,
jump, bounce and fall-reduction facts, rather than treating either as stone.
It retains the already-owned body, physically held same-column sweep,
empty hard entity receiver, support, step-up, temporary view and first-good
snap. There is no new client movement, input, admission, authority or
authentication path.

Native `Living.move_self` calls `Body.slow_by_block` after restitution and
emission. The first lookup is the carried center cell's block speed. If it
is 1, `speed_factor_at` asks `on_pos_of(0.500001f)`, including the actual
support's horizontal coordinates where present. The retained across velocity
is multiplied by this float **before** `Living.travel_in_air` applies its
f32 friction/drag product. Native `Body.block_speed_factor` uses zero
block-movement efficiency on this already-supported ordinary equipment cut.
The existing registered STEP output now uses the actual effect material,
not a hard-coded stone STEP. No new packet route. Ordinary static
stone/slab/stair and water-shape classification remain separate; the soul
materials are only admitted in the dry ordinary non-sprint static owner.

The source-only Calx executable `stock_player_soul_surface.calx` uses the
pinned native generated movement box/factor and state sound tables and
the exact uniform-floor contained negative-Y restitution, movement meter,
material speed, and subsequent friction formulas. It is **not** a new
complete native Living/Network body run: it intentionally projects the
uniform already-held geometry and source formulas to conserve disk.
68 Java real held-body/physical cold-save rows agree byte-for-byte with
the native projection (SHA-256
`351bca617ceee2acc54fed586c2bc6d675f8bc148f9da57ed260ee4a19053200`).
They include 2 sand and 4 soil registered STEP events, 4 actual landings,
104 views, 68 UNKNOWN receipts and physical expiry, and 68 real cold saves.
Three independent additional Java physical controls cover airborne
half-cell factor lookup, a raised mixed soul-sand/soil step, and retained
support horizontal position differing from the carried center over an edge.
These are physical Java controls, not part of the 68 native projection rows.
Cobweb and retired motion history refusal controls preserve the existing
state, movement authority and RNG. Terrain is not edited or acquired by
the body; fixture terrain changes occur only in the test setup. Existing
native full static shape, sprint and wet-shape regressions still pass
(368 + 288 + 256 rows).

Remaining outside this owner: soul-speed enchantment or another movement
efficiency source, sprint/dry-to-water/other wet or fire materials,
cobweb/stuck, powder-snow hold, arbitrary block callbacks, other
unsupported geometry and affected client movement paths. Native cobweb
shares retained `Body.stuck` with `client_move` and can clear the impulse
context; this patch deliberately neither installs nor consumes the Java
client collision owner's existing `nextStuck` receipt.

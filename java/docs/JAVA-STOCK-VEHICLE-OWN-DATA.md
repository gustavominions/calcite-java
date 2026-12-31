# detached ordinary stock vehicle own data

Pinned Calx `0a957126`, native `world.minecart::Minecart.loaded`,
`load_onto`, `saved` (CAL-315, CAL-495, CAL-1291), and
`world.boat::Boat.loaded`, `saved`, `chest_read`, `slotted`
(CAL-952). The existing actual current `ItemEntityAnvil.Snapshot`
now offers a read-only own-data projection of canonical plain,
chest and furnace minecart roots and all eleven stock chest boat /
chest raft roots. The original physical body, identity, leash,
unknown entity fields and unresolved content are not rewritten.
Hopper, command, spawner and TNT carts, plain boats and all other
entity types are outside this projection. No live vehicle, rail
movement, mounting/rider, interaction, menu, inventory transfer,
loot generation, permission, damage or network owner is introduced.

The ordinary cart subpayload preserves its unresolved `DisplayState`
verbatim; its native effective `DisplayOffset` defaults to 8 for a
chest cart and 6 for the other two, with explicit default suppressed
on the native save. The source `FlippedRotation` and `HasTicked`
flags retain numeric low-byte/floor/clamp semantics (not a new tick
or state interpretation). Furnace cart raw `PushX`/`PushZ` use native
number-to-double conversion and `Fuel` retains the actual source
low-16-bit integer or float-floor/clamp conversion to a signed
short. These remain inert saved fields; no motion, fuel consumption
or runtime vehicle behavior is claimed.

The shared native chest vehicle subpayload is the 27-slot raw
`chest_read`/`slotted` stage. A valid saved loot identifier has
precedence; its local Identifier syntax/default namespace and loaded
seed use the source coercions. A nonzero loaded seed is saved only
where a valid pending table exists. The table is a descriptor only,
never resolved or used to populate anything. Where no table reads,
each actual raw slotted compound has default slot 0 or the native
CODEC.INT truncation of the numeric slot followed by low-byte wrap;
invalid/out-of-bounds slots are ignored and the last duplicate wins.
Native own save emits occupied raw compounds in slot-index order with
its ByteTag Slot. The raw stack without Slot remains unresolved,
including unknown IDs, fields and components. This is precisely the
local chest data stage, not the caller's ItemStackWithSlot codec,
registry content or valid-inventory semantics. Native original
physical contents (including earlier duplicates, malformed records
and unknown data) remain untouched. No item, table, world or plugin
resolver is called by the projection.

## actual native and physical proof

`java/tools/reference/stock_vehicle_payload_fixture.calx` uses actual
native `Minecart.loaded`/`saved` and `Boat.loaded`/`saved`, with genuine
native physical-format NBT encoding and decoding of the original
and again of the first native saved root. No native tick or action
is executed. Build at the pinned native revision with compiler
`d41d6e119a66983359184bdde464281da7c4debb`, release x86-64-v3;
run once without arguments to generate the source TSV.

**224 actual native routes** cover all fourteen admitted detached
stock type names, sixteen inputs per type: default/invalid/explicit
cart field coercions, class-dependent offset suppression, signed
short and f64 push values, absent/invalid/mixed/out-of-bounds,
wrapped/duplicate cargo slots, arbitrary unresolved payloads, valid
and invalid loot IDs and pending-table precedence. The two actual
native cuts match **448 exact own NBT subpayloads**, native effective
cart offset, raw f64 furnace push and fuel, 72 inert pending loot
initial descriptors, 468 actual initial unresolved occupied cargo
slots, and 72 actual source stray-seed drops on the native saved-to-cold
reopen. Exact raw slot compounds and the native loaded seed are checked,
not merely their count.

`StockVehiclePayloadTest` stores actual native original and native
saved full roots in separate signed-coordinate current physical
Anvil sidecars, then projects them read only before and after a cold
physical reopen. **896 actual physical/cold views**, 38 interleaved
other/excluded/opaque roots, entire original physical root/digest,
whole MCA bytes and file modification times are exact. An absent
slot produces no vehicle view and no read-through construction.

Native TSV SHA-256:
`ce7c2f32016eea9fbf4b191115c49d2eb6855f9c5ffaf93c6e0d55a7740b2e75`.

This is an independent detached native vehicle own-data lifecycle,
not a complete live vehicle, container, content resolver, official
client or whole-server parity claim.

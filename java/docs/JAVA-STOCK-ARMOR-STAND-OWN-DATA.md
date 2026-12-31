# detached stock armor stand own pose and flags

Pinned Calx `0a957126`, `world.living::ArmorStand.loaded`,
`load_onto`, `saved`, `read_poses` and `refresh_size` (CAL-179,
CAL-359). The existing actual current `ItemEntityAnvil.Snapshot`
now has a read-only own-data projection for canonical
`minecraft:armor_stand` roots in original physical row order.
It is not an instantiated or ticked stand, nor a full body/load/save
codec. Unknown roots, original physical body, UUID, equipment,
attributes and other data remain untouched. No entity admission,
interaction, equipment operation, collision, damage, permissions or
network behavior is introduced.

The six source limb defaults and `ArmorStandPose.CODEC` are preserved.
Unlike display transform FLOAT.listOf, native `Tag.floats` skips
nonnumeric list elements here and accepts the first three actual numbers
from a sufficiently long list or numeric array. One present limb
without three numbers discards the whole proposed pose set. Missing
limbs retain their source defaults; unknown pose field names are not
interpreted. Each finite angle retains the native f32 remainder by
360, nonfinite angles become zero, and the native own save omits only
raw-bit-default limbs. A negative full-turn remainder may therefore
be a nondefault raw pose even though its actual NBT FloatTag writes
canonical positive zero. Loading that native saved image again can
omit the now-default limb. This significant saved-to-cold distinction
is retained rather than inventing a repeated-state default.

The ordinary flags use native low-byte numeric booleans, the saved
marker flag is present only when true, and `DisabledSlots` follows
native NumericTag.intValue (floor or low 32 bits) as **inert saved
data** only. No use, access or permission decision is derived from it.
The initial `hasPhysics` inverse is projected from the saved marker
and NoGravity fields only, not used for runtime movement. Read-only
initial dimensions are available for marker zero geometry or a known
plain saved scale base, using the native 0.0625..16 clamp,
float cast and small/adult dimensions. Nonempty/unmodeled scale
modifiers leave non-marker dimensions unprojected; all attributes
remain in the original raw row. The stand pose/flags are still
compared for those rows. No equipment/effect/attribute mutation or
unproved scale modifier application is claimed.

## actual native and physical proof

`java/tools/reference/stock_armor_stand_payload_fixture.calx` invokes
actual native `ArmorStand.loaded`, `ArmorStand.saved` and a second
native load of the real serialized full saved root. Both input cuts
are actual physical-format NBT encode/decode in the native executable.
Build the fixture at the pinned native revision using compiler
`d41d6e119a66983359184bdde464281da7c4debb`, release x86-64-v3;
run it without arguments to regenerate the source TSV.

**192 actual native routes** include the 64 combinations of six own
boolean flags, all six pose limbs, numeric array/list prefixes,
nonnumeric skipped elements, incomplete/no pose, native finite and
nonfinite angle reduction, explicit defaults, signed full turns,
multiple actual plain scale bases and real saved scale modifier
controls. The two actual native original/cold cuts produce **384 exact
canonical own NBT subpayloads and 6,912 raw f32 pose words per pass**;
12 actual native saved-to-cold pose omission changes, 360 exact
plain/marker initial geometries and 24 non-marker modifier geometry
refusals. Native stand flags and the initial noPhysics property match
in all cuts.

`StockArmorStandPayloadTest` stores both the real native original
and real native saved full rows in separate signed-coordinate current
physical Anvil sidecars, then projects them read only on the original
read and a cold physical re-open. **768 actual physical/cold views**,
24 interleaved opaque roots, complete original physical roots and
digests, entire MCA bytes and file modification times remain exact.
An absent sidecar yields no projection. The Java projection never
publishes a rewritten stand or entity region.

Native TSV SHA-256:
`f90341ea2e70862398fdaeb5068625a5023bb0a4db692a1bf7d96aee44299723`.

This is the detached native own-data lifecycle, not live armor stand
rendering, equipment, slot permissions, general attributes, movement,
combat or official-client/whole-server parity.

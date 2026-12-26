# Ordinary saved mooshroom stew effect codec

Pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

`world/mob.calx` load calls `registry.codecs.saved_stew_effects` for
the saved field. The native codec is a list of required stock
mob-effect registry IDs and lenient duration (default 160). It
canonicalizes IDs, omits the default, keeps successful partial list
entries in source order (including duplicates), and writes no
unrecognized fields. Even an all-invalid list has a present empty
list; a non-list value produces no kept field. Primitive NBT arrays
read as lists of invalid record entries. `nbt.tag.number_int` uses
Number.intValue, not the entity ValueInput floating-point floor
conversion: long wraps, finite/nonfinite floating point follows
the native narrowing cast. The physical ListTag wrapper's empty-key
compound is unwrapped through the existing ChunkSidecarNbt representation.

The existing Java stock mooshroom owner now projects this field when
it admits the saved body, rather than retaining the raw undecoded
tag. The same canonical field is written when an existing stock
flower supplies its known effect. The native NBT key order, duration
before id, is preserved. No additional forced save or holder requests
are introduced; the live projection is immediate and the existing
ordinary owner save publishes it.

The native reproduction directly imports `registry.codecs.saved_stew_effects`
and invokes its actual codec with the stock registry and NBT input.
It emits the canonical SNBT and exact native unnamed network NBT
bytes for 44 inputs, including all 41 stock effects. The script
builds only the isolated registry codec fixture (no native server,
world simulation or broad build). See
`java/tools/reference/reproduce-resident-saved-stew.sh`.

ResidentSavedStewTest loads each input through a real held
ItemEntityAnvil owner, compares the actual immediate saved entity
projection, runs an ordinary real resident turn/save, compares the
subfield bytes on disk, unloads and physically reopens, then checks
the existing stock bowl/flower interactions. All intermediate and
post-interaction canonical field bytes are exact; an opaque horse
row remains untouched when sharing the same sidecar. Source inputs
include aliases, all invalid/partial entries, empty and primitive
arrays, default/invalid duration, numeric wrap/truncation/saturation
and NaN/infinity, mixed physical wrappers, duplicate/multiple effects
and registry ordering. The old owner fails immediate native bytes
for alias, invalid non-list, mixed partial and negative fraction.

A canonical single known recipe can use the already supported bowl
exchange. Other valid effects, empty or multiple values still refuse
the existing bounded Java bowl projection while remaining present
(the flower is already full). No arbitrary stew components,
additional species, gameplay authority, new permission, plugin or
record/replay activation are implemented.

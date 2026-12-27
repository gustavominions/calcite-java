# Canonical saved cushion: quiet below-world retirement

Native references: Calx `0a957126`, `world/hanging.calx:
Hanging.cushion, load_onto, tick, sound`;
`server/network.calx:read_entity, check_hanging, hanging_loot,
cushion_particles`. This is a bounded prerequisite for the still
missing general cushion owner in #1753, not the entire cushion
support-break sound fix.

Native constructs a cushion with an entity ID and level body seed.
Its `Hanging.tick` checks whether its body lies strictly below
`min_y - 64`. If so it marks it removed and returns false *before*
the 100-tick survival check. No cushion break sound, particles, drops,
fluids or support query follows. The strict equality boundary survives
this particular retirement rule whether Silent is set or absent.

The actual held entity sidecar owner now selects canonical saved
stock cushions already below that boundary. They must have a private
unique stock UUID, supported canonical color, anchor equal to the
position's block, finite standard position/motion/rotation, normal
stock fields and no nested or unknown data. The owner reserves the
native constructor ID/seed in stored order, then retains the original
saved row until a valid entity-ticking turn. Retirement changes the real
dirty Anvil sidecar through its existing compare-and-save path; no
synthetic loot, packet recipient, sound, particle, terrain poke or
new ticket is introduced.

Unknown/custom/malformed/duplicate or nested roots remain opaque.
Existing immutable saved rows at and above the threshold remain
unchanged, including their original fields. Another available saved
owner with an ambiguous UUID blocks discard, an invalid/stale resident
cut cannot consume the receipt, and a changed disk before-image refuses
publication. No general awake cushion tracker, placement/break/hit,
survival geometry, colored drop creation, particles or permission path
is implied.

`StockBelowWorldCushionTest` runs the real held owner and decodes the
written sidecar: 32 below-boundary removals across sixteen colors and
both Silent flags, 64 exact threshold/above survivors, constructor
ID/seed sequence, non-ticking and stale turn, physical cold admission,
nine opaque controls, cross-owner duplicate refusal, unchanged external
replacement with a stale write, and another dimension threshold.
The pre-slice Java owner retained the below-world rows. The updated
owner also passes the focused fixed-map frame receipt, passive unlocked
frame and retained corpse suites. Native behavior is derived from
source, not a fresh native executable.

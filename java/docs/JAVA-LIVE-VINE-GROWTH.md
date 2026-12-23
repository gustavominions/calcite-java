# live vine growth

Native source: `src/world/random_ticks.calx` (CAL-380), `spread_vine`,
`vine_room`, `vine_holds`, and its `src/worldgen/shapes.calx`
`vine_updated`/support checks.

The stock dimension's live random-tick dispatcher now consults its
`spread_vines` game rule, without consuming growth draws when disabled.
The 4/6 draw sequence, clockwise and counterclockwise priority, density cap,
side/around-corner/ceiling writes, N/E/S/W boolean draws and inherited
horizontal faces are retained. The live editor publishes flags 2. Shape
updates remove unsupported faces and preserve supported or inherited ones.

For ordinary stock supports the pinned full support and collision-face facts
are both checked, preserving the distinction between random growth's
underside check and a retained top-facing vine's upper-block top-face check.
Moving piston and unavailable-column support is left to its own owner rather
than guessed. Narrow offset blocks cannot supply a full face. This does not
port plugin growth guards, dynamic custom support blocks or all drop parity.

Physical Anvil fixtures check state/flags/draws for branches including a
cross-chunk clockwise-priority case, around a corner, growth above/below, gate
switch, full glass and partial slab support, and strict float threshold.

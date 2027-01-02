# Held player travel on ice-family floors

This continuation of the ordinary stock client-owned dry player body lane uses
the actual current holder and its ordinary unit-cube floor. No client packet,
admission, movement authority, border, foreign receiver, held-column or
teleport gate changes.

Native reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`. `Living.travel_in_air` selects friction using the
entering `Body.on_pos(.500001F)`; `Living.emit` and `player_step` use the
resolved supporting block and sound set, with the native movement distance.
The native `do_tick` restores the original feet afterwards, not the
support, step meter, velocity or collision flags.

The exact ordinary unit-cube cohort is stone, ice, packed ice, blue ice,
packed ice bricks and chiseled packed ice. Their respective base friction is
`.6F, .98F, .98F, .989F, .6F, .6F`. The brick variants use packed ice's
sound but **not** its friction. All have stock speed factor 1, zero bounce,
no step-on effects, and 1/1 sound volume/pitch before the player's
`.15F` scale. Air above this physically checked floor is required.
Brittle ice, frosted ice, partial/other shaped variants, and mixed unsupported
materials remain outside this owner.

A mixed floor is not approximated by one stored material. At the input cut,
the carried support (or actual legacy floor under the entering feet) selects
friction; then the real client-owned collider determines displacement and
next support. When the movement meter crosses its next step, that resolved
support selects the registered sound. The existing empty receiver guard and
native ordered FULL read receipts precede the existing temporary-body view
and actual shared level sound-seed publication excluding the player. The
existing inside and snap owners complete the turn.

## Physical native witness

`java/tools/reference/stock_player_material_travel.calx` executes the native
stock player `Living.travel`, `step_on_block_fast`, `final_moves`,
`inside_told` and `check_fall_along`, with a six-material stripe floor and
both signed columns. It checks no unexpected actor random draws, no
unrepresented body effect, and actual native STEP state and ordered cache
requests, as well as raw body fields and registered level sound seed.

`StockPlayerMaterialTravelTest` writes and reopens actual mixed FULL Anvil
columns, then calls the production player/vitals/ticket/body owner at the
same physical cut. 144 exact rows (8 profiles x 2 signed columns x 9
continuous turns) compare all raw motion/feet/fall values, support and
collision flags, entering material, posted material, registered sound ID,
category, volume, pitch, position, seed and native read slots and UNKNOWN
requests. The test checks 144 independently reopened physical player files,
288 temporary/snap view publications, 38 positive self-excluded sounds
(three ice-family sound types), 4 steps whose emitting material differs from
the entering friction material and 144 issued/expired UNKNOWN receipts.
Existing movement and client authority counters are unchanged. The
physical terrain bytes are unchanged, with no new terrain loads. A real
held brittle-ice floor refuses while all other existing owner gates pass.

SHA-256 of the independently generated native and Java TSV:
`301656e46fb9925577a386fb7d0be229403f74347a5e0b2b6d4abd62016ced0c`.

This is isolated dry material-source parity, not a claim of whole-server
playability, all player travel or performance. Water is not part of this
change: its native current/swim/splash phases and body RNG require their
own actual source owner. No water, dynamic collision, unknown movement
history, client-input, receiver or authority gate was widened here.

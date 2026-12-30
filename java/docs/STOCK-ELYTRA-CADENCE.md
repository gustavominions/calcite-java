# stock Elytra cadence

The existing ordinary dry chest-Elytra movement owner now checks the
stock glider component, matching chest equippable, and native
nextDamageWillBreak condition. It does not admit other glider items or
foreign equipment. A slow glider clamps fall distance to one where
vertical speed is strictly greater than -0.5. Valid flying turns count
from one; every tenth posts ELYTRA_GLIDE, and every second such turn
takes the native singleton player choice draw and wears by one using the
already bound dimension durability RNG. Unbreakable or creative gliders
still consume the choice draw but no level wear draw. A real wear change
uses the existing inventory publication path and stored chest item.
Interruption resets the counter and the worn-out glider refuses the
next turn.

The verified ordinary player callback posts only into the already
admitted isolated stock sensor receiver with a complete online source
roster. It retains the source UUID and actual feet position. No new
sensor/shrieker admission, arbitrary event input or actor authority is
introduced. The existing dry/liquid admission and rocket owner remain
unchanged.

The native fixture reads the stock glider/equippable/damage definitions
and calls the actual native item durability and vibration selector
implementations with the native network CADENCE ordering.
Eight seeded profiles x 60 turns x eight seeds: 3,840 exact gliding
turns, 248 real tenth-turn posts, exact stock damage/fall state and
independent next player and level RNG words. Seven player file
save/reopen paths preserve the actual chest stack and fall distance.
An actual held full chunk's existing sensor receives the native
source-bearing ELYTRA_GLIDE selector; the cold physical Anvil row
matches the native saved listener. The wrong-slot and fall-speed
boundary controls refuse/retain as expected.

The AuthoritativeMovement, StockPlayerDurabilityOwner and
StockAxeStripOwner regression suites pass. This proves the already
admitted dry glider owner and the isolated receiver, not the complete
native player RNG constructor, custom glider admission, liquid flight
transitions, broad listener/warden behavior, or plugin wear/action
callbacks.

Build `java/tools/native/stock_elytra_cadence.calx` with the pinned Calx
source/compiler and pass the stock server JAR to regenerate the
fixture TSV.

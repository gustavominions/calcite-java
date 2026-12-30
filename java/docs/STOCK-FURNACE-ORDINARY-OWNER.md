# stock furnace ordinary owner

Port the admitted stock `furnace_tick` and ordinary input-slot transition.
Furnace, blast furnace and smoker now distinguish missing recipes from
blocked outputs, an unlit cooldown from an attempted (possibly invalid)
fuel start, and the burn's elapsed/total and speed fields. Native
`total_cook_time` uses the saved f32 speed (nominal time where nonpositive),
and native `input_set` preserves progress only for the same item and
components, regardless of count. Component comparison shares the already
admitted saved stock codec with the command input owner. Wet sponge
cooking fills an existing fuel-slot bucket, including a bucket returned
by consuming a lava bucket, before consuming the sponge.

The native fixture invokes the actual Calx `furnace_tick`/ `input_set`
functions over an isolated held-cell adapter and authentic stock
registries. It covers 11 heater sources, five ticks each, and six input
component/count transitions across all three kinds. The Java test actually
opens existing stock heater menus and performs six hotbar swap packets,
then runs the real held station owner for 55 heater turns. The exact
clocks, raw speed bits, slot identities/counts and recipe-use counts match
native; visible lit states match the resulting clock and all eleven real
FULL Anvil rows reopen cold with the final values and lit state.

No broad recipe or component permission is introduced. Existing named
commands and pending-loot refusals remain. The existing physical save,
comparator and viewer owners remain in place. Calx remembers clock-only
changes without touching the chunk; this change does not claim exact
dirty/save scheduling or general plugin/provider/callback support.
The zero-speed hydration assertion now follows the native furnace raw
speed word; existing brewing hydration remains unchanged.

Build `java/tools/native/stock_furnace_owner.calx` with its
`stock_furnace_cell.calx` test adapter and the pinned Calx source and
compiler. Pass the stock server JAR to regenerate the TSV used by
`StockFurnaceOwnerNativeTest`. The adapter is a single saved row and
stock loot reader; all unrelated services are fatal and no furnace
calculation is reimplemented there.

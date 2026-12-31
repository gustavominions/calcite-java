# direct stock bone meal

The ordinary held use-on-block route owns the direct, dry subset of native
`world.bone_meal.grow_crop` and the success path of `Network.bone_meal_on`.
It requires a current plain stack in the selected hand, a writable held
FULL column and the ordinary stock realm/registry. Both hands are supported;
creative retains its count. It does not grow water, trees or features, drop
flowers, follow variable-length vine chains, use a dispenser or run a plugin
growth callback.

Crops use the level's legacy random, not a new generator. Beetroots may consume
meal with no block edit. A stem first publishes its age edit, then runs the
stock random tick, including its light check, fruit placement and attachment
in that order. Pitcher crops resolve the lower half; both target positions
are checked before any paired change. Other admitted branches cover berries,
cocoa, unfruited cave vines, immature flower beds, hanging propagules, leaves,
rooted dirt, dry grasses, grass/fern, shelf mushrooms and bamboo saplings.
Level event 1505 (data 15) is delivered once to the requester and separately
to nearby peers, before the server swing. Stacks with more than one item use
the existing player-source finish-vibration channel, including in creative.
External observers, plugin growth veto semantics and full terrain/player crash
atomicity are outside this slice.

`calcite.runtime.StockBoneMealOwnerTest` sends real encoded block-use packets
through the Java ingress, compares edits, level RNG and packet order, and
reopens physical Anvil terrain, player inventory and statistics. Its 92
cases include 40 ripe stems (15 fruits), 24 beetroot growths (two consumed
with no edit), and protected-cell refusals. This is a Java functional
regression against source-derived expectations, not full native-server or
official-client parity.

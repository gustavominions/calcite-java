# Detached stock item persistence and prediction hashes

StockItemData bridges seven registered stock scalar components between saved NBT, the existing clientbound stack codec, and genuine CRC32C prediction hashes. It uses the 26.4.1 stock item IDs and prototypes already bound by ScalarItemStacks. The supported components are damage, repair_cost, unbreakable, enchantment_glint_override, max_stack_size, max_damage and waxed. No live inventory owner, creative handler or listener opts in.

The persistence result distinguishes a known invalid value from an unsupported component/type. The wire shape uses the clientbound-only scalar codec; a client does not get item-creation authority from these codecs or from claiming a matching hash. Strict count/durability constraints are a distinct operation. For example, the persistent item codec accepts a sword count of two, while the strict scalar check reports that it exceeds its maximum. This slice follows that distinction.

The detached items v1 adapter exposes JSON and SNBT/stock stack conversions to NBT, wire and prediction hashes. Nested components, text, arbitrary custom and modded data, out-of-subset wire values and unsupported diagnostic combinations yield unimplemented rather than a successful substitute. It does not replay client item modifications or relax the existing creative allowlist.

## Stock food

The detached `items` probe also reads and writes `minecraft:food`:
non-negative nutrition, finite float saturation and an optional
always-eat flag. Its 44 stock defaults preserve effective values and
vanilla patch elision. Explicit default removal remains distinct from
adding a value. This extends the existing detached item serialization
path without changing live saved inventory admission, the creative
decoder, the basic/extended slot codecs or item use.

`StockFoodTest` checks exact original slot bytes, saved NBT and CRC32C
component hashes in five hand-authored cases, then feeds the emitted NBT
and wire back through the Java reader. To regenerate its two TSV files,
copy `tools/reference/stock_food_fixture.calx` into `src/rig/` of the
pinned original checkout and run it with `calx run` and the hash-verified
26.4.1 bundle. The registry TSV contains the `R`, `C` and `D` rows;
the test TSV contains the `V` rows.

## Stock custom potion effects

The detached projection also reads `minecraft:potion_contents` with
stock custom effects or empty contents. It retains effect order, IDs,
amplifiers, durations and display flags, and uses the four pinned
empty potion prototypes for elision and removal. Base potion IDs,
custom colors and names are outside this subset. There are at most
16 effects and eight stages per effect within the existing item budgets.

The original validates and then drops the hidden stages of a custom
potion effect, including when a wire stack is read and written again.
`StockPotionTest` checks this rule, exact slot and NBT bytes and
CRC32C hashes against six original Calx captures. To reproduce them,
run `tools/reference/stock_potion_fixture.calx` from `src/rig/` in
the pinned original checkout with the verified 26.4.1 bundle. Its
`R`, `C` and `E` rows define the small registry TSV and the `V`
rows feed the tests. The existing live inventory, creative and earlier
detached codecs still do not accept this component.

The same sealed 1,155 items cases now match 353 times against each of
pinned Calcite and official vanilla, up from 345. The remaining 802
are unimplemented; neither comparison had a mismatch or an error.

## Verification and gates

The 26.4.1 sealed items corpus has 1,155 cases. The initial scalar checkpoint matched 230 cases with the stock slice explicitly enabled. With the subsequent stock projections, including [literal labels and lore](JAVA-STOCK-LITERAL-ITEM-TEXT.md), 324 cases match both original Calcite and published Vanilla hashes, 831 report unimplemented, and no cases mismatch or error. These counts are scoped to this probe. The original was built at 2246d8100a78d9ab7784a3907e5d95fb0e051c80 using Calx 34c6db6258fa2dc92ddef2946e2702d3eb702c76, and the native binary receipt was verified. The live JVM server mode is not involved.

On the same source baseline the stock food projection moves the
published comparison from 324 to 345 of the 1,155 items cases. The other
810 remain unimplemented, with no mismatches or errors. The five original
Calx round trips are separate from that published sweep.

The detached [plain book projection](JAVA-STOCK-BOOKS.md) extends the
same replay to 440 of the 1,155 cases against each reference.

The ordinary rig does not advertise or handle items by default. The harness's --items-stock-slice selects the Java oracle's identically named opt-in flag. The explicit measurement still makes the opted-in slice gate incomplete; it neither passes a full gate nor changes default gate behavior. The sealed fixtures and expected digests are unchanged.

To measure the stock slice locally, from the Java directory:

    ./build.sh build
    python3 tools/parity_inventory.py --upstream /path/to/pinned-calcite \
      --probe items --items-stock-slice --native-adapter /path/to/pinned-native-rig \
      --native-receipt /path/to/native-rig.json --gate observe --report /tmp/items-stock-report.json

The original adapter needs the exact bundle from the pinned Calcite manifest at oracle/jars/server-26.4.1.jar. Neither the build nor the comparison downloads it. For independently reproducible prediction checks, compile tools/StockItemHashVectors.java against the pinned official server implementation and bundled classes, with calcite.rig.vanilla.RegistriesProbe from the original vanilla adapter available. Its single argument is the TSV output path. It starts no server and uses the official HashOps.CRC32C_INSTANCE dynamic codec. StockItemDataTest verifies those three official hash vectors, empty stacks, an exact wire conversion, an unsupported component refusal and a saved NBT round trip.

## Stock item presentation defaults

The detached item probe projects four stock fields together: plain
`item_name` literals or single translation keys, `item_model` resource
identifiers, the four `rarity` values, and `break_sound` references from
the pinned sound registry. The fixture supplies each of the 1,686
stock item defaults and all 2,049 sound identifiers. A patch equal to
a prototype is elided, while explicitly removing the default is
distinct. The code does not resolve translations, load models, play
sounds, or accept direct sound records and rich names.

`StockPresentationTest` compares exact original item wire/NBT/hash
outputs and round trips from seven pinned native stacks, including distinct patch orders. To regenerate,
run `tools/reference/stock_presentation_fixture.calx` under `src/rig/`
of the pinned original checkout with the verified 26.4.1 bundle. The
`R`, `C`, `S` and `D` rows are the registry fixture; its `V` rows are
the test vectors.

Against both original Calcite and official vanilla the sealed
detached items comparison rises from 440 to 462/1,155 matches, with
693 unsupported and no mismatch or error. The existing live and
creative codecs and the default gate are unchanged.

## Stock map IDs

The detached item codec preserves the signed 32-bit `minecraft:map_id`
as an NBT int and transmits it as a VarInt. Zero is a real ID, not an
absent component. No non-air stock item has a map ID by default; removing
it from a plain filled map is a no-op. This does not load map pixels or
change live inventory, creative input, or the earlier presentation codec.

`StockMapIdTest` checks native wire bytes and hashes for negative, zero
and positive IDs, saved NBT round trips, removal and a mistyped ID.
At original Calcite `faf2c24c`, the detached items probe matches 468 of
1,155 sealed cases against both the native adapter and Vanilla (previously
466); 687 remain unimplemented.

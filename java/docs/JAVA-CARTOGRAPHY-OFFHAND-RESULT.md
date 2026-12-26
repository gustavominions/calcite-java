# Cartography: ordinary empty offhand result SWAP

Native `Menu.click` uses inventory slot 45 for button 40. With an
empty offhand it postprocesses the actual cartography result where
required, puts the entire ordinary result in that physical slot,
then consumes one of each input. If the offhand is occupied, the
result cannot accept the displaced item and the inputs, result and
map ID are unchanged.

The real stock cartography station now uses the existing offhand
sentinel for this branch. It checks emptiness before allocating any
SCALE/LOCK ID, and a normal retained made result transfers without
creating another ID. The same actual insertion and pending target
receipt rules apply as the numbered key path. The station view
still has 39 slots; offhand is not a fictitious 40th visible slot.
The successful native `container_menu_click` broadcast does not
send a separate offhand correction on an ordinary cartography
result take. The existing native cancellation and physical inventory
publication boundaries are untouched. Result throws, creative clone
and arbitrary transient item ingress remain refused.

The existing physical Anvil table `StockCartographyPostprocessOwnerTest`
now includes six offhand cases: classic/woodland clones, fresh and
retained SCALE and LOCK. Occupied numbered and offhand destinations
leave inputs and IDs untouched, then the empty physical offhand
takes the whole result. The successful click emits only the three
visible input/result clearing slot packets, and the ordinary map
item, sound, exact target receipt, held-map output and player save
agree. Clones preserve map 3; new postprocessed maps use exactly
ID 4, with no ID 5. A cold player reopen retains the actual offhand
and the existing hotbar unchanged; source map bytes are unchanged.

The native `stock_cartography_offhand_result_fixture.calx` uses the
actual `Menu.click`, a 39-slot remote `Menu.changes`, native item
codecs, native Charted sound, `MapData` and map packet writer.
Compare its stdout with the Java test's `--native-offhand` output:
46 lines, 200,100 bytes, SHA-256
`54b18df2d198b0959af4db4dcb28b07f4b403e74c4c585b06900d9799fb98a78`.
The previous numbered-key and baseline map witnesses retain their
original hashes. This is a bounded actual menu transfer, not
general cartography, arbitrary map creation or live raster drawing.

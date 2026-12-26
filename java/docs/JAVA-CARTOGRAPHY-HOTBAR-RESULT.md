# Cartography: numbered hotbar take of a result

The native `Menu.click` result SWAP with an empty numbered hotbar
slot first postprocesses the actual result (where applicable), puts
the ordinary stack into that slot, and then consumes one of each
input. If the hotbar slot is occupied, a result slot cannot accept the
other item, so neither input nor map ID nor sound changes.

The existing real cartography station now admits this bounded
numbered-key result path (buttons 0–8). An empty actual hotbar slot
is checked before creating a SCALE/LOCK ID. A retained ordinary
postprocessed result is inserted without making another map. Only
after the actual visible hotbar receives the exact stack may the
existing pending saved exploration target receipt advance. Cloning
keeps the same item variant, map ID and original provenance. All use
the existing station take and sound receipt. This numbered-key
milestone originally excluded button 40; see
[JAVA-CARTOGRAPHY-OFFHAND-RESULT.md](JAVA-CARTOGRAPHY-OFFHAND-RESULT.md)
for the later physical offhand take. Result throws and creative
clone actions remain outside this scope; no generic permission,
preview codec or recipient is added.

`StockCartographyPostprocessOwnerTest` preserves the previous exact
lock/scale take witness and adds six actual FULL Anvil table cases:
classic and woodland ordinary clones; fresh SCALE and LOCK; and
retained SCALE and LOCK after a full quick-move. Each case uses a
physical saved player, map and ID index and the real ordinary
block-use opener and click packets. Occupied destination attempts
leave the preview or retained result, inputs and index untouched.
The numbered hotbar result is visible in the actual menu packet;
the successful take consumes both inputs, emits the registered
sound, and grants a fresh target receipt only to the actual inserted
stack. Clones retain map 3 and unchanged index, while postprocess
creates exactly map 4 and no map 5. The original map is unchanged,
and the ordinary held-map packet and cold reopened map data agree
with their existing scope.

The native fixture `stock_cartography_hotbar_result_fixture.calx`
uses actual `Menu.click` for occupied and empty destination swaps,
native item codecs, Charted sound, `MapData.locked_copy`/`scaled`
and the ordinary map packet owner. Compare its stdout with the
Java postprocess test's `--native-swap` output: 40 lines, 199,962
bytes, SHA-256
`37a7a8aa810e2021849f6a0d0acfee58e6da89d80fbed00fc244f49521712372`.
This is the numbered hotbar result path only, not complete
cartography interaction or mutable map drawing.

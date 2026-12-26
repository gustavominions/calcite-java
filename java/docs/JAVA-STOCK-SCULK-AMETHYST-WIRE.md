# stock sculk and amethyst sound holders

The previously verified pitch, draw count, and positions were correct; the wire holder was not. At `0a957126`, `world/sources.calx:sculk_tick` calls `server/level.calx:play_sound`, and the accepted amethyst projectile path in `server/network.calx` calls `play_sound_from_source`. Both construct `LevelSound` with its default `inline=false`. Network publication therefore writes registry ID + 1, not an inline name.

This changes only these two producers. The stock registry slots are 29 (chime) and 992 (sensor stop), both with source 4, no fixed range, and the sequence of level sound seeds. Existing dry/wet and projectile acceptance limits still apply.

Recreate the independent raw packet expectations with `python3 java/tools/stock_sculk_amethyst_wire_reference.py /path/to/pinned/calcite`. Run `StockScheduledSculkTest` and `StockAmethystAndTargetPlacementTest` with assertions enabled. These receipts check the complete packet bodies for two dry cooldowns and seven accepted chimes; they do not certify unrelated effects, live listeners or full server parity.

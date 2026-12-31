# Stock potent sulfur dry state

Native `PotentSulfurBlock.validBlockState` is called on every shape
notification and reads the block above. When that block is not a water
source, it returns the dry potent sulfur state immediately, before reading
below or touching a geyser countdown. The dry state's onPlace and ticker
have no eruption behavior. Native `Level.make_block_entity` keeps the
same-kind sulfur entity; its dry ticker is absent.

The ordinary stock live owner now applies that narrow dry branch where the
above cell is positively held, dry, an ordinary known inert air/solid cover
or dry stone slab/stair, and has no block entity. The source must have its
existing unique, intact potent sulfur row with an integer countdown. Every
stored sulfur mode may project to dry, but only a changed state uses the
existing same-kind block editor with the original shape publication flags.
The complete saved entity row, including its countdown, remains unchanged.
This does not add any wet or geothermal source activation, countdown reset
or advancement, gas, launch, movement, game event, sound, signal, dynamic
ticker, block-entity construction or new interaction authority.
Wet/unknown/dynamic cover, noncanonical and missing rows keep their prior
behavior. Binding is limited to the existing ordinary non-replay stock
realm policy.

## Native and physical witness

`reproduce_stock_dry_sulfur.py` verifies the pinned hashes of
`worldgen/shapes.calx`, `world/block_updates.calx`,
`world/block_entity_ticks.calx`, `worldgen/block_entities.calx` and
`server/level.calx`. It extracts the actual local shape branch,
`potent_sulfur`, dry onPlace and ticker-selection branch and checks native
same-kind retention/no-ticker binding removal. Actual native Facts provide
the fluid and state facts. The local held adapter permits only the above
read; any countdown reset, random draw, eruption/sound/event function
panics. This is not a full native Level or active geyser trace.

Native compiler d41d6e11. Reference TSV SHA-256:
`bb94f8c5c2aa27968adf7e9444384fe30a0bc82dcd424ccc0e61c543d4c199d7`.
720 rows cover all five saved modes, 24 ordinary dry cover states, all six
notifications, preserved countdown values, and the native transition to
no ticker. The dry source does not need a below-cell read.

The physical `StockDrySulfurTest` uses ordinary FULL Anvil columns, the
actual `OnlineWorldFactory` and the ordinary live neighbor dispatcher.
Thirty actual neighboring edits exercise all five input modes and six
notifications; 24 exact flags-2 dry state changes and six existing-dry
no-ops agree with the native source. All 32 existing physical countdown
rows (including the refusal controls) are byte-preserved on cold readback.
A wet cover, a noncanonical saved row and an absent row are unchanged,
including no invented entity or timer. The stock RNG, local effect sink
and item roster are unchanged. No active sulfur/whole Level parity or
performance claim follows from this local receipt.

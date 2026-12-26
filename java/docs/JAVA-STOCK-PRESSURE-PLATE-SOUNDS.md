# stock pressure plate sounds

Against Calx `0a957126`, `world/sources.calx:plate_check,click` plays one sound **after** the two neighbor notifications when the plate crosses zero. Holding a plate, a nonzero weighted change, and entering an empty plate do not make sounds. The existing 10/20-tick scheduling remains unchanged.

The 17 CAL-2676 block type ordinals come from `world/block_facts.calx:toggle_sound_blocks,toggle_sounds_on,toggle_sounds_off`. The stock wire path is `server/level.calx:play_sound,LevelSound` → `server/network.calx:Heard.Sound`. Its ordinary holder is **registered**, not an inline name. Its seed comes from the level sound sequence, not the level gameplay RNG.

With assertions enabled, `calcite.runtime.StockPressurePlateSoundsTest` loads all 17 types in a held Anvil column. It verifies 17 press and 17 release packet bodies byte-for-byte against independently encoded protocol-779 fields (native registry IDs, radius 16, eighth-block centers, source 4, pitch/volume 1, Stafford13 seed). The two weighted plates update silently at tick 10. Closing and reopening retains all 17 checks, does not release at tick 19, and leaves an empty physical queue after tick 20.

Scope: the test controls occupancy and exercises the live block and publication owners; it is not a claim about every entity entering a plate, vibration listeners, source attribution, official clients, or overall server parity.

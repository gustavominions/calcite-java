# stock crop and attached stem shape updates

Native source: `3184491e:src/worldgen/shapes.calx` SHAPE_ATTACHED_STEM
and SHAPE_SURVIVE_OR_AIR, `src/worldgen/survive.calx` SURVIVE_CROP and
configured stem support, and `src/world/block_level.calx` shape destruction.

Attached pumpkin and melon stems revert to age seven when the fruit on
their facing side is removed, before the normal survival test, with shape
publication flags. Ordinary and attached stems use their pinned configured
farmland support, without a crop brightness check. Ordinary wheat, carrot,
potato, beetroot and torchflower crops require farmland and raw brightness
at least eight; nether wart uses its pinned soul-sand support without that
light check. A failed live shape uses the already bound natural loot and
block-drops owner and publishes the real stock break event for a completed
removal. The native game-event dispatch is not implemented by this patch.

The production OnlineWorldFactory fixture in the no-skylight Nether holds
an actual column, verifies both attached-stem reversion branches including
fruit loss before invalid soil, tests distant glowstone's exact light-eight
and light-seven cases, checks all five crop support cases, true wheat and
wart drops and suppressed crop drops, then reopens terrain and entity Anvil
data. Pitcher pairs, cocoa attachment, custom support tags and plugin
guards are outside this stock ordinary-crop lot.

# Ordinary passive copper statue weathering

Pinned native `0a957126`, compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The stock `WeatheringCopperGolemStatueBlock.randomTick` uses the same
`COPPER` branch and `weather` source as the other ordinary copper families:
strict first f32 `< 0.05688889`, Manhattan radius four in `dx/dy/dz` order,
younger copper aborts the scan before the second draw, and the strictly
less-than square of the older fraction times the age modifier. The native
`copper.next` projects the existing state properties onto the next age.
`src/server/level.calx:keeps_block_entity` explicitly retains the statue's
block entity between stock statue states of `#minecraft:copper_golem_statues`;
`make_block_entity` retains a matching type rather than creating a replacement.

Java admits the complete **dry adjacent-age projection** (three starting
ages, four facings, four poses) only inside the existing no-replay,
vanilla-only, unchanged, ordinary stock realm binder and on a currently
held editable FULL column with a unique physically saved canonical passive
statue row. The dedicated lighting receipt preserves that row and its
stock packet projection, publishes one flags-3 edit and uses normal durable
lighting/save/neighbor handling. It does not modify the ordinary editor's
cross-block-entity rejection. Wet statues, waxed and terminal stages,
noncanonical/custom/missing/duplicate rows and unheld queried terrain stay
outside the newly admitted path. No creation, revival, lightning, entity,
item, user, inventory or generalized block-entity-edit path is added.

Native replay:

```
python java/tools/reference/reproduce-stock-statue-weathering.py \
  <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

The script checks immutable source hashes, extracts the original COPPER
branch, weather loop and `keeps_block_entity` clause; the fixture uses real
stock registry tags, copper state projection and `LegacyRandom`. Native
source witness is **local branch**, not full Level startup/broadcast. All
2,048 cases cover 256 stock states across eight scenes and 77,888 ordered
reads, including 480 flags-3 changes. For the newly admitted dry subset:
384 decisions, 38,944 reads, 240 changes / 144 quiet, all 48 adjacent state
projections exact. Each native write verifies stock same BE type and
`keeps_block_entity` against the loaded vanilla tag. Witness SHA-256
`a60a9e98eb5898a262774308c904b0bb6fda99abaf159e0c486861507cd85319`;
compressed resource SHA-256 `0b9d7a8401c009bf722d0e6c9bfa52bfcdc51b9393dc8270d43b6c13b258f7ee`.

`StockStatueWeatheringTest` exercises actual `OnlineWorldFactory`, held
lighting and live selected random-tick owner on physical Anvil chunks.
98 selected turns cover every dry adjacent projection and native RNG,
60 flags-3 writes, 29 quiet, 9 refusal controls (wet, noncanonical
physical row, missing/duplicate row and absent horizontal FULL). The
ordinary generic editor still refuses the cross-block-entity change.
Exact passive rows and existing packet projections are checked before
and after each live turn; all 98 physical rows and states plus their
support and held copper neighbor survive cold disk reopen. No item
entities are created thereby. Ordinary copper block, copper door and
existing statue-pose regressions retain their previous boundaries.

This adds a missing source owner; no performance, player, complete live
copper chest, wet statue, revival or whole-server parity claim.

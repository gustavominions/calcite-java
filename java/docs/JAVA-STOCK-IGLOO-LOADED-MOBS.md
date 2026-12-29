# native non-finalized stock igloo residents

The authenticated igloo bottom contains the cleric villager (two
saved ordinary merchant offers) and the non-converting zombie
villager with saved health and attributes. Native
TemplateKind.Igloo does not finalize these entities. Its template
placement calls WorldgenMobs.placed with finalize=false: the
entity is made, its old saved data loaded, placed/seeded in the
decoration's own ordinal ledger, and saved whole. No region RNG
finalization draws are made. Previously Java's non-finalized
template path copied the older template NBT and assigned a random
UUID, missing the native loaded fields and identities.

The existing IglooPlacement bottom caller now explicitly invokes
the stock loaded resident lane. It reads the actual source
attributes/modifiers and ordinary body values, supplies typed
living save defaults and finalized saved VillagerData, and uses
the already existing decoration UUID ledger. It preserves the
villager's actual stock item costs, results and loaded offer
fields, in the native offers_saved codec order; the offers are
not regenerated. The zombie villager's actual injured health
19.05, non-baby state and non-converting ConversionTime=-1 are
preserved, without spawn equipment, jockey, reinforcements,
new bonus, climate choice or left-handed RNG draws. The region
random is never used by this new loaded branch.

Only these two known authenticated igloo bottom anchor profiles
are admitted by the explicit caller. Conversion in progress,
conversion player, active effects, equipment, custom names,
brain/passenger data, unsupported offer shapes etc. remain
outside the lane. No village zombie finalization or live
villager, commerce, conversion, entity/AI or admission behavior
is enabled, and the existing generic template owner is unchanged
for all other structures.

`java/tools/native_stock_igloo_loaded_mobs.calx` opens the actual
official bottom template and native registries, full
ItemCodecs, LivingFacts, WorldgenMobs and executes full native
place_in_world with the actual pivot (3,7), rotations, structure
block ignore and waterlogging=false; finalize_entities remains
false. This is the real native entity and block placement
owner, with its placement marker effects outside this entity
proof. The Java `StockIglooLoadedMobsTest` calls full existing
IglooPlacement, including its marker work, over matching held
nine-column stone terrain. Three signed chunk positions,
different depths/heights/world seeds, all four rotations and
three additional clipped 180-degree controls are exercised.
Two repeated placements in each case also prove the actual
decoration ordinals across residents at the same position.

All 15 cases, 48 resident rows, 135 ordered NBT lists,
subsequent region RNG and placement booleans match native
byte-for-byte. The complete 63,642-byte transcript SHA-256:

`e560208c129d116fb830f87e7ef393f6b7f065b8394064adbfff841ed1361e51`

12 private partial generation entity sidecars were written
through the existing destination validation to MCA and
closed/reopened with the exact same rows and bytes. Their
62,892-byte aggregate (including lengths) is:

`6a7d5ccd381bbd70e9e0bac0f0421adfdeb71a7d8a8c154ad8b843122f1415e9`

The sidecar proof is a Java physical round trip, not a native
parked-file identity/layout claim. The native loaded entity NBT
and shared region random themselves are independent byte
evidence. Ten out-of-lane helper tests refuse without adding an
entity or drawing from the region random.

Native source: Calx `0a957126`. Build/run the source witness
against the original checkout with its authenticated
`oracle/jars/server-26.4.1.jar`. The Java test accepts the raw
native transcript as an optional argument, or checks its pinned
SHA independently; set CALCITE_TEST_FEATURE_FACTS and
CALCITE_TEST_JIGSAW_BUNDLE.

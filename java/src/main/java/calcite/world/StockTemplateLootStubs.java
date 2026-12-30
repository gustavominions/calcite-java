package calcite.world;

import java.util.Map;

/** Exact stock 26.4.1 template-authored table/block pairs. The native
 * witness scans the entire authenticated template archive; these are
 * saved metadata stubs, not permission to resolve or execute loot. */
final class StockTemplateLootStubs {
    private StockTemplateLootStubs() {}
    private static final Map<String,String> BLOCKS=Map.ofEntries(
            Map.entry("minecraft:barrels/abandoned_camp_barrel","minecraft:barrel"),
            Map.entry("minecraft:chests/abandoned_camp_common_chest","minecraft:chest"),
            Map.entry("minecraft:chests/abandoned_camp_secret_chest","minecraft:oxidized_copper_chest"),
            Map.entry("minecraft:chests/ancient_city","minecraft:chest"),
            Map.entry("minecraft:chests/ancient_city_ice_box","minecraft:chest"),
            Map.entry("minecraft:chests/bastion_bridge","minecraft:chest"),
            Map.entry("minecraft:chests/bastion_hoglin_stable","minecraft:chest"),
            Map.entry("minecraft:chests/bastion_other","minecraft:chest"),
            Map.entry("minecraft:chests/bastion_treasure","minecraft:chest"),
            Map.entry("minecraft:chests/pillager_outpost","minecraft:chest"),
            Map.entry("minecraft:chests/ruined_portal","minecraft:chest"),
            Map.entry("minecraft:chests/trial_chambers/corridor","minecraft:barrel"),
            Map.entry("minecraft:chests/trial_chambers/entrance","minecraft:chest"),
            Map.entry("minecraft:chests/trial_chambers/intersection","minecraft:chest"),
            Map.entry("minecraft:chests/trial_chambers/intersection_barrel","minecraft:barrel"),
            Map.entry("minecraft:chests/trial_chambers/reward","minecraft:chest"),
            Map.entry("minecraft:chests/trial_chambers/supply","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_armorer","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_butcher","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_cartographer","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_desert_house","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_fisher","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_fletcher","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_mason","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_plains_house","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_savanna_house","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_shepherd","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_snowy_house","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_taiga_house","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_tannery","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_temple","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_toolsmith","minecraft:chest"),
            Map.entry("minecraft:chests/village/village_weaponsmith","minecraft:chest"),
            Map.entry("minecraft:dispensers/trial_chambers/chamber","minecraft:dispenser"),
            Map.entry("minecraft:dispensers/trial_chambers/corridor","minecraft:dispenser"),
            Map.entry("minecraft:pots/trial_chambers/corridor","minecraft:decorated_pot"));

    static boolean matches(int state,String table){
        return FeatureFacts.block(state).equals(BLOCKS.get(table));
    }

    static Map<String,String> bindings(){return BLOCKS;}
}

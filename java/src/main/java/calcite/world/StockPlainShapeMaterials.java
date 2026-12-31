package calcite.world;

import java.util.Set;
import java.util.stream.Collectors;

/** The native BlockBehaviour.updateShape no-op for explicitly ordinary dry
 * materials, checked against the authenticated stock facts before use.
 * This is not a classification of dynamic, contained-fluid, entity or
 * powered blocks, and never removes a queued neighbor notice. */
final class StockPlainShapeMaterials {
    private StockPlainShapeMaterials(){}
    // Fixed stock material scope. Reference reproduction checks all their
    // state IDs and actual native Facts.is_plain_shape.
    private static final String MATERIAL_NAMES="""
        air cave_air void_air
        stone granite polished_granite diorite polished_diorite andesite polished_andesite
        cobblestone mossy_cobblestone bedrock obsidian crying_obsidian
        deepslate cobbled_deepslate polished_deepslate deepslate_bricks cracked_deepslate_bricks
        deepslate_tiles cracked_deepslate_tiles chiseled_deepslate
        tuff polished_tuff tuff_bricks chiseled_tuff chiseled_tuff_bricks
        calcite polished_calcite polished_calcite_bricks dripstone_block
        stone_bricks cracked_stone_bricks mossy_stone_bricks chiseled_stone_bricks smooth_stone
        sandstone chiseled_sandstone cut_sandstone smooth_sandstone
        red_sandstone chiseled_red_sandstone cut_red_sandstone smooth_red_sandstone
        bricks mud_bricks resin_bricks chiseled_resin_bricks
        nether_bricks cracked_nether_bricks chiseled_nether_bricks red_nether_bricks
        quartz_block quartz_bricks chiseled_quartz_block quartz_pillar smooth_quartz
        blackstone gilded_blackstone polished_blackstone chiseled_polished_blackstone
        polished_blackstone_bricks cracked_polished_blackstone_bricks basalt smooth_basalt polished_basalt
        netherrack end_stone end_stone_bricks purpur_block purpur_pillar
        prismarine prismarine_bricks dark_prismarine glass tinted_glass terracotta
        dirt coarse_dirt rooted_dirt soul_soil
        coal_ore deepslate_coal_ore iron_ore deepslate_iron_ore copper_ore deepslate_copper_ore
        gold_ore deepslate_gold_ore diamond_ore deepslate_diamond_ore lapis_ore deepslate_lapis_ore
        emerald_ore deepslate_emerald_ore nether_gold_ore nether_quartz_ore ancient_debris
        white_wool white_concrete white_terracotta white_glazed_terracotta white_stained_glass
        orange_wool orange_concrete orange_terracotta orange_glazed_terracotta orange_stained_glass
        magenta_wool magenta_concrete magenta_terracotta magenta_glazed_terracotta magenta_stained_glass
        light_blue_wool light_blue_concrete light_blue_terracotta light_blue_glazed_terracotta light_blue_stained_glass
        yellow_wool yellow_concrete yellow_terracotta yellow_glazed_terracotta yellow_stained_glass
        lime_wool lime_concrete lime_terracotta lime_glazed_terracotta lime_stained_glass
        pink_wool pink_concrete pink_terracotta pink_glazed_terracotta pink_stained_glass
        gray_wool gray_concrete gray_terracotta gray_glazed_terracotta gray_stained_glass
        light_gray_wool light_gray_concrete light_gray_terracotta light_gray_glazed_terracotta light_gray_stained_glass
        cyan_wool cyan_concrete cyan_terracotta cyan_glazed_terracotta cyan_stained_glass
        purple_wool purple_concrete purple_terracotta purple_glazed_terracotta purple_stained_glass
        blue_wool blue_concrete blue_terracotta blue_glazed_terracotta blue_stained_glass
        brown_wool brown_concrete brown_terracotta brown_glazed_terracotta brown_stained_glass
        green_wool green_concrete green_terracotta green_glazed_terracotta green_stained_glass
        red_wool red_concrete red_terracotta red_glazed_terracotta red_stained_glass
        black_wool black_concrete black_terracotta black_glazed_terracotta black_stained_glass
        oak_planks spruce_planks birch_planks jungle_planks acacia_planks dark_oak_planks
        mangrove_planks cherry_planks pale_oak_planks poplar_planks bamboo_planks crimson_planks warped_planks
        """;
    private static final Set<String> MATERIALS=java.util.Arrays.stream(MATERIAL_NAMES.strip().split("\\s+"))
            .map(name->"minecraft:"+name).collect(Collectors.toUnmodifiableSet());

    static boolean[] compile(FeatureFacts facts,int count) {
        var result=new boolean[count];
        for(int state=0;state<count;state++){
            String name=FeatureFacts.block(state);
            if(!MATERIALS.contains(name))continue;
            boolean air=name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air");
            result[state]=facts.fluid(state)==0&&!facts.blockEntity(state)&&(air||facts.collisionFull(state))
                    &&facts.shape(state).equals("BlockBehaviour");
        }
        return result;
    }
}

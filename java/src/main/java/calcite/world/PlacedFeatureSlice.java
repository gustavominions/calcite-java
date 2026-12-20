package calcite.world;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded, explicit stock placement subset of the detached features probe. */
public final class PlacedFeatureSlice {
    private static final Set<String> AQUATIC_PLACED=Set.of(
            "minecraft:kelp_cold","minecraft:kelp_warm","minecraft:sea_pickle",
            "minecraft:seagrass_cold","minecraft:seagrass_deep","minecraft:seagrass_deep_cold",
            "minecraft:seagrass_deep_warm","minecraft:seagrass_normal","minecraft:seagrass_river",
            "minecraft:seagrass_swamp","minecraft:seagrass_warm","minecraft:warm_ocean_vegetation");
    private static final Set<String> NAMES = Set.of(
            "minecraft:forest_rock", "minecraft:huge_brown_mushroom",
            "minecraft:huge_red_mushroom", "minecraft:mushroom_island_vegetation",
            "minecraft:bamboo_no_podzol", "minecraft:bamboo_some_podzol",
            "minecraft:lake_lava", "minecraft:amethyst_geode", "minecraft:underwater_magma",
            "minecraft:disk_clay", "minecraft:disk_grass", "minecraft:disk_gravel", "minecraft:disk_sand");
    private static final Set<String> FINAL_FLOOR=Set.of("minecraft:sea_pickle","minecraft:kelp",
            "minecraft:seagrass_mid","minecraft:seagrass_short","minecraft:seagrass_slightly_less_short","minecraft:seagrass_tall",
            "minecraft:birch_tall","minecraft:swamp_oak","minecraft:pale_garden_vegetation","minecraft:mangrove_vegetation","minecraft:trees_water",
            "minecraft:trees_old_growth_pine_taiga","minecraft:trees_old_growth_spruce_taiga","minecraft:trees_dappled_forest","minecraft:bamboo_vegetation",
            "minecraft:dark_forest_vegetation","minecraft:meadow_trees",
            "minecraft:trees_badlands","minecraft:trees_birch","minecraft:trees_birch_and_oak_leaf_litter",
            "minecraft:trees_flower_forest","minecraft:trees_grove","minecraft:trees_jungle","minecraft:trees_plains",
            "minecraft:trees_savanna","minecraft:trees_snowy","minecraft:trees_sparse_jungle","minecraft:trees_taiga",
            "minecraft:trees_windswept_hills");
    private static final Set<String> NETHER_BASALT_COLUMNS=Set.of(
            "minecraft:small_basalt_columns","minecraft:large_basalt_columns");
    private static final Map<String,String> NETHER_SOURCE=Map.of(
            "type","minecraft:multi_noise","preset","minecraft:nether");
    private static final Set<String> NO_LEAVES_FLOOR=Set.of(
            "minecraft:pale_forest_flower","minecraft:pale_moss_patch","minecraft:firefly_bush");
    private static final Map<String,?> FULL_HEIGHT=Map.of("type","minecraft:height_range","height",Map.of(
            "type","minecraft:uniform","min_inclusive",Map.of("above_bottom",0L),
            "max_inclusive",Map.of("below_top",0L)));
    private static final Set<String> FIELDS = Set.of("seed","settings","level","source","feature","ops");
    private static final Set<String> DECORATION_FIELDS=Set.of("seed","settings","level","source","ops");
    private static final Set<String> OPTIONAL_DECORATION_FIELDS=Set.of("shared","final");
    private static final Set<String> INLINE_FIELDS=Set.of("type","to_place","schedule_tick");
    private static final Set<String> END_SPIKE_FIELDS=Set.of("type","spikes","crystal_invulnerable","crystal_beam_target");
    private static final Set<String> END_SPIKE_ENTRY_FIELDS=Set.of("centerX","centerZ","radius","height","guarded");
    private static final Set<String> PROVIDERS=Set.of("minecraft:simple","minecraft:weighted","minecraft:rotated",
            "minecraft:randomized_int","minecraft:noise","minecraft:noise_threshold","minecraft:dual_noise",
            "minecraft:random_block","minecraft:copy_properties","minecraft:rule_based");
    private static final Set<String> MODIFIERS=Set.of("minecraft:in_square","minecraft:height_range","minecraft:heightmap",
            "minecraft:block_predicate_filter","minecraft:random_chance","minecraft:offset","minecraft:fixed_placement",
            "minecraft:noise_based_count","minecraft:noise_threshold_count",
            "minecraft:cuboid","minecraft:surface_relative_threshold_filter","minecraft:surface_water_depth_filter",
            "minecraft:biome");
    private static final Set<String> STOCK_DIRECT_TYPES=Set.of(
            "minecraft:ore","minecraft:scattered_ore","minecraft:replace_single_block","minecraft:spring_feature",
            "minecraft:blue_ice","minecraft:spike","minecraft:iceberg","minecraft:vines","minecraft:block_pile",
            "minecraft:multiface_growth","minecraft:block_column","minecraft:freeze_top_layer",
            "minecraft:delta_feature","minecraft:netherrack_replace_blobs","minecraft:stepped_column_cluster",
            "minecraft:random_neighbor_spread","minecraft:huge_fungus",
            "minecraft:end_island","minecraft:chorus_plant","minecraft:end_gateway","minecraft:end_podium","minecraft:end_spike",
            "minecraft:end_platform","minecraft:void_start_platform","minecraft:monster_room",
            "minecraft:speleothem","minecraft:speleothem_cluster","minecraft:large_speleothem",
            "minecraft:sculk_patch","minecraft:crevasse","minecraft:single_block_pillar",
            "minecraft:projected_random_patchy_square","minecraft:fallen_tree","minecraft:tree","minecraft:simple_block",
            "minecraft:bonus_chest","minecraft:disk","minecraft:vegetation_patch","minecraft:waterlogged_vegetation_patch",
            "minecraft:root_system","minecraft:random_selector","minecraft:random_boolean_selector",
            "minecraft:simple_random_selector","minecraft:weighted_random_selector","minecraft:sequence","minecraft:overlay",
            "minecraft:template","minecraft:fossil");
    private final SurfaceAssets surface;
    private final CarverAssets carvers;
    private final FeatureFacts facts;
    private final StructureAssets definitions;
    private final JigsawPools pools;
    private final Path bundle;
    private StockWorldGeneration.Structures structures;
    private StockStructureTemplates templates;

    private PlacedFeatureSlice(SurfaceAssets surface,CarverAssets carvers,FeatureFacts facts,
                               StructureAssets definitions,JigsawPools pools,Path bundle) {
        this.surface=surface;
        this.carvers=carvers;
        this.facts=facts;
        this.definitions=definitions;
        this.pools=pools;
        this.bundle=bundle;
    }

    public static PlacedFeatureSlice open(SurfaceAssets surface, CarverAssets carvers, Path facts)
            throws IOException {
        return open(surface,carvers,facts,null,null,null);
    }

    public static PlacedFeatureSlice open(SurfaceAssets surface,CarverAssets carvers,Path facts,
                                         StructureAssets definitions,JigsawPools pools,Path bundle) throws IOException {
        return new PlacedFeatureSlice(surface,carvers,FeatureFacts.open(facts),definitions,pools,bundle);
    }

    static boolean supports(Map<?,?> input) {
        if (!input.keySet().equals(FIELDS) || !"minecraft:overworld".equals(input.get("settings"))
                || !List.of(-64L,384L).equals(input.get("level"))) return false;
        if (!fixedSource(input.get("source"))) return false;
        if (input.get("feature") instanceof String name)
            return AQUATIC_PLACED.contains(name)&&placeOps(input.get("ops"),-64,320);
        if (!(input.get("feature") instanceof Map<?,?> feature) || feature.size()!=2
                || !(feature.get("placement") instanceof List<?> placement)) return false;
        var configured=feature.get("feature");
        if(configured instanceof String name){
            if(!NAMES.contains(name)||!placement(name,placement))return false;
        }else if(!inlineSimple(configured,placement))return false;
        return placeOps(input.get("ops"),-64,320);
    }

    private static boolean fixedSource(Object raw) {
        return raw instanceof Map<?,?> source && source.size()==2
                && "minecraft:fixed".equals(source.get("type")) && source.get("biome") instanceof String;
    }

    private static boolean placeOps(Object rawOps,int minY,int topY) {
        return placeOps(rawOps,minY,topY,4);
    }

    private static boolean placeOps(Object rawOps,int minY,int topY,int maxOps) {
        if (!(rawOps instanceof List<?> ops) || ops.isEmpty() || ops.size()>maxOps) return false;
        for (Object raw:ops) {
            if (!(raw instanceof List<?> op) || op.size()!=7 || !"place".equals(op.getFirst())
                    || !coordinate(op.get(1)) || !coordinate(op.get(2))
                    || !coordinate(op.get(3)) || !coordinate(op.get(4)) || !coordinate(op.get(5))
                    || !(op.get(6) instanceof String)) return false;
            long x=(Long)op.get(3),y=(Long)op.get(4),z=(Long)op.get(5);
            if (Math.floorDiv(x,16)!=(Long)op.get(1) || Math.floorDiv(z,16)!=(Long)op.get(2)
                    || x<-30_000_000 || x>30_000_000 || z<-30_000_000 || z>30_000_000
                    || y<minY || y>=topY) return false;
        }
        return true;
    }

    static boolean supportsEndSpikes(Map<?,?> input) {
        if(!input.keySet().equals(FIELDS)||!"minecraft:end".equals(input.get("settings"))
                ||!List.of(0L,256L).equals(input.get("level"))||!fixedSource(input.get("source"))
                ||!(input.get("feature") instanceof Map<?,?> placed)||!placed.keySet().equals(Set.of("feature","placement"))
                ||!List.of().equals(placed.get("placement"))||!placeOps(input.get("ops"),0,256,12))return false;
        Object raw=placed.get("feature");
        if("minecraft:end_spike".equals(raw))return true;
        if(!(raw instanceof Map<?,?> configured)||!END_SPIKE_FIELDS.containsAll(configured.keySet())
                ||!"minecraft:end_spike".equals(configured.get("type"))
                ||!(configured.get("spikes") instanceof List<?> spikes)||spikes.size()>16
                ||configured.containsKey("crystal_invulnerable")&&!(configured.get("crystal_invulnerable") instanceof Boolean))
            return false;
        if(configured.containsKey("crystal_beam_target")&&(!(configured.get("crystal_beam_target") instanceof List<?> target)
                ||target.size()!=3||!target.stream().allMatch(PlacedFeatureSlice::coordinate)))return false;
        for(Object spike:spikes) {
            if(!(spike instanceof Map<?,?> fields)||!END_SPIKE_ENTRY_FIELDS.containsAll(fields.keySet())
                    ||!optionalRange(fields,"centerX",-29_999_984,29_999_984)
                    ||!optionalRange(fields,"centerZ",-29_999_984,29_999_984)
                    ||!optionalRange(fields,"radius",0,8)||!optionalRange(fields,"height",0,254)
                    ||fields.containsKey("guarded")&&!(fields.get("guarded") instanceof Boolean))return false;
        }
        return true;
    }

    private static boolean optionalRange(Map<?,?> fields,String key,int min,int max) {
        return !fields.containsKey(key)||fields.get(key) instanceof Long n&&n>=min&&n<=max;
    }

    static boolean supportsCaveRooms(Map<?,?> input) {
        if(!input.keySet().equals(FIELDS)||!List.of(-64L,384L).equals(input.get("level"))
                ||!(input.get("settings") instanceof String settings)
                ||!Set.of("minecraft:overworld","minecraft:caves").contains(settings)
                ||!Map.of("type","minecraft:multi_noise","preset","minecraft:overworld").equals(input.get("source"))
                ||!(input.get("feature") instanceof Map<?,?> placed)||!placed.keySet().equals(Set.of("feature","placement"))
                ||!(placed.get("placement") instanceof List<?> steps)||steps.size()!=3
                ||!Map.of("type","minecraft:in_square").equals(steps.get(1))
                ||!placeOps(input.get("ops"),-64,320))return false;
        Object configured=placed.get("feature");
        if(!"minecraft:monster_room".equals(configured)&&!Map.of("type","minecraft:monster_room").equals(configured))return false;
        if(!(steps.getFirst() instanceof Map<?,?> count)||count.size()!=2||!"minecraft:count".equals(count.get("type"))
                ||!boundedCount(count.get("count"),4096))return false;
        if(!(steps.getLast() instanceof Map<?,?> range)||range.size()!=2||!"minecraft:height_range".equals(range.get("type"))
                ||!(range.get("height") instanceof Map<?,?> uniform)||uniform.size()!=3
                ||!"minecraft:uniform".equals(uniform.get("type")))return false;
        Long min=absoluteHeight(uniform.get("min_inclusive")),max=absoluteHeight(uniform.get("max_inclusive"));
        return min!=null&&max!=null&&min<=max;
    }

    private static Long absoluteHeight(Object raw) {
        return raw instanceof Map<?,?> anchor&&anchor.size()==1&&anchor.get("absolute") instanceof Long y
                &&y>=-64&&y<320?y:null;
    }

    boolean supportsStockDirect(Map<?,?> input) {
        if(!input.keySet().equals(FIELDS)
                ||!(input.get("feature") instanceof Map<?,?> feature)||feature.size()!=2
                ||!(feature.get("feature") instanceof String name)||!name.startsWith("minecraft:")
                ||!(feature.get("placement") instanceof List<?> steps))return false;
        if(!(input.get("settings") instanceof String settings))return false;
        boolean overworld=settings.equals("minecraft:overworld");
        if(!overworld&&!settings.equals("minecraft:nether")&&!settings.equals("minecraft:end"))return false;
        Object source=input.get("source");
        boolean naturalBasalt=settings.equals("minecraft:nether")&&NETHER_SOURCE.equals(source)
                &&NETHER_BASALT_COLUMNS.contains(name);
        if(!naturalBasalt&&!fixedSource(source))return false;
        String extraHeight=!overworld?null:FINAL_FLOOR.contains(name)?"OCEAN_FLOOR":
                NO_LEAVES_FLOOR.contains(name)?"MOTION_BLOCKING_NO_LEAVES":null;
        if(!(naturalBasalt?stockLayeredSteps(steps):stockDirectSteps(steps,extraHeight)))return false;
        int minY=overworld?-64:0, height=overworld?384:256;
        if(!List.of((long)minY,(long)height).equals(input.get("level"))
                ||!placeOps(input.get("ops"),minY,minY+height))return false;
        try {
            var definition=SurfaceAssets.map(facts.definition("feature",name));
            return STOCK_DIRECT_TYPES.contains(definition.get("type"));
        } catch(IllegalArgumentException unknown) {
            return false;
        }
    }

    private static boolean stockLayeredSteps(List<?> steps) {
        return steps.size()==1&&steps.getFirst() instanceof Map<?,?> layered&&layered.size()==2
                &&"minecraft:count_on_every_layer".equals(layered.get("type"))
                &&layered.get("count") instanceof Long n&&n>=0&&n<=16;
    }

    private static boolean stockDirectSteps(List<?> steps,String extraHeight) {
        if(steps.isEmpty()||stockLayeredSteps(steps))return true;
        if(!(steps.size()==3&&steps.getFirst() instanceof Map<?,?> count&&count.size()==2
                &&"minecraft:count".equals(count.get("type"))&&count.get("count") instanceof Long n&&n>=0&&n<=16
                &&Map.of("type","minecraft:in_square").equals(steps.get(1))))return false;
        Object height=steps.get(2);
        return FULL_HEIGHT.equals(height)||heightmap("WORLD_SURFACE_WG").equals(height)
                ||heightmap("OCEAN_FLOOR_WG").equals(height)||heightmap("MOTION_BLOCKING").equals(height)
                ||extraHeight!=null&&heightmap(extraHeight).equals(height);
    }

    private static boolean inlineSimple(Object configured,List<?> steps){
        if(!(configured instanceof Map<?,?> feature)||!INLINE_FIELDS.containsAll(feature.keySet())
                ||!"minecraft:simple_block".equals(feature.get("type"))
                ||feature.containsKey("schedule_tick")&&!(feature.get("schedule_tick") instanceof Boolean)
                ||!(feature.get("to_place") instanceof Map<?,?> provider)
                ||steps.isEmpty()||steps.size()>8)return false;
        if(provider.containsKey("type")){
            if(!(provider.get("type") instanceof String name)||!PROVIDERS.contains(name))return false;
        }else if(!(provider.get("id") instanceof String))return false;
        return steps.stream().allMatch(step->inlineModifier(step,0));
    }

    private static boolean inlineModifier(Object raw,int depth){
        if(depth>4||!(raw instanceof Map<?,?> fields)||!(fields.get("type") instanceof String type))return false;
        return switch(type){
            case "minecraft:count","minecraft:count_on_every_layer" -> boundedCount(fields.get("count"),256);
            case "minecraft:rarity_filter" -> fields.get("chance") instanceof Long chance&&chance>0&&chance<=Integer.MAX_VALUE;
            case "minecraft:environment_scan" -> ("up".equals(fields.get("direction_of_search"))
                    ||"down".equals(fields.get("direction_of_search")))&&fields.get("max_steps") instanceof Long count
                    &&count>=1&&count<=32;
            case "minecraft:randomly_selected" -> fields.get("placements") instanceof List<?> choices
                    &&!choices.isEmpty()&&choices.size()<=8&&choices.stream().allMatch(next->inlineModifier(next,depth+1));
            default -> MODIFIERS.contains(type);
        };
    }

    private static boolean boundedCount(Object raw,int max){
        try{CarverProviders.integer(raw,0,max);return true;}
        catch(IllegalArgumentException invalid){return false;}
    }

    private static boolean placement(String name,List<?> steps) {
        if ("minecraft:bamboo_no_podzol".equals(name)) return steps.isEmpty();
        if (!(steps.size()==3 && steps.getFirst() instanceof Map<?,?> count && count.size()==2
                && "minecraft:count".equals(count.get("type")) && count.get("count") instanceof Long n
                && n>=0 && n<=16 && Map.of("type","minecraft:in_square").equals(steps.get(1)))) return false;
        return switch(name) {
            case "minecraft:amethyst_geode", "minecraft:underwater_magma" -> FULL_HEIGHT.equals(steps.get(2));
            case "minecraft:bamboo_some_podzol", "minecraft:lake_lava" -> heightmap("WORLD_SURFACE_WG").equals(steps.get(2));
            case "minecraft:disk_clay", "minecraft:disk_grass", "minecraft:disk_gravel", "minecraft:disk_sand" ->
                    heightmap("OCEAN_FLOOR_WG").equals(steps.get(2));
            default -> heightmap("MOTION_BLOCKING").equals(steps.get(2));
        };
    }

    private static Map<String,String> heightmap(String kind) {
        return Map.of("type","minecraft:heightmap","heightmap",kind);
    }

    private static boolean coordinate(Object value) {
        return value instanceof Long n && n>=Integer.MIN_VALUE && n<=Integer.MAX_VALUE;
    }

    static boolean supportsDecoration(Map<?,?> input,boolean haveStructures) {
        if(!input.keySet().containsAll(DECORATION_FIELDS)
                ||input.keySet().stream().anyMatch(key->!DECORATION_FIELDS.contains(key)&&!OPTIONAL_DECORATION_FIELDS.contains(key)))
            return false;
        if(input.containsKey("final")&&!(input.get("final") instanceof Boolean)
                ||input.containsKey("shared")&&!(input.get("shared") instanceof Boolean))return false;
        boolean shared=Boolean.TRUE.equals(input.get("shared"));
        if(Boolean.TRUE.equals(input.get("final"))&&!shared)return false;
        if(!(input.get("settings") instanceof String settings))return false;
        boolean alternate=switch(settings) {
            case "minecraft:amplified","minecraft:large_biomes","minecraft:caves","minecraft:floating_islands" -> true;
            default -> false;
        };
        boolean overworld=alternate||settings.equals("minecraft:overworld");
        if(!overworld&&!settings.equals("minecraft:nether")&&!settings.equals("minecraft:end"))return false;
        if(!(overworld?List.of(-64L,384L):List.of(0L,256L)).equals(input.get("level")))return false;
        if(!(input.get("ops") instanceof List<?> ops)||ops.isEmpty()||ops.size()>9)return false;
        if(!(ops.getFirst() instanceof List<?> first)||first.size()!=3)return false;
        Object kind=first.getFirst();
        boolean structured="structured".equals(kind);
        if(structured?alternate||!haveStructures:!"decorate".equals(kind))return false;
        if(!fixedSource(input.get("source"))) {
            if(!(input.get("source") instanceof Map<?,?> source))return false;
            String type=settings.equals("minecraft:end")?"minecraft:the_end":"minecraft:multi_noise";
            if(!type.equals(source.get("type")))return false;
            if(settings.equals("minecraft:end")?source.size()!=1:source.size()!=2||!(overworld?"minecraft:overworld":settings).equals(source.get("preset")))return false;
        }
        for(Object raw:ops) {
            if(!(raw instanceof List<?> op)||op.size()!=3||!kind.equals(op.getFirst())
                    ||!safeChunk(op.get(1))||!safeChunk(op.get(2)))return false;
        }
        return true;
    }

    private static boolean safeChunk(Object raw) {
        return raw instanceof Long n&&n>=-1_874_990&&n<=1_874_989;
    }

    private TerrainOracle.Result unreadExplicit(Map<?,?> input) {
        if(!input.keySet().equals(FIELDS)||!fixedSource(input.get("source"))
                ||!"minecraft:overworld".equals(input.get("settings"))||!List.of(-64L,384L).equals(input.get("level"))
                ||!placeOps(input.get("ops"),-64,320))return null;
        Object raw=input.get("feature");
        if(!(raw instanceof String)&&(!(raw instanceof Map<?,?> placed)||!placed.keySet().equals(Set.of("feature","placement"))
                ||!(placed.get("placement") instanceof List<?> steps)||steps.size()>8))return null;
        Long.parseLong(SurfaceAssets.text(input.get("seed")));
        try { ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException bad) { return new TerrainOracle.Result(Map.of("invalid","source"),List.of()); }
        try {
            var settings=surface.readSettings("minecraft:overworld");
            new PlacedBlockFeature(raw,facts,new CarverProviders.Bounds(-64,384,settings.sea()));
        } catch(IllegalArgumentException bad) {
            return new TerrainOracle.Result(Map.of("invalid","feature"),List.of());
        }
        return null;
    }

    private StockStructureTemplates templates() {
        if(bundle==null)return null;
        if(templates==null) {
            try { templates=StockStructureTemplates.open(bundle); }
            catch(IOException failure) { throw new UncheckedIOException("cannot open verified feature templates",failure); }
        }
        return templates;
    }

    public TerrainOracle.Result run(Map<?,?> input, List<byte[]> blobs) throws IOException {
        boolean decoration=supportsDecoration(input,definitions!=null&&pools!=null&&bundle!=null);
        if (!blobs.isEmpty()) throw new IllegalArgumentException("features takes no blobs");
        if (!supports(input)&&!supportsStockDirect(input)&&!supportsEndSpikes(input)&&!supportsCaveRooms(input)&&!decoration) {
            var unread=unreadExplicit(input);
            if(unread!=null)return unread;
            throw new UnsupportedOperationException("outside the detached stock feature placement slice");
        }
        boolean structured=decoration&&"structured".equals(((List<?>)((List<?>)input.get("ops")).getFirst()).getFirst());
        if(structured&&structures==null)structures=new StockWorldGeneration.Structures(definitions,pools,templates());
        return PlacedFeatureOracle.run(input,surface,carvers,facts,structured?structures:null,this::templates);
    }
}

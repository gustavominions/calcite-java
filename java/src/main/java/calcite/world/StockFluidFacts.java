package calcite.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

/** Pinned state facts and tags used by live fluid simulation. */
public final class StockFluidFacts {
    private final FeatureFacts facts;
    private final boolean[] blockers, ice, holds, connectionExceptions, walls, wallPosts,beaconBases,beaconBeams,conduitFrames;
    private final boolean beaconFactsReady,conduitFactsReady;
    private final boolean[] inertPlainShapes;
    private final boolean[] swimmable = new boolean[8];

    private StockFluidFacts(FeatureFacts facts) {
        this.facts=facts;
        Set<String> blocked=facts.hasTag("block","minecraft:blocks_fluid_flow")
                ? Set.copyOf(facts.resolve("block","#minecraft:blocks_fluid_flow")) : Set.of();
        Set<String> swim=facts.hasTag("fluid","minecraft:swimmable")
                ? Set.copyOf(facts.resolve("fluid","#minecraft:swimmable")) : Set.of();
        Set<String> washed=facts.hasTag("block","minecraft:washed_away_by_fluids")
                ? Set.copyOf(facts.resolve("block","#minecraft:washed_away_by_fluids")) : Set.of();
        for(String name:swim) {
            int id=switch(name) {
                case "minecraft:empty" -> 0;
                case "minecraft:water","minecraft:flowing_water" -> 1;
                case "minecraft:lava","minecraft:flowing_lava" -> 2;
                default -> -1;
            };
            if(id>=0)swimmable[id]=true;
        }
        Set<String> shulkers=facts.hasTag("block","minecraft:shulker_boxes")?Set.copyOf(facts.resolve("block","#minecraft:shulker_boxes")):Set.of();
        Set<String> wallTypes=facts.hasTag("block","minecraft:walls")?Set.copyOf(facts.resolve("block","#minecraft:walls")):Set.of();
        Set<String> postTypes=facts.hasTag("block","minecraft:wall_post_override")?Set.copyOf(facts.resolve("block","#minecraft:wall_post_override")):Set.of();
        Set<String> beaconTypes=facts.hasTag("block","minecraft:beacon_base_blocks")
                ?Set.copyOf(facts.resolve("block","#minecraft:beacon_base_blocks")):Set.of();
        beaconFactsReady=beaconTypes.equals(Set.of("minecraft:iron_block","minecraft:gold_block","minecraft:diamond_block",
                "minecraft:emerald_block","minecraft:netherite_block"));
        Set<String> conduitTypes=facts.hasTag("block","minecraft:conduit_effect_block")
                ?Set.copyOf(facts.resolve("block","#minecraft:conduit_effect_block")):Set.of();
        Set<String> conduitWater=facts.hasTag("fluid","minecraft:water")
                ?Set.copyOf(facts.resolve("fluid","#minecraft:water")):Set.of();
        conduitFactsReady=conduitTypes.equals(Set.of("minecraft:prismarine","minecraft:prismarine_bricks",
                "minecraft:sea_lantern","minecraft:dark_prismarine"))&&conduitWater.equals(Set.of("minecraft:water"));
        Set<String> never=Set.of("minecraft:barrier","minecraft:carved_pumpkin","minecraft:jack_o_lantern","minecraft:melon","minecraft:pumpkin");
        int count=LightStates.vanilla26_4_1().stateCount();
        inertPlainShapes=StockPlainShapeMaterials.compile(facts,count);
        blockers=new boolean[count]; ice=new boolean[count]; holds=new boolean[count]; connectionExceptions=new boolean[count]; walls=new boolean[count]; wallPosts=new boolean[count];
        beaconBases=new boolean[count];beaconBeams=new boolean[count];conduitFrames=new boolean[count];
        for(int state=0;state<count;state++) {
            String name=FeatureFacts.block(state);
            beaconBases[state]=beaconTypes.contains(name);conduitFrames[state]=conduitTypes.contains(name);
            // Native Facts.class_name, not its separate update-shape class:
            // the pinned stock registry has exactly these three authored families.
            beaconBeams[state]=name.equals("minecraft:beacon")||name.endsWith("_stained_glass")||name.endsWith("_stained_glass_pane");
            blockers[state]=blocked.contains(name);
            connectionExceptions[state]=never.contains(name)||shulkers.contains(name)||facts.shape(state).equals("LeavesBlock");
            walls[state]=wallTypes.contains(name);
            wallPosts[state]=postTypes.contains(name);
            String text=VanillaWorldRegistries.v26_4_1().commandText(state);
            holds[state]=washed.contains(name)||text.contains("waterlogged=")
                    ||switch(name) {
                        case "minecraft:air","minecraft:cave_air","minecraft:void_air","minecraft:water",
                             "minecraft:lava","minecraft:bubble_column","minecraft:kelp","minecraft:kelp_plant",
                             "minecraft:seagrass","minecraft:tall_seagrass" -> true;
                        default -> false;
                    };
            ice[state]=name.equals("minecraft:ice")||name.equals("minecraft:frosted_ice")
                    ||name.equals("minecraft:brittle_ice");
        }
    }
    public static StockFluidFacts open(Path path)throws IOException { return new StockFluidFacts(FeatureFacts.open(path)); }
    /** Reuse the authenticated immutable stock facts; the tree plan cache
     * remains private to the current dimension owner. */
    public StockLiveTreePlan liveTreePlanner(){return new StockLiveTreePlan(facts);}
    public boolean stockBeaconFactsReady(){return beaconFactsReady;}
    public boolean stockBeaconBase(int state){return beaconBases[state];}
    public boolean stockBeaconBeam(int state){return beaconBeams[state];}
    public boolean stockConduitFactsReady(){return conduitFactsReady;}
    public boolean stockConduitFrame(int state){return conduitFrames[state];}
    public boolean stockConduitWater(int state){return facts.fluid(state)==1;}
    public boolean inertPlainShape(int state){return state>=0&&state<inertPlainShapes.length&&inertPlainShapes[state];}
    public int fluid(int state) { return facts.fluid(state); }
    public int amount(int state) { return facts.fluidAmount(state); }
    public boolean source(int state) { return facts.fluidSource(state); }
    public boolean connectionException(int state){return connectionExceptions[state];}
    public int wallCover(int state,int x,int y,int z){return StockVerticalFaces.wallMask(facts,state,new FeatureRegion.Pos(x,y,z));}
    public boolean wallPostOverride(int state){return wallPosts[state];}
    public boolean wallJoin(int state){return walls[state];}
    public boolean fireFuel(int state){return facts.canBurn(state);}
    public boolean solid(int state) { return facts.solid(state); }
    public boolean sturdy(int state,int face) { return facts.sturdy(state,face); }
    public boolean collisionFace(int state,int face){return facts.collisionFace(state,face);}
    public boolean collisionTopAny(int state){return facts.collisionTopAny(state);}
    public boolean attachmentFace(int state,int face){return facts.sturdy(state,face)||facts.collisionFace(state,face);}
    public boolean rigidSupport(int state,int face){return facts.sturdyRigid(state,face);}
    public boolean centerSupport(int state,int face){return facts.sturdyCenter(state,face);}
    public boolean blocker(int state) { return blockers[state]; }
    public boolean holds(int state) { return holds[state]; }
    public boolean ice(int state) { return ice[state]; }
    public boolean swimmable(int fluid) { return fluid>=0&&fluid<swimmable.length&&swimmable[fluid]; }
}

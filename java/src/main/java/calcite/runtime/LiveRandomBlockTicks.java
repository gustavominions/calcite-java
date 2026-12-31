package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaRandomBlockTick;
import calcite.world.VanillaAgeTick;
import calcite.world.VanillaBuddingTick;
import calcite.world.VanillaStemTick;
import calcite.world.VanillaPitcherTick;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Applies selected random block ticks to the ticketed level. */
final class LiveRandomBlockTicks {
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final boolean sky;
    private static final java.util.BitSet DECAYING=decayingStates();
    @FunctionalInterface interface LeafDecay { void remove(BlockPos pos,int before,int next,RandomGenerator random); }
    private LeafDecay leafDecay=(pos,before,next,random)->{};
    @FunctionalInterface interface BerryGrowthVibrations{void grown(BlockPos pos,int before,int after);}
    private BerryGrowthVibrations berryGrowthVibrations;
    void berryGrowthVibrations(BerryGrowthVibrations output){berryGrowthVibrations=Objects.requireNonNull(output);}
    static boolean validBerryGrowth(int before,int after){
        var r=calcite.world.VanillaWorldRegistries.v26_4_1();
        if(before<0||after<0||before>=r.blockStates().size()||after>=r.blockStates().size())return false;
        String old=r.commandText(before),next=r.commandText(after);
        for(int age=0;age<3;age++)if(old.equals("minecraft:sweet_berry_bush[age="+age+"]"))
            return next.equals("minecraft:sweet_berry_bush[age="+(age+1)+"]");
        return false;
    }
    private boolean stockSaplingGrowth;
    private LiveMatureSapling matureSaplings;
    void bindStockMatureSaplings(LiveMatureSapling owner){matureSaplings=Objects.requireNonNull(owner);}
    void bindStockSaplingGrowth(){stockSaplingGrowth=true;}
    private LiveBlockUpdates copperWeatherDoors;
    void copperWeatherDoors(LiveBlockUpdates owner){copperWeatherDoors=Objects.requireNonNull(owner);}
    private LiveThermalMelt thermalMelt;
    private LiveStockDripstone stockDripstone;
    void stockDripstone(LiveStockDripstone owner){stockDripstone=Objects.requireNonNull(owner);}
    private LiveTurtleEggs turtleEggs;
    void turtleEggs(LiveTurtleEggs owner){turtleEggs=Objects.requireNonNull(owner);}
    private LiveDriedGhast driedGhast;
    void driedGhast(LiveDriedGhast owner){driedGhast=Objects.requireNonNull(owner);}
    private LiveEyeblossoms eyeblossoms;
    void eyeblossoms(LiveEyeblossoms value){eyeblossoms=Objects.requireNonNull(value);}
    void thermalMelt(LiveThermalMelt melt){thermalMelt=Objects.requireNonNull(melt);}
    private static final calcite.world.VanillaWorldRegistries STATES=calcite.world.VanillaWorldRegistries.v26_4_1();
    private static final int FARMLAND=STATES.blockTypeId("minecraft:farmland");
    private java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> farmlandRain;
    void stockFarmlandRain(java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> rain){
        farmlandRain=Objects.requireNonNull(rain);
    }
    /** Capture the *actual* near_water/maintains_farmland reads. A missing or
     * out-of-height block makes the entire receipt ineligible, not just that
     * lookup. The pre-existing block/air fallback still governs gameplay. */
    private final class FarmlandReads implements java.util.function.ToIntFunction<calcite.world.BlockPos> {
        final NativeResidentChunkReads.Plan plan=new NativeResidentChunkReads.Plan(
                key->level.fullResidencyOrder(calcite.world.ChunkPos.unpack(key)));
        boolean complete=true;
        public int applyAsInt(calcite.world.BlockPos pos){
            var at=new BlockPos(pos.x(),pos.y(),pos.z());
            var state=world.state(at);
            if(state.isEmpty())complete=false;
            if(complete)plan.load(at); // spawn_state -> collision_state -> FULL(true)
            return state.orElse(0);
        }
    }
    private Predicate<BlockPos> rainingAt = pos -> false;
    private IntSupplier skyDarken = () -> 0;
    private Consumer<BlockPos> pushUp = pos -> {};
    private LiveSoilCover.DirtVibrations soilDirtVibrations;
    void soilDirtVibrations(LiveSoilCover.DirtVibrations output){soilDirtVibrations=Objects.requireNonNull(output);}
    private java.util.function.BooleanSupplier vineSpread=()->true;
    void vineSpread(java.util.function.BooleanSupplier enabled){vineSpread=Objects.requireNonNull(enabled);}

    LiveRandomBlockTicks(TicketedStockLevel level, LivePlayWorld world, LiveFluidWorld fluids, boolean sky) {
        this.level = Objects.requireNonNull(level);
        this.world = Objects.requireNonNull(world);
        this.fluids = Objects.requireNonNull(fluids);
        this.sky = sky;
    }

    void environment(Predicate<BlockPos> rainingAt, IntSupplier skyDarken, Consumer<BlockPos> pushUp) {
        farmlandRain=null; // replacement/test weather is not a native source receipt
        this.rainingAt = Objects.requireNonNull(rainingAt);
        this.skyDarken = Objects.requireNonNull(skyDarken);
        this.pushUp = Objects.requireNonNull(pushUp);
    }

    void leafDecay(LeafDecay callback){leafDecay=Objects.requireNonNull(callback);}

    private static java.util.BitSet decayingStates(){
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        var states=new java.util.BitSet(registry.blockStates().size());
        var kinds=java.util.Set.of("oak_leaves","spruce_leaves","birch_leaves","jungle_leaves",
                "acacia_leaves","cherry_leaves","dark_oak_leaves","pale_oak_leaves","mangrove_leaves",
                "red_poplar_leaves","orange_poplar_leaves","yellow_poplar_leaves","azalea_leaves","flowering_azalea_leaves");
        for(int i=0;i<registry.blockStates().size();i++){
            String text=registry.commandText(i);
            int bracket=text.indexOf('[');
            if(bracket<0||!text.startsWith("minecraft:")||!kinds.contains(text.substring(10,bracket)))continue;
            var props=java.util.Set.of(text.substring(bracket+1,text.length()-1).split(","));
            if(props.contains("persistent=false")&&props.contains("distance=7"))states.set(i);
        }
        return states;
    }

    void tick(BlockPos pos, RandomGenerator random) {
        var current = world.state(pos);
        if (current.isEmpty()) return;
        int before = current.getAsInt();
        if(DECAYING.get(before)){
            var liquid=fluids.liquid(before);
            int replacement=liquid.id()==fluids.waterFluid()?fluids.legacyLiquidState(liquid.id(),0):0;
            leafDecay.remove(pos,before,replacement,random);
            return;
        }
        try {
            if(stockSaplingGrowth&&LiveSaplingGrowth.tick(before,pos,world,sky,skyDarken,random,matureSaplings))return;
            if(LiveRedstoneOreTick.tick(before,pos,world))return;
            if(thermalMelt!=null&&thermalMelt.tick(before,pos,random))return;
            if(stockDripstone!=null&&stockDripstone.tick(before,pos,random))return;
            if(LiveChorusGrowth.tick(before,pos,level,world,fluids,random))return;
            if(LiveBambooGrowth.tick(before,pos,level,world,sky,random))return;
            if(LiveVineGrowth.vine(before)){LiveVineGrowth.tick(before,pos,level,world,fluids,vineSpread.getAsBoolean(),random);return;}
            if(LiveCopperWeathering.tick(before,pos,level,world,random,copperWeatherDoors))return;
            if(LiveMushroomSpread.tick(before,pos,level,world,fluids,sky,random))return;
            if(LiveTerrainSpread.tick(before,pos,level,world,fluids,sky,skyDarken,random))return;
            if(LiveColumnPlants.tick(before,pos,level,world,fluids,random))return;
            if(LiveGrowingPlants.randomTick(before,pos,level,world,random))return;
            if(eyeblossoms!=null&&eyeblossoms.randomTick(before,pos,random))return;
            if(driedGhast!=null&&driedGhast.randomTick(before,pos))return;
            if(turtleEggs!=null&&turtleEggs.tick(before,pos,random))return;
        } catch(IOException failure){throw new UncheckedIOException(failure);}
        // Crop, stem, pitcher and berry ticks use native getRawBrightness(pos, 0).
        // Grass/mycelium and sapling growth use darkening separately.
        var at = new calcite.world.BlockPos(pos.x(), pos.y(), pos.z());
        java.util.function.ToIntFunction<calcite.world.BlockPos> blocks =
                p -> world.state(new BlockPos(p.x(), p.y(), p.z())).orElse(0);
        var column = VanillaBuddingTick.tick(before, at, blocks,
                s -> fluids.liquid(s).id() == fluids.waterFluid() && fluids.liquid(s).source(), random);
        if (column.isEmpty()) column = VanillaStemTick.tick(before, at, blocks,
                () -> Math.max(level.light(pos, false),
                        sky ? level.light(pos, true) : 0), random);
        if (column.isEmpty()) column = VanillaPitcherTick.tick(before, at, blocks,
                () -> Math.max(level.light(pos, false),
                        sky ? level.light(pos, true) : 0),
                () -> world.state(pos.offset(0, 1, 0)).isPresent(), random);
        if (!column.isEmpty()) {
            try {
                for (var edit : column) {
                    var p = edit.pos();
                    if (world.replace(new BlockPos(p.x(), p.y(), p.z()), edit.state(), edit.flags()).isEmpty()) break;
                }
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
            return;
        }
        var age = VanillaAgeTick.tick(before, () -> Math.max(level.light(pos.offset(0, 1, 0), false),
                sky ? level.light(pos.offset(0, 1, 0), true) : 0), random);
        if (age.state() != before) {
            try {
                if(age.blockChangeEvent()&&berryGrowthVibrations!=null)
                    world.replaceGrownBerry(pos,before,age.state(),()->berryGrowthVibrations.grown(pos,before,age.state()));
                else if (world.replace(pos, age.state(), 2).isPresent() && age.blockChangeEvent())
                    fluids.waterGameEvent(pos, "block_change", age.state());
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
            return;
        }
        var farm=farmlandRain!=null&&STATES.blockType(before)==FARMLAND&&world.stablePassiveSupport()
                ?new FarmlandReads():null;
        var result = VanillaRandomBlockTick.tick(before, at,
                farm!=null?farm:blocks,
                s -> fluids.liquid(s).id() == fluids.waterFluid(),
                () -> farm!=null&&farm.complete?farmlandRain.test(pos.offset(0,1,0),farm.plan):rainingAt.test(pos.offset(0,1,0)),
                () -> Math.max(level.light(pos, false), sky ? level.light(pos, true) : 0),
                random::nextInt);
        if(farm!=null&&farm.complete)level.acceptResidentReads(farm.plan);
        if (result.flags() == 0) return;
        try {
            if(result.turnToDirt()&&soilDirtVibrations!=null){
                world.replaceSoilDirt(pos,before,result.state(),()->pushUp.accept(pos),
                        ()->soilDirtVibrations.changed(pos,before,result.state()));
            }else{
                if(result.turnToDirt())pushUp.accept(pos);
                if(world.replace(pos,result.state(),result.flags()).isPresent()&&result.turnToDirt())
                    fluids.waterGameEvent(pos,"block_change",result.state());
            }
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
}

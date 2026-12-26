package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.WaterBlocks;
import calcite.game.WaterBlocks.Kind;
import calcite.world.LightStates;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;

/** Live block facts and effects for sponge uptake and cracking ice. */
final class LiveWaterBlocks implements WaterBlocks.World {
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator blockKind;
    private final Consumer<BlockPos> waterChanged;
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private final Map<Integer, String> names = new HashMap<>();
    private final int air = id("air"), sponge = id("sponge"), wet = id("wet_sponge"), stone=id("stone");

    LiveWaterBlocks(LivePlayWorld world, LiveFluidWorld fluids, IntUnaryOperator blockKind,
                    Consumer<BlockPos> waterChanged) {
        this.world = Objects.requireNonNull(world);
        this.fluids = Objects.requireNonNull(fluids);
        this.blockKind = Objects.requireNonNull(blockKind);
        this.waterChanged = Objects.requireNonNull(waterChanged);
        world.wetSpongePlacement(this);
    }
    private int id(String name) {
        return registry.blockStates().decode(new StringTag("minecraft:" + name));
    }
    private String name(int state) {
        return names.computeIfAbsent(state, s -> {
            String text = registry.commandText(s);
            int bracket = text.indexOf('[');
            return text.substring(text.indexOf(':') + 1, bracket < 0 ? text.length() : bracket);
        });
    }
    private String property(int state, String key) {
        String text = registry.commandText(state);
        int start = text.indexOf('[');
        if (start < 0) return null;
        for (String part : text.substring(start + 1, text.length() - 1).split(",")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).equals(key)) return part.substring(eq + 1);
        }
        return null;
    }
    private int with(int state, String key, String value) {
        String text = registry.commandText(state);
        int start = text.indexOf('[');
        if (start < 0) return state;
        var props = new HashMap<String, calcite.wire.NbtCodec.Tag>();
        for (String part : text.substring(start + 1, text.length() - 1).split(",")) {
            int eq = part.indexOf('=');
            if (eq > 0) props.put(part.substring(0, eq), new StringTag(part.substring(eq + 1)));
        }
        if (!props.containsKey(key)) return state;
        props.put(key, new StringTag(value));
        return registry.blockStates().decode(new CompoundTag(Map.of(
                "id", new StringTag(text.substring(0, start)), "properties", new CompoundTag(props))));
    }
    /** Native wet onPlace supersedes the outer state. Restrict normalization
     * to a held ordinary air replacement whose dry sponge has no water to absorb. */
    boolean normalizeWetSponge(BlockPos pos,int before,int after,int flags){
        if(before!=air||after!=wet||flags!=3||!fluids.evaporates())return false;
        for(var side:calcite.game.FlowingFluid.Direction.values()){
            var cell=world.state(side.move(pos));
            if(cell.isEmpty()||cell.getAsInt()!=air&&cell.getAsInt()!=stone)return false;
        }
        return true;
    }
    void normalizedWetSpongeDried(BlockPos pos){
        if(world.state(pos).orElse(-1)!=sponge)throw new IllegalStateException("normalized wet sponge lost dry state");
        fluids.event(pos,2009,0);
        float pitch=(1f+fluids.random().nextFloat()*.2f)*.7f;
        fluids.stockSound(pos,"minecraft:block.wet_sponge.dries",1f,pitch);
    }
    private record Visit(BlockPos pos,int depth){}
    record WaterRemoval(BlockPos pos,List<BlockPos> nativeTimerAttempts){}
    private static final calcite.game.FlowingFluid.Direction[] VISIT=calcite.game.FlowingFluid.Direction.values(),
            NEIGHBORS={calcite.game.FlowingFluid.Direction.WEST,calcite.game.FlowingFluid.Direction.EAST,
                    calcite.game.FlowingFluid.Direction.DOWN,calcite.game.FlowingFluid.Direction.UP,
                    calcite.game.FlowingFluid.Direction.NORTH,calcite.game.FlowingFluid.Direction.SOUTH},
            SHAPES={calcite.game.FlowingFluid.Direction.WEST,calcite.game.FlowingFluid.Direction.EAST,
                    calcite.game.FlowingFluid.Direction.NORTH,calcite.game.FlowingFluid.Direction.SOUTH,
                    calcite.game.FlowingFluid.Direction.DOWN,calcite.game.FlowingFluid.Direction.UP};
    private boolean boundedBfsReplay;
    void spongeNeighborBudget(int maxUpdates){boundedBfsReplay=maxUpdates<0||maxUpdates>=512;}
    private boolean plainDry(int state){return state==air||state==stone;}
    /** Ordinary cold placement with a single source-water throat adjacent to
     * the sponge. The native reentrant inner search then sees no source.
     * One bounded plain-source BFS, every taken/scheduled source same column. */
    List<WaterRemoval> sourceSponge(BlockPos pos,int before,int after,int flags){
        if(before!=air||after!=sponge||flags!=3||fluids.evaporates())return null;
        int source=water();BlockPos throat=null;
        for(var side:VISIT){
            var at=side.move(pos);var cell=world.state(at);
            if(cell.isEmpty())return null;
            if(cell.getAsInt()==source){
                if(throat!=null||!at.chunk().equals(pos.chunk()))return null;
                throat=at;
            }else if(!plainDry(cell.getAsInt()))return null;
        }
        if(throat==null)return null;
        var queue=new ArrayDeque<Visit>();var seen=new HashSet<BlockPos>();var taken=new ArrayList<BlockPos>();
        queue.add(new Visit(pos,0));
        while(!queue.isEmpty()){
            var visit=queue.removeFirst();var at=visit.pos();
            if(!seen.add(at))continue;
            if(!at.equals(pos)){
                var cell=world.state(at);if(cell.isEmpty())return null;
                if(cell.getAsInt()!=source){if(!plainDry(cell.getAsInt()))return null;continue;}
                if(!at.chunk().equals(pos.chunk()))return null;
                taken.add(at);
                if(taken.size()==64)break; // native most 65 including the origin
            }
            if(visit.depth()<6)for(var side:VISIT)queue.addLast(new Visit(side.move(at),visit.depth()+1));
        }
        if(taken.isEmpty()||!taken.getFirst().equals(throat)||taken.size()>1&&!boundedBfsReplay)return null;
        // Source removal's neighbor and shape hooks see the intermediate
        // still-present water, even sources about to be removed by this very
        // BFS. Record those native stale timer attempts in exact order.
        var removed=new HashSet<BlockPos>();var plan=new ArrayList<WaterRemoval>();
        for(var at:taken){
            removed.add(at);var timers=new ArrayList<BlockPos>();
            for(var order:List.of(NEIGHBORS,SHAPES))for(var side:order){
                var neighbor=side.move(at);if(neighbor.equals(pos)||removed.contains(neighbor))continue;
                var cell=world.state(neighbor);if(cell.isEmpty())return null;
                if(cell.getAsInt()!=source){if(!plainDry(cell.getAsInt()))return null;continue;}
                if(!boundedBfsReplay||!neighbor.chunk().equals(pos.chunk()))return null;
                // Positively known plain context for liquid neighbor contact,
                // no blue ice, bubble maker or another block-side effect.
                for(var face:VISIT){
                    var contact=face.move(neighbor);if(contact.equals(pos)||removed.contains(contact))continue;
                    var adjacent=world.state(contact);if(adjacent.isEmpty())return null;
                    if(adjacent.getAsInt()!=source&&!plainDry(adjacent.getAsInt())||
                            adjacent.getAsInt()==source&&!contact.chunk().equals(pos.chunk()))return null;
                }
                timers.add(neighbor);
            }
            plan.add(new WaterRemoval(at,List.copyOf(timers)));
        }
        return List.copyOf(plan);
    }
    record ReentrantSponge(List<WaterRemoval> removals,List<BlockPos> deferredTimers){}
    /** Multiple direct plain sources: the first outer removal wakes the
     * native collecting neighbor updater. Its reentrant search takes the
     * other sources, queues their updates, and turns the sponge wet before
     * those queued neighbor/shape updates observe the final inner palette.
     * Accept only a proved same-column footprint whose outer search cannot
     * take another source after the inner search returns. */
    ReentrantSponge reentrantSourceSponge(BlockPos pos,int before,int after,int flags){
        if(!boundedBfsReplay||before!=air||after!=sponge||flags!=3||fluids.evaporates())return null;
        var removed=new HashSet<BlockPos>();
        var preview=new SpongePreview(pos,removed);BlockPos first=null;int throats=0;
        for(var side:VISIT){
            var at=side.move(pos);int cell=preview.source(at);
            if(cell<0)return null;
            if(cell>0){if(first==null)first=at;throats++;}
        }
        if(throats<2)return null;
        removed.add(first);
        var firstTimers=new ArrayList<BlockPos>();
        // The original Multi update pauses at the sponge itself.
        for(var side:NEIGHBORS){
            var at=side.move(first);if(at.equals(pos))break;
            if(!preview.timer(at,firstTimers))return null;
        }
        var removals=new ArrayList<WaterRemoval>();removals.add(new WaterRemoval(first,List.copyOf(firstTimers)));
        var inner=new ArrayList<BlockPos>();var queue=new ArrayDeque<Visit>();var seen=new HashSet<BlockPos>();
        queue.addLast(new Visit(pos,0));
        while(!queue.isEmpty()){
            var visit=queue.removeFirst();var at=visit.pos();if(!seen.add(at))continue;
            if(!at.equals(pos)){
                int cell=preview.source(at);
                if(cell<0)return null;
                if(cell==0)continue;
                removed.add(at);inner.add(at);
                if(inner.size()==64)break;
            }
            if(visit.depth()<6)for(var side:VISIT)queue.addLast(new Visit(side.move(at),visit.depth()+1));
        }
        if(inner.isEmpty())return null;
        for(var at:inner)removals.add(new WaterRemoval(at,List.of()));
        // The outer search has only taken its first source. If its pending
        // origin/first-source frontier contains water after reentry, that
        // more complicated outer continuation is intentionally not admitted.
        for(var side:VISIT)
            if(preview.source(side.move(pos))!=0||preview.source(side.move(first))!=0)return null;
        // While the original Multi is running, each inner removal adds one
        // Multi and six Shape updates. Wet adds six shape updates, for at
        // most 455 chained updates (including the outer Multi). Native
        // runUpdates pushes the added entries in reverse, so execution order
        // is insertion order, sampling the final inner palette.
        var deferred=new ArrayList<BlockPos>();
        for(var at:inner)for(var order:List.of(NEIGHBORS,SHAPES))for(var side:order)
            if(!preview.timer(side.move(at),deferred))return null;
        // Wet's queued shapes and the rest of the original Multi/Shape
        // cannot touch water, as the two frontiers were just proved dry.
        return new ReentrantSponge(List.copyOf(removals),List.copyOf(deferred));
    }
    private final class SpongePreview {
        private final BlockPos origin;
        private final HashSet<BlockPos> removed;
        SpongePreview(BlockPos origin,HashSet<BlockPos> removed){this.origin=origin;this.removed=removed;}
        // 1: ordinary held same-column source; 0: proved plain/no water;
        // -1: unknown, remote source or any unsupported neighbor fact.
        int source(BlockPos at){
            if(at.equals(origin)||removed.contains(at))return 0;
            var cell=world.state(at);if(cell.isEmpty())return -1;
            int state=cell.getAsInt();
            if(state!=water())return plainDry(state)?0:-1;
            return at.chunk().equals(origin.chunk())?1:-1;
        }
        boolean timer(BlockPos at,List<BlockPos> output){
            int cell=source(at);if(cell<0)return false;if(cell==0)return true;
            for(var side:VISIT)if(source(side.move(at))<0)return false;
            output.add(at);return true;
        }
    }
    void replaySpongeWaterTicks(List<BlockPos> timers){
        for(var at:timers)fluids.scheduleDefault(at,fluids.waterFluid());
    }
    void normalizedSpongeAbsorbed(BlockPos pos){
        if(world.state(pos).orElse(-1)!=wet)throw new IllegalStateException("normalized sponge lost wet state");
        fluids.stockSound(pos,"minecraft:block.sponge.absorb",1f,1f);
    }
    void placed(BlockPos pos, int state) {
        switch (kind(state)) {
            case SPONGE -> WaterBlocks.absorb(this, pos);
            case WET_SPONGE -> WaterBlocks.wetSpongePlaced(this, pos, fluids.random());
            case FROSTED_ICE -> WaterBlocks.frostedPlaced(this, pos, state, fluids.random());
            default -> {}
        }
    }
    void neighbor(int state, BlockPos pos, boolean sameBlock) {
        switch (kind(state)) {
            case SPONGE -> WaterBlocks.absorb(this, pos);
            case FROSTED_ICE -> {
                if (sameBlock) WaterBlocks.frostedNeighborChanged(this, pos, state, Kind.FROSTED_ICE);
            }
            default -> {}
        }
    }
    void tick(BlockPos pos, int state) {
        if (kind(state) == Kind.FROSTED_ICE) WaterBlocks.frostedTick(this, pos, state, fluids.random());
    }
    void stepped(BlockPos pos, int state) {
        if (kind(state) == Kind.BRITTLE_ICE) WaterBlocks.brittleStep(this, pos, state);
    }
    boolean handlesNeighbor(int state) {
        return kind(state) == Kind.SPONGE || kind(state) == Kind.FROSTED_ICE;
    }
    @Override public int state(BlockPos pos) { return fluids.state(pos); }
    @Override public Kind kind(int state) {
        return switch (name(state)) {
            case "water" -> Kind.WATER;
            case "bubble_column" -> Kind.BUBBLE_COLUMN;
            case "barrier" -> Kind.BARRIER;
            case "sponge" -> Kind.SPONGE;
            case "wet_sponge" -> Kind.WET_SPONGE;
            case "frosted_ice" -> Kind.FROSTED_ICE;
            case "brittle_ice" -> Kind.BRITTLE_ICE;
            case "kelp", "kelp_plant", "seagrass", "tall_seagrass" -> Kind.AQUATIC;
            default -> fluids.waterlogged(state) ? Kind.WATERLOGGED : Kind.OTHER;
        };
    }
    @Override public boolean containsWater(int state) { return fluids.waterType(fluids.liquid(state).id()); }
    @Override public boolean waterSource(int state) { return containsWater(state) && fluids.liquid(state).source(); }
    @Override public int air() { return air; }
    @Override public int water() { return fluids.legacyLiquidState(fluids.waterFluid(), 0); }
    @Override public int sponge() { return sponge; }
    @Override public int wetSponge() { return wet; }
    @Override public int withWaterlogged(int state, boolean wet) { return with(state, "waterlogged", Boolean.toString(wet)); }
    @Override public int age(int state) { return Integer.parseInt(Objects.requireNonNullElse(property(state, "age"), "0")); }
    @Override public int withAge(int state, int age) { return with(state, "age", Integer.toString(age)); }
    @Override public void set(BlockPos pos, int state, int flags, int limit) { fluids.set(pos, state, flags, limit); }
    @Override public boolean canSurvive(int state, BlockPos pos) {
        // Water-dependent plants cannot survive pickup. Other waterlogged blocks retain their support.
        return kind(state) != Kind.AQUATIC && (kind(state) != Kind.WATERLOGGED || fluids.waterlogged(state));
    }
    @Override public void destroy(BlockPos pos, boolean drops) {
        if (drops) fluids.displace(pos, air, 512);
        else set(pos, air, 3, 512);
    }
    @Override public void dropResources(BlockPos pos, int state) { fluids.displace(pos, air, 512); }
    @Override public void remove(BlockPos pos) { set(pos, air, 3, 512); }
    @Override public void neighborChanged(BlockPos pos, int sourceState) { waterChanged.accept(pos); }
    @Override public boolean evaporates(BlockPos pos) { return fluids.evaporates(); }
    @Override public boolean end() { return world.dimension().equals("minecraft:the_end"); }
    @Override public int blockLight(BlockPos pos) { return world.light(pos, false); }
    @Override public int localBrightness(BlockPos pos) {
        int block = world.light(pos, false);
        return world.hasSky() ? Math.max(block, world.light(pos, true)) : block;
    }
    @Override public int lightDampening(int state) { return LightStates.vanilla26_4_1().dampening(state); }
    @Override public void schedule(BlockPos pos, int state, int delay) { world.scheduleBlock(blockKind.applyAsInt(state), pos, delay, 0); }
    @Override public boolean hasScheduled(BlockPos pos, int state) { return world.hasBlockTick(blockKind.applyAsInt(state), pos); }
    @Override public void event(BlockPos pos, int event, int data) { fluids.event(pos, event, data); }
    @Override public void gameEvent(BlockPos pos, String event, int state) { fluids.waterGameEvent(pos, event, state); }
    @Override public void frostedAgeTick(BlockPos pos,int before,java.util.random.RandomGenerator random){
        if(!fluids.frostedAgeVibrationsBound()){
            WaterBlocks.World.super.frostedAgeTick(pos,before,random);return;
        }
        int after=withAge(before,age(before)+1);
        fluids.ageFrosted(pos,before,after,()->schedule(pos,before,random.nextInt(20,41)));
    }
    static boolean validFrostedAge(int before,int after){
        var registry=VanillaWorldRegistries.v26_4_1();
        if(before<0||after<0||before>=registry.blockStates().size()||after>=registry.blockStates().size())return false;
        if(!registry.blockName(registry.blockType(before)).equals("minecraft:frosted_ice")||
                registry.blockType(before)!=registry.blockType(after))return false;
        String text=registry.commandText(before);
        for(int age=0;age<3;age++)if(text.equals("minecraft:frosted_ice[age="+age+"]"))
            return registry.commandText(after).equals("minecraft:frosted_ice[age="+(age+1)+"]");
        return false;
    }
    @Override public void sound(BlockPos pos, String sound, float volume, float pitch) { fluids.waterSound(pos, sound, volume, pitch); }
}

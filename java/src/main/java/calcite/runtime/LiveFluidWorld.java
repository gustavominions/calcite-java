package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import calcite.world.StockFluidFacts;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** Fluid facts and mutations for the ticketed dimension. Unloaded cells block flow. */
public final class LiveFluidWorld implements FlowingFluid.World {
    public interface Effects {
        void destroyWithDrops(BlockPos pos, int limit);
        default boolean displace(BlockPos pos,int state,int limit){return false;}
        void event(BlockPos pos, int id, int data);
        default void eventFrom(BlockPos pos,int id,int data,int except){event(pos,id,data);}
        void sound(BlockPos pos, String id);
        void blockChanged(BlockPos pos);
        default void sound(BlockPos pos, String id, float volume, float pitch) { sound(pos, id); }
        default void stockSound(BlockPos pos, String id,float volume,float pitch){sound(pos,id,volume,pitch);}
        default void stockSound(BlockPos pos,String id,float volume,float pitch,int except){stockSound(pos,id,volume,pitch);}
        /** Distinct native PLAYERS category bound only to the real registered sound owner. */
        default boolean stockPlayerCategorySoundBound(){return false;}
        default void stockPlayerCategorySound(BlockPos pos,String id,float volume,float pitch){throw new IllegalStateException("stock player-category sound is not bound");}

        default void gameEvent(BlockPos pos, String event, int state) { blockChanged(pos); }
    }
    private record State(String name, Map<String,String> properties) {}
    private final LivePlayWorld world;
    private final MovementShapeCatalog shapes;
    private final StockFluidFacts facts;
    private final boolean staticStockFaces;
    private final Effects effects;
    private final RandomGenerator random;
    @FunctionalInterface interface SourceCampfireVibrations {
        LiveSavedVibrations.Candidate prepare(BlockPos pos,int before,int after);
    }
    private SourceCampfireVibrations sourceCampfireVibrations;
    void sourceCampfireVibrations(SourceCampfireVibrations output){sourceCampfireVibrations=Objects.requireNonNull(output);}
    @FunctionalInterface interface SourceCandleVibrations {void doused(BlockPos pos,int before,int after);}
    private SourceCandleVibrations sourceCandleVibrations;
    void sourceCandleVibrations(SourceCandleVibrations output){sourceCandleVibrations=Objects.requireNonNull(output);}
    @FunctionalInterface interface FrostedAgeVibrations {
        LiveSavedVibrations.Candidate prepare(BlockPos pos,int before,int after);
    }
    private FrostedAgeVibrations frostedAgeVibrations;
    void frostedAgeVibrations(FrostedAgeVibrations output){frostedAgeVibrations=Objects.requireNonNull(output);}
    boolean frostedAgeVibrationsBound(){return frostedAgeVibrations!=null;}
    void ageFrosted(BlockPos pos,int before,int after,Runnable schedule){
        if(!LiveWaterBlocks.validFrostedAge(before,after))return;
        try{
            // Keep the native delay draw behind the committed edit and post,
            // even when storage temporarily refuses the first publication.
            world.replaceFrostedAge(pos,before,after,()->frostedAgeVibrations.prepare(pos,before,after),schedule);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private final int water, lava;
    private final boolean fastLava, waterSources, lavaSources;
    private boolean ordinaryStockSourceRules;
    private calcite.world.StockGameRules stockSourceRules;
    /** Explicit existing stock factory lane; replay/custom/private adapters
     * keep their original settings. */
    void enableStockSourceRules(){ordinaryStockSourceRules=true;}
    void bindStockSourceRules(calcite.world.StockGameRules rules){
        if(ordinaryStockSourceRules)stockSourceRules=Objects.requireNonNull(rules);
    }
    private final Map<Integer,State> states = new HashMap<>();
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private final int airState = id("air"), stone = id("stone");

    /** Standalone adapters without a loaded stock facts table. */
    public LiveFluidWorld(LivePlayWorld world, MovementShapeCatalog shapes, Effects effects, RandomGenerator random,
                          int water, int lava, boolean fastLava, boolean waterSources, boolean lavaSources) {
        this(world,shapes,null,effects,random,water,lava,fastLava,waterSources,lavaSources);
    }
    public LiveFluidWorld(LivePlayWorld world, MovementShapeCatalog shapes, StockFluidFacts facts, Effects effects, RandomGenerator random,
                          int water, int lava, boolean fastLava, boolean waterSources, boolean lavaSources) {
        this.world = Objects.requireNonNull(world); this.shapes = Objects.requireNonNull(shapes);
        this.facts = facts;
        this.staticStockFaces = shapes.pinnedStock() && StockRegistryPin.MATCH;
        this.effects = Objects.requireNonNull(effects); this.random = Objects.requireNonNull(random);
        if (water <= 0 || lava <= 0 || water == lava) throw new IllegalArgumentException("invalid fluid IDs");
        this.water = water; this.lava = lava;
        this.fastLava = fastLava; this.waterSources = waterSources; this.lavaSources = lavaSources;
    }
    private int id(String name) { return registry.blockStates().decode(new StringTag("minecraft:" + name)); }
    private State describe(int id) {
        return states.computeIfAbsent(id, n -> {
            String text = registry.commandText(n);
            int bracket = text.indexOf('[');
            if (bracket < 0) return new State(text.substring(text.indexOf(':') + 1), Map.of());
            var props = new HashMap<String,String>();
            for (String part : text.substring(bracket + 1, text.length() - 1).split(",")) {
                int equals = part.indexOf('=');
                if (equals > 0) props.put(part.substring(0, equals), part.substring(equals + 1));
            }
            return new State(text.substring(text.indexOf(':') + 1, bracket), Map.copyOf(props));
        });
    }
    private int property(int id, String key, String value) {
        State s = describe(id);
        var props = new HashMap<>(s.properties()); props.put(key, value);
        var tags = new HashMap<String,calcite.wire.NbtCodec.Tag>();
        props.forEach((k,v) -> tags.put(k, new StringTag(v)));
        return registry.blockStates().decode(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:" + s.name()), "properties", new CompoundTag(tags))));
    }
    private boolean named(int state, String name) { return describe(state).name().equals(name); }
    private static boolean fixedAquatic(String name) {
        return switch (name) {
            case "kelp", "kelp_plant", "seagrass", "tall_seagrass" -> true;
            default -> false;
        };
    }
    boolean inertPlainShape(int state){return staticStockFaces&&facts!=null&&facts.inertPlainShape(state);}
    @Override public int emptyFluid() { return 0; }
    @Override public int waterFluid() { return water; }
    @Override public int lavaFluid() { return lava; }
    @Override public int airState() { return airState; }
    @Override public int stoneState() { return stone; }
    @Override public int state(BlockPos pos) { return world.state(pos).orElse(stone); }
    @Override public FlowingFluid.Liquid liquid(int state) {
        if(facts!=null) {
            int fluid = switch (facts.fluid(state)) { case 1 -> water; case 2 -> lava; default -> 0; };
            return new FlowingFluid.Liquid(fluid, facts.amount(state), facts.source(state));
        }
        var s = describe(state);
        if ("true".equals(s.properties().get("waterlogged")) || s.name().equals("bubble_column")
                || fixedAquatic(s.name())) return new FlowingFluid.Liquid(water, 8, true);
        int fluid = s.name().equals("water") ? water : s.name().equals("lava") ? lava : 0;
        if (fluid == 0) return new FlowingFluid.Liquid(0, 0, false);
        int level = Integer.parseInt(s.properties().getOrDefault("level", "0"));
        return new FlowingFluid.Liquid(fluid, level == 0 || level >= 8 ? 8 : 8 - level, level == 0);
    }
    @Override public int legacyLiquidState(int fluid, int level) {
        if (fluid != water && fluid != lava) throw new IllegalArgumentException("unknown fluid");
        return property(id(fluid == water ? "water" : "lava"), "level", Integer.toString(level));
    }
    private static final class StockRegistryPin {
        private static final boolean MATCH = matches();
        private static boolean matches() {
            try (var in = VanillaWorldRegistries.class.getResourceAsStream("registries-26.4.1.bin")) {
                return in != null && java.util.HexFormat.of().formatHex(java.security.MessageDigest
                        .getInstance("SHA-256").digest(in.readAllBytes()))
                        .equals("5c0d0e8c45ad3ead1230d3d7c5c8f7ebd2112233a775e40c7e071478ba6eb083");
            } catch (IOException failure) {
                return false;
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }
    }

    @Override public boolean passesWall(FlowingFluid.Direction direction, BlockPos from, int here, int there) {
        if (staticStockFaces && here >= 0 && here < shapes.stateCount()
                && there >= 0 && there < shapes.stateCount()
                && !StockFluidFaces.moving(here) && !StockFluidFaces.moving(there)) {
            return StockFluidFaces.passes(direction.ordinal(), shapes.shapeId(here), shapes.shapeId(there));
        }
        return passesWallGeometry(direction, from, here, there);
    }

    boolean passesWallGeometry(FlowingFluid.Direction direction, BlockPos from, int here, int there) {
        // Fluid faces are slices of the collision shapes at the block boundary. Offset
        // collision shapes must be evaluated at each block's own position.
        int axis = switch (direction) { case DOWN, UP -> 1; case NORTH, SOUTH -> 2; default -> 0; };
        boolean positive = direction == FlowingFluid.Direction.UP || direction == FlowingFluid.Direction.SOUTH
                || direction == FlowingFluid.Direction.EAST;
        int u = axis == 0 ? 1 : 0, v = axis == 2 ? 1 : 2;
        var faces = new java.util.ArrayList<FluidFaceRect>();
        fluidFace(faces, here, from, axis, positive, u, v);
        fluidFace(faces, there, direction.move(from), axis, !positive, u, v);
        var us = new java.util.TreeSet<Double>(); var vs = new java.util.TreeSet<Double>();
        us.add(0.0); us.add(1.0); vs.add(0.0); vs.add(1.0);
        for (var b : faces) {
            us.add(Math.clamp(b.u0(), 0.0, 1.0)); us.add(Math.clamp(b.u1(), 0.0, 1.0));
            vs.add(Math.clamp(b.v0(), 0.0, 1.0)); vs.add(Math.clamp(b.v1(), 0.0, 1.0));
        }
        var xs = us.toArray(Double[]::new); var ys = vs.toArray(Double[]::new);
        for (int i = 1; i < xs.length; i++) for (int j = 1; j < ys.length; j++) {
            double x = (xs[i-1] + xs[i]) / 2, y = (ys[j-1] + ys[j]) / 2;
            boolean covered = false;
            for (var b : faces) if (b.u0() < x && b.u1() > x && b.v0() < y && b.v1() > y) {
                covered = true; break;
            }
            if (!covered) return true;
        }
        return false;
    }
    private record FluidFaceRect(double u0, double v0, double u1, double v1) {}

    private void fluidFace(java.util.List<FluidFaceRect> faces, int state, BlockPos pos,
                           int axis, boolean positive, int u, int v) {
        var boxes = shapes.byState(state).boxes();
        if (boxes.isEmpty()) return;
        // These are the three stock blocks with position-dependent collision offsets
        // (world.fluid_faces.moving_states). Their offset type is XZ, capped at 1/4.
        boolean moves = named(state, "bamboo") || named(state, "pointed_dripstone") || named(state, "sulfur_spike");
        double[] offset = moves ? fluidOffset(pos.x(), pos.z()) : new double[3];
        double edge = positive ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        for (var box : boxes) edge = positive ? Math.max(edge, box.hi(axis)) : Math.min(edge, box.lo(axis));
        if (Math.abs(edge + offset[axis] - (positive ? 1 : 0)) > 1.0e-7) return;
        for (var box : boxes) {
            double side = positive ? box.hi(axis) : box.lo(axis);
            if (side == edge) faces.add(new FluidFaceRect(box.lo(u) + offset[u], box.lo(v) + offset[v],
                    box.hi(u) + offset[u], box.hi(v) + offset[v]));
        }
    }

    private static double[] fluidOffset(int x, int z) {
        // Mth.getSeed uses int multiplication for x and long arithmetic thereafter.
        long seed = (long)(x * 3129871) ^ (long)z * 116129781L;
        seed = seed * seed * 42317861L + seed * 11L;
        seed >>= 16;
        double dx = ((float)(seed & 15) / 15.0F - 0.5) * 0.5;
        double dz = ((float)((seed >> 8) & 15) / 15.0F - 0.5) * 0.5;
        return new double[]{Math.clamp(dx, -0.25, 0.25), 0, Math.clamp(dz, -0.25, 0.25)};
    }
    @Override public boolean holdsFluid(int state) {
        if(facts!=null)return facts.holds(state);
        return air(state) || liquidBlock(state) || liquidContainer(state) || shapes.byState(state).boxes().isEmpty();
    }
    int staticSolid(int state){return state<0||facts==null?-1:facts.solid(state)?1:0;}
    @Override public boolean solid(int state) { return facts!=null ? facts.solid(state) : !shapes.byState(state).boxes().isEmpty(); }
    boolean flowBlocker(int state) { return facts!=null ? facts.blocker(state) : solid(state); }
    boolean ice(int state) { return facts!=null ? facts.ice(state) : named(state,"ice"); }
    boolean swimmable(int fluid) { return facts!=null ? facts.swimmable(fluid == water ? 1 : fluid == lava ? 2 : 0) : fluid==water; }
    /** Conservative full-face support for mounted blocks. */
    boolean fullFace(int state,FlowingFluid.Direction face) {
        if(facts!=null)return facts.sturdy(state,face.ordinal());
        int axis=switch(face){case DOWN,UP->1;case NORTH,SOUTH->2;default->0;};
        boolean high=face==FlowingFluid.Direction.UP||face==FlowingFluid.Direction.SOUTH||face==FlowingFluid.Direction.EAST;
        int u=(axis+1)%3,v=(axis+2)%3;
        for(var b:shapes.byState(state).boxes())
            if((high?b.hi(axis)>=1:b.lo(axis)<=0)&&b.lo(u)<=0&&b.hi(u)>=1&&b.lo(v)<=0&&b.hi(v)>=1)return true;
        return false;
    }
    @Override public boolean waterType(int fluid) { return fluid == water; }
    @Override public boolean fastLava() { return fastLava; }
    /** Native Level.converts_to_source reads the current rule on its own
     * dimension. FlowingFluid.tick takes this once as part of Flow settings. */
    @Override public boolean convertsToSource(boolean lava) {
        var rules=stockSourceRules;
        return rules==null?(lava?lavaSources:waterSources):
                rules.flag(lava?"lava_source_conversion":"water_source_conversion");
    }
    @Override public int nextInt(int bound) { return random.nextInt(bound); }
    RandomGenerator random() { return random; }
    boolean evaporates() { return fastLava; }
    void waterSound(BlockPos pos, String id, float volume, float pitch) { effects.sound(pos,id,volume,pitch); }
    void stockSound(BlockPos pos,String id,float volume,float pitch){effects.stockSound(pos,id,volume,pitch);}
    void eventFrom(BlockPos pos,int id,int data,int except){effects.eventFrom(pos,id,data,except);}
    void stockSound(BlockPos pos,String id,float volume,float pitch,int except){effects.stockSound(pos,id,volume,pitch,except);}
    boolean stockPlayerCategorySoundBound(){return effects.stockPlayerCategorySoundBound();}
    void stockPlayerCategorySound(BlockPos pos,String id,float volume,float pitch){effects.stockPlayerCategorySound(pos,id,volume,pitch);}

    void waterGameEvent(BlockPos pos, String event, int state) { effects.gameEvent(pos,event,state); }
    @Override public boolean fixedContainer(int state) {
        return fixedAquatic(describe(state).name());
    }
    @Override public boolean liquidContainer(int state) { return waterloggable(state) || fixedContainer(state); }
    @Override public boolean waterloggable(int state) { return describe(state).properties().containsKey("waterlogged"); }
    @Override public boolean barrier(int state) { return named(state, "barrier"); }
    @Override public boolean doubleSlab(int state) { return "double".equals(describe(state).properties().get("type")); }
    @Override public boolean liquidBlock(int state) { return named(state, "water") || named(state, "lava"); }
    int connectionException(int state){return state<0||facts==null?-1:facts.connectionException(state)?1:0;}
    int wallCover(BlockPos pos,int above){
        if(above<0||facts==null)return -1;
        // Moving piston and offset collision owners remain outside this static wall shape slice.
        String name=describe(above).name();
        if(name.equals("moving_piston")||name.equals("bamboo")||name.equals("pointed_dripstone")||name.equals("sulfur_spike"))return -1;
        return facts.wallCover(above,pos.x(),pos.y(),pos.z());
    }
    int wallPostOverride(int state){return state<0||facts==null?-1:facts.wallPostOverride(state)?1:0;}
    int wallJoin(int state){return state<0||facts==null?-1:facts.wallJoin(state)?1:0;}
    int fireFuel(int state){return state<0||facts==null?-1:facts.fireFuel(state)?1:0;}
    /** Ordinary held support; dynamic lid/piston/offset support needs its owner. */
    int growingPlantSupport(BlockPos pos,int state,FlowingFluid.Direction face){
        if(state<0)return -1;
        String name=describe(state).name();
        if(name.equals("moving_piston")||name.equals("bamboo")||name.equals("pointed_dripstone")
                ||name.equals("sulfur_spike")||name.endsWith("shulker_box")&&world.lids.active(pos))return -1;
        return fullFace(state,face)?1:facts==null?-1:0;
    }
    /** Sea pickle support uses any top collision face or sturdy FULL, for held static shapes. */
    int seaPickleSupport(BlockPos pos,int state){
        int sturdy=growingPlantSupport(pos,state,FlowingFluid.Direction.UP);
        if(sturdy<0)return -1;
        return LiveAquaticSupport.pickleSupport(sturdy,facts!=null&&facts.collisionTopAny(state));
    }
    /** Native first-layer snow support for static ordinary held stock blocks. */
    boolean snowSupport(BlockPos pos,int state){
        return snowLayerSupport(pos,state)==1;
    }
    /** -1: unavailable or unported live geometry, not a proven unsupported face. */
    int snowLayerSupport(BlockPos pos,int state){
        if(state<0)return -1;
        var name=describe(state).name();
        return LiveSnowLayerSupport.support(state,()->{
            if(name.equals("moving_piston")||name.equals("bamboo")||name.equals("pointed_dripstone")
                    ||name.equals("sulfur_spike")||name.endsWith("shulker_box")&&world.lids.active(pos))return -1;
            return facts==null?-1:facts.collisionFace(state,FlowingFluid.Direction.UP.ordinal())?1:0;
        });
    }
    /** Full center support is not the same as a full collision face. */
    int rigidSupport(BlockPos pos,int state){
        if(plantCenterSupport(pos,state,FlowingFluid.Direction.UP)<0)return -1;
        return facts.rigidSupport(state,FlowingFluid.Direction.UP.ordinal())?1:0;
    }
    int plateSupport(BlockPos pos,int state){
        int center=plantCenterSupport(pos,state,FlowingFluid.Direction.UP);
        if(center<0)return -1;
        return LivePressurePlateSupport.support(facts.rigidSupport(state,FlowingFluid.Direction.UP.ordinal()),()->center);
    }
    int mushroomSupport(BlockPos pos,int state){
        return plantCenterSupport(pos,state,FlowingFluid.Direction.UP);
    }
    int plantCenterSupport(BlockPos pos,int state,FlowingFluid.Direction face){
        if(state<0)return -1;
        String name=describe(state).name();
        if(name.equals("moving_piston")||name.equals("bamboo")||name.equals("pointed_dripstone")
                ||name.equals("sulfur_spike")||name.endsWith("shulker_box")&&world.lids.active(pos))return -1;
        return facts==null?-1:facts.centerSupport(state,face.ordinal())?1:0;
    }
    /** For ordinary stock vine supports; a moving piston needs its own live collision owner. */
    int vineFace(int state,FlowingFluid.Direction face){
        if(state<0)return -1;
        return switch(describe(state).name()){
            case "moving_piston" -> -1;
            case "bamboo","pointed_dripstone","sulfur_spike" -> 0;
            default -> (facts!=null?facts.attachmentFace(state,face.ordinal()):fullFace(state,face))?1:0;
        };
    }
    @Override public boolean air(int state) { return named(state, "air") || named(state, "cave_air") || named(state, "void_air"); }
    @Override public boolean waterlogged(int state) { return "true".equals(describe(state).properties().get("waterlogged")); }
    @Override public boolean lit(int state) { return "true".equals(describe(state).properties().get("lit")); }
    @Override public boolean campfire(int state) { return named(state, "campfire") || named(state, "soul_campfire"); }
    @Override public boolean candle(int state) { return describe(state).name().endsWith("candle"); }
    @Override public boolean driedGhast(int state) { return named(state, "dried_ghast"); }
    @Override public int withWaterlogged(int state) { return waterloggable(state) ? property(state, "waterlogged", "true") : state; }
    @Override public int withoutLit(int state) {
        return describe(state).properties().containsKey("lit") ? property(state, "lit", "false") : state;
    }
    static boolean validSourceCampfireDouse(int before,int after){
        var r=VanillaWorldRegistries.v26_4_1();
        if(before<0||after<0||before>=r.blockStates().size()||after>=r.blockStates().size())return false;
        String block=r.blockName(r.blockType(before));
        if(!block.equals("minecraft:campfire")&&!block.equals("minecraft:soul_campfire")||r.blockType(before)!=r.blockType(after))return false;
        String b=r.commandText(before);
        return b.contains(",lit=true,")&&b.contains(",waterlogged=false")&&
                r.commandText(after).equals(b.replace(",lit=true,",",lit=false,").replace(",waterlogged=false",",waterlogged=true"));
    }
    @Override public void douseSourceCampfire(BlockPos pos,int before,int wetUnlit){
        if(sourceCampfireVibrations==null){
            FlowingFluid.World.super.douseSourceCampfire(pos,before,wetUnlit);
            return;
        }
        if(!validSourceCampfireDouse(before,wetUnlit))return;
        try{
            world.replaceSourceDousedCampfire(pos,before,wetUnlit,
                    ()->effects.stockSound(pos,"minecraft:entity.generic.extinguish_fire",1f,1f),
                    ()->scheduleDefault(pos,water),
                    ()->sourceCampfireVibrations.prepare(pos,before,wetUnlit));
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    static boolean validSourceCandleDouse(int before,int after){
        var r=VanillaWorldRegistries.v26_4_1();
        if(before<0||after<0||before>=r.blockStates().size()||after>=r.blockStates().size())return false;
        String block=r.blockName(r.blockType(before));
        if(!block.equals("minecraft:candle")&&!block.endsWith("_candle")||r.blockType(before)!=r.blockType(after))return false;
        String b=r.commandText(before);
        return b.contains(",lit=true,")&&b.contains(",waterlogged=false")&&
                r.commandText(after).equals(b.replace(",lit=true,",",lit=false,").replace(",waterlogged=false",",waterlogged=true"));
    }
    @Override public void douseSourceCandle(BlockPos pos,int before,int wetUnlit){
        if(sourceCandleVibrations==null){
            FlowingFluid.World.super.douseSourceCandle(pos,before,wetUnlit);
            return;
        }
        if(!validSourceCandleDouse(before,wetUnlit))return;
        try{
            world.replaceSourceDousedCandle(pos,before,wetUnlit,()->{
                effects.stockSound(pos,"minecraft:block.candle.extinguish",1f,1f);
                sourceCandleVibrations.doused(pos,before,wetUnlit);
                scheduleDefault(pos,water);
            });
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    @Override public void set(BlockPos pos, int state, int flags, int limit) {
        try { world.replace(pos, state, flags & 3); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    @Override public boolean displace(BlockPos pos,int state,int limit){return effects.displace(pos,state,limit);}
    @Override public void schedule(BlockPos pos, int fluid, int delay) { world.scheduleFluid(fluid, pos, delay, 0); }
    @Override public void scheduleDefault(BlockPos pos, int fluid) { schedule(pos, fluid, fluid == water ? 5 : fastLava ? 10 : 30); }
    @Override public void destroyWithDrops(BlockPos pos, int limit) { effects.destroyWithDrops(pos, limit); }
    @Override public void event(BlockPos pos, int id, int data) { effects.event(pos, id, data); }
    @Override public void sound(BlockPos pos, String id) { effects.sound(pos, id); }
    @Override public void blockChanged(BlockPos pos) { effects.blockChanged(pos); }
}

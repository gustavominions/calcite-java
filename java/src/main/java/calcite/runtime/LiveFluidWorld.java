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
        void sound(BlockPos pos, String id);
        void blockChanged(BlockPos pos);
        default void sound(BlockPos pos, String id, float volume, float pitch) { sound(pos, id); }
        default void gameEvent(BlockPos pos, String event, int state) { blockChanged(pos); }
    }
    private record State(String name, Map<String,String> properties) {}
    private final LivePlayWorld world;
    private final MovementShapeCatalog shapes;
    private final StockFluidFacts facts;
    private final Effects effects;
    private final RandomGenerator random;
    private final int water, lava;
    private final boolean fastLava, waterSources, lavaSources;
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
    @Override public boolean passesWall(FlowingFluid.Direction direction, BlockPos from, int here, int there) {
        // A full face formed by either adjacent collision shape prevents flow.
        int axis = switch (direction) { case DOWN, UP -> 1; case NORTH, SOUTH -> 2; default -> 0; };
        boolean positive = direction == FlowingFluid.Direction.UP || direction == FlowingFluid.Direction.SOUTH
                || direction == FlowingFluid.Direction.EAST;
        var faces = new java.util.ArrayList<calcite.game.Aabb>();
        for (var b : shapes.byState(here).boxes())
            if (positive ? b.hi(axis) >= 1 : b.lo(axis) <= 0) faces.add(b);
        for (var b : shapes.byState(there).boxes())
            if (positive ? b.lo(axis) <= 0 : b.hi(axis) >= 1) faces.add(b);
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        var us = new java.util.TreeSet<Double>(); var vs = new java.util.TreeSet<Double>();
        us.add(0.0); us.add(1.0); vs.add(0.0); vs.add(1.0);
        for (var b : faces) {
            us.add(Math.clamp(b.lo(u), 0.0, 1.0)); us.add(Math.clamp(b.hi(u), 0.0, 1.0));
            vs.add(Math.clamp(b.lo(v), 0.0, 1.0)); vs.add(Math.clamp(b.hi(v), 0.0, 1.0));
        }
        var xs = us.toArray(Double[]::new); var ys = vs.toArray(Double[]::new);
        for (int i = 1; i < xs.length; i++) for (int j = 1; j < ys.length; j++) {
            double x = (xs[i-1] + xs[i]) / 2, y = (ys[j-1] + ys[j]) / 2;
            boolean covered = false;
            for (var b : faces) if (b.lo(u) <= x && b.hi(u) >= x && b.lo(v) <= y && b.hi(v) >= y) {
                covered = true; break;
            }
            if (!covered) return true;
        }
        return false;
    }
    @Override public boolean holdsFluid(int state) {
        if(facts!=null)return facts.holds(state);
        return air(state) || liquidBlock(state) || liquidContainer(state) || shapes.byState(state).boxes().isEmpty();
    }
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
    @Override public boolean convertsToSource(boolean lava) { return lava ? lavaSources : waterSources; }
    @Override public int nextInt(int bound) { return random.nextInt(bound); }
    RandomGenerator random() { return random; }
    boolean evaporates() { return fastLava; }
    void waterSound(BlockPos pos, String id, float volume, float pitch) { effects.sound(pos,id,volume,pitch); }
    void waterGameEvent(BlockPos pos, String event, int state) { effects.gameEvent(pos,event,state); }
    @Override public boolean fixedContainer(int state) {
        return fixedAquatic(describe(state).name());
    }
    @Override public boolean liquidContainer(int state) { return waterloggable(state) || fixedContainer(state); }
    @Override public boolean waterloggable(int state) { return describe(state).properties().containsKey("waterlogged"); }
    @Override public boolean barrier(int state) { return named(state, "barrier"); }
    @Override public boolean doubleSlab(int state) { return "double".equals(describe(state).properties().get("type")); }
    @Override public boolean liquidBlock(int state) { return named(state, "water") || named(state, "lava"); }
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

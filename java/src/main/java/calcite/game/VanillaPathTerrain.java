package calcite.game;

import calcite.game.WalkNodeEvaluator.Type;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Vanilla-tag path state classification, neighbor hazards, floor queries and the direct-mapped cache. */
public final class VanillaPathTerrain implements WalkNodeEvaluator.Terrain {
    private static final Type[] TYPES = Type.values();
    private static final int SLOTS = 4096;
    private static final byte NO_TYPE = -1;

    public interface Level {
        /** Return air (state 0) for unavailable blocks. */
        int state(BlockPos pos);
        /** Block-local collision shape, with optional live/context-specific corrections. */
        default List<Aabb> shape(BlockPos pos, int state, MovementShapeCatalog movements) {
            return state >= 0 && state < movements.stateCount() ? movements.byState(state).boxes() : List.of();
        }
    }

    public record Mob(Vec3 start, float width, float height, boolean opensDoors, boolean passesDoors,
                      boolean amphibious, Map<Type, Float> pinnedMaluses) {
        public Mob {
            Objects.requireNonNull(start);
            pinnedMaluses = Map.copyOf(pinnedMaluses);
            if (!Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0 || width > 16 || height > 32) {
                throw new IllegalArgumentException("invalid mob dimensions");
            }
        }
    }

    public static final class States {
        private final byte[] raw;
        private States(byte[] raw) { this.raw = raw; }
        public int size() { return raw.length; }

        public Type type(int id) { return id >= 0 && id < raw.length ? TYPES[raw[id]] : Type.OPEN; }

        /** A derived table for custom/modified states or tags, substituting already-resolved types. */
        public States override(Map<Integer, Type> resolved) {
            byte[] copy = raw.clone();
            resolved.forEach((state, type) -> copy[state] = (byte) type.ordinal());
            return new States(copy);
        }

        public static States builtin() throws IOException {
            try (var resource = VanillaPathTerrain.class.getResourceAsStream("/calcite/game/path-states-26.4.1.bin")) {
                if (resource == null) throw new IOException("missing upstream path-state table");
                try (var in = new DataInputStream(resource)) {
                    if (in.readInt() != 0x43475031) throw new IOException("invalid path-state signature");
                    int length = in.readInt();
                    if (length < 1 || length > 1_000_000) throw new IOException("bad path-state length");
                    byte[] bytes = in.readNBytes(length);
                    if (bytes.length != length || in.read() != -1) throw new IOException("broken path-state stream");
                    for (int type : bytes) if (type < 0 || type >= TYPES.length) throw new IOException("invalid path type");
                    return new States(bytes);
                }
            }
        }
    }

    private final Level level;
    private final int minY;
    private final States states;
    private final MovementShapeCatalog movements;
    /** The native raw per-level slots. A prepared source may copy
     * the retained slots without retaining a terrain callback. */
    public static final class RawCache {
        private final long[] positions;
        private final byte[] types;
        public RawCache(){
            positions=new long[SLOTS];types=new byte[SLOTS];Arrays.fill(types,NO_TYPE);
        }
        private RawCache(long[] positions,byte[] types){this.positions=positions;this.types=types;}
        public RawCache copy(){return new RawCache(positions.clone(),types.clone());}
    }
    private final long[] positions;
    private final byte[] types;

    public VanillaPathTerrain(Level level, int minY, States states, MovementShapeCatalog movements) {
        this(level,minY,states,movements,new RawCache());
    }
    public VanillaPathTerrain(Level level, int minY, States states, MovementShapeCatalog movements,RawCache cache) {
        this.level = Objects.requireNonNull(level);
        this.minY = minY;
        this.states = Objects.requireNonNull(states);
        this.movements = Objects.requireNonNull(movements);
        this.positions=Objects.requireNonNull(cache).positions;this.types=cache.types;
    }

    public static int slot(BlockPos pos) {
        long h = pos.pack() * -7046029254386353131L;
        long a = h ^ h >>> 32;
        return (int) (a ^ a >>> 16) & (SLOTS - 1);
    }

    /** Call on each block-state change observed by this owner-thread cache. */
    public void invalidate(BlockPos pos) {
        int i = slot(pos);
        if (positions[i] == pos.pack()) types[i] = NO_TYPE;
    }

    public Type raw(BlockPos pos) {
        int i = slot(pos);
        long k = pos.pack();
        if (positions[i] == k && types[i] != NO_TYPE) return TYPES[types[i]];
        Type next = states.type(level.state(pos));
        positions[i] = k;
        types[i] = (byte) next.ordinal();
        return next;
    }

    @Override public Type at(BlockPos pos) {
        Type here = raw(pos);
        if (here != Type.OPEN || pos.y() <= minY) return here;
        return switch (raw(pos.offset(0, -1, 0))) {
            case OPEN, WATER, LAVA, WALKABLE -> Type.OPEN;
            case FIRE -> Type.FIRE;
            case DAMAGING -> Type.DAMAGING;
            case STICKY -> Type.STICKY;
            case DAMAGE_CAUTIOUS -> Type.DAMAGE_CAUTIOUS;
            case POWDER_SNOW -> Type.ON_TOP_OF_POWDER_SNOW;
            case DROP_DOWN -> Type.ON_TOP_OF_DROP_DOWN;
            default -> around(pos, Type.WALKABLE);
        };
    }

    private Type around(BlockPos pos, Type otherwise) {
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            Type touched = switch (raw(pos.offset(dx, dy, dz))) {
                case DAMAGING -> Type.DAMAGING_IN_NEIGHBOR;
                case FIRE, LAVA -> Type.FIRE_IN_NEIGHBOR;
                case WATER -> Type.WATER_BORDER;
                case DAMAGE_CAUTIOUS -> Type.DAMAGE_CAUTIOUS;
                default -> null;
            };
            if (touched != null) return touched;
        }
        return otherwise;
    }

    @Override public double floor(BlockPos pos) {
        BlockPos below = pos.offset(0, -1, 0);
        List<Aabb> shapes = level.shape(below, level.state(below), movements);
        double top = shapes.isEmpty() ? 0 : Double.NEGATIVE_INFINITY;
        for (Aabb a : shapes) top = Math.max(top, a.maxY());
        return below.y() + top;
    }

    @Override public boolean collides(Aabb box) {
        int x0 = floorCoordinate(box.minX()) - 1, x1 = floorCoordinate(box.maxX()) + 1;
        int y0 = floorCoordinate(box.minY()) - 1, y1 = floorCoordinate(box.maxY()) + 1;
        int z0 = floorCoordinate(box.minZ()) - 1, z1 = floorCoordinate(box.maxZ()) + 1;
        for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            var pos = new BlockPos(x, y, z);
            for (Aabb a : level.shape(pos, level.state(pos), movements)) {
                if (ShapeCollision.meets(box, a.move(x, y, z))) return true;
            }
        }
        return false;
    }

    /** Private view for one mob's dimensions, terrain sensitivity and door/rail rules. */
    public WalkNodeEvaluator.Terrain forMob(Mob mob) {
        return new MobView(mob);
    }

    private final class MobView implements WalkNodeEvaluator.Terrain {
        private final Mob mob;
        private final int wide, tall;
        private final BlockPos origin;
        private final Map<Type, Float> costs;
        private MobView(Mob mob) {
            this.mob = mob;
            this.origin = new BlockPos(floorCoordinate(mob.start().x()), floorCoordinate(mob.start().y()), floorCoordinate(mob.start().z()));
            wide = floorCoordinate(mob.width() + 1F);
            tall = floorCoordinate(mob.height() + 1F);
            var resolved = new EnumMap<Type, Float>(Type.class);
            for (Type t : TYPES) resolved.put(t, t.defaultMalus());
            if (mob.amphibious()) {
                resolved.put(Type.WATER, 0F);
                resolved.put(Type.WALKABLE, 6F);
                resolved.put(Type.WATER_BORDER, 4F);
            }
            resolved.putAll(mob.pinnedMaluses());
            costs = Map.copyOf(resolved);
        }

        @Override public Type at(BlockPos pos) {
            int present = 0;
            Type here = typeAt(pos);
            for (int dx = 0; dx < wide; dx++) for (int dy = 0; dy < tall; dy++) for (int dz = 0; dz < wide; dz++) {
                Type t = dx == 0 && dy == 0 && dz == 0 ? here : typeAt(pos.offset(dx, dy, dz));
                if (t == Type.DOOR_WOOD_CLOSED && mob.opensDoors() && mob.passesDoors()) t = Type.WALKABLE_DOOR;
                else if (t == Type.DOOR_OPEN && !mob.passesDoors()) t = Type.BLOCKED;
                else if (t == Type.RAIL && typeAt(origin) != Type.RAIL && typeAt(origin.offset(0, -1, 0)) != Type.RAIL) t = Type.UNPASSABLE_RAIL;
                present |= 1 << t.ordinal();
            }
            if ((present & (present - 1)) == 0) return TYPES[Integer.numberOfTrailingZeros(present)];
            if (contains(present, Type.FENCE)) return Type.FENCE;
            if (contains(present, Type.UNPASSABLE_RAIL)) return Type.UNPASSABLE_RAIL;
            Type best = Type.BLOCKED;
            float worst = costs.get(best);
            for (Type t : TYPES) if (contains(present, t)) {
                float cost = costs.get(t);
                if (cost < 0) return t;
                if (cost >= worst) { worst = cost; best = t; }
            }
            if (wide > 1) {
                return costs.get(here) < worst && costs.get(Type.BIG_MOBS_CLOSE_TO_DANGER) < worst ? Type.BIG_MOBS_CLOSE_TO_DANGER : best;
            }
            return here == Type.OPEN && best != Type.OPEN && worst == 0 ? Type.OPEN : best;
        }

        private Type typeAt(BlockPos p) {
            if (mob.amphibious() && raw(p) == Type.WATER) {
                for (FlowingFluid.Direction d : FlowingFluid.Direction.values()) if (raw(d.move(p)) == Type.BLOCKED) return Type.WATER_BORDER;
                return Type.WATER;
            }
            return VanillaPathTerrain.this.at(p);
        }

        @Override public double floor(BlockPos pos) {
            return VanillaPathTerrain.this.floor(pos);
        }

        @Override public boolean collides(Aabb box) { return VanillaPathTerrain.this.collides(box); }
    }

    private static boolean contains(int mask, Type t) { return (mask & 1 << t.ordinal()) != 0; }
    private static int floorCoordinate(double d) { return (int) Math.floor(d); }
}

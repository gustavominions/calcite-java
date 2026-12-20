package calcite.world;

import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.game.ShapeCollision;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.zip.InflaterInputStream;

/**
 * Fluid-aware static terrain queries used by a spawn search. The caller supplies full,
 * owner-consistent chunks and nearby collidable entities. Does not request chunks or own
 * session state; {@code PlayerPlacement} owns those steps. Dynamic piston/lid overrides and
 * ceiling-dimension spawn-height selection are outside this terrain adapter.
 */
public final class SpawnTerrain {
    private static final double EPS = 1.0E-7;
    private static final int SHAPE = 0x1ff, TOP_FULL = 1 << 9, LARGE = 1 << 10;

    @FunctionalInterface public interface FullChunks {
        /** Null until a chunk is available for collision queries. */
        WorldChunk fullChunk(int chunkX, int chunkZ);
    }

    @FunctionalInterface public interface Entities {
        List<Aabb> collidable(Aabb area);
    }

    private final FullChunks chunks;
    private final Entities entities;
    private final CollisionTable collision;
    private final ChunkProperties properties = ChunkProperties.vanilla26_4_1();

    public SpawnTerrain(FullChunks chunks) {
        this(chunks, area -> List.of());
    }

    public SpawnTerrain(FullChunks chunks, Entities entities) {
        this.chunks = Objects.requireNonNull(chunks, "chunks");
        this.entities = Objects.requireNonNull(entities, "entities");
        this.collision = Vanilla.INSTANCE;
    }

    /** Static collision shape emptiness for stock terrain predicates. */
    static boolean collisionEmpty(int state) {
        return (Vanilla.INSTANCE.entries[state] & SHAPE) == 0;
    }

    /** No-ceiling respawn position; heightmaps and block states come from the same chunk. */
    public Optional<BlockPos> respawnPosition(int x, int z) {
        var chunk = chunks.fullChunk(x >> 4, z >> 4);
        if (chunk == null) return Optional.empty();
        int cx = x & 15, cz = z & 15;
        int top = chunk.height(WorldChunk.Heightmap.MOTION_BLOCKING, cx, cz) - 1;
        if (top < chunk.minY()) return Optional.empty();
        int surface = chunk.height(WorldChunk.Heightmap.WORLD_SURFACE, cx, cz) - 1;
        if (surface <= top && surface > chunk.height(WorldChunk.Heightmap.OCEAN_FLOOR, cx, cz) - 1) {
            return Optional.empty();
        }
        for (int y = top + 1; y >= chunk.minY(); y--) {
            int state = chunk.block(cx, y, cz);
            if (properties.fluid(state)) return Optional.empty();
            if ((collision.entries[state] & TOP_FULL) != 0) return Optional.of(new BlockPos(x, y + 1, z));
        }
        return Optional.empty();
    }

    public OptionalInt safeColumnY(int x, int z) {
        var candidate = respawnPosition(x, z);
        if (candidate.isEmpty()) return OptionalInt.empty();
        int y = candidate.get().y();
        return fits(x, y, z) ? OptionalInt.of(y) : OptionalInt.empty();
    }

    /** Player's 0.6f × 1.8f standing box, with liquids colliding as vanilla spawn does. */
    public boolean fits(int x, int y, int z) {
        double half = (double)(0.6F / 2.0F);
        double bx = x + 0.5, bz = z + 0.5;
        var body = new Aabb(bx - half, y, bz - half, bx + half, y + (double)1.8F, bz + half);
        if (!blockBoxFree(body)) return false;
        var query = body.inflate(EPS, EPS, EPS);
        for (Aabb entity : entities.collidable(query)) {
            if (entity.intersects(query)) return false;
        }
        return true;
    }

    /** Vanilla's fixed-height fallback: go upward to fit, then down while still fitting. */
    public int fixupHeight(int x, int y, int z, int minY, int maxYInclusive) {
        if (minY > maxYInclusive) throw new IllegalArgumentException("invalid world height");
        int at = y;
        while (!fits(x, at, z) && at < maxYInclusive) at++;
        at--;
        while (fits(x, at, z) && at > minY) at--;
        return at + 1;
    }

    private boolean blockBoxFree(Aabb body) {
        int x0 = floor(body.minX() - EPS) - 1, x1 = floor(body.maxX() + EPS) + 1;
        int y0 = floor(body.minY() - EPS) - 1, y1 = floor(body.maxY() + EPS) + 1;
        int z0 = floor(body.minZ() - EPS) - 1, z1 = floor(body.maxZ() + EPS) + 1;
        for (int z = z0; z <= z1; z++) {
            int zEdge = edge(z,z0,z1);
            for (int y = y0; y <= y1; y++) {
                int yzEdges = zEdge + edge(y,y0,y1);
                for (int x = x0; x <= x1; x++) {
                    int edges = yzEdges + edge(x,x0,x1);
                    if (edges >= 2) continue; // static shape, not a moving piston
                    WorldChunk chunk = chunks.fullChunk(x >> 4, z >> 4);
                    if (chunk == null) continue;
                    int state = chunk.block(x & 15, y, z & 15);
                    int entry = collision.entries[state];
                    if (edges == 1 && (entry & LARGE) == 0) continue;
                    int shape = entry & SHAPE;
                    if (shape == 0) continue;
                    if (shape == 1) {
                        // Vanilla compares the full-block case without shape joining epsilon.
                        if (body.intersects(new Aabb(x, y, z, x + 1.0, y + 1.0, z + 1.0))) return false;
                    } else {
                        for (Aabb box : collision.shapes.byId(shape).boxes()) {
                            if (ShapeCollision.meets(body, box.move(x, y, z))) return false;
                        }
                    }
                }
            }
        }
        return true;
    }
    private static int floor(double value) { return (int)Math.floor(value); }
    private static int edge(int value, int low, int high) { return value == low || value == high ? 1 : 0; }

    private record CollisionTable(MovementShapeCatalog shapes, int[] entries) {}
    private static final class Vanilla {
        static final CollisionTable INSTANCE = load();
        static CollisionTable load() {
            try (var resource = Objects.requireNonNull(SpawnTerrain.class.getResourceAsStream("spawn-collision-26.4.1.b64"),
                                                         "spawn collision data");
                 var in = new DataInputStream(new InflaterInputStream(Base64.getMimeDecoder().wrap(resource)))) {
                var shapes = MovementShapeCatalog.builtin();
                int magic = in.readInt(), count = in.readInt(), shapeCount = in.readUnsignedShort();
                if (magic != 0x43534331 || count != shapes.stateCount() || shapeCount != shapes.shapeCount()) {
                    throw new IOException("invalid spawn collision header");
                }
                int[] entries = new int[count];
                for (int i = 0; i < count; i++) {
                    int value = in.readUnsignedShort();
                    if ((value & ~0x7ff) != 0 || (value & SHAPE) >= shapeCount) {
                        throw new IOException("invalid spawn collision entry");
                    }
                    entries[i] = value;
                }
                if (in.read() != -1) throw new IOException("trailing spawn collision entries");
                return new CollisionTable(shapes, entries);
            } catch (IOException e) {
                throw new IllegalStateException("cannot read built-in spawn collision table", e);
            }
        }
    }
}

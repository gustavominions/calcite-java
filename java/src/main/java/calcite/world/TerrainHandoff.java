package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static calcite.world.WorldChunk.Heightmap.*;

/** Materializes generated blocks as ordinary sections, before lighting. */
public final class TerrainHandoff {
    private static final int WORLD_CHUNKS = 30_000_000 >> 4;
    private static final int AIR = 0;
    private static final int MAX_HORIZONTAL_PLAN_SECTIONS = 24;
    private static final int[] UNIFORM_BIOMES = new int[0];
    private TerrainHandoff() {}

    /** This is unlit terrain, not a saved or sendable full chunk. */
    public static final class Unlit {
        private final ChunkPos pos;
        private final WorldChunk column;
        private final List<RuntimePalette.DiskData> quarts;
        private final List<List<Integer>> post;

        private Unlit(ChunkPos pos, WorldChunk column, List<RuntimePalette.DiskData> quarts, List<List<Integer>> post) {
            this.pos = pos;
            this.column = column;
            this.quarts = List.copyOf(quarts);
            this.post = List.copyOf(post);
        }

        public ChunkPos position() { return pos; }
        public WorldChunk column() { return column; }
        public List<RuntimePalette.DiskData> noiseBiomes() { return quarts; }
        public List<List<Integer>> postProcessing() { return post; }
    }

    /**
     * Materializes a flat, pre-decoration column using the provided ordered block facts.
     * Non-motion-blocking layers stay deferred, as in the stock flat generator. The result
     * is unlit; this does not install custom states for lighting, persistence or network sends.
     */
    public static Unlit assembleFlat(ChunkPos center, NoiseTerrain.Level level, int[] layers, long seed,
                                     Map<ChunkPos, List<RuntimePalette>> neighborhood, ChunkProperties props) {
        Objects.requireNonNull(props);
        for (int i = 0; i < Math.min(level.height(), layers.length); i++) {
            if (layers[i] < 0 || layers[i] >= props.stateCount())
                throw new IllegalArgumentException("flat layer state outside block registry");
        }
        var flat = new FlatTerrain(level.minY(), level.height(), layers,
                state -> props.height(state, MOTION_BLOCKING.mask()),
                state -> props.height(state, OCEAN_FLOOR_WG.mask()),
                state -> props.height(state, WORLD_SURFACE_WG.mask()));
        return assemble(center, flat.filled(), seed, neighborhood, props, flat.hasWideStates());
    }

    /**
     * Accepts the actual nine quart chunks selected by the generation caller. It does not infer
     * missing neighbors, run a second stateful biome search, or publish the resulting column.
     */
    public static Unlit assemble(ChunkPos center, NoiseTerrain.Chunk terrain, long seed,
                                 Map<ChunkPos, List<RuntimePalette>> neighborhood) {
        return assemble(center, terrain, seed, neighborhood, ChunkProperties.vanilla26_4_1(), false);
    }

    private static Unlit assemble(ChunkPos center, NoiseTerrain.Chunk terrain, long seed,
                                  Map<ChunkPos, List<RuntimePalette>> neighborhood, ChunkProperties props,
                                  boolean wide) {
        Objects.requireNonNull(center);
        Objects.requireNonNull(terrain);
        Objects.requireNonNull(neighborhood);
        if (center.x() < -WORLD_CHUNKS + 1 || center.x() >= WORLD_CHUNKS - 1
                || center.z() < -WORLD_CHUNKS + 1 || center.z() >= WORLD_CHUNKS - 1)
            throw new IllegalArgumentException("terrain handoff requires an in-bounds neighborhood");
        var level = terrain.level();
        int sections = level.height() >> 4;
        if (neighborhood.size() != 9) throw new IllegalArgumentException("expected nine quart chunks");
        var ordered = new ArrayList<List<RuntimePalette>>(9);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var chunk = neighborhood.get(new ChunkPos(center.x() + dx, center.z() + dz));
            if (chunk == null || chunk.size() != sections) throw new IllegalArgumentException("missing or mismatched quart column");
            for (var section : chunk) {
                if (section == null || section.kind() != RuntimePalette.Kind.NOISE_BIOMES || section.registrySize() != props.biomeCount())
                    throw new IllegalArgumentException("invalid terrain noise biome palette");
            }
            ordered.add(List.copyOf(chunk));
        }

        int minY = level.minY(), lo = minY >> 2, hi = (level.topExclusive() >> 2) - 1;
        int minX = center.x() << 4, minZ = center.z() << 4;
        int[] horizontalIds=sections<=MAX_HORIZONTAL_PLAN_SECTIONS?verticalUniformIds(ordered):null;
        boolean uniform=horizontalIds==UNIFORM_BIOMES;
        var zoom=uniform?null:BiomeZoom.forSeed(seed);
        var horizontal=horizontalIds==null||uniform?null:zoom.new HorizontalColumn(minX,minZ,horizontalIds);
        BiomeZoom.QuartSource source=horizontalIds!=null?null:(qx,qy,qz)->{
            int cy=Math.clamp(qy,lo,hi);
            int col=((qz>>2)-center.z()+1)*3+(qx>>2)-center.x()+1;
            return ordered.get(col).get((cy-lo)>>2).get(qx&3,cy&3,qz&3);
        };
        var owner = new WorldChunk(minY, sections, props);
        var pending = new ArrayList<List<Integer>>(sections);
        for (int section = 0; section < sections; section++) {
            int y = minY + (section << 4);
            int sy = y >> 4;
            var blocks = generatedBlocks(terrain.section(sy), props.stateCount(), wide);

            // The original seeds the palette from the center chunk's first noise biome,
            // which can differ from the Voronoi biome at the section's first block.
            var biomes = new RuntimePalette(RuntimePalette.Kind.BIOMES, props.biomeCount(),
                    ordered.get(4).get(section).get(0));
            if(!uniform) {
                if(horizontal==null)zoom.fillSection(source,minX,y,minZ,biomes);
                else horizontal.fillSection(y,biomes);
            }
            owner.restoreSection(y, blocks, biomes);
            var marks = terrain.fluidUpdates(sy);
            for (int off : marks) if (off < 0 || off >= 4096) throw new IllegalArgumentException("invalid post-processing offset");
            pending.add(List.copyOf(marks));
        }

        int bits = Integer.SIZE - Integer.numberOfLeadingZeros(level.height());
        var surface = new BitStorage(bits, 256);
        var floor = new BitStorage(bits, 256);
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int i = (z << 4) | x;
            surface.set(i, terrain.worldSurface(x, z) - minY);
            floor.set(i, terrain.oceanFloor(x, z) - minY);
        }
        owner.setHeightWords(WORLD_SURFACE_WG, surface.words());
        owner.setHeightWords(OCEAN_FLOOR_WG, floor.words());
        owner.primeHeightmaps(Set.of(WORLD_SURFACE, OCEAN_FLOOR, MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES));
        return new Unlit(center, owner, ordered.get(4).stream().map(RuntimePalette::pack).toList(), pending);
    }

    /** Match the actual source rather than inferring uniformity from the preset name. */
    private static int[] verticalUniformIds(List<List<RuntimePalette>> ordered) {
        int first=-1;
        boolean uniform=true;
        for(int col=0;col<9;col++){
            var sections=ordered.get(col);
            int id=sections.getFirst().get(0);
            if(col==0)first=id;
            for(int i=0;i<sections.size();i++) {
                var palette=sections.get(i);
                if(palette.bits()!=0||palette.get(0)!=id)return null;
            }
            uniform&=id==first;
        }
        if(uniform)return UNIFORM_BIOMES;
        int[] ids=new int[9];
        for(int col=0;col<ids.length;col++)ids[col]=ordered.get(col).getFirst().get(0);
        return ids;
    }

    private static RuntimePalette generatedBlocks(PackedPalette raw, int registry, boolean wide) {
        if (!wide) return RuntimePalette.generatedBlocks(raw, registry);
        // to_chunk_wide uses Section.from. Its small palettes repack in first-cell order.
        var kind = RuntimePalette.Kind.BLOCK_STATES;
        int[] keys = raw.palette();
        if (keys.length == 1) return new RuntimePalette(kind, registry, keys[0]);
        if (keys.length <= 8) return RuntimePalette.unpack(kind, registry,
                new RuntimePalette.DiskData(keys, raw.words()));
        var palette = new RuntimePalette(kind, registry, AIR);
        for (int i = 0; i < raw.size(); i++) palette.set(i, raw.get(i));
        return palette;
    }
}

package calcite.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static calcite.world.WorldChunk.Heightmap.*;

/** Materializes generated blocks as ordinary sections, before lighting. */
public final class TerrainHandoff {
    private static final int WORLD_CHUNKS = 30_000_000 >> 4;
    private static final int AIR = 0;
    private TerrainHandoff() {}

    /** This is unlit terrain, not a saved or sendable full chunk. */
    public static final class Unlit {
        private final ChunkPos pos;
        private final WorldChunk column;
        private final List<RuntimePalette.DiskData> quarts;
        private final List<List<Integer>> post;
        private final ChunkProperties properties;
        private final UniformFlatGround uniformOwner;

        private Unlit(ChunkPos pos, WorldChunk column, List<RuntimePalette.DiskData> quarts, List<List<Integer>> post,ChunkProperties properties) {
            this(pos,column,quarts,post,properties,null);
        }

        private Unlit(ChunkPos pos,WorldChunk column,List<RuntimePalette.DiskData> quarts,List<List<Integer>> post,
                      ChunkProperties properties,UniformFlatGround uniformOwner){
            this.pos = pos;
            this.uniformOwner=uniformOwner;
            this.properties=properties;
            this.column = column;
            this.quarts = List.copyOf(quarts);
            this.post = List.copyOf(post);
        }

        /** Encode one generated section without inventing lighting, a full chunk status or a disk write. */
        public ChunkSectionNbt storageSection(int sectionY,GeneratedBlockRegistry registry,boolean keepNoiseBiomes) {
            requireRegistry(registry);
            var biomes=VanillaWorldRegistries.v26_4_1().biomes();
            var section=column.copySectionPalettes(ChunkSectionNbt.create(sectionY),registry.names(),biomes);
            if(!keepNoiseBiomes) return section;
            if(quarts.size()!=column.sectionCount())throw new IllegalArgumentException("light-only view has no retained quart grid");
            var quart=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),
                    quarts.get(sectionY-(column.minY()>>4)));
            return section.withPalette(RuntimePalette.Kind.NOISE_BIOMES,biomes,quart);
        }

        void requireRegistry(GeneratedBlockRegistry registry) {
            if(registry.properties()!=properties) throw new IllegalArgumentException("generated section registry differs");
        }

        UniformFlatGround uniformOwner(){return uniformOwner;}
        public ChunkPos position() { return pos; }
        public WorldChunk column() { return column; }
        public List<RuntimePalette.DiskData> noiseBiomes() { return quarts; }
        public List<List<Integer>> postProcessing() { return post; }
    }

    /** Materialize the private stock flat ground without repacking its live palette.
     * The retained quart/mark lists contain only immutable disk data and empty lists. */
    static Unlit uniformGround(ChunkPos pos,UniformFlatGround uniformOwner,WorldChunk prototype,List<RuntimePalette.DiskData> quarts,
                                List<List<Integer>> post){
        return new Unlit(pos,prototype.copyUniformGround(),quarts,post,ChunkProperties.vanilla26_4_1(),uniformOwner);
    }

    /** A physical already-decorated center or ordinary FULL light-only
     * neighbor. Decode existing block/biome containers, never regenerate or
     * invent missing input. Neighbor quart grids are not consumed by lighting. */
    static Unlit retainedForLighting(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,
                                      boolean center)throws java.io.IOException{
        if(!center&&(!SavedTerrainColumns.full(doc)||!new calcite.wire.NbtCodec.ByteTag((byte)1)
                .equals(doc.tag().children().get("isLightOn"))))throw new java.io.IOException("retained light needs a lit FULL neighbor");
        return decodeRetainedForLighting(doc,dim,center);
    }

    /** The independently proved positive center owns the exact packed
     * rows outside the private lighting projection. Strip them only from
     * that projection, never from the source or the resulting FULL save. */
    static Unlit retainedStructuredCenterForLighting(ChunkNbtDocument source,SavedChunkFeed.Dimension dim)throws java.io.IOException{
        var fields=new LinkedHashMap<>(source.tag().children());
        var rows=fields.get("block_entities");
        if(rows instanceof calcite.wire.NbtCodec.ListTag list&&!list.elements().isEmpty()){
            if(SavedPendingBlockEntity.retainedPackedRows(source,dim,false).isEmpty())
                throw new java.io.IOException("retained light has unsupported packed rows");
            fields.remove("block_entities");
        }
        return decodeRetainedForLighting(source.withTag(new calcite.wire.NbtCodec.CompoundTag(fields)),dim,true);
    }

    private static Unlit decodeRetainedForLighting(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim,
                                                   boolean center)throws java.io.IOException{
        for(var key:List.of("block_entities","entities")){
            var tag=doc.tag().children().get(key);
            if(tag!=null&&!(tag instanceof calcite.wire.NbtCodec.ListTag rows&&rows.elements().isEmpty()))
                throw new java.io.IOException("retained light requires entity-free columns");
        }
        var reg=VanillaWorldRegistries.v26_4_1();
        var seen=new java.util.HashSet<Integer>();
        var quarts=new ArrayList<RuntimePalette.DiskData>();
        for(var section:doc.sections()){
            int y=section.y();
            if(!seen.add(y)||y<dim.minSection()-1||y>dim.minSection()+dim.sections())
                throw new java.io.IOException("invalid retained light section");
        }
        for(int y=dim.minSection();y<dim.minSection()+dim.sections();y++){
            var section=doc.section(y).orElseThrow(()->new java.io.IOException("missing retained light terrain"));
            if(section.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).isEmpty()
                    ||section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).isEmpty())
                throw new java.io.IOException("missing retained light palette");
            if(center)quarts.add(section.palette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes())
                    .orElseThrow(()->new java.io.IOException("missing retained center quart")).pack());
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        if(center)fields.put("status",new calcite.wire.NbtCodec.StringTag("minecraft:full"));
        var retained=SavedChunkFeed.decodeStockForLighting(doc.withTag(new calcite.wire.NbtCodec.CompoundTag(fields)),dim);
        if(!retained.entityPositions().isEmpty())throw new java.io.IOException("retained light requires entity-free columns");
        var post=center?SavedPostProcessing.offsets(doc,dim.minY(),dim.sections()):List.<List<Integer>>of();
        return new Unlit(doc.position(),retained.world(),quarts,post,ChunkProperties.vanilla26_4_1());
    }

    /** Native Saved.Full includes LIGHT/SPAWN; Saved.Decorated includes
     * FEATURES/INITIALIZE_LIGHT. Their shape-proved final palettes form a
     * private light input, never a persisted or player-visible FULL document.
     * Do not synthesize quart data or a light-on flag for an unlit neighbor. */
    static Unlit retainedDependencyForLighting(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim)throws java.io.IOException{
        if(!LegacyProtoCompletion.retainedLightingDependency(doc,dim))
            throw new java.io.IOException("nonterminal retained lighting dependency");
        return decodePrivateTerminal(doc,dim);
    }

    /** Called only by the positive stock start owner after its independent
     * physical start/ref proof; never enables a foreign saved structure. */
    static Unlit retainedStructuredTerminalForLighting(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim)throws java.io.IOException{
        if(!LegacyProtoCompletion.structuredTerminalLightingDependency(doc,dim))
            throw new java.io.IOException("nonterminal structured lighting dependency");
        return decodePrivateTerminal(doc,dim);
    }

    private static Unlit decodePrivateTerminal(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim)throws java.io.IOException{
        var projected=new LinkedHashMap<>(doc.tag().children());
        projected.put("status",new calcite.wire.NbtCodec.StringTag("minecraft:full"));projected.remove("retrogen");
        return decodeRetainedForLighting(doc.withTag(new calcite.wire.NbtCodec.CompoundTag(projected)),dim,false);
    }

    /**
     * Materializes a flat, pre-decoration column using the provided ordered block facts.
     * Non-motion-blocking layers stay deferred, as in the stock flat generator. The result
     * is unlit; this does not install custom states for lighting, persistence or network sends.
     */
    public static Unlit assembleFlat(ChunkPos center, NoiseTerrain.Level level, int[] layers, long seed,
                                     Map<ChunkPos, List<RuntimePalette>> neighborhood, ChunkProperties props) {
        return assemble(center,FlatTerrain.registeredColumn(level,layers,props),seed,neighborhood);
    }

    /**
     * Accepts the actual nine quart chunks selected by the generation caller. It does not infer
     * missing neighbors, run a second stateful biome search, or publish the resulting column.
     */
    public static Unlit assemble(ChunkPos center, NoiseTerrain.Chunk terrain, long seed,
                                 Map<ChunkPos, List<RuntimePalette>> neighborhood) {
        return assemble(center, terrain, seed, neighborhood, terrain.properties, terrain.wide);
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

        var zoom = BiomeZoom.forSeed(seed);
        int minY = level.minY(), lo = minY >> 2, hi = (level.topExclusive() >> 2) - 1;
        int minX = center.x() << 4, minZ = center.z() << 4;
        BiomeZoom.QuartSource source = (qx, qy, qz) -> {
            int cy = Math.clamp(qy, lo, hi);
            int col = ((qz >> 2) - center.z() + 1) * 3 + (qx >> 2) - center.x() + 1;
            return ordered.get(col).get((cy - lo) >> 2).get(qx & 3, cy & 3, qz & 3);
        };
        var owner = new WorldChunk(minY, sections, props);
        var pending = new ArrayList<List<Integer>>(sections);
        int[] halo=new int[216],uniformCells=new int[125];
        for (int section = 0; section < sections; section++) {
            int y = minY + (section << 4);
            int sy = y >> 4;
            var blocks = generatedBlocks(terrain.section(sy), props.stateCount(), wide);

            // The original seeds the palette from the center chunk's first noise biome,
            // which can differ from the Voronoi biome at the section's first block.
            var biomes = new RuntimePalette(RuntimePalette.Kind.BIOMES, props.biomeCount(),
                    ordered.get(4).get(section).get(0));
            // Native section_uniform and is_uniform_cell: equal corner IDs do not
            // require a Voronoi distance calculation. Keep the native palette seed.
            int uniform=uniformBiomeCells(source,(minX>>2)-1,(y>>2)-1,(minZ>>2)-1,halo,uniformCells);
            if(uniform==0) fillBiomes(biomes,zoom,source,minX,y,minZ);
            else if(uniform<125) fillMixedBiomes(biomes,zoom,source,minX,y,minZ,uniformCells);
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
        return new Unlit(center, owner, ordered.get(4).stream().map(RuntimePalette::pack).toList(), pending,props);
    }

    private static int uniformBiomeCells(BiomeZoom.QuartSource source,int qx,int qy,int qz,
                                             int[] halo,int[] cells) {
        int first=source.biome(qx,qy,qz);
        boolean uniform=true;
        for(int y=0;y<6;y++)for(int z=0;z<6;z++)for(int x=0;x<6;x++){
            int value=source.biome(qx+x,qy+y,qz+z);
            halo[(y*6+z)*6+x]=value;
            if(value!=first)uniform=false;
        }
        if(uniform)return 125;
        int count=0;
        for(int y=0;y<5;y++)for(int z=0;z<5;z++)for(int x=0;x<5;x++){
            int i=(y*6+z)*6+x, value=halo[i];
            cells[(y*5+z)*5+x]=halo[i+1]==value&&halo[i+6]==value&&halo[i+7]==value
                    &&halo[i+36]==value&&halo[i+37]==value&&halo[i+42]==value&&halo[i+43]==value?value:-1;
            if(cells[(y*5+z)*5+x]>=0)count++;
        }
        return count;
    }

    private static void fillBiomes(RuntimePalette biomes,BiomeZoom zoom,BiomeZoom.QuartSource source,
                                   int minX,int y,int minZ){
        for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            biomes.set(x,dy,z,zoom.biome(source,minX+x,y+dy,minZ+z));
    }

    private static void fillMixedBiomes(RuntimePalette biomes,BiomeZoom zoom,BiomeZoom.QuartSource source,
                                        int minX,int y,int minZ,int[] cells){
        for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int biome=cells[(((dy+2)>>2)*5+((z+2)>>2))*5+((x+2)>>2)];
            biomes.set(x,dy,z,biome>=0?biome:zoom.biome(source,minX+x,y+dy,minZ+z));
        }
    }

    private static RuntimePalette generatedBlocks(PackedPalette raw, int registry, boolean wide) {
        var kind = RuntimePalette.Kind.BLOCK_STATES;
        int[] keys = raw.palette();
        if (keys.length == 1) return new RuntimePalette(kind, registry, keys[0]);
        if (wide) {
            // to_chunk_wide uses Section.from. Its small palettes repack in first-cell order.
            if (keys.length <= 8) return RuntimePalette.unpack(kind, registry,
                    new RuntimePalette.DiskData(keys, raw.words()));
            var palette = new RuntimePalette(kind, registry, AIR);
            for (int i = 0; i < raw.size(); i++) palette.set(i, raw.get(i));
            return palette;
        }

        // The generator keeps air at index zero even when a mixed section contains no air.
        var indices = new LinkedHashMap<Integer, Integer>();
        indices.put(AIR, 0);
        for (int key : keys) indices.putIfAbsent(key, indices.size());
        int width = Math.max(4, Integer.SIZE - Integer.numberOfLeadingZeros(indices.size() - 1));
        var packed = new BitStorage(width, raw.size());
        for (int i = 0; i < raw.size(); i++) packed.set(i, indices.get(raw.get(i)));
        int[] palette = indices.keySet().stream().mapToInt(Integer::intValue).toArray();
        return RuntimePalette.unpack(kind, registry, new RuntimePalette.DiskData(palette, packed.words()));
    }
}

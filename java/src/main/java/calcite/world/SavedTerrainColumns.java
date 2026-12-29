package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Read-only terrain and quart biomes from a saved chunk for a generation neighborhood. */
final class SavedTerrainColumns {
    private static final int AIR=SurfaceAssets.state("minecraft:air");
    private SavedTerrainColumns() {}

    static boolean full(ChunkNbtDocument document) {
        String status=document.status().orElse("");
        return status.equals("minecraft:full")||status.equals("full");
    }

    static int[] blocks(ChunkNbtDocument document,NoiseTerrain.Level level) {
        return blocks(document,level,GeneratedBlockRegistry.stock().names());
    }

    private static int[] blocks(ChunkNbtDocument document,NoiseTerrain.Level level,ChunkSectionNbt.Registry registry) {
        int[] blocks=new int[256*level.height()];
        Arrays.fill(blocks,AIR);
        var seen=new BitSet(256);
        for(var section:document.sections()) {
            int relative=section.y()-(level.minY()>>4);
            if(relative<0||relative>=level.height()/16) continue;
            if(seen.get(relative)) throw new IllegalArgumentException("duplicate saved chunk section");
            seen.set(relative);
            var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,registry);
            if(palette.isPresent()) for(int i=0;i<4096;i++) blocks[(relative<<12)|i]=palette.get().get(i);
        }
        return blocks;
    }

    static NoiseTerrain.Chunk terrain(ChunkNbtDocument document,NoiseTerrain.Level level) {
        return terrain(document,level,GeneratedBlockRegistry.stock());
    }

    static NoiseTerrain.Chunk terrain(ChunkNbtDocument document,NoiseTerrain.Level level,GeneratedBlockRegistry registry) {
        var props=registry.properties();
        int[] blocks=blocks(document,level,registry.names()),floor=new int[256],surface=new int[256];
        Arrays.fill(floor,level.minY()); Arrays.fill(surface,level.minY());
        for(int c=0;c<256;c++) for(int y=level.topExclusive()-1;y>=level.minY();y--) {
            int state=blocks[((y-level.minY())<<8)|c];
            if(surface[c]==level.minY()&&props.height(state,WorldChunk.Heightmap.WORLD_SURFACE.mask())) surface[c]=y+1;
            if(floor[c]==level.minY()&&props.height(state,WorldChunk.Heightmap.OCEAN_FLOOR.mask())) floor[c]=y+1;
            if(surface[c]!=level.minY()&&floor[c]!=level.minY()) break;
        }
        var marks=new ArrayList<List<Integer>>();
        for(int i=0;i<level.height()/16;i++) marks.add(List.of());
        boolean wide=false;
        if(props.stateCount()>65536) for(int state:blocks) if(state>0xffff) { wide=true; break; }
        return new NoiseTerrain.Chunk(level,blocks,floor,surface,List.copyOf(marks),props,wide);
    }

    static List<RuntimePalette> quarts(ChunkNbtDocument document,NoiseTerrain.Level level) {
        return quarts(document,level,false);
    }

    /** Native old_chunk_of ignores a section's biome payload when that
     * same section has no saved block container. Ordinary biome-only
     * proto reads elsewhere retain their established separate behavior. */
    static List<RuntimePalette> quarts(ChunkNbtDocument document,NoiseTerrain.Level level,boolean requireBlocks) {
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        int plains=registry.decode(new StringTag("minecraft:plains"));
        var out=new ArrayList<RuntimePalette>();
        for(int i=0;i<level.height()/16;i++)
            out.add(new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),plains));
        var seen=new BitSet(256);
        for(var section:document.sections()) {
            int i=section.y()-(level.minY()>>4);
            if(i<0||i>=out.size()) continue;
            if(seen.get(i)) throw new IllegalArgumentException("duplicate saved chunk section");
            seen.set(i);
            if(requireBlocks&&!section.tag().children().containsKey("block_states"))continue;
            var noise=section.palette(RuntimePalette.Kind.NOISE_BIOMES,registry);
            if(noise.isPresent()) { out.set(i,noise.get()); continue; }
            var blocks=section.palette(RuntimePalette.Kind.BIOMES,registry);
            if(blocks.isPresent()) for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++)
                out.get(i).set(x,y,z,blocks.get().get(x*4+2,y*4+2,z*4+2));
        }
        return List.copyOf(out);
    }
}

package calcite.world;

import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import calcite.wire.NbtCodec.*;
import java.nio.file.Files;

public final class LegacyAquiferTest {
    private static final long SEED=7691288805808601729L;
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);

    public static void main(String[] args)throws Exception {
        // Replays the exact legacy RandomState cave and pool from native #1642.
        var terrain=new NoiseTerrain("overworld",SEED,true);
        var cave=terrain.chunk(1263,1260,LEVEL);
        check(cave,new int[][]{{6,23,0},{7,23,0},{6,24,0},{7,24,0}},FeatureRegion.AIR);
        var pool=terrain.chunk(1256,1257,LEVEL);
        int water=SurfaceAssets.state("minecraft:water");
        check(pool,new int[][]{{7,-1,0},{6,0,0},{7,0,0}},water);
        // Compare the same aquifer points through column-only generation.
        for(int[] p:new int[][]{{6,23,0},{7,23,0},{6,24,0},{7,24,0}})
            if(terrain.column(1263*16+p[0],1260*16+p[2],LEVEL).state(p[1])!=FeatureRegion.AIR)
                throw new AssertionError("cave column aquifer differs");
        for(int[] p:new int[][]{{7,-1,0},{6,0,0},{7,0,0}})
            if(terrain.column(1256*16+p[0],1257*16+p[2],LEVEL).state(p[1])!=water)
                throw new AssertionError("pool column aquifer differs");

        // Save the result as a native Anvil column; do not claim that lighting ran.
        var at=new ChunkPos(1256,1257);
        var allQuarts=new HashMap<ChunkPos,List<RuntimePalette>>();
        int biomes=VanillaWorldRegistries.v26_4_1().biomes().size();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)allQuarts.put(new ChunkPos(at.x()+x,at.z()+z),
                Collections.nCopies(LEVEL.height()/16,new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes,0)));
        var generated=TerrainHandoff.assemble(at,pool,SEED,allQuarts);
        var doc=ChunkNbtDocument.createFull(at,LEVEL.minY()>>4);
        var fields=new HashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:noise"));
        doc=doc.withTag(new CompoundTag(fields));
        for(int y=LEVEL.minY()>>4;y<LEVEL.topExclusive()>>4;y++)
            doc=doc.withSection(generated.storageSection(y,GeneratedBlockRegistry.stock(),true));
        var dir=Files.createTempDirectory("legacy-aquifer");
        try {
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){
                var saved=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                for(var xyz:new int[][]{{7,-1,0},{6,0,0},{7,0,0}}){
                    var states=saved.section(xyz[1]>>4).orElseThrow()
                            .palette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates()).orElseThrow();
                    if(states.get(xyz[0],xyz[1]&15,xyz[2])!=water)throw new AssertionError("saved pool differs");
                }
            }
        }finally{
            try(var files=Files.list(dir)){for(var file:files.toList())Files.delete(file);}
            Files.delete(dir);
        }
        System.out.println("legacy aquifer: seven exact native blocks, independent columns and durable Anvil palette roundtrip");
    }

    private static void check(NoiseTerrain.Chunk chunk,int[][] positions,int expected){
        for(int[] p:positions){
            int actual=chunk.state(p[0],p[1],p[2]);
            if(actual!=expected)throw new AssertionError(java.util.Arrays.toString(p)+" state "+actual+" != "+expected);
        }
    }
}

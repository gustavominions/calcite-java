package calcite.world;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Real stock End inputs; repeated assembly without timing generation, framing or hash validation. */
public final class EndBiomeHandoffBench {
    private static volatile TerrainHandoff.Unlit[] retained;
    private record Input(ChunkPos center,NoiseTerrain.Chunk terrain,Map<ChunkPos,List<RuntimePalette>> quarts){}
    public static void main(String[] args) throws Exception {
        long seed=Long.parseLong(args[0]);
        var level=new NoiseTerrain.Level(0,256);
        var model=new NoiseTerrain("minecraft:end",seed);
        var climate=ClimateBiomeSource.read(Map.of("type","minecraft:the_end")).resolver(new ClimateRouter("minecraft:end",seed));
        var centers=List.of(new ChunkPos(0,0),new ChunkPos(-14,8),new ChunkPos(64,-1),new ChunkPos(65,0),
                new ChunkPos(66,1),new ChunkPos(67,2),new ChunkPos(68,3),new ChunkPos(-68,-1));
        var inputs=new ArrayList<Input>();
        int mixed=0;
        for(var center:centers){
            var map=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            for(var at:FeatureDependencyPlan.window(center,1))map.put(at,climate.quartPalettes(at,level.minY(),level.height()));
            if(map.values().stream().map(v->v.getFirst().get(0)).distinct().count()>1)mixed++;
            inputs.add(new Input(center,model.chunk(center.x(),center.z(),level),map));
        }
        System.err.println(seed+": "+mixed+" mixed of "+centers.size());
        var digest=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(Long.BYTES);
        for(int r=0;r<32;r++){
            var result=new TerrainHandoff.Unlit[24];
            long start=System.nanoTime();
            for(int i=0;i<result.length;i++){
                var input=inputs.get(i%inputs.size());
                result[i]=TerrainHandoff.assemble(input.center,input.terrain,seed,input.quarts);
            }
            long elapsed=System.nanoTime()-start;
            retained=result;
            if(r>=14)System.out.println(elapsed/(result.length*1000.0));
            for(int i=0;i<inputs.size();i++){
                var chunk=result[i];
                digest.update(chunk.column().writePacketSections());
                for(var kind:WorldChunk.Heightmap.values())
                    for(long w:chunk.column().heightWords(kind))digest.update(bytes.putLong(0,w).array());
                for(var p:chunk.noiseBiomes()){
                    for(int id:p.palette())digest.update(bytes.putLong(0,id).array());
                    if(p.data()!=null)for(long w:p.data())digest.update(bytes.putLong(0,w).array());
                }
            }
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}

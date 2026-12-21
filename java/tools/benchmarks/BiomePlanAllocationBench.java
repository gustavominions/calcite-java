package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Allocation on the assembling thread; fixtures, output slots and validation are outside timing. */
public final class BiomePlanAllocationBench {
    private static volatile TerrainHandoff.Unlit[] retained;
    private record Input(ChunkPos center,NoiseTerrain.Chunk ground,Map<ChunkPos,List<RuntimePalette>> quarts) {}

    public static void main(String[] args) throws Exception {
        String mode=args[0];
        long seed=Long.parseLong(args[1]);
        boolean invalid=mode.equals("invalid");
        var level=new NoiseTerrain.Level(0,256);
        var model=new NoiseTerrain("minecraft:end",seed);
        var climate=ClimateBiomeSource.read(Map.of("type","minecraft:the_end")).resolver(new ClimateRouter("minecraft:end",seed));
        var centers=List.of(new ChunkPos(0,0),new ChunkPos(-14,8),new ChunkPos(64,-1),new ChunkPos(65,0),
                new ChunkPos(66,1),new ChunkPos(67,2),new ChunkPos(68,3),new ChunkPos(-68,-1));
        var inputs=new ArrayList<Input>();
        for(var center:centers) {
            var quarts=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            var neighbors=FeatureDependencyPlan.window(center,1);
            for(var at:neighbors)quarts.put(at,climate.quartPalettes(at,level.minY(),level.height()));
            boolean mixed=quarts.values().stream().map(v->v.getFirst().get(0)).distinct().count()>1;
            if(mode.equals("mixed")&&!mixed||mode.equals("uniform")&&mixed)continue;
            if(mode.equals("height")||mode.equals("storage")||invalid){
                // Last neighbor, last section: the horizontal guard cannot succeed
                // by only inspecting the center or the first part of the column.
                var at=neighbors.getLast();
                var list=new ArrayList<>(quarts.get(at));
                int last=list.size()-1,id=list.get(last).get(0),registry=list.get(last).registrySize();
                if(mode.equals("height"))
                    list.set(last,new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry,(id+1)%registry));
                if(mode.equals("storage")){
                    var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry,id);
                    palette.set(0,(id+1)%registry);
                    list.set(last,palette);
                }
                if(invalid)list.set(last,new RuntimePalette(RuntimePalette.Kind.BIOMES,registry,id));
                quarts.put(at,List.copyOf(list));
            }
            inputs.add(new Input(center,model.chunk(center.x(),center.z(),level),quarts));
        }
        if(inputs.isEmpty())throw new IllegalArgumentException("no profiles for that seed");
        var meter=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!meter.isThreadAllocatedMemorySupported()||!meter.isCurrentThreadCpuTimeSupported())
            throw new IllegalStateException("thread allocation/CPU accounting unavailable");
        meter.setThreadAllocatedMemoryEnabled(true);
        meter.setThreadCpuTimeEnabled(true);
        var digest=MessageDigest.getInstance("SHA-256");
        var buffer=ByteBuffer.allocate(Long.BYTES);
        int passes=48;
        for(int r=0;r<34;r++){
            var out=new TerrainHandoff.Unlit[passes];
            int errors=0;
            long before=meter.getCurrentThreadAllocatedBytes(),beforeCpu=meter.getCurrentThreadCpuTime(),t=System.nanoTime();
            for(int i=0;i<passes;i++){
                var input=inputs.get(i%inputs.size());
                try{
                    out[i]=TerrainHandoff.assemble(input.center,input.ground,seed,input.quarts);
                    if(invalid)throw new AssertionError("invalid quart accepted");
                }catch(IllegalArgumentException e){
                    if(!invalid||!e.getMessage().equals("invalid terrain noise biome palette"))throw e;
                    errors++;
                }
            }
            long elapsed=System.nanoTime()-t,cpu=meter.getCurrentThreadCpuTime()-beforeCpu;
            long allocated=meter.getCurrentThreadAllocatedBytes()-before;
            retained=out;
            if(r%4==0){
                if(invalid)digest.update(("refused:"+errors).getBytes(StandardCharsets.US_ASCII));
                else for(int i=0;i<inputs.size();i++){
                    var result=out[i];
                    digest.update(result.column().writePacketSections());
                    for(var kind:WorldChunk.Heightmap.values())
                        for(long v:result.column().heightWords(kind))digest.update(buffer.putLong(0,v).array());
                    for(var p:result.noiseBiomes()){
                        for(int id:p.palette())digest.update(buffer.putLong(0,id).array());
                        var data=p.data();
                        if(data!=null)for(long v:data)digest.update(buffer.putLong(0,v).array());
                    }
                }
            }
            if(r>=14)System.out.println(elapsed/(passes*1000.0)+","+cpu/(passes*1000.0)+","+allocated/(double)passes);
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}

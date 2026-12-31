package calcite.world;

import calcite.wire.NbtCodec;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Java-vs-Java actual stock reference-window start owner, same world/rows.
 * Run each fresh JVM with identical CPU affinity, no profiler. */
public final class BenchmarkStockBlockSpread {
    static final List<ChunkPos> CENTERS=List.of(new ChunkPos(19,30),new ChunkPos(20,30),new ChunkPos(19,31));
    static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    record Result(long wall,long cpu,long allocations,String sha){}
    static StructureStarts owner(SurfaceAssets surfaces,StructureAssets assets,JigsawPools pools,boolean block){
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:nether_wastes"));
        var p=new StructurePlacements(assets,"minecraft:nether",42,source);
        var s=new StructureStarts(surfaces,assets,p,42,"minecraft:nether",new NoiseTerrain.Level(0,256),source,pools);
        return block?s.withNativeBlockSpreads():s;
    }
    static Result run(SurfaceAssets surfaces,StructureAssets assets,JigsawPools pools,boolean block)throws Exception{
        var s=owner(surfaces,assets,pools,block);var refs=new ArrayList<calcite.wire.NbtCodec.CompoundTag>();
        long tid=Thread.currentThread().threadId(),alloc=CPU.getThreadAllocatedBytes(tid),cpu=CPU.getCurrentThreadCpuTime(),wall=System.nanoTime();
        for(var at:CENTERS)refs.add(new StructureReferences(assets,s,at.x(),at.z()).saved());
        wall=System.nanoTime()-wall;cpu=CPU.getCurrentThreadCpuTime()-cpu;alloc=CPU.getThreadAllocatedBytes(tid)-alloc;
        var sha=MessageDigest.getInstance("SHA-256");
        for(var saved:refs)sha.update(NbtCodec.writeNetwork(saved));
        var seen=new HashSet<ChunkPos>();
        for(var p:CENTERS)for(int z=p.z()-8;z<=p.z()+8;z++)for(int x=p.x()-8;x<=p.x()+8;x++)if(seen.add(new ChunkPos(x,z)))
            sha.update(s.serialized(x,z));
        return new Result(wall,cpu,alloc,HexFormat.of().formatHex(sha.digest()));
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[0]);
        var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var assets=StructureAssets.open(dir.resolve("structures.json.gz"),bundle);
        var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));var pools=JigsawPools.openStock(bundle);
        String expected=null;
        for(int i=0;i<4;i++){
            var r=run(surfaces,assets,pools,(i&1)!=0);
            if(expected==null)expected=r.sha();if(!expected.equals(r.sha()))throw new AssertionError("warm full source receipt changed");
        }
        System.out.println("index\tlane\twall_ns\tcpu_ns\tallocated_bytes\tsha256");
        String order="ABBAABBA";
        for(int i=0;i<order.length();i++){
            var r=run(surfaces,assets,pools,order.charAt(i)=='B');
            if(!expected.equals(r.sha()))throw new AssertionError("full source receipt changed");
            System.out.printf("%d\t%c\t%d\t%d\t%d\t%s%n",i,order.charAt(i),r.wall(),r.cpu(),r.allocations(),r.sha());
        }
    }
}

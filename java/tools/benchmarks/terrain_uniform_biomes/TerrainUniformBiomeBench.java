package calcite.world;
import java.util.*;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;
import calcite.wire.NbtCodec;
public final class TerrainUniformBiomeBench {
    static Map<ChunkPos,List<RuntimePalette>> neighborhood(ChunkPos center,int sections,int mode){
        var props=ChunkProperties.vanilla26_4_1();
        var result=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        var rnd=new Random(42);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var list=new ArrayList<RuntimePalette>();
            for(int i=0;i<sections;i++){
                var p=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
                if(mode==1&&dx==-1&&dz==-1&&i==0)p.set(63,0);
                if(mode==2)for(int q=0;q<64;q++)p.set(q,rnd.nextInt(3));
                list.add(p);
            }
            result.put(new ChunkPos(center.x()+dx,center.z()+dz),list);
        }
        return result;
    }
    static long run(ChunkPos center,NoiseTerrain.Chunk terrain,Map<ChunkPos,List<RuntimePalette>> neighbors,MessageDigest digest)throws Exception{
        var stage=TerrainHandoff.assemble(center,terrain,42,neighbors);
        byte[] bytes=stage.column().writeBiomeSections();
        if(digest!=null){
            digest.update(bytes);
            for(int y=terrain.level().minY()>>4;y<terrain.level().topExclusive()>>4;y++)
                digest.update(NbtCodec.writeNamed(new NbtCodec.Named("",stage.storageSection(y,GeneratedBlockRegistry.stock(),true).tag())));
            digest.update(stage.column().writeSections());
        }
        long h=0xcbf29ce484222325L;for(byte b:bytes)h=(h^b)*0x100000001b3L;
        return h;
    }
    public static void main(String[] args)throws Exception{
        var center=new ChunkPos(-2,3);var level=new NoiseTerrain.Level(-16,64);
        var terrain=new NoiseTerrain("overworld",42L).chunk(center.x(),center.z(),level);
        var md=MessageDigest.getInstance("SHA-256");
        for(int mode=0;mode<3;mode++)run(center,terrain,neighborhood(center,4,mode),md);
        System.out.println("exact="+HexFormat.of().formatHex(md.digest()));
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
        for(int mode=0;mode<3;mode++){
            var neighbors=neighborhood(center,4,mode);long h=1;
            for(int i=0;i<8;i++)h=(h^run(center,terrain,neighbors,null))*0x100000001b3L;
            long[] times=new long[7],alloc=new long[7];
            for(int i=0;i<7;i++){
                long t=System.nanoTime(),before=bean.getThreadAllocatedBytes(tid);
                for(int j=0;j<8;j++)h=(h^run(center,terrain,neighbors,null))*0x100000001b3L;
                alloc[i]=(bean.getThreadAllocatedBytes(tid)-before)/8;times[i]=(System.nanoTime()-t)/8;
            }
            Arrays.sort(times);Arrays.sort(alloc);
            System.out.println("mode="+mode+" median_ns="+times[3]+" median_alloc="+alloc[3]+" checksum="+Long.toUnsignedString(h));
        }
    }
}

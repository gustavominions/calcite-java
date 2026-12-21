package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;
import com.sun.management.ThreadMXBean;

/** Timed path: durable write, close, independently reopen, inflate, and validate every byte. */
public final class DurableChunkIoBench {
    private static final ThreadMXBean MEM = (ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static byte[] fixture(int x, int epoch) throws Exception {
        var sections = new ArrayList<Tag>();
        for (int sy=-4; sy<20; sy++) {
            var section = new LinkedHashMap<String,Tag>();
            section.put("Y",new ByteTag((byte)sy));
            var palette = new LinkedHashMap<String,Tag>();
            palette.put("palette",new ListTag(10,List.of(new CompoundTag(Map.of("Name",new StringTag("minecraft:stone"))),
                    new CompoundTag(Map.of("Name",new StringTag("minecraft:air"))))));
            var blocks=new long[256];
            for(int i=0;i<blocks.length;i++) if(i%13<4) blocks[i]=0x1111111111111111L>>>((x+sy+i)&15)*4;
            palette.put("data",new LongArrayTag(blocks));
            section.put("block_states",new CompoundTag(palette));
            section.put("biomes",new CompoundTag(Map.of("palette",new ListTag(8,List.of(new StringTag("minecraft:plains"))))));
            var light=new byte[2048];
            if(sy<14) new Random(sy+34345L).nextBytes(light);
            section.put("BlockLight",new ByteArrayTag(light));
            section.put("SkyLight",new ByteArrayTag(new byte[2048]));
            sections.add(new CompoundTag(section));
        }
        var root = new LinkedHashMap<String,Tag>();
        root.put("xPos",new IntTag(x)); root.put("zPos",new IntTag(0)); root.put("LastUpdate",new LongTag(epoch));
        root.put("sections",new ListTag(10,sections));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(root)));
    }
    public static void main(String[] args)throws Exception {
        var codec=AnvilCompression.valueOf(args[0]);
        var dir=Files.createTempDirectory(Path.of(args[1]),"calcite-io-bench-");
        int chunks=8;
        byte[][][] payload=new byte[2][chunks][];
        for(int e=0;e<2;e++)for(int x=0;x<chunks;x++)payload[e][x]=fixture(x,e);
        var positions=new ArrayList<ChunkPos>();
        for(int x=0;x<chunks;x++)positions.add(new ChunkPos(x,0));
        var digest=MessageDigest.getInstance("SHA-256");
        try {
            for(int round=0;round<30;round++){
                int epoch=round&1;
                long start=System.nanoTime();
                long allocated=MEM.getCurrentThreadAllocatedBytes(), cpu=MEM.getCurrentThreadCpuTime();
                try(var region=AnvilRegionFile.open(dir,0,0,true)){
                    for(var p:positions)region.write(p,payload[epoch][p.x()],codec,1000+round);
                }
                try(var region=AnvilRegionFile.openReadOnly(dir,0,0)){
                    for(var p:positions)if(region.timestamp(p)!=1000+round ||
                            !Arrays.equals(region.read(p).orElseThrow(),payload[epoch][p.x()]))throw new AssertionError(p);
                }
                long duration=System.nanoTime()-start, bytes=MEM.getCurrentThreadAllocatedBytes()-allocated;
                if(round>=12) System.out.printf(Locale.ROOT,"%d %.3f %.1f %.3f%n",round,duration/(chunks*1000d),bytes/(double)chunks,(MEM.getCurrentThreadCpuTime()-cpu)/(chunks*1000d));
            }
            System.out.println("durable region sha256 " + HexFormat.of().formatHex(digest.digest(Files.readAllBytes(dir.resolve("r.0.0.mca")))));
        } finally {
            Files.deleteIfExists(dir.resolve("r.0.0.mca")); Files.deleteIfExists(dir);
        }
    }
}

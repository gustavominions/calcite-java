package calcite.world;

import calcite.wire.NbtCodec.*;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Production named-NBT feed decoding and owner-ready chunk assembly, without region I/O. */
public final class SavedChunkDecodeBench {
    private static final SavedChunkFeed.Dimension BOUNDS = new SavedChunkFeed.Dimension(-64,24,true);
    private static volatile Object sink;
    public static void main(String[] args) throws Exception {
        boolean named=args[0].equals("named");
        boolean global=args[1].equals("global");
        int rounds=args.length<3?25:Integer.parseInt(args[2]);
        var registry=VanillaWorldRegistries.v26_4_1();
        var saved=new ArrayList<byte[]>();
        var documents=new ArrayList<ChunkNbtDocument>();
        var digest=MessageDigest.getInstance("SHA-256");
        for(int x=0;x<8;x++){
            byte[] bytes = fixture(x,registry,global).bytes();
            saved.add(bytes);
            documents.add(ChunkNbtDocument.read(bytes));
        }
        for(var doc:documents) {
            var decoded = SavedChunkFeed.decodeStock(doc,BOUNDS);
            digest.update(decoded.packet().encode());
        }
        var mem=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        final int iterations=96;
        var destination=new SavedChunkFeed.LoadedChunk[8];
        for(int round=0;round<rounds;round++){
            long allocated=mem.getCurrentThreadAllocatedBytes(), cpu=mem.getCurrentThreadCpuTime(), now=System.nanoTime();
            for(int i=0;i<iterations;i++){
                var doc=named?ChunkNbtDocument.read(saved.get(i&7)):documents.get(i&7);
                destination[i&7]=SavedChunkFeed.decodeStock(doc,BOUNDS);
            }
            long elapsed=System.nanoTime()-now, cpuTime=mem.getCurrentThreadCpuTime()-cpu;
            long bytes=mem.getCurrentThreadAllocatedBytes()-allocated;
            sink=destination;
            if(round>=rounds/3) System.out.printf(Locale.ROOT,"%d %.3f %.3f %.1f%n",
                    round,elapsed/(iterations*1000d),cpuTime/(iterations*1000d),bytes/(double)iterations);
        }
        System.out.println("packet SHA-256 "+HexFormat.of().formatHex(digest.digest()));
    }

    static ChunkNbtDocument fixture(int x, VanillaWorldRegistries registry, boolean global) {
        var position=new ChunkPos(x,0);
        var doc=ChunkNbtDocument.createFull(position,-4);
        var root=new LinkedHashMap<>(doc.tag().children());
        root.put("isLightOn",new ByteTag((byte)1));
        var sections=new ArrayList<Tag>();
        var blockNames=registry.blockStates();
        var biomeNames=registry.biomes();
        var random=new Random(30401L+x);
        for(int y=-5;y<=20;y++) {
            var blockLight=new byte[NibbleLayer.BYTE_SIZE];
            var skyLight=new byte[NibbleLayer.BYTE_SIZE];
            for(int i=0;i<blockLight.length;i++){
                int a=(x+i+y*31)&15, b=(i>>>7)&15;
                blockLight[i]=(byte)(a*17); skyLight[i]=(byte)(b*17);
            }
            var section=ChunkSectionNbt.create(y)
                    .withLight(false,NibbleLayer.fromBytes(blockLight)).withLight(true,NibbleLayer.fromBytes(skyLight));
            if(y>=-4&&y<20) {
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockNames.size(),0);
                var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeNames.size(),0);
                if(y<8) {
                    for(int i=0;i<4096;i++) {
                        int block = global ? ((i < 380)?i:random.nextInt(380)) : random.nextInt(13);
                        blocks.set(i,block);
                    }
                    for(int i=0;i<4096;i++) biomes.set(i,(i/256+y+12)%3);
                }
                section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,blockNames,blocks)
                        .withPalette(RuntimePalette.Kind.BIOMES,biomeNames,biomes);
            }
            sections.add(section.tag());
        }
        var stored = new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)) {
            var heights=new BitStorage(9,256);
            for(int i=0;i<256;i++) heights.set(i,160+((i+x+kind.ordinal())&15));
            stored.put(kind.name(),new LongArrayTag(heights.words()));
        }
        root.put("Heightmaps",new CompoundTag(stored));
        root.put("sections",new ListTag(10,sections));
        return doc.withTag(new CompoundTag(root));
    }
}

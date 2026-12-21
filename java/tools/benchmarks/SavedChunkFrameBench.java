package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.TcpFrameCodec;
import com.sun.management.ThreadMXBean;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Exercise the real outbound frame writer with Play bodies created from a disposable saved region. */
public final class SavedChunkFrameBench {
    private static volatile long sink;
    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory(Path.of(args[0]), "calcite-frame-bench-");
        String shape = args[1];
        var frames = new TcpFrameCodec(256);
        var words = new ArrayList<byte[]>();
        try {
            try (var file = AnvilRegionFile.open(dir,0,0,true)) {
                for(int x=0;x<8;x++) fixture(new ChunkPos(x,0),shape).writeTo(file,AnvilCompression.DEFLATE,1);
            }
            var feed = SavedChunkFeed.vanilla(dir, new SavedChunkFeed.Dimension(-64,24,true), FreshStockLighting::project);
            var digest = MessageDigest.getInstance("SHA-256");
            long raw=0, compressed=0;
            for (int x=0;x<8;x++) {
                byte[] body = feed.read(new ChunkPos(x,0)).orElseThrow().encode();
                var out = new ByteArrayOutputStream();
                frames.write(out,body);
                byte[] wire = out.toByteArray();
                if(!Arrays.equals(body,frames.read(new ByteArrayInputStream(wire))))
                    throw new AssertionError("frame cannot be read");
                digest.update(wire); words.add(body); raw+=body.length; compressed+=wire.length;
            }
            var mem=(ThreadMXBean)ManagementFactory.getThreadMXBean();
            var out=new FrameSink();
            int repeat=shape.equals("sparse")?64:18;
            for(int round=0;round<24;round++) {
                long allocated=mem.getCurrentThreadAllocatedBytes(), cpu=mem.getCurrentThreadCpuTime(), now=System.nanoTime();
                for(int r=0;r<repeat;r++) for(byte[] body:words) frames.write(out,body);
                long elapsed=System.nanoTime()-now, endCpu=mem.getCurrentThreadCpuTime()-cpu;
                long endBytes=mem.getCurrentThreadAllocatedBytes()-allocated;
                sink=out.value;
                if (round>=8) {
                    double n=repeat*(double)words.size();
                    System.out.printf(Locale.ROOT,"%d %.3f %.3f %.1f%n",round,elapsed/(n*1000),endCpu/(n*1000),endBytes/n);
                }
                if(out.writes != 2*repeat*(round+1)*words.size()) throw new AssertionError("write call count changed");
            }
            System.out.println("wire SHA-256 "+HexFormat.of().formatHex(digest.digest())+" bytes "+raw/8+"->"+compressed/8);
        } finally {
            try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);}
        }
    }

    private static final class FrameSink extends OutputStream {
        long value;
        int writes;
        @Override public void write(int value) { throw new AssertionError("must preserve byte[] writes"); }
        @Override public void write(byte[] value) {
            writes++;
            this.value+=value.length+value[value.length-1];
        }
    }

    private static ChunkNbtDocument fixture(ChunkPos pos, String shape) {
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        int stone=states.decode(new StringTag("minecraft:stone")), gravel=states.decode(new StringTag("minecraft:gravel"));
        var random=new Random(18L+pos.x());
        var sections=new ArrayList<Tag>();
        for(int y=-4;y<20;y++) {
            var section=ChunkSectionNbt.create(y);
            if (y<5) {
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, states.size(), stone);
                if (!shape.equals("sparse")) {
                    for (int i=0;i<4096;i++) if(random.nextInt(6)==0) blocks.set(i,gravel);
                }
                section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks);
            }
            var block = new byte[2048];
            var sky = new byte[2048];
            if (shape.equals("dense")) {
                random.nextBytes(block);
                random.nextBytes(sky);
            } else if (!shape.equals("sparse")) {
                for(int i=0;i<2048;i++) {
                    int b = (i + ((i>>>5)*pos.x()) + 17*y) & 63;
                    if(b<16) block[i]=(byte)(b*17);
                    int s = Math.max(0,(i>>>7)-Math.floorMod(y,4));
                    sky[i]=(byte)(s*17);
                }
            }
            if (!shape.equals("sparse")) section=section.withLight(false,NibbleLayer.fromBytes(block))
                    .withLight(true,NibbleLayer.fromBytes(sky));
            else if(y>=4) section=section.withLight(true,new NibbleLayer(15));
            sections.add(section.tag());
        }
        fields.put("sections",new ListTag(10,sections));
        return doc.withTag(new CompoundTag(fields));
    }
}

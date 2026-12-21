package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Timed path: reopen saved Anvil through the ticketed production storage and encode the resulting packet. */
public final class SavedChunkLightPublishBench {
    private static volatile long sink;
    public static void main(String[] args) throws Exception {
        var root=Files.createTempDirectory(Path.of(args[0]), "calcite-lit-publish-");
        boolean entities=args.length<2||args[1].equals("entities");
        boolean resend=args.length>=3&&args[2].equals("resend");
        try {
            SavedWorldStartTest.setUp(root);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var settingsFile=root.resolve("data/minecraft/world_gen_settings.dat");
            CompoundTag settings;
            try(var in=new GZIPInputStream(Files.newInputStream(settingsFile))) {
                var envelope=(CompoundTag) NbtCodec.readNamed(in.readAllBytes(), NbtCodec.DEFAULT_LIMITS).tag();
                settings=(CompoundTag) envelope.children().get("data");
            }
            var positions=new ArrayList<ChunkPos>();
            try(var file=AnvilRegionFile.open(folder,2,2,true)) {
                for(int x=64;x<76;x++) {
                    var p=new ChunkPos(x,64);
                    positions.add(p);
                    fixture(p, entities).writeTo(file,AnvilCompression.DEFLATE,10);
                }
            }
            var names=new SavedChunkTicks.Names() {
                @Override public String name(int kind) { throw new AssertionError(); }
                @Override public int id(String name) { throw new AssertionError(); }
            };
            var codec=new SavedChunkTicks(names,names);
            var mem=(ThreadMXBean)ManagementFactory.getThreadMXBean();
            var digest=MessageDigest.getInstance("SHA-256");
            var allowed=new AtomicBoolean(true);
            TicketedStockChunks.Generate never=ignored->{throw new AssertionError("already FULL");};
            try(var world=SavedWorldStart.open(root)) {
                var storage=world.openStockChunkStorage("minecraft:overworld",settings,codec,FreshStockLighting::project);
                var prepared=new ArrayList<ChunkPacket>();
                for(var p:positions) {
                    var packet=storage.load(p,allowed,never).orElseThrow().packet();
                    prepared.add(packet);
                    digest.update(packet.encode());
                }
                int repetitions=resend?25:5;
                for(int round=0;round<25;round++) {
                    long start=System.nanoTime(), cpu=mem.getCurrentThreadCpuTime(), bytes=mem.getCurrentThreadAllocatedBytes();
                    long samples=0;
                    for(int i=0;i<repetitions;i++) for(int j=0;j<positions.size();j++) {
                        var packet=resend?prepared.get(j):storage.load(positions.get(j),allowed,never).orElseThrow().packet();
                        byte[] body=packet.encode();
                        samples+=body.length+body[body.length/2];
                    }
                    long elapsed=System.nanoTime()-start, cpuEnd=mem.getCurrentThreadCpuTime()-cpu;
                    long allocated=mem.getCurrentThreadAllocatedBytes()-bytes;
                    sink=samples;
                    if(round>=10) {
                        double units=(double)repetitions*positions.size();
                        System.out.printf(Locale.ROOT,"%d %.3f %.3f %.1f%n",round,elapsed/(units*1000),cpuEnd/(units*1000),allocated/units);
                    }
                }
            }
            System.out.println("packets "+HexFormat.of().formatHex(digest.digest())+" "+sink);
        } finally {
            try(var paths=Files.walk(root)) {
                for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static ChunkNbtDocument fixture(ChunkPos pos, boolean entities) {
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        var sections=new ArrayList<Tag>();
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int i=0;i<300;i++) palette.set(i,1);
        for(int y=-5;y<=20;y++) {
            var section=ChunkSectionNbt.create(y);
            if(y>=-4&&y<=19) section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette);
            byte[] block=new byte[NibbleLayer.BYTE_SIZE];
            byte[] sky=new byte[NibbleLayer.BYTE_SIZE];
            for(int i=0;i<block.length;i++) {
                int b=Math.max(0,15-((i/128+pos.x()+y)&15));
                int s=Math.min(15,(i/256+32+y+pos.z())&31);
                block[i]=(byte)(b*17);
                sky[i]=(byte)(s*17);
            }
            sections.add(section.withLight(false,NibbleLayer.fromBytes(block))
                    .withLight(true,NibbleLayer.fromBytes(sky)).tag());
        }
        tags.put("sections",new ListTag(10,sections));
        if(entities) {
            var sign=new CompoundTag(Map.of("id",new StringTag("minecraft:sign"),
                    "x",new IntTag(pos.x()<<4),"y",new IntTag(4),"z",new IntTag(pos.z()<<4),
                    "is_waxed",new ByteTag((byte)1)));
            tags.put("block_entities",new ListTag(10,List.of(sign)));
        }
        return doc.withTag(new CompoundTag(tags));
    }
}

package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.TcpFrameCodec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Fresh-cohort production benchmark: structure-free, no saved/blended neighbors.
 * Saves every output to scratch and reopens it; those saved rows are not inputs to the next
 * measured cohort. This is not a live ticket, multiplayer or natural saved-neighbor workload.
 */
public final class StockMemoPipelineBench {
    private static final int TIMESTAMP = 1;

    public static void main(String[] args) throws Exception {
        if (args.length!=7) throw new IllegalArgumentException("end|overworld SEED SURFACE CARVERS FEATURES STRUCTURES BUNDLE");
        boolean end=switch(args[0]){case "end"->true;case "overworld"->false;default->throw new IllegalArgumentException();};
        long seed=Long.parseLong(args[1]);
        String world=end?"minecraft:the_end":"minecraft:overworld";
        var dims=end?new SavedChunkFeed.Dimension(0,16,false):new SavedChunkFeed.Dimension(-64,24,true);
        var bundle=Path.of(args[6]);
        var definitions=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(args[5]), bundle),
                JigsawPools.openStock(bundle), StockStructureTemplates.open(bundle));
        var surfaces=SurfaceAssets.open(Path.of(args[2]));
        var carvers=CarverAssets.open(Path.of(args[3]));
        var facts=Path.of(args[4]);
        var generator=StockWorldGeneration.open(settings(world,end,seed,false),world,surfaces,carvers,facts,definitions,dims);
        var meter=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        if(!meter.isThreadAllocatedMemorySupported()||!meter.isCurrentThreadCpuTimeSupported()) throw new IllegalStateException("allocation/cpu accounting unavailable");
        meter.setThreadAllocatedMemoryEnabled(true);
        meter.setThreadCpuTimeEnabled(true);
        var centers=new java.util.ArrayList<ChunkPos>();
        int x0=end?64:-3,z0=end?-1:7;
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)centers.add(new ChunkPos(x0+x,z0+z));
        var ticks = tickCodec();
        var codec = new TcpFrameCodec(256);
        var root = Files.createTempDirectory("calcite-chunk-pipe-");
        System.out.println("ordinal,x,z,generate_and_decorate_ms,light_and_build_ms,"
                + "packet_and_frame_ms,anvil_write_ms,anvil_load_and_packet_ms,total_ms,cpu_ms,allocated_bytes,frame_bytes,witness_sha256");
        try {
            ChunkNbtDocument saved = null;
            for(int r=0;r<centers.size();r++){
                Path region=root;
                var pos=centers.get(r);
                long allocated=meter.getCurrentThreadAllocatedBytes(),cpu=meter.getCurrentThreadCpuTime();
                long start=System.nanoTime();
                var cohort = generator.begin(pos);
                while (cohort.advance()) {}
                var decorated = cohort.take().orElseThrow(() -> new IllegalStateException("generation refused cohort " + pos));
                long generated = System.nanoTime();
                var full = FreshStockLighting.finish(pos, decorated, generator.sky(), ticks, 50+r);
                long lit = System.nanoTime();
                byte[] packet = full.full().packet().encode();
                var frame = new ByteArrayOutputStream();
                codec.write(frame, packet);
                long framed = System.nanoTime();
                try (var blockRegion = AnvilRegionFile.open(region, pos.regionX(), pos.regionZ(), true)) {
                    full.document().writeTo(blockRegion, AnvilCompression.DEFLATE, TIMESTAMP);
                }
                long anvilSaved = System.nanoTime();
                var level = generator.level();
                var bounds = new SavedChunkFeed.Dimension(level.minY(), level.height() >> 4, generator.sky());
                var fromDisk = SavedChunkFeed.vanilla(region, bounds, FreshStockLighting::project)
                        .read(pos).orElseThrow().encode();
                long done=System.nanoTime(),cpuUsed=meter.getCurrentThreadCpuTime()-cpu;
                long allocation=meter.getCurrentThreadAllocatedBytes()-allocated;
                if(saved==null)saved=full.document();

                // Verification is outside all measured phases. Palette order after reload may
                // differ from the fresh packet, so retain witnesses for each, not a false equality.
                byte[] framedBytes = frame.toByteArray();
                var input = new ByteArrayInputStream(framedBytes);
                if (!Arrays.equals(packet, codec.read(input)) || codec.read(input) != null)
                    throw new AssertionError("framing round trip differs");
                byte[] disk;
                try (var blockRegion = AnvilRegionFile.openReadOnly(region, pos.regionX(), pos.regionZ())) {
                    disk = blockRegion.read(pos).orElseThrow();
                }
                if (!Arrays.equals(disk, full.document().bytes()) || !ChunkPacket.decode(fromDisk).position().equals(pos))
                    throw new AssertionError("Anvil round trip differs");
                var named = NbtCodec.readNamed(disk, NbtCodec.DEFAULT_LIMITS);
                byte[] canonicalDisk = NbtCodec.writeNamed(new Named(named.name(), canonicalTag(named.tag())));
                var entities=full.entities().stream().map(StockMemoPipelineBench::canonicalTag).toList();
                byte[] sidecars=NbtCodec.writeNamed(new Named("",new ListTag(entities.isEmpty()?0:10,entities)));
                byte[] poi=full.pois().entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .toList().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                System.out.printf(java.util.Locale.ROOT, "%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%d,%d,%s%n",
                        r,pos.x(),pos.z(),ms(generated-start),ms(lit-generated),ms(framed-lit),ms(anvilSaved-framed),
                        ms(done-anvilSaved),ms(done-start),ms(cpuUsed),allocation,framedBytes.length,
                        digest(canonicalPacket(packet), canonicalDisk, canonicalPacket(fromDisk),sidecars,poi));
            }
            var stats=generator.stockTerrainMemoStats();
            System.err.println(args[0]+","+seed+","+stats);
            java.util.Collection<ChunkNbtDocument> prior=List.of(saved);
            var neighbor=generator.begin(centers.get(1),prior);
            if(!neighbor.advance()||!generator.stockTerrainMemoStats().equals(stats))
                throw new AssertionError("saved neighborhood touched fresh memo");
            var structured=StockWorldGeneration.open(settings(world,end,seed,true),world,surfaces,carvers,facts,definitions,dims);
            var structureCohort=structured.begin(centers.get(1));
            if(!structureCohort.advance()||structured.stockTerrainMemoStats().limit()!=0)
                throw new AssertionError("structure generation touched fresh memo");
            System.err.println("saved and structures bypass the fresh memo");
        } finally {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new AssertionError("changed scratch root");
            try (var paths = Files.walk(root)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    private static String digest(byte[]... records) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        for (byte[] bytes : records) {
            for (int shift=24; shift>=0; shift-=8) sha.update((byte)(bytes.length >>> shift));
            sha.update(bytes);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    // Only compound key ordering is normalized; arrays, lists, sections and light stay exact.
    private static Tag canonicalTag(Tag tag) {
        if (tag instanceof CompoundTag compound) {
            var sorted = new java.util.TreeMap<String,Tag>();
            compound.children().forEach((key, child) -> sorted.put(key, canonicalTag(child)));
            return new CompoundTag(sorted);
        }
        if (tag instanceof ListTag list)
            return new ListTag(list.elementType(), list.elements().stream().map(StockMemoPipelineBench::canonicalTag).toList());
        return tag;
    }

    private static byte[] canonicalPacket(byte[] bytes) throws Exception {
        var packet = ChunkPacket.decode(bytes);
        var entities = packet.blockEntities().stream().map(entity -> new ChunkPacket.BlockEntity(
                entity.packedXz(), entity.y(), entity.kind(), canonicalTag(entity.data()))).toList();
        return new ChunkPacket(packet.position(), packet.heightmaps(), packet.sections(), entities, packet.light()).encode();
    }

    private static double ms(long ns) { return ns / 1_000_000.0; }
    private static StringTag text(String s) { return new StringTag(s); }
    private static CompoundTag settings(String world,boolean end,long seed,boolean structures) {
        var source=end?new CompoundTag(Map.of("type",text("minecraft:the_end")))
                :new CompoundTag(Map.of("type",text("minecraft:multi_noise"),"preset",text(world)));
        var generator=new CompoundTag(Map.of("type",text("minecraft:noise"),"settings",text(end?"minecraft:end":world),
                "biome_source",source));
        var stem=new CompoundTag(Map.of("type",text(world),"generator",generator));
        return new CompoundTag(Map.of("seed",new LongTag(seed),"generate_structures",new ByteTag((byte)(structures?1:0)),
                "dimensions",new CompoundTag(Map.of(world,stem))));
    }

    private static SavedChunkTicks tickCodec() {
        var blocks = VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names() {
            public String name(int id) {
                String text = blocks.commandText(id);
                int bracket = text.indexOf('[');
                return bracket < 0 ? text : text.substring(0, bracket);
            }
            public int id(String name) { return blocks.blockStates().decode(text(name)); }
        }, new SavedChunkTicks.Names() {
            public String name(int id) {
                return switch (id) {
                    case 1 -> "minecraft:water";
                    case 2 -> "minecraft:lava";
                    default -> throw new IllegalArgumentException("unknown fluid tick");
                };
            }
            public int id(String name) {
                return switch (name) {
                    case "minecraft:water", "minecraft:flowing_water" -> 1;
                    case "minecraft:lava", "minecraft:flowing_lava" -> 2;
                    default -> -1;
                };
            }
        });
    }
}

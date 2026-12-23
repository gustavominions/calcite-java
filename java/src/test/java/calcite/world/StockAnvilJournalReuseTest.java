package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual stock publication and replacement, with exact persisted region/journal frame checks. */
public final class StockAnvilJournalReuseTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(70,70);
    private static final String KEY="dimensions/minecraft/overworld/region/c.70.70.chunk";

    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--fixture")){
            byte[] bytes=denseFixture().document().bytes();
            Files.write(Path.of(args[1]),bytes,StandardOpenOption.CREATE_NEW);
            System.out.println("fixture_sha256="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            return;
        }
        boolean sample=args.length!=0;
        if(sample&&(args.length!=4||!args[0].equals("--sample")))
            throw new IllegalArgumentException("--fixture PATH | --sample WARMUP SAVES FROZEN_NBT");
        int warm=sample?Integer.parseInt(args[1]):2,count=sample?Integer.parseInt(args[2]):3;
        if(warm<0||warm>1000||count<1||count>1000)throw new IllegalArgumentException("sample count");
        // A/B consumes the very same prepared on-disk NBT, not independent JVMs'
        // potentially different iteration order of immutable Map.of compounds.
        var generated=sample?frozenFixture(Path.of(args[3])):denseFixture();
        var temp=Files.createTempDirectory("calcite-stock-anvil-journal");
        try{run(temp,warm,count,sample,generated);}
        finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void run(Path temp,int warm,int count,boolean sample,FreshStockLighting.Generated generated)throws Exception{
        var root=Files.createDirectory(temp.resolve("world"));SavedWorldStartTest.setUp(root);
        var logs=Files.createDirectory(temp.resolve("rescue"));
        var region=root.resolve("dimensions/minecraft/overworld/region");
        assert generated.entities().isEmpty()&&generated.pois().isEmpty();
        var ticks=emptyTickNames();
        var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
        byte[] finalFrame,raw;
        long elapsed,cpu,allocated,deflateCount,generatedCount;
        var counter=counter();
        var edits=new ArrayList<ChunkNbtDocument>(warm+count);
        for(int i=0;i<warm+count;i++)edits.add(update(generated.document(),100L+i));
        try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",64L<<20)){
            var storage=save.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
            var permit=new AtomicBoolean(true);
            save.rescueTick(11);
            reset(counter);
            var initial=storage.publishIfAbsent(CENTER,generated,permit).orElseThrow().document();
            generatedCount=readCounter(counter);
            var created=records(logs);
            assert created.size()==1&&created.getFirst().tick()==11;
            assert Arrays.equals(created.getFirst().payload(),frame(region));
            assert Arrays.equals(initial.bytes(),generated.document().bytes());

            var current=initial;
            for(int i=0;i<warm;i++){
                var update=edits.get(i);save.rescueTick(100L+i);storage.save(CENTER,current,update,permit);current=update;
            }
            var mx=ManagementFactory.getThreadMXBean();
            if(mx.isCurrentThreadCpuTimeSupported()&&!mx.isThreadCpuTimeEnabled())mx.setThreadCpuTimeEnabled(true);
            var alloc=mx instanceof com.sun.management.ThreadMXBean b&&b.isThreadAllocatedMemorySupported()?b:null;
            if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);
            reset(counter);
            long allocatedBefore=alloc==null?0:alloc.getThreadAllocatedBytes(Thread.currentThread().threadId());
            long cpuBefore=mx.isCurrentThreadCpuTimeSupported()?mx.getCurrentThreadCpuTime():0;
            long before=System.nanoTime();
            for(int i=warm;i<warm+count;i++){
                var update=edits.get(i);save.rescueTick(100L+i);storage.save(CENTER,current,update,permit);current=update;
            }
            elapsed=System.nanoTime()-before;
            cpu=mx.isCurrentThreadCpuTimeSupported()?mx.getCurrentThreadCpuTime()-cpuBefore:-1;
            allocated=alloc==null?-1:alloc.getThreadAllocatedBytes(Thread.currentThread().threadId())-allocatedBefore;
            deflateCount=readCounter(counter);
            finalFrame=frame(region);raw=current.bytes();
        }
        // Verification is deliberately outside the timing/count boundary.
        var records=records(logs);
        assert records.size()==1+edits.size():records.size();
        var hash=MessageDigest.getInstance("SHA-256");
        for(int i=0;i<records.size();i++){
            var record=records.get(i);
            var doc=i==0?generated.document():edits.get(i-1);
            byte[] packed=AnvilCompression.DEFLATE.compress(doc.bytes());
            byte[] expected=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)2).put(packed).array();
            assert record.tick()==(i==0?11:99L+i);
            assert Arrays.equals(record.payload(),expected):"journal no longer holds the exact zlib frame at "+i;
            hash.update(ByteBuffer.allocate(8).putLong(record.tick()).array());hash.update(record.payload());
        }
        assert Arrays.equals(records.getLast().payload(),finalFrame);
        if(!sample){
            // The actual cold-rescue reader must restore the exact last framed stream.
            try(var file=AnvilRegionFile.open(region,CENTER.regionX(),CENTER.regionZ(),true)){file.clear(CENTER,0);}
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",64L<<20)){
                assert Arrays.equals(finalFrame,frame(region));
                try(var file=AnvilRegionFile.openReadOnly(region,CENTER.regionX(),CENTER.regionZ())){
                    assert Arrays.equals(raw,file.read(CENTER).orElseThrow());
                }
            }
        }
        System.out.printf(Locale.ROOT,"saves=%d raw_bytes=%d final_frame_bytes=%d wall_ms=%.3f cpu_ms=%.3f allocated_bytes=%d deflates=%d generated_deflates=%d journal_sha256=%s%n",
                count,raw.length,finalFrame.length,elapsed/1e6,cpu<0?-1:cpu/1e6,allocated,deflateCount,generatedCount,
                HexFormat.of().formatHex(hash.digest()));
    }
    private static ChunkNbtDocument update(ChunkNbtDocument source,long tick){
        var tags=new LinkedHashMap<>(source.tag().children());tags.put("LastUpdate",new LongTag(tick));return source.withTag(new CompoundTag(tags));
    }

    private static FreshStockLighting.Generated frozenFixture(Path path)throws IOException{
        if(Files.size(path)>calcite.wire.NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("fixture NBT exceeds save byte limit");
        var document=ChunkNbtDocument.read(Files.readAllBytes(path));
        if(!document.position().equals(CENTER))throw new IOException("fixture chunk coordinate changed");
        var ticks=emptyTickNames();
        var loaded=SavedChunkFeed.decodeStock(document,new SavedChunkFeed.Dimension(-64,24,true));
        var full=new FreshStockLighting.Full(loaded.packet(),ticks.read(CENTER,document.tag()),document);
        return new FreshStockLighting.Generated(full,document,List.of(),Map.of());
    }
    /** Deterministic valid stock terrain/palette/light fixture; not a procedural worldgen comparison. */
    private static FreshStockLighting.Generated denseFixture(){
        var level=new NoiseTerrain.Level(-64,384);var props=ChunkProperties.vanilla26_4_1();
        var names=VanillaWorldRegistries.v26_4_1().blockStates();
        int[] kinds=List.of("stone","granite","diorite","andesite","deepslate","tuff","calcite","dripstone_block",
                "sandstone","red_sandstone","netherrack","basalt","smooth_basalt","blackstone","cobblestone","smooth_stone")
                .stream().mapToInt(id->names.decode(new StringTag("minecraft:"+id))).toArray();
        int[] layers=new int[192];Arrays.fill(layers,kinds[0]);
        var plain=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
        var sections=Collections.nCopies(level.height()>>4,plain);
        var decorated=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        var random=new SplittableRandom(4242);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var at=new ChunkPos(CENTER.x()+dx,CENTER.z()+dz);
            var neighborhoods=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
                neighborhoods.put(new ChunkPos(at.x()+x,at.z()+z),sections);
            var unlit=TerrainHandoff.assembleFlat(at,level,layers,42,neighborhoods,props);
            if(at.equals(CENTER)){
                var body=unlit.column();
                for(int y=level.minY();y<level.minY()+layers.length;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    body.setBlock(x,y,z,kinds[random.nextInt(kinds.length)]);
            }
            decorated.put(at,new FreshStockDecoration.Column(unlit,new SavedChunkTicks.Queues(List.of(),List.of())));
        }
        return FreshStockLighting.finish(CENTER,decorated,true,emptyTickNames(),11);
    }
    private static SavedChunkTicks emptyTickNames(){
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError("fixture has no scheduled ticks");}
            public int id(String name){throw new AssertionError("fixture has no scheduled ticks");}
        };
        return new SavedChunkTicks(names,names);
    }
    private static byte[] frame(Path region)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,CENTER.regionX(),CENTER.regionZ())){
            return file.readJournalRecord(CENTER).orElseThrow();
        }
    }
    private static List<RescueJournalFrames.Record> records(Path logs)throws IOException{
        var report=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert report.problem()==null&&report.torn()==0;
        return report.batches().stream().flatMap(batch->batch.records().stream()).filter(row->row.key().equals(KEY)).toList();
    }
    // Optional test-only counter overlay. No application counter or extra hot-path branch.
    private static Field counter(){
        try{return AnvilCompression.class.getDeclaredField("benchDeflates");}
        catch(NoSuchFieldException absent){return null;}
    }
    private static long readCounter(Field field)throws IllegalAccessException{return field==null?-1:field.getLong(null);}
    private static void reset(Field field)throws IllegalAccessException{if(field!=null)field.setLong(null,0);}
}

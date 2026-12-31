package calcite.runtime;

import calcite.world.*;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class LateProtoDecorationTest {
    private static final String END="minecraft:the_end";
    private static final ChunkPos BORDER=new ChunkPos(2,-1),CENTER=new ChunkPos(2,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final int OBSIDIAN=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:obsidian"));

    public static void main(String[] args)throws Exception {run(false,null);}
    static void run(boolean light,Path capture)throws Exception {
        String facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surfaces=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(facts==null||surfaces==null||carvers==null)StandaloneSkip.missing("stock generation assets");
        var root=Files.createTempDirectory("late-feature-save");
        try {
            SavedWorldStartTest.setUp(root);
            configure(root.resolve("data/minecraft/world_gen_settings.dat"));
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/the_end/region"));
            var old=proto(light);
            write(dir,old);
            try(var world=SavedWorldStart.open(root)){
                var generation=world.stockGeneration(END,SurfaceAssets.open(Path.of(surfaces)),CarverAssets.open(Path.of(carvers)),Path.of(facts),null);
                var storage=world.openStockChunkStorage(END,generation.settings(),TICKS,FreshStockLighting::project);
                var cohort=generation.begin(CENTER,storage.neighbors(CENTER));
                while(cohort.advance()){}
                var columns=cohort.take().orElseThrow();
                var late=cohort.lateDecorations();
                check(late.size()==1&&late.getFirst().before().position().equals(BORDER),"late decorated neighbor was lost");
                var after=late.getFirst().after();
                check(state(after,42,60,-2)==OBSIDIAN&&state(old,42,60,-2)==0,"native half of pillar did not reach saved border");
                var full=FreshStockLighting.finish(CENTER,columns,generation.sky(),TICKS,0);
                check(state(full.document(),42,60,1)==OBSIDIAN,"native half of pillar did not reach fresh center");
                check(Arrays.equals(read(dir,BORDER).bytes(),old.bytes()),"worker published without storage owner");
                // A detached candidate cannot overwrite blocks consumed by its pass.
                var changedSection=old.section(0).orElseThrow();
                var registry=VanillaWorldRegistries.v26_4_1().blockStates();
                var edited=changedSection.palette(RuntimePalette.Kind.BLOCK_STATES,registry).orElseThrow();
                edited.set(0,0,0,OBSIDIAN);
                var stale=old.withSection(changedSection.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,edited));
                write(dir,stale);
                check(storage.publishForTicket(CENTER,full,new AtomicBoolean(true),won->{},late).isEmpty(),"changed border was published");
                check(Arrays.equals(read(dir,BORDER).bytes(),stale.bytes())&&readOptional(dir,CENTER).isEmpty(),"newer border was overwritten");
                var newer=new LinkedHashMap<>(old.tag().children());
                newer.put("status",new StringTag("minecraft:full"));
                newer.put("isLightOn",new ByteTag((byte)1));
                var alreadyFull=old.withTag(new CompoundTag(newer));write(dir,alreadyFull);
                check(storage.publishForTicket(CENTER,full,new AtomicBoolean(true),won->{},late).isEmpty()
                        &&Arrays.equals(alreadyFull.bytes(),read(dir,BORDER).bytes()),"FULL neighbor must win");
                write(dir,old);
                check(storage.publishForTicket(CENTER,full,new AtomicBoolean(false),won->{},late).isEmpty(),"withdrawn publication");
                check(Arrays.equals(read(dir,BORDER).bytes(),old.bytes()),"withdrawal edited saved border");
                var bad=new LinkedHashMap<>(after.tag().children());bad.put("InhabitedTime",new LongTag(-10));
                try{
                    storage.publishForTicket(CENTER,full,new AtomicBoolean(true),won->{},
                            List.of(new StockWorldGeneration.LateDecoration(old,after.withTag(new CompoundTag(bad)))));
                    throw new AssertionError("late replacement changed owner metadata");
                }catch(java.io.IOException expected){check(expected.getMessage().contains("invalid late"),"unexpected validation result");}
                // Save a newer owner image between real detached decoration and FULL
                // publication. The terrain itself is unchanged, but its stage and times
                // are newer, as when a decorated holder saves while a neighbor finishes.
                var latestFields=new LinkedHashMap<>(old.tag().children());
                latestFields.put("status",new StringTag("minecraft:initialize_light"));
                latestFields.put("LastUpdate",new LongTag(101));
                latestFields.put("InhabitedTime",new LongTag(103));
                latestFields.put("isLightOn",new ByteTag((byte)0));
                var ordinaryLatest=old.withTag(new CompoundTag(latestFields));
                var latest=light?OrdinaryLateLightPhysicalTest.withLight(ordinaryLatest):ordinaryLatest;
                if(light&&capture!=null){
                    Files.createDirectories(capture);
                    Files.write(capture.resolve("ordinary-late-newest.nbt"),latest.bytes());
                    Files.write(capture.resolve("ordinary-late-after.nbt"),after.bytes());
                }
                var published=new AtomicBoolean();
                var gate=new TicketedStockChunks.Storage(){
                    public Optional<FreshStockLighting.Full> load(ChunkPos p)throws java.io.IOException{
                        return storage.load(p);
                    }
                    public List<ChunkNbtDocument> neighbors(ChunkPos p)throws java.io.IOException{
                        return storage.neighbors(p);
                    }
                    public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,
                            AtomicBoolean permit)throws java.io.IOException{
                        return storage.publishIfAbsent(p,body,permit);
                    }
                    public Optional<FreshStockLighting.Full> publishForTicket(ChunkPos p,FreshStockLighting.Generated body,
                            AtomicBoolean permit,java.util.function.Consumer<Boolean> outcome,
                            List<StockWorldGeneration.LateDecoration> changes)throws java.io.IOException{
                        check(p.equals(CENTER)&&changes.size()==1&&published.compareAndSet(false,true),"unexpected generation publication");
                        check(Arrays.equals(read(dir,BORDER).bytes(),old.bytes()),"worker changed storage");
                        write(dir,latest);
                        return storage.publishForTicket(p,body,permit,outcome,changes);
                    }
                };
                var workers=java.util.concurrent.Executors.newSingleThreadExecutor();
                try(var tickets=new calcite.runtime.TicketedStockLevel(1,1,gate,generation,workers,generation.sky(),TICKS,
                        ()->0L,new SavedChunkFeed.Dimension(generation.level().minY(),generation.level().height()/16,generation.sky()))){
                    tickets.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new calcite.game.ChunkTickets.Ticket(
                            calcite.game.ChunkTickets.Type.PREGEN,33))));
                    check(tickets.startWork(CENTER,true),"request not admitted");
                    workers.submit(()->{}).get(45,java.util.concurrent.TimeUnit.SECONDS);
                    tickets.startWork(CENTER,false);
                    check(tickets.available(CENTER)&&!tickets.available(BORDER),"late border and center not published by ticket");
                }finally{workers.shutdownNow();}
            }
            // Native CAL-2860 checks these two positions after restarting.
            try(var world=SavedWorldStart.open(root)){
                var border=read(dir,BORDER);var center=read(dir,CENTER);
                check(state(border,42,60,-2)==OBSIDIAN&&state(center,42,60,1)==OBSIDIAN,"reopened halves of pillar");
                for(String key:List.of("structures","custom_extension"))
                    check(Objects.equals(border.tag().children().get(key),old.tag().children().get(key)),"lost "+key);
                check(border.status().orElseThrow().equals("minecraft:initialize_light")
                        &&new LongTag(101).equals(border.tag().children().get("LastUpdate"))
                        &&new LongTag(103).equals(border.tag().children().get("InhabitedTime"))
                        &&new ByteTag((byte)0).equals(border.tag().children().get("isLightOn")),
                        "newest server-owned stage or time lost");
                check(border.section(3).orElseThrow().tag().children().get("extension").equals(new StringTag("retain")),
                        "lost section extension");
                if(light){
                    OrdinaryLateLightPhysicalTest.assertLight(border);
                    if(capture!=null)Files.write(capture.resolve("ordinary-late-physical.nbt"),border.bytes());
                    else OrdinaryLateLightPhysicalTest.compareNative(border);
                }
            }
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("late feature-stage End border: native pillar halves over newer stage/times, conflicting save refusal, withdrawal and Anvil reopen");
    }

    private static void configure(Path file)throws Exception{
        var named=readSettings(file);
        var top=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)top.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dimensions.put(END,new CompoundTag(Map.of("type",new StringTag(END),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:end"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag(END))))))));
        data.put("dimensions",new CompoundTag(dimensions));data.put("generate_structures",new ByteTag((byte)0));
        top.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(file))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(top))));}
    }
    private static Named readSettings(Path file)throws Exception{
        try(var in=new GZIPInputStream(Files.newInputStream(file))){return NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
    }
    private static ChunkNbtDocument proto(boolean light){
        var doc=ChunkNbtDocument.createFull(BORDER,0);
        var registry=VanillaWorldRegistries.v26_4_1();
        int biome=registry.biomes().decode(new StringTag(END));
        for(int y=0;y<16;y++){
            var fields=new LinkedHashMap<>(ChunkSectionNbt.create(y).tag().children());
            fields.put("extension",new StringTag("retain"));
            var section=new ChunkSectionNbt(new CompoundTag(fields)).withPalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes(),
                    new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes().size(),biome))
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),new RuntimePalette(
                            RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),0));
            if(light)section=section.withPalette(RuntimePalette.Kind.BIOMES,registry.biomes(),
                    new RuntimePalette(RuntimePalette.Kind.BIOMES,registry.biomes().size(),biome));
            doc=doc.withSection(section);
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:features"));fields.put("LastUpdate",new LongTag(89));
        fields.put("InhabitedTime",new LongTag(93));fields.put("custom_extension",new IntTag(27));
        if(light){
            var heights=new LinkedHashMap<String,Tag>();
            for(var kind:WorldChunk.Heightmap.values())heights.put(kind.name(),new LongArrayTag(new BitStorage(9,256).words()));
            fields.put("Heightmaps",new CompoundTag(heights));
        }
        return doc.withTag(new CompoundTag(fields));
    }
    private static void write(Path dir,ChunkNbtDocument doc)throws java.io.IOException{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,77);}
    }
    private static Optional<ChunkNbtDocument> readOptional(Path dir,ChunkPos p)throws java.io.IOException{
        try(var file=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(file,p);}
        catch(java.nio.file.NoSuchFileException missing){return Optional.empty();}
    }
    private static ChunkNbtDocument read(Path dir,ChunkPos p)throws java.io.IOException{return readOptional(dir,p).orElseThrow();}
    private static int state(ChunkNbtDocument doc,int x,int y,int z){
        return doc.section(y>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates())
                .orElseThrow().get(x&15,y&15,z&15);
    }
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
}

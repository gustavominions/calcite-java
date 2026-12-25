package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

public final class DecoratedBorderTest {
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);

    public static void main(String[] args)throws Exception{
        stockMarkerKinds();
        var root=Files.createTempDirectory("calcite-decorated-border");
        try{
            SavedWorldStartTest.setUp(root);
            // Give the retrogen input the normal -64..319 noise generator.
            var file=root.resolve("data/minecraft/world_gen_settings.dat");
            NbtCodec.Named named;
            try(var in=new GZIPInputStream(Files.newInputStream(file))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
            var wrapper=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
            var data=new LinkedHashMap<>(((CompoundTag)wrapper.get("data")).children());
            var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
            dimensions.put("minecraft:overworld",new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",
                    new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:overworld"),
                        "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void"))))))));
            data.put("dimensions",new CompoundTag(dimensions));data.put("generate_structures",new ByteTag((byte)0));
            wrapper.put("data",new CompoundTag(data));
            try(var out=new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))){
                out.write(NbtCodec.writeNamed(new NbtCodec.Named(named.name(),new CompoundTag(wrapper))));
            }
            try(var world=SavedWorldStart.open(root);
                var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var nbt=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var storage=world.openStockChunkStorage("fixture:deep",(CompoundTag)nbt.children().get("data"),
                        TICKS,FreshStockLighting::project);
                var graph=new ChunkDistanceManager();
                var workers=new Jobs();
                var generated=new AtomicInteger();
                var pos=new ChunkPos(100,100);
                TicketedStockChunks.Generate generator=p->{
                    generated.incrementAndGet();
                    return new StockWorldGeneration.Cohort(){
                        public boolean advance(){return false;}
                        public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){return Optional.of(terrain(p));}
                    };
                };
                var before=capture(root);
                // Exercise the real work queue, not just the per-position pump.
                try(var level=new TicketedStockLevel(1,1,storage,generator,workers,false,TICKS,()->0L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(pos,new Ticket(Type.PREGEN,34))));
                    var queue=new PlayerChunkWorkQueue(level);
                    assert queue.advance(1,(p,e)->{throw new AssertionError(e);}).isEmpty();
                    workers.next();
                    assert queue.advance(1,(p,e)->{throw new AssertionError(e);}).isEmpty();
                    assert !level.available(pos)&&generated.get()==1;
                }
                assert capture(root).equals(before);
                try(var chunks=new TicketedStockChunks(graph,storage,generator,workers,false,TICKS,()->0L,
                        BOUNDS,p->{},e->{})){
                    var origins=new java.util.ArrayList<Boolean>();
                    chunks.listen((at,origin,snapshot)->{if(at.equals(pos))origins.add(origin);});
                    add(graph,pos,34);
                    var epoch=graph.borderDemand(pos.pack()).orElseThrow();
                    assert chunks.advance(pos,true);
                    workers.next();
                    assert !chunks.advance(pos,true)&&chunks.ready(pos).isEmpty()&&chunks.full(pos).isEmpty();
                    assert generated.get()==2&&capture(root).equals(before);
                    add(graph,pos,33);
                    assert graph.borderDemand(pos.pack()).orElseThrow().equals(epoch);
                    assert chunks.advance(pos,true);
                    remove(graph,pos,33);
                    chunks.reap();workers.next();
                    assert chunks.ready(pos).isEmpty()&&capture(root).equals(before);

                    assert !chunks.advance(pos,true);
                    int count=generated.get();
                    add(graph,pos,33);
                    assert chunks.advance(pos,true);workers.next();chunks.advance(pos,false);
                    assert generated.get()==count : "the FULL promotion regenerated its decorated center";
                    assert chunks.ready(pos).isPresent()&&!capture(root).equals(before);
                    var persisted=storage.load(pos).orElseThrow();
                    assert persisted.document().position().equals(pos);
                    assert origins.equals(List.of(true)):origins;
                    var duplicate=new FreshStockLighting.Generated(persisted,persisted.document(),List.of(),Map.of());
                    var won=new java.util.ArrayList<Boolean>();
                    storage.publishForTicket(pos,duplicate,new AtomicBoolean(true),won::add).orElseThrow();
                    assert won.equals(List.of(false)):won;

                    var late=new ChunkPos(-100,-100);
                    var committed=capture(root);
                    add(graph,late,34);assert chunks.advance(late,true);
                    var old=graph.borderDemand(late.pack()).orElseThrow();
                    remove(graph,late,34);chunks.reap();add(graph,late,34);
                    assert !graph.borderDemand(late.pack()).orElseThrow().equals(old);
                    assert !chunks.advance(late,true);workers.next();
                    assert chunks.advance(late,true);workers.next();
                    assert !chunks.advance(late,false)&&chunks.ready(late).isEmpty();
                    assert capture(root).equals(committed);
                    add(graph,late,33);assert chunks.advance(late,true);workers.next();chunks.advance(late,false);
                    assert chunks.ready(late).isPresent()&&storage.load(late).isPresent();

                    // A saved center is left to the normal FULL loader, not regenerated at 34.
                    remove(graph,late,33);chunks.reap();
                    var saved=capture(root);int starts=generated.get();
                    assert chunks.advance(late,true);workers.next();assert !chunks.advance(late,true);
                    assert chunks.ready(late).isEmpty()&&generated.get()==starts&&capture(root).equals(saved);

                    // The worker has returned, but its result belongs to a border epoch that ended.
                    var handed=new ChunkPos(100,-100);
                    add(graph,handed,34);assert chunks.advance(handed,true);workers.next();
                    remove(graph,handed,34);chunks.reap();add(graph,handed,33);
                    starts=generated.get();assert chunks.advance(handed,true);workers.next();
                    chunks.advance(handed,false);
                    assert generated.get()==starts+1&&chunks.ready(handed).isPresent();
                }
                existingGeneratedEntities(root,world,storage);
                scatteredHeldBorders(root,storage,generator,generated);
                reheldWhileFinishing(root,storage,generator,generated,false);
                reheldWhileFinishing(root,storage,generator,generated,true);
                savedSpawnAtBorder(root,storage);
                reheldSavedSpawnWhileFinishing(root,storage);
                overlappingPasses(root,storage,false);
                var overworld=world.openStockChunkStorage("minecraft:overworld",(CompoundTag)nbt.children().get("data"),
                        TICKS,FreshStockLighting::project);
                overlappingPasses(root,overworld,true);
                if(System.getenv("CALCITE_TEST_SURFACE_ASSETS")!=null&&System.getenv("CALCITE_TEST_CARVER_ASSETS")!=null
                        &&System.getenv("CALCITE_TEST_FEATURE_FACTS")!=null){
                    productionSaved(root,world,overworld,"retrogen");
                    productionSaved(root,world,overworld,"terrain");
                    productionSaved(root,world,overworld,"terrain-ticks");
                    productionSaved(root,world,overworld,"terrain-marks");
                    productionSaved(root,world,overworld,"features-marks");
                    productionSaved(root,world,overworld,"features-marker");
                    productionSaved(root,world,overworld,"features-loot");
                    productionSaved(root,world,overworld,"features-items");
                    productionSaved(root,world,overworld,"features-torches");
                    productionSaved(root,world,overworld,"features-wall-torches");
                    productionSaved(root,world,overworld,"features-multiface");
                    productionSaved(root,world,overworld,"features-corners");
                    productionSaved(root,world,overworld,"features-doors");
                    productionSaved(root,world,overworld,"features-vines");
                    productionSaved(root,world,overworld,"terrain-edited");
                    productionSaved(root,world,overworld,"terrain-withdrawn");
                    productionSaved(root,world,overworld,"features-ticks");
                }
            }
        }finally{try(var paths=Files.walk(root)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }}
        System.out.println("DecoratedBorderTest: real ticket queue, read-only border, fenced stale jobs, disk promotion");
    }

    private static CompoundTag stack(int slot,String id,int count){
        return new CompoundTag(Map.of("Slot",new IntTag(slot),"id",new StringTag(id),"count",new IntTag(count)));
    }
    private static CompoundTag finalStack(int slot,String id,int count){
        return new CompoundTag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+id),"count",new IntTag(count)));
    }

    private static void existingGeneratedEntities(Path root,SavedWorldStart world,TicketedStockChunks.Storage storage)throws Exception{
        var entities=root.resolve("dimensions/fixture/deep/entities");
        Files.createDirectories(entities);
        var store=world.stockEntityStorage("fixture:deep");
        for(int mode=0;mode<3;mode++){
            var at=new ChunkPos(170+mode,-170);
            var old=generatedEntity(at,"minecraft:cow",1);
            var fresh=generatedEntity(at,"minecraft:pig",mode==2?1:2);
            var before=new LinkedHashMap<>(EntityChunkData.writeCurrent(at,List.of(old)).children());
            before.put("fixture:kept",new IntTag(73));
            try(var file=AnvilRegionFile.open(entities,at.regionX(),at.regionZ(),true)){
                file.write(at,NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(before))),AnvilCompression.STORED,33);
            }
            var prior=store.read(at);
            var generated=FreshStockLighting.finish(at,terrain(at),false,TICKS,0);
            var withEntities=new FreshStockLighting.Generated(generated.full(),generated.document(),
                    mode==1?List.of():List.of(fresh),Map.of());
            assert storage.publishForTicket(at,withEntities,new AtomicBoolean(false),won->{}).isEmpty();
            assert store.read(at).digest().equals(prior.digest());
            if(mode==2){
                try{
                    storage.publishForTicket(at,withEntities,new AtomicBoolean(true),won->{});
                    throw new AssertionError("duplicate generated entity identity accepted");
                }catch(IOException refused){
                    assert refused.getMessage().contains("unresolved generated entity identity"):refused;
                }
                assert store.read(at).digest().equals(prior.digest())&&storage.load(at).isEmpty();
                continue;
            }
            var origin=new ArrayList<Boolean>();
            assert storage.publishForTicket(at,withEntities,new AtomicBoolean(true),origin::add).isPresent();
            assert origin.equals(List.of(true));
            var persisted=new ItemEntityAnvil(entities).read(at);
            assert persisted.root().children().get("fixture:kept").equals(new IntTag(73));
            assert persisted.entities().equals(mode==1?List.of(old):List.of(fresh,old));
            if(mode==1)assert persisted.digest().equals(prior.digest());
            assert storage.publishForTicket(at,withEntities,new AtomicBoolean(true),origin::add).isPresent();
            assert origin.equals(List.of(true,false))&&store.read(at).digest().equals(persisted.digest());
        }
    }

    private static CompoundTag generatedEntity(ChunkPos at,String type,int id){
        return new CompoundTag(Map.of("id",new StringTag(type),"UUID",new NbtCodec.IntArrayTag(new int[]{0,0,0,id}),
                "Pos",new ListTag(6,List.of(new NbtCodec.DoubleTag(at.x()*16+8.5),new NbtCodec.DoubleTag(64),
                        new NbtCodec.DoubleTag(at.z()*16+8.5))),"fixture:entity",new IntTag(id)));
    }

    private static void assertOnlyLight(byte[] before,byte[] after)throws IOException{
        if(Arrays.equals(before,after))return;
        var old=ChunkNbtDocument.read(before);var now=ChunkNbtDocument.read(after);
        var fields=new HashMap<>(old.tag().children());fields.put("sections",now.tag().children().get("sections"));
        assert fields.equals(now.tag().children());
        var seen=new HashSet<Integer>();
        for(var section:now.sections()){
            var data=new HashMap<>(section.tag().children());data.remove("SkyLight");data.remove("BlockLight");
            var original=old.section(section.y());
            if(original.isEmpty())assert data.keySet().equals(Set.of("Y"));
            else{
                var prior=new HashMap<>(original.get().tag().children());prior.remove("SkyLight");prior.remove("BlockLight");
                assert prior.equals(data);seen.add(section.y());
            }
        }
        assert seen.size()==old.sections().size();
    }

    private static void stockMarkerKinds()throws IOException{
        var at=new ChunkPos(-3,4);int x=-46,z=68;
        var reg=VanillaWorldRegistries.v26_4_1();
        var bounds=new SavedChunkFeed.Dimension(0,1,false);
        for(String block:List.of("chest","trapped_chest","barrel","dispenser","dropper","enchanting_table","red_wall_banner","comparator","hopper")){
            String kind="minecraft:"+(block.equals("red_wall_banner")?"banner":block);
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
            palette.set(x&15,7,z&15,reg.blockStates().decode(new StringTag("minecraft:"+block)));
            var source=ChunkNbtDocument.createFull(at,0).withSection(ChunkSectionNbt.create(0).withPalette(
                    RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),palette));
            var row=new HashMap<String,NbtCodec.Tag>();
            row.put("x",new IntTag(x));row.put("y",new IntTag(7));row.put("z",new IntTag(z));
            row.put("id",new StringTag("DUMMY"));row.put("keepPacked",new ByteTag((byte)1));
            var fields=new LinkedHashMap<>(source.tag().children());fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(row))));
            fields.put("isLightOn",new ByteTag((byte)1));var doc=source.withTag(new CompoundTag(fields));
            var loaded=SavedChunkFeed.decodeStock(doc,bounds);
            var after=SavedPendingBlockEntity.afterMarks(doc,loaded.world());
            if(block.equals("hopper")){
                assert after.isEmpty()&&loaded.projected().isEmpty();
                continue;
            }
            var nbt=((ListTag)after.orElseThrow().tag().children().get("block_entities")).elements().getFirst();
            row.put("id",new StringTag(kind));row.put("components",new CompoundTag(Map.of()));row.put("keepPacked",new ByteTag((byte)0));
            switch(block){
                case "chest","trapped_chest","barrel","dispenser","dropper" -> row.put("Items",new ListTag(0,List.of()));
                case "comparator" -> row.put("OutputSignal",new IntTag(0));
            }
            assert nbt.equals(new CompoundTag(row)):block;
            assert loaded.projected().size()==1&&loaded.projected().getFirst().kind()==reg.blockEntityType(kind):block;
            NbtCodec.Tag publicFields=kind.equals("minecraft:banner")?new CompoundTag(Map.of("components",new CompoundTag(Map.of()))):null;
            assert Objects.equals(loaded.projected().getFirst().data(),publicFields):block;
            assert !SavedPendingBlockEntity.waiting(after.get())&&SavedPendingBlockEntity.waiting(doc);
            if(Set.of("chest","trapped_chest","barrel","dispenser","dropper").contains(block)){
                row.put("keepPacked",new ByteTag((byte)1));
                row.put("Items",new ListTag(10,List.of(stack(20,"stone",1),stack(1,"sand",2),stack(1,"apple",3))));
                fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(row))));
                var waiting=source.withTag(new CompoundTag(fields));
                var storage=SavedPendingBlockEntity.afterMarks(waiting,loaded.world()).orElseThrow();
                var typed=(CompoundTag)((ListTag)storage.tag().children().get("block_entities")).elements().getFirst();
                var expected=List.<NbtCodec.Tag>of(finalStack(1,"apple",3),finalStack(20,"stone",1));
                if(block.equals("dispenser")||block.equals("dropper"))expected=expected.subList(0,1);
                assert typed.children().get("Items").equals(new ListTag(10,expected)):block;
                assert SavedChunkFeed.decodeStock(waiting,bounds).packet().blockEntities().getFirst().data()==null;
            }
        }
    }

    private static void reheldWhileFinishing(Path root,TicketedStockChunks.Storage disk,
            TicketedStockChunks.Generate generator,AtomicInteger starts,boolean borderOnly)throws Exception{
        var at=borderOnly?new ChunkPos(-108,108):new ChunkPos(-100,100);
        var entered=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var pubs=new AtomicInteger();
        var firstBody=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        var gate=new TicketedStockChunks.Storage(){
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return disk.borderProbe();}
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return disk.load(p);}
            public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen)throws IOException {
                return disk.load(p,permit,gen);
            }
            public List<ChunkNbtDocument> neighbors(ChunkPos p)throws IOException{return disk.neighbors(p);}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,
                    AtomicBoolean permit)throws IOException{
                if(pubs.incrementAndGet()==1){
                    firstBody.set(body.document().bytes());
                    entered.countDown();
                    try { if(!resume.await(10,TimeUnit.SECONDS))throw new IOException("finish was never released"); }
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                }else assert Arrays.equals(firstBody.get(),body.document().bytes()) : "retry changed the finished terrain bytes";
                return disk.publishIfAbsent(p,body,permit);
            }
        };
        var before=capture(root);
        var graph=new ChunkDistanceManager();
        var jobs=new Jobs();
        try(var chunks=new TicketedStockChunks(graph,gate,generator,jobs,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
            add(graph,at,34);assert chunks.advance(at,true);jobs.next();
            var epoch=graph.borderDemand(at.pack()).orElseThrow();
            int original=starts.get();
            add(graph,at,33);assert chunks.advance(at,true);
            var old=Thread.ofPlatform().start(jobs.pending.removeFirst());
            try{
                assert entered.await(10,TimeUnit.SECONDS);
                remove(graph,at,33);
                if(borderOnly)remove(graph,at,34); // original decoration epoch also ended
                chunks.reap();
                assert chunks.ready(at).isEmpty()&&capture(root).equals(before);
                // CAL-3129: re-hold the position as a border only while the old
                // FULL save is still parked; no stale FULL request may survive.
                add(graph,at,borderOnly?34:33);
                if(borderOnly){
                    assert graph.fullDemand(at.pack()).isEmpty();
                    assert !graph.borderDemand(at.pack()).orElseThrow().equals(epoch);
                }
                assert !chunks.advance(at,true)&&jobs.pending.isEmpty();
            }finally{resume.countDown();old.join();}
            assert capture(root).equals(before)&&disk.load(at).isEmpty();
            if(borderOnly){
                assert chunks.advance(at,true);jobs.next();
                assert !chunks.advance(at,true)&&chunks.ready(at).isEmpty()&&chunks.full(at).isEmpty();
                assert pubs.get()==1&&starts.get()==original+1&&capture(root).equals(before)&&disk.load(at).isEmpty()
                        : "late FULL save promoted a new decorate-only demand";
                add(graph,at,33); // only an explicit new FULL ticket can commit
                original=starts.get();
            }
            assert chunks.advance(at,true);jobs.next();chunks.advance(at,false);
            assert starts.get()==original : "withdrawn finish lost its held decorated terrain";
            assert pubs.get()==2&&chunks.ready(at).isPresent()&&disk.load(at).isPresent();
        }
    }

    private static void scatteredHeldBorders(Path root,TicketedStockChunks.Storage disk,
            TicketedStockChunks.Generate generator,AtomicInteger starts)throws Exception {
        var held=new ChunkPos(240,80);var saved=new ChunkPos(0,-160);var arriving=new ChunkPos(-160,-160);
        var folder=root.resolve("dimensions/fixture/deep/region");
        var original=FreshStockLighting.finish(saved,terrain(saved),false,TICKS,0).document();
        var fields=new LinkedHashMap<>(original.tag().children());
        fields.put("status",new StringTag("minecraft:spawn"));fields.put("held_marker",new IntTag(1));
        try(var file=AnvilRegionFile.open(folder,saved.regionX(),saved.regionZ(),true)){
            original.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
        }
        var before=capture(root);var jobs=new Jobs();int first=starts.get();
        var probes=new java.util.HashMap<ChunkPos,Integer>();
        var checked=new TicketedStockChunks.Storage(){
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){
                var probe=disk.borderProbe().orElseThrow();
                return Optional.of(new TicketedStockChunks.BorderProbe(){
                    public boolean missing(ChunkPos p)throws IOException{return probe.missing(p);}
                    public TicketedStockChunks.BorderInput inspect(ChunkPos p)throws IOException{
                        probes.merge(p,1,Integer::sum);return probe.inspect(p);
                    }
                });
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return disk.load(p);}
            public TicketedStockChunks.SavedRead readForTicket(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen,
                    TicketedStockChunks.SavedBorder hint)throws IOException{
                if(p.equals(saved))assert hint==null : "did not release the replaceable saved hint";
                return disk.readForTicket(p,permit,gen,hint);
            }
            public List<ChunkNbtDocument> neighbors(ChunkPos p)throws IOException{return disk.neighbors(p);}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated b,AtomicBoolean permit)throws IOException{
                return disk.publishIfAbsent(p,b,permit);
            }
        };
        try(var level=new TicketedStockLevel(1,1,checked,generator,jobs,false,TICKS,()->0L,BOUNDS)){
            var queue=new PlayerChunkWorkQueue(level);
            var fail=(java.util.function.BiConsumer<ChunkPos,IOException>)(at,e)->{throw new AssertionError(at+": "+e,e);};
            for(var p:List.of(held,saved))
                level.restoreTickets(List.of(new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,34))));
            queue.advance(8,fail);assert jobs.pending.size()==2 && level.inFlight()==2;
            level.restoreTickets(List.of(new TicketSavedData.Restored(arriving,new Ticket(Type.PREGEN,34))));
            queue.advance(8,fail);assert jobs.pending.size()==2 : "stole a running slot";
            jobs.next();jobs.next();queue.advance(8,fail);
            assert jobs.pending.size()==1 : "held saved terrain starved a distant border";
            jobs.next();queue.advance(8,fail);queue.advance(8,fail);
            assert jobs.pending.isEmpty() && probes.equals(Map.of(held,1,saved,1,arriving,1)) : probes;
            assert starts.get()==first+2 && capture(root).equals(before);
            // This edit invalidates any stale snapshot of the saved marker.
            fields.put("held_marker",new IntTag(2));
            try(var file=AnvilRegionFile.open(folder,saved.regionX(),saved.regionZ(),true)){
                original.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,2);
            }
            for(var p:List.of(held,saved,arriving)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33))));
                assert level.startWork(p,true);jobs.next();level.startWork(p,false);
                assert level.available(p)&&disk.load(p).isPresent();
            }
            assert disk.load(saved).orElseThrow().document().tag().children().get("held_marker").equals(new IntTag(2));
            assert starts.get()==first+2 : "regenerated a still-held cohort";
        }
    }

    private static void savedSpawnAtBorder(Path root,TicketedStockChunks.Storage disk)throws Exception{
        var at=new ChunkPos(-100,100);
        var published=disk.load(at).orElseThrow().document();
        var folder=root.resolve("dimensions/fixture/deep/region");
        var seen=new AtomicInteger();
        var checked=new TicketedStockChunks.Storage(){
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return disk.borderProbe();}
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return disk.load(p);}
            public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen)throws IOException{
                return disk.load(p,permit,gen);
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen,
                    TicketedStockChunks.SavedSpawn held)throws IOException{
                assert held.document().status().orElseThrow().equals("minecraft:spawn");
                seen.incrementAndGet();
                return disk.load(p,permit,gen,held);
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,
                    AtomicBoolean permit){throw new AssertionError("existing spawn was regenerated");}
        };
        for(int run=0;run<3;run++){
            var fields=new LinkedHashMap<>(published.tag().children());
            fields.put("status",new StringTag("minecraft:spawn"));
            fields.put("fixture_marker",new IntTag(run));
            try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                published.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
            var before=capture(root);
            var jobs=new Jobs();
            var graph=new ChunkDistanceManager();
            try(var chunks=new TicketedStockChunks(graph,checked,p->{throw new AssertionError("existing spawn regenerated");},
                    jobs,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
                add(graph,at,34);assert chunks.advance(at,true);jobs.next();
                assert !chunks.advance(at,false)&&chunks.ready(at).isEmpty()&&chunks.full(at).isEmpty();
                assert capture(root).equals(before);
                if(run==1){
                    // Change the stored record after the border read but before FULL promotion.
                    fields.put("fixture_marker",new IntTag(99));
                    try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                        published.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,2);
                    }
                }else if(run==2){
                    // Even a completed read cannot be handed across a released border demand.
                    remove(graph,at,34);chunks.reap();
                }
                add(graph,at,33);assert chunks.advance(at,true);jobs.next();chunks.advance(at,false);
                assert chunks.ready(at).isPresent();
                var result=disk.load(at).orElseThrow().document();
                assert result.status().orElseThrow().equals("minecraft:full");
                assert result.tag().children().get("fixture_marker").equals(new IntTag(run==1?99:run));
                assert seen.get()==Math.min(run+1,2);
            }
        }
    }

    /** A parked FULL continuation of an existing saved proto must not
     * advance it when the replacement ticket requests only decoration. The
     * saved stage and marker survive the old worker's return (CAL-3129). */
    private static void reheldSavedSpawnWhileFinishing(Path root,TicketedStockChunks.Storage disk)throws Exception{
        var at=new ChunkPos(-100,100);
        var folder=root.resolve("dimensions/fixture/deep/region");
        var published=disk.load(at).orElseThrow().document();
        var fields=new LinkedHashMap<>(published.tag().children());
        fields.put("status",new StringTag("minecraft:spawn"));
        fields.put("fixture_marker",new IntTag(3129));
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            published.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
        }
        var before=capture(root);
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var attempts=new AtomicInteger();
        var originalPermit=new java.util.concurrent.atomic.AtomicReference<AtomicBoolean>();
        var gate=new TicketedStockChunks.Storage(){
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return disk.borderProbe();}
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return disk.load(p);}
            public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen,
                    TicketedStockChunks.SavedSpawn held)throws IOException{
                assert held.document().status().orElseThrow().equals("minecraft:spawn");
                if(attempts.incrementAndGet()==1){
                    originalPermit.set(permit);entered.countDown();
                    try{if(!release.await(10,TimeUnit.SECONDS))throw new IOException("parked spawn promotion was never released");}
                    catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IOException(failure);}
                }
                return disk.load(p,permit,gen,held);
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,
                    AtomicBoolean permit){throw new AssertionError("saved spawn was regenerated");}
        };
        var jobs=new Jobs();var graph=new ChunkDistanceManager();
        try(var chunks=new TicketedStockChunks(graph,gate,p->{throw new AssertionError("saved spawn generation");},
                jobs,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
            add(graph,at,34);assert chunks.advance(at,true);jobs.next();
            var epoch=graph.borderDemand(at.pack()).orElseThrow();
            add(graph,at,33);assert chunks.advance(at,true);
            var old=Thread.ofPlatform().start(jobs.pending.removeFirst());
            try{
                assert entered.await(10,TimeUnit.SECONDS);
                remove(graph,at,33);remove(graph,at,34);chunks.reap();add(graph,at,34);
                assert !originalPermit.get().get()&&graph.fullDemand(at.pack()).isEmpty();
                assert !graph.borderDemand(at.pack()).orElseThrow().equals(epoch);
                assert !chunks.advance(at,true)&&jobs.pending.isEmpty();
            }finally{release.countDown();old.join();}
            assert capture(root).equals(before);
            try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                var stage=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                assert stage.status().orElseThrow().equals("minecraft:spawn")
                        &&stage.tag().children().get("fixture_marker").equals(new IntTag(3129));
            }
            assert chunks.advance(at,true);jobs.next();
            assert !chunks.advance(at,true)&&chunks.ready(at).isEmpty()&&chunks.full(at).isEmpty();
            assert attempts.get()==1&&capture(root).equals(before):"border-only rehold changed a saved proto";
            add(graph,at,33);assert chunks.advance(at,true);jobs.next();chunks.advance(at,false);
            var persisted=disk.load(at).orElseThrow().document();
            assert attempts.get()==2&&chunks.ready(at).isPresent();
            assert persisted.status().orElseThrow().equals("minecraft:full")
                    &&persisted.tag().children().get("fixture_marker").equals(new IntTag(3129));
        }
    }

    private static ChunkNbtDocument proto(ChunkPos at) {
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("fixture:kept",new IntTag(73));
        fields.put("status",new StringTag("minecraft:noise_biomes"));
        fields.put("retrogen",new CompoundTag(Map.of("has_below_zero_retrogen",new ByteTag((byte)1),
                "target_status",new StringTag("minecraft:full"),"statuses_to_rerun",new ListTag(8,
                List.of(new StringTag("minecraft:terrain"),new StringTag("minecraft:features"))))));
        return doc.withTag(new CompoundTag(fields));
    }

    private static ListTag marks(int section,int... offsets){
        var parts=new ArrayList<NbtCodec.Tag>(Collections.nCopies(24,new ListTag(0,List.of())));
        var values=new ArrayList<NbtCodec.Tag>();
        for(int p:offsets)values.add(new NbtCodec.ShortTag((short)p));
        parts.set(section,new ListTag(values.isEmpty()?0:2,values));
        return new ListTag(9,parts);
    }
    private static CompoundTag tick(String kind,int x,int delay,int priority){
        return new CompoundTag(Map.of("i",new StringTag(kind),"x",new IntTag(x),"y",new IntTag(70),
                "z",new IntTag(5),"t",new IntTag(delay),"p",new IntTag(priority)));
    }
    private static int state(String key,String... properties){
        var tags=new HashMap<String,NbtCodec.Tag>();
        for(int i=0;i<properties.length;i+=2)tags.put(properties[i],new StringTag(properties[i+1]));
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+key),
                "properties",new CompoundTag(tags))));
    }
    private static void productionSaved(Path root,SavedWorldStart world,TicketedStockChunks.Storage disk,String stage)throws Exception{
        boolean edited=stage.equals("terrain-edited"),withdrawn=stage.equals("terrain-withdrawn");
        String status=stage.startsWith("terrain")?"terrain":stage.startsWith("features")?"features":stage;
        boolean retro=status.equals("retrogen"),features=status.equals("features"),ticks=stage.endsWith("-ticks");
        boolean loot=stage.endsWith("-loot"),items=stage.endsWith("-items");
        boolean faces=stage.equals("features-multiface"),corners=stage.equals("features-corners");
        boolean doors=stage.equals("features-doors"),vines=stage.equals("features-vines");
        boolean torches=stage.endsWith("-torches")||faces||corners||doors||vines,wall=stage.equals("features-wall-torches");
        int floatingId=wall?state("wall_torch","facing","west"):VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:torch"));
        int heldId=wall?state("soul_wall_torch","facing","east"):VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:soul_torch"));
        boolean pending=stage.endsWith("-marker")||loot||items,marks=stage.endsWith("-marks")||pending||torches;
        var originalMarks=vines?marks(8,0xd62,0xd64,0xd66,0xd68,0xd69,0x163,0x168,0x165,0xd6f,0x666,0x563,0x132,0x869):doors?marks(8,0xd62,0xd72,0xd64,0xd74,0xd67,0xd77,0x161,0x166,0x16b,0x46f,0x666,0x563,0x132,0x869):corners?marks(8,0xd62,0xd67,0xd6c,0x161,0x168,0x16c,0xd62,0x666,0x563,0x132,0x869):faces?marks(8,0xd62,0xd64,0xc6b,0xe6b,0xe6c,0xd62,0x666,0x563,0x132,0x869):wall?marks(8,0x666,0xa6a,0xc6c,0x36b,0x36c,0x563,0x132,0x869,0x666):torches?marks(8,0x666,0x563,0x132,0x869,0x666):marks(8,0x563,0x132,0x563);
        var savedRow=new LinkedHashMap<String,NbtCodec.Tag>(Map.of("id",new StringTag(loot||items?"minecraft:chest":"DUMMY"),
                "x",new IntTag(4),"y",new IntTag(70),"z",new IntTag(5)));
        if(loot||items){
            savedRow.put("Items",new ListTag(10,List.of(stack(8,"stone",1),stack(2,"apple",2),stack(8,"dirt",3))));
            if(loot){
                savedRow.put("LootTable",new StringTag("chests/simple_dungeon"));
                savedRow.put("LootTableSeed",new NbtCodec.LongTag(-73));
            }
        }
        var dummy=new CompoundTag(savedRow);
        var at=retro?new ChunkPos(78,78):new ChunkPos(0,0);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var registries=VanillaWorldRegistries.v26_4_1();
        int marker=registries.blockStates().decode(new StringTag("minecraft:gold_block"));
        var keep=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates().size(),0);
        keep.set(3,6,5,marker);
        if(torches){
            keep.set(6,6,6,floatingId);
            keep.set(9,6,8,heldId);
            int stone=registries.blockStates().decode(new StringTag("minecraft:stone"));
            if(wall){
                keep.set(5,6,6,stone); // opposite the west torch's attachment
                keep.set(8,6,8,stone);
                keep.set(10,6,10,state("ladder","facing","north"));keep.set(10,6,11,stone);
                keep.set(12,6,12,state("ladder","facing","south"));keep.set(12,6,13,stone);
                int roots=registries.blockStates().decode(new StringTag("minecraft:hanging_roots"));
                keep.set(11,6,3,roots);keep.set(11,7,3,state("oak_slab","type","bottom"));
                keep.set(12,6,3,roots);keep.set(12,7,3,state("oak_slab","type","top"));
            }else keep.set(9,5,8,stone);
            if(vines){
                keep.set(2,6,13,state("vine","up","true"));keep.set(2,7,13,state("oak_slab","type","top"));
                keep.set(4,6,13,state("vine","up","true"));keep.set(4,7,13,state("oak_slab","type","bottom"));
                keep.set(6,6,13,state("vine","west","true","south","true"));
                keep.set(6,7,13,state("vine","west","true"));
                keep.set(8,6,13,state("vine","east","true"));
                keep.set(9,6,13,state("oak_slab","type","double"));
                keep.set(3,6,1,state("oak_trapdoor","open","true"));
                keep.set(8,6,1,state("mangrove_roots"));
                keep.set(5,6,1,state("rail","shape","ascending_east"));
                keep.set(15,6,13,state("vine","east","true"));keep.set(15,7,13,state("vine","east","true"));
            }
            if(doors){
                keep.set(2,5,13,stone);keep.set(2,6,13,state("oak_door","facing","east"));
                keep.set(2,7,13,state("iron_door","half","upper","facing","south","open","true","hinge","right"));
                keep.set(4,5,13,state("oak_slab","type","bottom"));
                keep.set(4,6,13,state("birch_door"));keep.set(4,7,13,state("birch_door","half","upper"));
                keep.set(7,5,13,state("oak_slab","type","top"));
                keep.set(7,6,13,state("oxidized_copper_door"));keep.set(7,7,13,state("spruce_door"));
                keep.set(1,6,1,state("oak_fence_gate","facing","north","open","true"));
                keep.set(2,6,1,state("cobblestone_wall"));
                keep.set(6,6,1,state("spruce_fence_gate","facing","south","in_wall","true"));
                keep.set(6,6,2,state("brick_wall")); // orthogonal to the gate's two attachment faces
                keep.set(11,6,1,state("bamboo_fence_gate","facing","west"));
                keep.set(11,6,0,state("sandstone_wall"));
                keep.set(15,6,4,state("oak_fence_gate","facing","north"));
                keep.set(14,6,4,state("mossy_cobblestone_wall")); // known wall suffices even at the border
            }
            if(corners){
                keep.set(2,6,13,state("oak_stairs","facing","north"));
                keep.set(2,6,12,state("stone_stairs","facing","west")); // outer wins over the inner candidate
                keep.set(2,6,14,state("brick_stairs","facing","east"));
                keep.set(7,6,13,state("stone_stairs","facing","north","half","top","shape","outer_left"));
                keep.set(7,6,12,state("oak_stairs","facing","west")); // opposite half cannot turn this stair
                keep.set(7,6,14,state("brick_stairs","facing","east","half","top"));
                keep.set(12,6,13,state("brick_stairs","facing","north","shape","outer_right"));
                keep.set(12,6,12,state("stone_stairs","facing","west"));
                keep.set(13,6,13,state("oak_stairs","facing","north")); // same-facing side cancels the turn
                keep.set(1,6,1,state("red_mushroom_block","east","false"));
                keep.set(0,6,1,state("red_mushroom_block","west","false"));keep.set(1,5,1,state("red_mushroom_block"));
                keep.set(2,6,1,state("brown_mushroom_block"));keep.set(1,6,2,state("mushroom_stem"));
                keep.set(8,6,1,state("brown_mushroom_block"));keep.set(8,7,1,state("brown_mushroom_block"));
                keep.set(12,6,1,state("mushroom_stem"));keep.set(12,6,2,state("mushroom_stem"));
            }
            if(faces){
                keep.set(2,6,13,state("glow_lichen","north","true","east","true"));
                keep.set(2,6,12,state("oak_leaves","persistent","true")); // collision face, not a sturdy face
                keep.set(4,6,13,state("glow_lichen","west","true"));
                keep.set(11,6,12,state("sculk_vein","west","true","down","true"));keep.set(10,6,12,stone);
                keep.set(11,6,14,state("resin_clump","south","true","up","true"));keep.set(11,6,15,stone);
                keep.set(11,7,14,state("oak_slab","type","top"));keep.set(12,6,14,state("resin_clump"));
            }
        }
        if(pending)keep.set(4,6,5,registries.blockStates().decode(new StringTag("minecraft:chest")));
        if(marks)keep.set(2,3,1,registries.blockStates().decode(new StringTag("minecraft:stone")));
        var section=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates(),keep);
        var quiet=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registries.biomes().size(),
                registries.biomes().decode(new StringTag("minecraft:the_void")));
        var inputs=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1));
        for(var p:inputs){
            var document=retro&&p.equals(at)?proto(at):ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(document.tag().children());
            if(!retro&&p.equals(at)){
                fields.put("status",new StringTag("minecraft:"+status));fields.put("fixture:kept",new IntTag(73));
                if(pending)fields.put("block_entities",new ListTag(10,List.of(dummy)));
                if(ticks){
                    fields.put("block_ticks",new ListTag(10,List.of(tick("minecraft:pointed_dripstone",2,13,-1),
                            tick("minecraft:stone",7,88,3),tick("minecraft:pointed_dripstone",2,41,1))));
                    fields.put("fluid_ticks",new ListTag(10,List.of(tick("minecraft:water",6,4,0),tick("minecraft:lava",3,7,-3))));
                }
                if(!features){
                    var heights=new BitStorage(9,256);heights.set(5,149);
                    fields.put("Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE",new NbtCodec.LongArrayTag(heights.words()))));
                }
            }
            if(marks){
                // Same two offsets as ProtoChunk.unpackOffsetCoordinates, including a repeated gold marker.
                fields.put("PostProcessing",p.equals(at)?originalMarks:marks(8,0x92f));
            }
            var layers=new ArrayList<NbtCodec.Tag>();
            for(int y=-4;y<20;y++){
                var layer=p.equals(at)&&y==4?section:ChunkSectionNbt.create(y);
                if(!retro&&p.equals(at)&&!features){
                    var resolved=new RuntimePalette(RuntimePalette.Kind.BIOMES,registries.biomes().size(),quiet.get(0));
                    if(y==4)resolved.set(3,6,5,registries.biomes().decode(new StringTag("minecraft:beach")));
                    layer=layer.withPalette(RuntimePalette.Kind.BIOMES,registries.biomes(),resolved);
                }
                layers.add(layer.withPalette(RuntimePalette.Kind.NOISE_BIOMES,registries.biomes(),quiet).tag());
            }
            fields.put("sections",new ListTag(10,layers));
            if(!p.equals(at))fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){
                document.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,12);
            }
        }
        var generator=world.stockGeneration("minecraft:overworld",
                SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS"))),
                Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
        if(pending)try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            var original=ChunkNbtDocument.read(file.read(at).orElseThrow());
            var outsider=new LinkedHashMap<>(dummy.children());outsider.put("x",new IntTag(20));
            var unsupported=new LinkedHashMap<>(dummy.children());unsupported.put("CustomName",new StringTag("requires a text codec"));
            var wrongBlock=new LinkedHashMap<>(dummy.children());wrongBlock.put("x",new IntTag(3));
            var badItem=new LinkedHashMap<>(dummy.children());
            badItem.remove("LootTable");badItem.remove("LootTableSeed");
            badItem.put("Items",new ListTag(10,List.of(stack(2,"fixture:missing",1))));
            var badType=new LinkedHashMap<>(dummy.children());badType.put("id",new StringTag("minecraft:barrel"));
            var componentStack=new HashMap<>(stack(1,"apple",1).children());componentStack.put("components",new CompoundTag(Map.of(
                    "minecraft:food",new CompoundTag(Map.of("nutrition",new IntTag(3),"saturation",new NbtCodec.FloatTag(1))))));
            var complex=new LinkedHashMap<>(dummy.children());complex.put("Items",new ListTag(10,List.of(new CompoundTag(componentStack))));
            for(var bad:List.of(new ListTag(10,List.of(new CompoundTag(badItem))),new ListTag(10,List.of(new CompoundTag(badType))),new ListTag(10,List.of(new CompoundTag(complex))),
                    new ListTag(10,List.of(dummy,dummy)),new ListTag(10,List.of(new CompoundTag(outsider))),
                    new ListTag(10,List.of(new CompoundTag(unsupported))),new ListTag(10,List.of(new CompoundTag(wrongBlock))))){
                var fields=new LinkedHashMap<>(original.tag().children());fields.put("block_entities",bad);
                var invalid=original.withTag(new CompoundTag(fields));invalid.writeTo(file,AnvilCompression.DEFLATE,12);
                assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED;
                assert Arrays.equals(file.read(at).orElseThrow(),invalid.bytes());
            }
            original.writeTo(file,AnvilCompression.DEFLATE,12);
        }
        if(stage.equals("terrain")){
            var near=new ChunkPos(at.x()+1,at.z());
            try(var region=AnvilRegionFile.open(folder,near.regionX(),near.regionZ(),true)){
                var neighbor=ChunkNbtDocument.read(region.read(near).orElseThrow());
                var source=ChunkNbtDocument.read(region.read(at).orElseThrow());
                var held=new AtomicBoolean(true);
                var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,held,generator,null);
                while(resume.cohort().advance()){}
                var result=resume.cohort().take().orElseThrow();
                var changed=new LinkedHashMap<>(neighbor.tag().children());
                changed.put("fixture:other",new IntTag(1));
                neighbor.withTag(new CompoundTag(changed)).writeTo(region,AnvilCompression.DEFLATE,12);
                try{resume.finish().save(result);throw new AssertionError("stale terrain neighborhood published");}
                catch(IOException e){assert e.getMessage().contains("neighborhood changed"):e;}
                assert Arrays.equals(source.bytes(),region.read(at).orElseThrow());
                changed.put("status",new StringTag("minecraft:terrain"));
                neighbor.withTag(new CompoundTag(changed)).writeTo(region,AnvilCompression.DEFLATE,12);
                try{disk.readForTicket(at,held,generator,null);throw new AssertionError("neighbor terrain was silently skipped");}
                catch(UnsupportedOperationException e){assert e.getMessage().contains("FULL dependency"):e;}
                neighbor.writeTo(region,AnvilCompression.DEFLATE,12);
                changed=new LinkedHashMap<>(source.tag().children());
                changed.put("entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:pig"))))));
                var unresolved=source.withTag(new CompoundTag(changed));
                unresolved.writeTo(region,AnvilCompression.DEFLATE,12);
                try{disk.readForTicket(at,held,generator,null);throw new AssertionError("unresolved proto mob was discarded");}
                catch(IOException e){assert e.getMessage().contains("unsupported"):e;}
                assert Arrays.equals(unresolved.bytes(),region.read(at).orElseThrow());
                source.writeTo(region,AnvilCompression.DEFLATE,12);
            }
        }
        if(marks)try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            var original=ChunkNbtDocument.read(file.read(at).orElseThrow());
            var bad=new LinkedHashMap<>(original.tag().children());
            // A dry mark must not cause its fluid-dependent sibling to be consumed.
            var layers=new ArrayList<>(((ListTag)bad.get("sections")).elements());
            var wet=original.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates()).orElseThrow();wet.set(2,3,1,registries.blockStates().decode(new StringTag("minecraft:water")));
            layers.set(8,original.section(4).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates(),wet).tag());
            bad.put("sections",new ListTag(10,layers));
            var water=original.withTag(new CompoundTag(bad));
            water.writeTo(file,AnvilCompression.DEFLATE,12);
            assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED;
            try{disk.readForTicket(at,new AtomicBoolean(true),generator,null);throw new AssertionError("unsupported water marks discarded");}
            catch(IOException e){assert e.getMessage().contains("unsupported"):e;}
            assert Arrays.equals(water.bytes(),file.read(at).orElseThrow());
            if(wall||faces)for(String reason:List.of("border","piston","wet")){
                var cells=original.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates()).orElseThrow();
                bad=new LinkedHashMap<>(original.tag().children());
                if(reason.equals("border")){
                    cells.set(0,6,6,faces?state("glow_lichen","west","true"):state("wall_torch","facing","east"));
                    bad.put("PostProcessing",marks(8,0x666,0x660));
                }else if(reason.equals("piston")){
                    cells.set(faces?3:7,6,faces?13:6,registries.blockStates().decode(new StringTag("minecraft:moving_piston")));
                }else if(faces)cells.set(2,6,13,state("glow_lichen","north","true","waterlogged","true"));
                else cells.set(10,6,10,state("ladder","waterlogged","true"));
                layers=new ArrayList<>(((ListTag)bad.get("sections")).elements());
                layers.set(8,original.section(4).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates(),cells).tag());
                bad.put("sections",new ListTag(10,layers));
                var invalid=original.withTag(new CompoundTag(bad));invalid.writeTo(file,AnvilCompression.DEFLATE,12);
                assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED:reason;
                assert Arrays.equals(invalid.bytes(),file.read(at).orElseThrow()):reason;
            }
            if(vines)for(String reason:List.of("wet-mark","moving-attachment")){
                var cells=original.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates()).orElseThrow();
                if(reason.equals("wet-mark"))cells.set(3,6,1,state("oak_trapdoor","open","true","waterlogged","true"));
                else cells.set(9,6,13,state("moving_piston"));
                layers=new ArrayList<>(((ListTag)original.tag().children().get("sections")).elements());
                layers.set(8,original.section(4).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates(),cells).tag());
                bad=new LinkedHashMap<>(original.tag().children());bad.put("sections",new ListTag(10,layers));
                var guarded=original.withTag(new CompoundTag(bad));guarded.writeTo(file,AnvilCompression.DEFLATE,12);
                assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED:reason;
                assert Arrays.equals(guarded.bytes(),file.read(at).orElseThrow()):reason;
            }
            if(corners||doors||vines){
                var cells=original.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates()).orElseThrow();
                cells.set(0,6,6,vines?state("vine","west","true"):doors?state("oak_fence_gate","facing","north"):state("oak_stairs","facing","west"));
                layers=new ArrayList<>(((ListTag)original.tag().children().get("sections")).elements());
                layers.set(8,original.section(4).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates(),cells).tag());
                bad=new LinkedHashMap<>(original.tag().children());bad.put("sections",new ListTag(10,layers));
                bad.put("PostProcessing",marks(8,0xd62,0x660));var missing=original.withTag(new CompoundTag(bad));
                missing.writeTo(file,AnvilCompression.DEFLATE,12);
                assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED;
                assert Arrays.equals(missing.bytes(),file.read(at).orElseThrow());
            }
            bad=new LinkedHashMap<>(original.tag().children());bad.put("PostProcessing",marks(8,65535));
            var malformed=original.withTag(new CompoundTag(bad));
            malformed.writeTo(file,AnvilCompression.DEFLATE,12);
            assert disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED;
            assert Arrays.equals(malformed.bytes(),file.read(at).orElseThrow());
            original.writeTo(file,AnvilCompression.DEFLATE,12);
        }
        var graph=new ChunkDistanceManager();var bounds=new SavedChunkFeed.Dimension(-64,24,true);
        var jobs=new Jobs();var before=capture(root);
        var resumes=new AtomicInteger();
        var completions=new AtomicInteger();
        var counted=new TicketedStockChunks.Generate(){
            public StockWorldGeneration.Cohort begin(ChunkPos p){throw new AssertionError("saved column generated from scratch");}
            public StockWorldGeneration.Cohort resume(ChunkPos p,List<ChunkNbtDocument> inputs)throws IOException{
                resumes.incrementAndGet();
                var cohort=generator.resume(p,inputs);
                return new StockWorldGeneration.Cohort(){
                    public ChunkPos nextDecoration(){return cohort.nextDecoration();}
                    public boolean advance(){return cohort.advance();}
                    public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){
                        var result=cohort.take();if(result.isPresent())completions.incrementAndGet();return result;
                    }
                };
            }
        };
        Map<ChunkPos,java.nio.ByteBuffer> siblings=new HashMap<>();
        if(!retro)for(var p:inputs)if(!p.equals(at))try(var region=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
            siblings.put(p,java.nio.ByteBuffer.wrap(region.read(p).orElseThrow()));
        }
        try(var chunks=new TicketedStockChunks(graph,disk,counted,jobs,true,TICKS,()->0L,bounds,p->{},e->{})){
            add(graph,at,34);assert chunks.advance(at,true);jobs.next();
            assert !chunks.advance(at,false)&&chunks.ready(at).isEmpty()&&chunks.full(at).isEmpty()&&capture(root).equals(before);
            assert completions.get()==(status.equals("terrain")?1:0):"saved border stage did not run: "+stage;
            if(edited){
                var near=new ChunkPos(at.x()+1,at.z());
                try(var file=AnvilRegionFile.open(folder,near.regionX(),near.regionZ(),true)){
                    var doc=ChunkNbtDocument.read(file.read(near).orElseThrow());
                    var changed=new LinkedHashMap<>(doc.tag().children());changed.put("fixture:changed",new IntTag(2));
                    doc.withTag(new CompoundTag(changed)).writeTo(file,AnvilCompression.DEFLATE,13);
                    siblings.put(near,java.nio.ByteBuffer.wrap(file.read(near).orElseThrow()));
                }
            }else if(withdrawn){
                remove(graph,at,34);chunks.reap();assert capture(root).equals(before);
            }
            add(graph,at,33);assert chunks.advance(at,true);jobs.next();chunks.advance(at,false);
            assert chunks.ready(at).isPresent();
            int expected=features?0:edited||withdrawn?2:1;
            assert resumes.get()==expected&&completions.get()==expected:"saved continuation reused incorrectly: "+stage;
        }
        var result=disk.load(at).orElseThrow().document();
        assert result.status().orElseThrow().equals("minecraft:full")&&!result.tag().children().containsKey("retrogen");
        if(ticks){
            assert result.tag().children().get("block_ticks").equals(new ListTag(10,List.of(tick("minecraft:pointed_dripstone",2,0,-1),
                    tick("minecraft:stone",7,0,3),tick("minecraft:pointed_dripstone",2,0,1))));
            assert result.tag().children().get("fluid_ticks").equals(new ListTag(10,List.of(tick("minecraft:water",6,0,0),
                    tick("minecraft:lava",3,0,-3))));
            int state=registries.blockStates().decode(new StringTag("minecraft:pointed_dripstone"));
            assert state!=registries.blockTypeId("minecraft:pointed_dripstone");
            assert disk.load(at).orElseThrow().ticks().blocks().getFirst().kind()==state;
        }
        if(pending){
            var fields=new LinkedHashMap<>(dummy.children());fields.put("keepPacked",new ByteTag((byte)1));
            assert result.tag().children().get("block_entities").equals(new ListTag(10,List.of(new CompoundTag(fields))));
        }
        assert result.tag().children().get("fixture:kept").equals(new IntTag(73));
        assert result.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates())
                .orElseThrow().get(3,6,5)==marker;
        var floor=result.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registries.blockStates());
        if(retro)assert floor.orElseThrow().get(8,0,8)!=0;
        else{
            // Native void_start_platform decorates at minY + 3. FEATURES already ran; TERRAIN hasn't.
            int actual=floor.map(palette->palette.get(8,3,8)).orElse(0);
            assert actual==(features?0:registries.blockStates().decode(new StringTag("minecraft:cobblestone"))):actual;
            if(!features){
                var heights=(CompoundTag)result.tag().children().get("Heightmaps");
                assert new BitStorage(9,256,((NbtCodec.LongArrayTag)heights.children().get("WORLD_SURFACE")).value()).get(5)==149;
                assert result.section(4).orElseThrow().palette(RuntimePalette.Kind.BIOMES,registries.biomes()).orElseThrow()
                        .get(3,6,5)==registries.biomes().decode(new StringTag("minecraft:beach"));
            }
            for(var entry:siblings.entrySet()){
                var p=entry.getKey();
                try(var region=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
                    var now=region.read(p).orElseThrow();
                    if(torches)assertOnlyLight(entry.getValue().array(),now);
                    else assert entry.getValue().equals(java.nio.ByteBuffer.wrap(now)):"changed FULL imposter "+p;
                }
            }
        }
        if(marks){
            assert result.tag().children().get("PostProcessing").equals(originalMarks):
                    "FULL did not retain the ordered duplicate offsets";
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(at.x()+x,at.z()+z),new Ticket(Type.PREGEN,33)));
            var failClear=new AtomicBoolean(torches);
            var gated=!torches?disk:new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return disk.load(p);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated generated,AtomicBoolean permit)
                        throws IOException{return disk.publishIfAbsent(p,generated,permit);}
                public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                    if(p.equals(at)&&SavedPostProcessing.hasMarks(before)&&!SavedPostProcessing.hasMarks(after)
                            &&failClear.compareAndSet(true,false))throw new IOException("interrupted before clearing marks");
                    disk.save(p,before,after,permit);
                }
            };
            try(var level=new TicketedStockLevel(1,1,gated,counted,jobs,true,TICKS,()->0L,bounds)){
                level.restoreTickets(tickets);
                for(var ticket:tickets){
                    var pos=ticket.position();assert level.startWork(pos,true);jobs.next();level.startWork(pos,false);
                    assert level.available(pos);
                }
                assert disk.load(at).orElseThrow().document().tag().equals(result.tag());
                if(pending){
                    var rows=level.view().ready(at).orElseThrow().blockEntities();
                    assert rows.size()==1&&rows.getFirst().kind()==registries.blockEntityType("minecraft:chest");
                    assert rows.getFirst().x()==4&&rows.getFirst().y()==70&&rows.getFirst().z()==5&&rows.getFirst().data()==null;
                }
                var changes=new ArrayList<LiveChunkEditor.Edit>();
                level.onLightPublished(changes::add);
                var floating=new calcite.game.BlockPos(6,70,6);var held=new calcite.game.BlockPos(9,70,8);
                if(torches){
                    assert level.light(floating,false)==14;
                    assert level.block(floating).orElseThrow()==floatingId;
                    assert level.block(held).orElseThrow()==heldId;
                }
                var departing=new calcite.game.BlockPos(4,70,13);
                if(faces){
                    assert level.light(departing,false)==7;
                    assert level.block(new calcite.game.BlockPos(2,70,13)).orElseThrow()==state("glow_lichen","north","true","east","true");
                }
                var side=new ChunkPos(at.x()+1,at.z());
                var beside=disk.load(side).orElseThrow().document().bytes();
                var promote=List.of(new TicketSavedData.Restored(at,new Ticket(Type.ENDER_PEARL,32)));
                if(torches){
                    try{level.restoreTickets(promote);throw new AssertionError("injected mark-save failure did not propagate");}
                    catch(java.io.UncheckedIOException failure){assert failure.getCause().getMessage().equals("interrupted before clearing marks");}
                    var interrupted=disk.load(at).orElseThrow().document();
                    assert SavedPostProcessing.hasMarks(interrupted);
                    assert SavedChunkFeed.decodeStock(interrupted,bounds).world().block(6,70,6)==0;
                    int sent=changes.size();level.settleBetweenTicks();assert changes.size()==sent;
                }else level.restoreTickets(promote);
                assert level.blocksTicking(at);
                var consumed=disk.load(at).orElseThrow().document();
                var expected=new LinkedHashMap<>(result.tag().children());expected.put("PostProcessing",marks(8));
                if(pending){
                    var row=new HashMap<>(dummy.children());row.put("id",new StringTag("minecraft:chest"));
                    if(loot){
                        row.remove("Items");row.put("LootTable",new StringTag("minecraft:chests/simple_dungeon"));
                        // Materialization must not unpack the table or change its seed.
                    }else if(items)row.put("Items",new ListTag(10,List.of(finalStack(2,"apple",2),finalStack(8,"dirt",3))));
                    else row.put("Items",new ListTag(0,List.of()));
                    row.put("components",new CompoundTag(Map.of()));
                    row.put("keepPacked",new ByteTag((byte)0));expected.put("block_entities",new ListTag(10,List.of(new CompoundTag(row))));
                    assert level.view().ready(at).orElseThrow().blockEntities().equals(disk.load(at).orElseThrow().packet().blockEntities());
                }
                if(torches){
                    assert level.block(floating).orElseThrow()==0&&level.light(floating,false)==5;
                    assert level.block(held).orElseThrow()==heldId;
                    var resumed=SavedChunkFeed.decodeStock(consumed,bounds);
                    assert resumed.world().block(6,70,6)==0&&resumed.world().block(9,70,8)==level.block(held).orElseThrow();
                    assert resumed.world().height(WorldChunk.Heightmap.WORLD_SURFACE,6,6)==-64;
                    if(wall){
                        assert resumed.world().block(10,70,10)==state("ladder","facing","north");
                        assert resumed.world().block(12,70,12)==0;
                        assert resumed.world().block(11,70,3)==registries.blockStates().decode(new StringTag("minecraft:hanging_roots"));
                        assert resumed.world().block(12,70,3)==0;
                    }
                    if(vines){
                        assert resumed.world().block(2,70,13)==state("vine","up","true");
                        assert resumed.world().block(4,70,13)==0;
                        assert resumed.world().block(6,70,13)==state("vine","west","true");
                        assert resumed.world().block(8,70,13)==state("vine","east","true");
                        assert resumed.world().block(15,70,13)==state("vine","east","true");
                        assert resumed.world().block(9,70,13)==state("oak_slab","type","double");
                        assert resumed.world().block(3,70,1)==state("oak_trapdoor","open","true");
                        assert resumed.world().block(8,70,1)==state("mangrove_roots");
                        assert resumed.world().block(5,70,1)==state("rail","shape","ascending_east");
                    }
                    if(doors){
                        assert resumed.world().block(2,70,13)==state("iron_door","half","lower","facing","south","open","true","hinge","right");
                        assert resumed.world().block(2,71,13)==state("iron_door","half","upper","facing","south","open","true","hinge","right");
                        assert resumed.world().block(4,70,13)==0&&resumed.world().block(4,71,13)==0;
                        assert resumed.world().block(7,70,13)==0&&resumed.world().block(7,71,13)==0;
                        assert resumed.world().block(1,70,1)==state("oak_fence_gate","facing","north","open","true","in_wall","true");
                        assert resumed.world().block(6,70,1)==state("spruce_fence_gate","facing","south");
                        assert resumed.world().block(11,70,1)==state("bamboo_fence_gate","facing","west","in_wall","true");
                        assert resumed.world().block(15,70,4)==state("oak_fence_gate","facing","north","in_wall","true");
                    }
                    if(corners){
                        assert resumed.world().block(2,70,13)==state("oak_stairs","facing","north","shape","outer_left");
                        assert resumed.world().block(7,70,13)==state("stone_stairs","facing","north","half","top","shape","inner_right");
                        assert resumed.world().block(12,70,13)==state("brick_stairs","facing","north","shape","straight");
                        assert resumed.world().block(1,70,1)==state("red_mushroom_block","west","false","down","false","east","false");
                        assert resumed.world().block(8,70,1)==state("brown_mushroom_block","up","false");
                        assert resumed.world().block(12,70,1)==state("mushroom_stem","south","false");
                    }
                    if(faces){
                        assert resumed.world().block(2,70,13)==state("glow_lichen","north","true");
                        assert resumed.world().block(4,70,13)==0&&level.light(departing,false)==5;
                        assert resumed.world().block(11,70,12)==state("sculk_vein","west","true");
                        assert resumed.world().block(11,70,14)==state("resin_clump","south","true");
                        assert resumed.world().block(12,70,14)==0;
                    }
                    var live=level.view().ready(at).orElseThrow();var stored=disk.load(at).orElseThrow().packet();
                    var current=level.editable(at).orElseThrow().world();
                    // The live palette retains the unused torch ID; the Anvil save compacts it.
                    assert Arrays.equals(live.sections(),current.writePacketSections());
                    for(int y=bounds.minY();y<bounds.maxY();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                        assert current.block(x,y,z)==resumed.world().block(x,y,z);
                    assert Arrays.equals(new ChunkPacket(at,live.heightmaps(),stored.sections(),live.blockEntities(),live.light()).encode(),
                            stored.encode());
                    assert !changes.isEmpty()&&changes.stream().allMatch(e->e.block()==null);
                    expected.put("sections",consumed.tag().children().get("sections"));
                    expected.put("Heightmaps",consumed.tag().children().get("Heightmaps"));
                }
                assert consumed.tag().equals(new CompoundTag(expected)):"ticking changed unrelated chunk fields";
                assert level.fullSnapshot(at).orElseThrow().tag().children().get("PostProcessing").equals(marks(8));
                var besideAfter=disk.load(side).orElseThrow().document().bytes();
                if(torches)assertOnlyLight(beside,besideAfter);
                else assert Arrays.equals(beside,besideAfter);
                var checkpoint=capture(root);level.settleBetweenTicks();assert capture(root).equals(checkpoint);
            }
        }
        System.out.println(stage+": saved Overworld marker retained; audited real generator + light");
    }

    private static void overlappingPasses(Path root,TicketedStockChunks.Storage disk,boolean retrogen)throws Exception{
        // Request centers do not overlap: the *individual feature pass* owns its surrounding 3x3.
        var old=new ChunkPos(300,30);var next=new ChunkPos(400,40);var far=new ChunkPos(500,50);
        var passes=Map.of(old,new ChunkPos(-334,-272),next,new ChunkPos(-336,-274),far,new ChunkPos(-331,-272));
        var running=new CountDownLatch(1);var release=new CountDownLatch(1);
        var prepared=new CountDownLatch(1);var overlap=new CountDownLatch(1);var independent=new CountDownLatch(1);
        var bounds=retrogen?new SavedChunkFeed.Dimension(-64,24,true):BOUNDS;
        if(retrogen){
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            try(var file=AnvilRegionFile.open(folder,next.regionX(),next.regionZ(),true)){
                proto(next).writeTo(file,AnvilCompression.DEFLATE,12);
            }
        }
        var resumes=new AtomicInteger();
        TicketedStockChunks.Generate gen=new TicketedStockChunks.Generate(){
            public StockWorldGeneration.Cohort begin(ChunkPos p){
                if(retrogen&&p.equals(next))throw new AssertionError("saved proto was regenerated from scratch");
                return cohort(p);
            }
            public StockWorldGeneration.Cohort resume(ChunkPos p,List<ChunkNbtDocument> neighbors){
                assert retrogen&&p.equals(next);
                assert neighbors.stream().anyMatch(c->c.position().equals(next)&&c.tag().children().containsKey("retrogen"));
                resumes.incrementAndGet();
                return cohort(p);
            }
            private StockWorldGeneration.Cohort cohort(ChunkPos p){return new StockWorldGeneration.Cohort(){
                int step;
                public ChunkPos nextDecoration(){return step==1?passes.get(p):null;}
                public boolean advance(){
                    if(step++==0){if(p.equals(next))prepared.countDown();return true;}
                    if(step==2){
                        if(p.equals(old)){
                            running.countDown();
                            try{if(!release.await(10,TimeUnit.SECONDS))throw new AssertionError("hold timed out");}
                            catch(InterruptedException e){throw new AssertionError(e);}
                        }else if(p.equals(next))overlap.countDown();else independent.countDown();
                        return true;
                    }
                    return false;
                }
                public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){return Optional.of(terrain(p,bounds));}
            };}
        };
        var before=capture(root);var graph=new ChunkDistanceManager();
        try(var pool=Executors.newFixedThreadPool(2);
                var chunks=new TicketedStockChunks(graph,disk,gen,pool,bounds.hasSky(),TICKS,()->0L,bounds,p->{},e->{})){
            var origins=new java.util.ArrayList<Boolean>();
            chunks.listen((at,origin,snapshot)->{if(at.equals(next))origins.add(origin);});
            try{
                add(graph,old,34);assert chunks.advance(old,true)&&running.await(10,TimeUnit.SECONDS);
                remove(graph,old,34);chunks.reap();
                add(graph,next,retrogen?33:34);assert chunks.advance(next,true)&&prepared.await(10,TimeUnit.SECONDS);
                // The next feature pass would overlap the withdrawn worker at the corner.
                // Its executor slot remains usable; a disjoint pass can run before release.
                pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                assert overlap.getCount()==1;
                add(graph,far,34);assert chunks.advance(far,true)&&independent.await(10,TimeUnit.SECONDS);
                assert overlap.getCount()==1&&chunks.ready(old).isEmpty()&&chunks.ready(next).isEmpty();
                assert capture(root).equals(before);
                if(retrogen){
                    remove(graph,next,33);chunks.reap();
                    assert resumes.get()==1&&overlap.getCount()==1;
                    add(graph,next,33);assert !chunks.advance(next,true);
                }
            }finally{release.countDown();}
            if(!retrogen)assert overlap.await(10,TimeUnit.SECONDS);
            else assert capture(root).equals(before);
            if(!retrogen)add(graph,next,33);
            long timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(!chunks.advance(next,true)){
                if(System.nanoTime()>timeout)throw new AssertionError("overlap never promoted");
                Thread.sleep(1);
            }
            while(chunks.ready(next).isEmpty()){
                chunks.advance(next,false);
                if(System.nanoTime()>timeout)throw new AssertionError("promoted chunk never arrived");
                Thread.sleep(1);
            }
            assert origins.equals(List.of(true)):origins;
            assert disk.load(next).isPresent()&&disk.load(old).isEmpty()&&disk.load(far).isEmpty();
            assert !capture(root).equals(before)&&chunks.ready(far).isEmpty();
            if(retrogen){
                var committed=disk.load(next).orElseThrow().document();
                assert resumes.get()==2&&overlap.getCount()==0;
                assert committed.status().orElseThrow().equals("minecraft:full")&&!committed.tag().children().containsKey("retrogen");
                assert committed.tag().children().get("fixture:kept").equals(new IntTag(73));
                assert committed.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,
                        VanillaWorldRegistries.v26_4_1().blockStates()).orElseThrow().get(0,0,0)==1;
            }
        }
    }

    private static void add(ChunkDistanceManager graph,ChunkPos at,int level){
        graph.addTicket(at.pack(),new Ticket(Type.PREGEN,level));while(graph.update()){}
    }
    private static void remove(ChunkDistanceManager graph,ChunkPos at,int level){
        graph.removeTicket(at.pack(),Type.PREGEN,level);while(graph.update()){}
    }
    private static Map<Path,java.nio.ByteBuffer> capture(Path root)throws Exception{
        var all=new HashMap<Path,java.nio.ByteBuffer>();
        try(var paths=Files.walk(root)){
            for(var p:paths.filter(Files::isRegularFile).toList())all.put(root.relativize(p),java.nio.ByteBuffer.wrap(Files.readAllBytes(p)));
        }
        return all;
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> terrain(ChunkPos center){return terrain(center,BOUNDS);}
    private static Map<ChunkPos,FreshStockDecoration.Column> terrain(ChunkPos center,SavedChunkFeed.Dimension bounds){
        var props=ChunkProperties.vanilla26_4_1();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
        var biomes=Collections.nCopies(bounds.sections(),plains);
        var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
            var quart=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)quart.put(new ChunkPos(at.x()+dx,at.z()+dz),biomes);
            var terrain=TerrainHandoff.assembleFlat(at,new NoiseTerrain.Level(bounds.minY(),bounds.sections()*16),new int[]{1},42,quart,props);
            columns.put(at,new FreshStockDecoration.Column(terrain,new SavedChunkTicks.Queues(List.of(),List.of())));
        }
        return columns;
    }
    private static final class Jobs extends AbstractExecutorService{
        final ArrayDeque<Runnable> pending=new ArrayDeque<>();
        void next(){pending.removeFirst().run();}
        public void execute(Runnable task){pending.addLast(task);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}

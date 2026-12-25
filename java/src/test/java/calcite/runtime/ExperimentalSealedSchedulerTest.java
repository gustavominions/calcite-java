package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real owner reservation, pure stock engine and sealed save fixture; explicit opt-in only. */
public final class ExperimentalSealedSchedulerTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=ticks();
    private static final ChunkPos A=new ChunkPos(-33,31), B=new ChunkPos(-32,31), C=new ChunkPos(-31,31),
            INDEPENDENT=new ChunkPos(160,160), FOREIGN=new ChunkPos(-17,25);

    public static void main(String[] args)throws Exception {
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){StandaloneSkip.missing(String.join(", ",keys));return;}
        var root=Files.createTempDirectory("calcite-live-optin-fixture");
        try {
            SavedWorldStartTest.setUp(root);
            configure(root);
            var surfaces=SurfaceAssets.open(Path.of(System.getenv(keys[0])));
            var carvers=CarverAssets.open(Path.of(System.getenv(keys[1])));
            var facts=Path.of(System.getenv(keys[2]));var bundle=Path.of(System.getenv(keys[4]));
            var structures=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(System.getenv(keys[3])),bundle),
                    JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
            try(var world=SavedWorldStart.open(root)) {
                var owner=world.stockGeneration(DIM,surfaces,carvers,facts,structures);
                check(owner.supportsFreshBatchShape(),"exact stock shape unavailable");
                var defaults=new TicketedStockWorld.Spec(owner,TICKS,w->{throw new AssertionError("not a running world");},
                        2,2,3,3,()->true,ignored->{});
                check(!defaults.sealedFreshGroups()&&defaults.withSealedFreshGroups().sealedFreshGroups(),"opt-in changed ordinary default");
                var real=world.openStockChunkStorage(DIM,owner.settings(),TICKS,FreshStockLighting::project);
                real.publishIfAbsent(INDEPENDENT,fixture(INDEPENDENT),new AtomicBoolean(true)).orElseThrow();
                trial(owner,real);
            }
            uncertain(root.resolve("fenced"),surfaces,carvers,facts,structures);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void trial(StockWorldGeneration owner,TicketedStockChunks.Storage real)throws Exception {
        var trace=Collections.synchronizedList(new ArrayList<String>());
        var loaded=ConcurrentHashMap.<ChunkPos>newKeySet();
        var captured=new CountDownLatch(1);var release=new CountDownLatch(1);
        var secondEntered=new CountDownLatch(1);var secondRelease=new CountDownLatch(1);
        var ref=new java.util.concurrent.atomic.AtomicReference<TicketedStockChunks.Storage.SealedFreshReadSet>();
        var stale=new AtomicBoolean();
        var requery=new AtomicBoolean();
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return real.load(p);}
            public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate generate)throws IOException{
                loaded.add(p);trace.add("ordinary-load "+p);return real.load(p,permit,generate);
            }
            public List<ChunkNbtDocument> neighbors(ChunkPos p)throws IOException{
                var docs=real.neighbors(p);
                var g=ref.get();
                if(g!=null&&p.equals(g.lanes().get(1).position())&&docs.stream().anyMatch(d->d.position().equals(g.lanes().getFirst().position())))
                    requery.set(true);
                return docs;
            }
            public Optional<SealedFreshReadSet> captureSealedFreshReadSets(List<FreshLane> lanes,int slots)throws IOException{
                var group=real.captureSealedFreshReadSets(lanes,slots);
                check(group.isPresent()&&slots==3&&lanes.size()==3,"expected exactly three reserved physical slots");
                ref.set(group.orElseThrow());trace.add("seal "+lanes.stream().map(FreshLane::position).toList());
                captured.countDown();await(release);return group;
            }
            public FreshPublication publishSealedFresh(SealedFreshReadSet group,FreshLane lane,FreshStockLighting.Generated row)throws IOException{
                if(lane==group.lanes().get(1)){secondEntered.countDown();await(secondRelease);}
                var result=real.publishSealedFresh(group,lane,row);
                trace.add("sealed-"+result.status()+" "+lane.position());
                if(lane==group.lanes().get(1)&&result.status()==FreshStatus.STALE)stale.set(true);
                return result;
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated row,AtomicBoolean permit)throws IOException{
                trace.add("ordinary-publish "+p);return real.publishIfAbsent(p,row,permit);
            }
            public void save(ChunkPos p,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permit)throws IOException{
                real.save(p,expected,updated,permit);
            }
        };
        var executor=Executors.newFixedThreadPool(3);
        var tick=new java.util.concurrent.atomic.AtomicLong(100);
        try(var level=new TicketedStockLevel(2,2,storage,owner,executor,true,TICKS,tick::getAndIncrement,BOUNDS,true)) {
            var queue=new PlayerChunkWorkQueue(level);
            level.restoreTickets(List.of(ticket(A),ticket(B),ticket(C)));
            var errors=new ArrayList<IOException>();
            queue.advance(3,(p,e)->errors.add(e));
            await(captured);
            var lanes=ref.get().lanes();
            var first=lanes.getFirst();var second=lanes.get(1);var canceled=lanes.getLast();
            check(level.inFlight()==3&&level.flightLimit()==3,"group did not occupy original logical slots");
            check(first.permitted()!=second.permitted()&&second.permitted()!=canceled.permitted(),"permits aliased");

            // The graph is owner-confined. Remove the disposable PREGEN ticket exactly
            // as expiry/removal would, then settle before asking for its replacement.
            remove(level,canceled.position());
            check(!canceled.permitted().get()&&first.permitted().get()&&second.permitted().get(),"withdrawal did not isolate original lane");
            level.restoreTickets(List.of(ticket(canceled.position())));
            check(!level.startWork(canceled.position(),true),"replacement started before withdrawn group future acknowledged");
            remove(level,canceled.position());
            level.restoreTickets(List.of(ticket(INDEPENDENT)));
            queue.advance(4,(p,e)->errors.add(e));
            check(!loaded.contains(INDEPENDENT),"ordinary queued work started into occupied logical slots");
            release.countDown();

            // First anchor is already completed before the second callback is received;
            // second callback is held here while independent saved load uses the freed slot.
            await(secondEntered);
            poll(level,queue,errors,()->level.available(first.position())&&level.available(INDEPENDENT));
            check(!level.available(second.position()),"second lane admitted before storage receipt");
            var frontier=frontier(level);
            long firstOrder=frontier.readyOrder(first.position());
            check(firstOrder>0&&frontier.readyOrder(INDEPENDENT)>firstOrder,"owner did not admit first/independent bodies in observed order");

            // Another ordinary storage writer changes a touched region while the
            // second lane holds its old snapshot. It must fall back to a new read.
            real.publishIfAbsent(FOREIGN,fixture(FOREIGN),new AtomicBoolean(true)).orElseThrow();
            secondRelease.countDown();
            poll(level,queue,errors,()->level.available(second.position()));
            check(stale.get()&&requery.get(),"foreign change did not force ordinary saved-input requery");
            check(frontier.readyOrder(second.position())>frontier.readyOrder(INDEPENDENT),"second lane bypassed owner admission");
            check(real.load(canceled.position()).isEmpty()&&!level.available(canceled.position()),"withdrawn group member reached storage or holder");
            for(var active:List.of(first,second)) {
                var persisted=real.load(active.position()).orElseThrow();
                check(Arrays.equals(level.full(active.position()).orElseThrow().packet().encode(),persisted.packet().encode()),
                        "owner packet differs from actual saved packet");
                long time=((LongTag)persisted.document().tag().children().get("LastUpdate")).value();
                check(time==100+lanes.indexOf(active),"ordinary fallback lost original game-time reservation");
            }
            System.out.println("Experimental scheduler: "+trace);
        }finally{
            release.countDown();secondRelease.countDown();executor.shutdownNow();
            check(executor.awaitTermination(90,TimeUnit.SECONDS),"experimental worker did not return");
        }
    }

    /** Inject a genuine failure after the ordinary durable entity-sidecar boundary.
     * The group must stop, propagate the uncertainty and never publish its second terrain. */
    private static void uncertain(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                                  StockWorldGeneration.Structures structures)throws Exception {
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);configure(root);
        try(var world=SavedWorldStart.open(root)) {
            var owner=world.stockGeneration(DIM,surfaces,carvers,facts,structures);
            var real=world.openStockChunkStorage(DIM,owner.settings(),TICKS,FreshStockLighting::project);
            var groupRef=new java.util.concurrent.atomic.AtomicReference<TicketedStockChunks.Storage.SealedFreshReadSet>();
            var attempted=ConcurrentHashMap.<ChunkPos>newKeySet();
            var sealedCalls=new java.util.concurrent.atomic.AtomicInteger();
            var storage=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return real.load(p);}
                public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen)throws IOException{
                    attempted.add(p);return real.load(p,permit,gen);
                }
                public List<ChunkNbtDocument> neighbors(ChunkPos p)throws IOException{return real.neighbors(p);}
                public Optional<SealedFreshReadSet> captureSealedFreshReadSets(List<FreshLane> lanes,int slots)throws IOException{
                    var captured=real.captureSealedFreshReadSets(lanes,slots);
                    groupRef.set(captured.orElseThrow());return captured;
                }
                public FreshPublication publishSealedFresh(SealedFreshReadSet group,FreshLane lane,FreshStockLighting.Generated row)throws IOException{
                    check(sealedCalls.incrementAndGet()==1,"more than one speculative publication after failure");
                    var at=lane.position();
                    var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                            "Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16+1.0),new DoubleTag(64),new DoubleTag(at.z()*16+1.0))),
                            "UUID",new IntArrayTag(new int[]{1,2,3,4})));
                    var invalid=new FreshStockLighting.Generated(row.full(),row.document(),List.of(entity),
                            Map.of(999,new PoiChunkData.Section(true,List.of())));
                    return real.publishSealedFresh(group,lane,invalid);
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated row,AtomicBoolean permit)throws IOException{
                    throw new AssertionError("fenced ordinary fallback attempted publication");
                }
                public void save(ChunkPos p,ChunkNbtDocument a,ChunkNbtDocument b,AtomicBoolean permit)throws IOException{
                    real.save(p,a,b,permit);
                }
            };
            var executor=Executors.newFixedThreadPool(2);
            try(var level=new TicketedStockLevel(2,2,storage,owner,executor,true,TICKS,()->500,BOUNDS,true)) {
                level.restoreTickets(List.of(ticket(A),ticket(B)));
                var queue=new PlayerChunkWorkQueue(level);
                var errors=new HashMap<ChunkPos,IOException>();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
                while(errors.size()<2){
                    queue.advance(2,errors::putIfAbsent);
                    check(System.nanoTime()<deadline,"uncertain failure did not return both lane futures");
                    Thread.sleep(2);
                }
                var first=groupRef.get().lanes().getFirst().position();var second=groupRef.get().lanes().getLast().position();
                check(errors.get(first) instanceof SavedWorldStart.SaveWriteUncertain,"first future lost uncertainty");
                check(errors.get(second).getMessage().contains("fenced")&&attempted.contains(second),"remaining ordinary fallback ignored existing fence");
                check(sealedCalls.get()==1&&!level.available(first)&&!level.available(second),"uncertain save reached owner");
                var realm=root.resolve("dimensions/minecraft/overworld");
                check(slot(realm.resolve("entities"),first).isPresent(),"partial entity sidecar fixture didn't commit");
                check(slot(realm.resolve("region"),first).isEmpty()&&slot(realm.resolve("region"),second).isEmpty(),
                        "terrain written after uncertain sidecar failure");
                System.out.println("Experimental scheduler: first uncertain sidecar failure; second ordinary load fenced");
            }finally{
                executor.shutdownNow();check(executor.awaitTermination(90,TimeUnit.SECONDS),"uncertain worker did not return");
            }
        }
    }
    private static Optional<byte[]> slot(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }

    private static void poll(TicketedStockLevel level,PlayerChunkWorkQueue queue,List<IOException> errors,
                             java.util.function.BooleanSupplier condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
        while(!condition.getAsBoolean()) {
            if(!errors.isEmpty())throw errors.getFirst();
            check(System.nanoTime()<deadline,"owner condition timed out");
            queue.advance(4,(p,e)->errors.add(e));
            Thread.sleep(2);
        }
        if(!errors.isEmpty())throw errors.getFirst();
    }
    private static TicketSavedData.Restored ticket(ChunkPos p){return new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33));}
    private static void remove(TicketedStockLevel level,ChunkPos at)throws Exception {
        var field=TicketedStockLevel.class.getDeclaredField("graph");field.setAccessible(true);
        var graph=(ChunkDistanceManager)field.get(level);
        graph.removeTicket(at.pack(),Type.PREGEN,33);
        var dirty=TicketedStockLevel.class.getDeclaredField("dirty");dirty.setAccessible(true);dirty.setBoolean(level,true);
        level.settleBetweenTicks();
    }
    private static TicketedStockChunks frontier(TicketedStockLevel level)throws Exception{
        var f=TicketedStockLevel.class.getDeclaredField("chunks");f.setAccessible(true);return (TicketedStockChunks)f.get(level);
    }
    private static FreshStockLighting.Generated fixture(ChunkPos at)throws IOException {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(fields));
        var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);
        return new FreshStockLighting.Generated(new FreshStockLighting.Full(loaded.packet(),TICKS.read(at,doc.tag()),doc),doc,List.of(),Map.of());
    }
    private static void configure(Path root)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        Named named;
        try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(file))){
            named=NbtCodec.readNamed(input.readAllBytes(),NbtCodec.DEFAULT_LIMITS);
        }
        var metadata=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)metadata.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(DIM)));
        dimensions.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",source)))));
        data.put("dimensions",new CompoundTag(dimensions));data.put("generate_structures",new ByteTag((byte)0));
        metadata.put("data",new CompoundTag(data));
        try(var stream=new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))){
            stream.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(metadata))));
        }
    }
    private static SavedChunkTicks ticks(){
        var blocks=VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names(){
            public String name(int id){var text=blocks.commandText(id);int n=text.indexOf('[');return n<0?text:text.substring(0,n);}
            public int id(String key){return blocks.blockStates().decode(new StringTag(key));}
        },new SavedChunkTicks.Names(){
            public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException();};}
            public int id(String name){return switch(name){case "minecraft:water"->1;case "minecraft:lava"->2;default->throw new IllegalArgumentException();};}
        });
    }
    private static void await(CountDownLatch latch)throws IOException{
        try{if(!latch.await(180,TimeUnit.SECONDS))throw new IOException("test latch timed out");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}

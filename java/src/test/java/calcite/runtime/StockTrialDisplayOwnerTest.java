package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockEntityDataPacket;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Authored stock display constructor receipts and actual held trial spawn-data publication. */
public final class StockTrialDisplayOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld",WAIT="waiting_for_players",INACTIVE="inactive";
    private static final List<String[]> ROWS=new ArrayList<>();
    private static String[] FINAL;
    private static BlockPos pos(int id){return new BlockPos(1+id%8*2,5,1+id/8*2);}
    private static boolean omen(int id){return ROWS.get(id)[3].endsWith("/ominous");}
    private static int state(String phase,boolean omen){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:trial_spawner"),"properties",
                new CompoundTag(Map.of("trial_spawner_state",new StringTag(phase),"ominous",new StringTag(""+omen))))));
    }
    private static CompoundTag row(int id,CompoundTag spawn){
        var p=pos(id);var name=ROWS.get(id)[3];String base=name.substring(0,name.lastIndexOf('/'));
        var f=new HashMap<String,Tag>();if(spawn!=null)f.put("spawn_data",spawn);
        f.put("id",new StringTag("minecraft:trial_spawner"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));f.put("normal_config",new StringTag(base+"/normal"));
        f.put("ominous_config",new StringTag(base+"/ominous"));
        return new CompoundTag(f);
    }
    private static CompoundTag initial(int id){
        var empty=row(id,null);
        return Boolean.parseBoolean(ROWS.get(id)[4])?row(id,StockTrialSpawnerProfile.named(empty).spawnAt(omen(id),0)):empty;
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String hash(CompoundTag raw)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(raw)));
    }
    private static void cuts(LivePlayWorld world,Columns disk,int start,int end)throws Exception{
        // Read and decode the same immutable physical column once per cut,
        // not once per independently checked block entity.
        var physical=disk.read(COL).orElseThrow();
        var data=((ListTag)physical.tag().children().get("block_entities")).elements();
        var cells=SavedChunkFeed.decodeStock(physical,BOUNDS).world();
        for(int id=start;id<end;id++){
            var p=pos(id);var actual=world.blockEntity(p).orElseThrow();var ref=ROWS.get(id);
            eq(world.state(p).orElseThrow(),state(WAIT,omen(id)));
            eq(hash(actual),ref[6]);eq(hash((CompoundTag)actual.children().get("spawn_data")),ref[5]);
            eq(hash((CompoundTag)data.get(id)),ref[6]);eq(cells.block(p.x(),p.y(),p.z()),state(WAIT,omen(id)));
        }
    }
    private static void packetCuts(LiveBlockPublications pubs,LivePlayWorld world,int start,int end)throws Exception{
        var seen=new HashSet<Integer>();
        for(var receipt:pubs.drain())if(!receipt.light()&&receipt.effect()==null){
            var p=receipt.body();PlayBlockEntityDataPacket packet;
            try{packet=PlayBlockEntityDataPacket.decode(p);}catch(IOException other){continue;}
            int id=(packet.position().x()-1)/2+8*((packet.position().z()-1)/2);
            check(id>=start&&id<end&&seen.add(id),"single exact trial data packet");
            eq(packet.type(),R.blockEntityType("minecraft:trial_spawner"));
            var saved=world.blockEntity(pos(id)).orElseThrow();var projected=FreshStockLighting.project(COL,saved,false).orElseThrow();
            eq(hash(packet.updateTag()),hash((CompoundTag)projected.data()));
        }
        eq(seen.size(),end-start);
    }
    private static void run()throws Exception{
        var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        var folder=Files.createTempDirectory("stock-trial-display");var disk=new Columns(Files.createDirectory(folder.resolve("terrain")));
        var age=new AtomicLong();var enabled=new AtomicBoolean();int total=ROWS.size();
        try{
            for(int pass=0;pass<2;pass++){
                var levelRng=new StockLevelRandom(9123);var startRandom=levelRng.snapshot();
                var ids=new StockEntityIds();var counter=new RegionCounters.Seeds(null,0);
                var reservations=new StockConstructorReservations(counter,1234);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var station=new LiveStockStations[1];var trial=new LiveStockTrialSpawners[1];
                var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{station[0].tick(cols,null,null,null,null,null,null,trial[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)pubs.sink(DIM).accept(e);bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("trial display must not drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("trial display not a spawn event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("trial display sound");}
                        public void blockChanged(BlockPos p){}
                    },levelRng,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32);
                    var entityDisk=new ItemEntityAnvil(folder.resolve("entities-"+pass));
                    var items=new LiveItemEntities(physics,entityDisk,ids,()->{throw new AssertionError("trial display has no live UUID");});
                    items.bindNativeSavedConstructorReservations(reservations);
                    station[0]=new LiveStockStations(world,level,blocks,null);
                    trial[0]=new LiveStockTrialSpawners(world,level,blocks,fluids,enabled::get,pubs,DIM);
                    trial[0].display(items::stockTrialDisplayReady,items::reserveStockTrialDisplay);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        // Inactive display is a native constructor even while
                        // the spawner gamerule is false; waiting does not draw.
                        enabled.set(false);age.set(1);sim.tickAt(true,1,0);
                        cuts(world,disk,0,28);for(int id=0;id<28;id++)check(trial[0].hasDisplay(pos(id)),"display made");
                        for(int id=28;id<total;id++){
                            eq(world.blockEntity(pos(id)),Optional.of(initial(id)));
                            check(!trial[0].hasDisplay(pos(id)),"waiting did not allocate display");
                        }
                        eq(levelRng.snapshot().seed(),Long.parseLong(ROWS.get(27)[7]));
                        eq(counter.snapshot().next(),Long.parseLong(ROWS.get(27)[9]));
                        packetCuts(pubs,world,0,28);
                        // Native getOrCreateNextSpawnData marks the ordinary
                        // waiting row updated without a state transition.
                        enabled.set(true);age.set(2);sim.tickAt(true,2,0);
                        cuts(world,disk,0,total);
                        eq(levelRng.snapshot().seed(),Long.parseLong(ROWS.get(total-1)[7]));
                        eq(counter.snapshot().next(),Long.parseLong(ROWS.get(total-1)[9]));
                        packetCuts(pubs,world,28,56);
                        age.set(3);sim.tickAt(true,3,0);eq(pubs.drain(),List.of());
                        eq(levelRng.snapshot().seed(),Long.parseLong(ROWS.get(total-1)[7]));
                        // Observe the actual next shared constructor receipt,
                        // after all 28 authored display constructors.
                        eq(items.reserveStockTrialDisplay().orElseThrow(),Long.parseLong(FINAL[2]));
                        eq(counter.snapshot().next(),Long.parseLong(FINAL[3]));
                        eq(ids.getAsInt(),Integer.parseInt(FINAL[1])+1);
                    }else{
                        age.set(4);sim.tickAt(true,4,0);
                        cuts(world,disk,0,total);
                        for(int id=0;id<total;id++)check(!trial[0].hasDisplay(pos(id)),"cold WAIT did not remake display");
                        eq(levelRng.snapshot(),startRandom);eq(counter.snapshot().next(),0L);
                        eq(ids.getAsInt(),1);eq(pubs.drain(),List.of());
                    }
                    check(items.mobViews().isEmpty()&&items.views().isEmpty()&&items.orbViews().isEmpty(),"display never becomes a live entity");
                    trial[0].unload(new BlockPos.ChunkPos(0,0));
                    for(int id=0;id<total;id++)check(!trial[0].hasDisplay(pos(id)),"block entity lifetime released");
                }
            }
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        var lines=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-trial-display-native.tsv"));
        for(var line:lines){var r=line.split("\t");if(r[0].equals("P"))ROWS.add(r);else FINAL=r;}
        eq(ROWS.size(),56);run();
        System.out.println("28 actual authored display constructors, 28 waiting markUpdated rows, 42 exact native weighted draws, 56 exact native Packed cold rows and 56 Java final BE update receipts; same shared constructor stream, no live entity admitted");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0)for(int n=0;n<ROWS.size();n++){
                        var at=pos(n);palette.set(at.x(),at.y()&15,at.z(),state(n<28?INACTIVE:WAIT,omen(n)));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){var rows=new ArrayList<Tag>();for(int n=0;n<ROWS.size();n++)rows.add(initial(n));f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical trial display compare");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

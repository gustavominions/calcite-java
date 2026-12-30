package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.EntityUuids;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockEntityDataPacket;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native current_mobs dead/distance owner on actual existing physical residents. */
public final class StockTrialTrackedResidentOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private record Case(int id,boolean enabled,boolean guard,String phase,String next,CompoundTag mob,CompoundTag before,CompoundTag after){
        BlockPos pos(){return new BlockPos(2+id%4*3,5,2+id/4*3);}
        UUID uuid(){return EntityUuids.read(mob.children().get("UUID"));}
        Vec3 position(){return LiveItemEntities.savedPosition(mob.children().get("Pos"));}
        ChunkPos column(){var p=position();return ChunkPos.containing(p.x(),p.z());}
    }
    private static int state(String phase){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:trial_spawner"),"properties",
                new CompoundTag(Map.of("trial_spawner_state",new StringTag(phase),"ominous",new StringTag("false"))))));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static CompoundTag tag(String hex)throws IOException{return (CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(hex));}
    private static void exact(CompoundTag a,CompoundTag b)throws IOException{
        check(Arrays.equals(NbtCodec.writeNetwork(a),NbtCodec.writeNetwork(b)),"native ordered body "+a+" != "+b);
    }
    private static void cuts(LivePlayWorld world,Columns disk,List<Case> cases)throws Exception{
        var doc=disk.read(COL).orElseThrow();var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        var cells=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        for(int i=0;i<cases.size();i++){
            var c=cases.get(i);eq(world.state(c.pos()).orElseThrow(),state(c.next()));
            eq(cells.block(c.pos().x(),c.pos().y(),c.pos().z()),state(c.next()));
            exact(world.blockEntity(c.pos()).orElseThrow(),c.after());exact((CompoundTag)rows.get(i),c.after());
        }
    }
    private static void physicalResidents(ItemEntityAnvil disk,Map<ChunkPos,List<CompoundTag>> bodies)throws IOException{
        for(var entry:bodies.entrySet()){
            var actual=disk.read(entry.getKey()).entities();var expected=entry.getValue();
            eq(actual.size(),expected.size());for(int i=0;i<actual.size();i++)exact(actual.get(i),expected.get(i));
        }
    }
    private static void run(List<Case> cases)throws Exception{
        boolean enabled=cases.getFirst().enabled();
        var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        var folder=Files.createTempDirectory("stock-trial-tracked");
        var disk=new Columns(Files.createDirectory(folder.resolve("terrain")),cases);
        var entities=new ItemEntityAnvil(folder.resolve("entities"));
        var bodies=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        for(var c:cases)if(c.id()!=6)bodies.computeIfAbsent(c.column(),p->new ArrayList<>()).add(c.mob());
        for(var entry:bodies.entrySet())check(entities.initializeIfAbsent(entry.getKey(),entry.getValue(),1,()->{}),"physical native resident roots");
        var age=new AtomicLong(999);
        try{
            for(int pass=0;pass<2;pass++){
                var ids=new StockEntityIds();var counter=new StockConstructorReservations(new RegionCounters.Seeds(9181L,0),1);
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
                    var holds=new LinkedHashSet<ChunkPos>();holds.add(COL);holds.addAll(bodies.keySet());
                    level.restoreTickets(holds.stream().map(p->new TicketSavedData.Restored(p,new Ticket(Type.FORCED,31))).toList());
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)pubs.sink(DIM).accept(e);bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var noDraw=new RandomGenerator(){public long nextLong(){throw new AssertionError("unsupported trial spawn/item draw");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unowned trial drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unowned spawn/detection event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("no shutter during tracked turn");}
                        public void blockChanged(BlockPos p){}
                    },noDraw,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32);
                    var items=new LiveItemEntities(physics,entities,ids,()->{throw new AssertionError("no new resident UUID");});
                    items.bindNativeSavedConstructorReservations(counter);
                    for(var at:bodies.keySet()){items.activate(at);check(level.entitiesListed(at),"actual held resident listing "+at);}
                    eq(items.mobViews().size(),cases.size()-(enabled?1:0));
                    for(var c:cases){
                        var body=items.mobViews().stream().filter(v->v.uuid().equals(c.uuid())).findFirst();
                        if(c.id()==6){check(body.isEmpty(),"missing body never loaded");continue;}
                        var view=body.orElseThrow();eq(view.position(),c.position());
                        eq(view.health(),((FloatTag)c.mob().children().get("Health")).value());
                        var receipt=items.trackedTrialZombie(c.uuid(),level::entitiesListed);
                        if(c.id()==7||c.id()==8)eq(receipt,null);
                        else check(receipt!=null,"actual resident available for trial "+c.id());
                    }
                    station[0]=new LiveStockStations(world,level,blocks,null);
                    trial[0]=new LiveStockTrialSpawners(world,level,blocks,fluids,()->enabled,pubs,DIM);
                    trial[0].tracked(uuid->items.trackedTrialZombie(uuid,level::entitiesListed));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    age.set(pass==0?1000:1001);sim.tickAt(true,age.get(),0);
                    cuts(world,disk,cases);physicalResidents(entities,bodies);
                    int packets=0;
                    for(var receipt:pubs.drain())if(!receipt.light()&&receipt.effect()==null){
                        try{var packet=PlayBlockEntityDataPacket.decode(receipt.body());eq(packet.type(),R.blockEntityType("minecraft:trial_spawner"));packets++;}
                        catch(IOException notBlockEntity){/* actual state/section update */}
                    }
                    eq(packets,pass==0?(int)cases.stream().filter(c->!c.next().equals(c.phase())).count():0);
                    // No entity writes, no new IDs and no deletion were
                    // invented by this trial owner across the cold cut.
                    eq(items.mobViews().size(),cases.size()-(enabled?1:0));
                    eq(ids.getAsInt(),cases.size()-(enabled?1:0)+1);
                }
            }
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        var rows=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-trial-tracked-native.tsv"));
        var cases=new ArrayList<Case>();
        for(var line:rows){var p=line.split("\t");cases.add(new Case(Integer.parseInt(p[1]),Boolean.parseBoolean(p[2]),Boolean.parseBoolean(p[3]),
                p[4],p[5],tag(p[6]),tag(p[7]),tag(p[8])));}
        eq(cases.size(),16);
        run(cases.stream().filter(Case::enabled).toList());run(cases.stream().filter(c->!c.enabled()).toList());
        System.out.println("10 actual native tracked-resident physical trial decisions, 6 guarded unowned cases, strict 47-block/dead and disabled pre-state reset, cold exact held row/entity bodies, no spawn/detection draw");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final List<Case> cases;Columns(Path dir,List<Case> cases){this.dir=dir;this.cases=cases;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0)for(var c:cases){var at=c.pos();palette.set(at.x(),at.y()&15,at.z(),state(c.phase()));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))f.put("block_entities",new ListTag(10,cases.stream().map(c->(Tag)c.before()).toList()));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical current trial compare");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

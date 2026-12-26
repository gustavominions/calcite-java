package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayBlockActionPackets;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native reentrant plain-source sponge BFS through the actual held production receipt. */
public final class StockSourceSpongeReentrantTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos SOURCE=new BlockPos(6,12,6);
    private static final int AIR=state("air"),WET=state("wet_sponge"),DRY=state("sponge"),WATER=state("water");
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String xyz(BlockPos p){return p.x()+","+p.y()+","+p.z();}
    private record Case(String name,int count,boolean refuse){
        Set<BlockPos> water(){
            var out=new HashSet<BlockPos>();out.add(SOURCE.offset(1,0,0));
            switch(name){
                case "two"->out.add(SOURCE.offset(-1,0,0));
                case "cross"->{for(var face:FlowingFluid.Direction.values())out.add(face.move(SOURCE));
                    out.add(SOURCE.offset(1,-1,0));out.add(SOURCE.offset(-1,-1,0));out.add(SOURCE.offset(0,-1,-1));out.add(SOURCE.offset(0,1,1));}
                case "depth"->{out.add(SOURCE.offset(0,0,-1));for(int x=2;x<=7;x++)out.add(SOURCE.offset(x,0,0));}
                case "outer"->{out.add(SOURCE.offset(0,0,-1));out.add(SOURCE.offset(0,0,-2));}
                case "shaped"->out.add(SOURCE.offset(-1,0,0));
                case "remote"->{out.clear();out.add(new BlockPos(16,12,6));out.add(new BlockPos(14,12,6));}
                case "lake"->{for(int x=0;x<13;x++)for(int z=0;z<13;z++)if(x!=6||z!=6)out.add(new BlockPos(x,12,z));}
                default->throw new AssertionError();
            }
            return Set.copyOf(out);
        }
        boolean staleOnly(){return water().size()==count;}
    }
    private static List<Case> cases(){return List.of(new Case("two",2,false),new Case("cross",10,false),new Case("depth",7,false),new Case("lake",65,true));}
    private static int savedBlock(ChunkNbtDocument doc,BlockPos p)throws IOException{return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);}
    private static void beforeReceipt(ChunkNbtDocument doc,Case c)throws IOException{
        check(savedBlock(doc,SOURCE)==AIR,"original source air");for(var p:c.water())check(savedBlock(doc,p)==WATER,"original source water");
    }
    private static Set<BlockPos> finalReceipt(ChunkNbtDocument doc,Case c)throws IOException{
        check(savedBlock(doc,SOURCE)==WET,"physical final wet");var removed=new HashSet<BlockPos>();
        for(var p:c.water()){int state=savedBlock(doc,p);if(state==AIR)removed.add(p);else check(state==WATER,"only plain source removal");}
        check(removed.size()==c.count,"actual physical cap/depth "+removed.size());return removed;
    }
    public static void main(String[] args)throws Exception{
        for(Case c:cases())run(c);
        guardControls();
        System.out.println("stock reentrant sponge BFS: 4 real Anvil geometries, 84 ordered water removals, native nested collector deferred timers between two sounds, cap65/depth6, 1 denied atomic lake write/retry, cold restore/stale tick execution, 4 strict frontier controls, no extra effects/RNG");
    }
    private static void run(Case c)throws Exception{
        var dir=Files.createTempDirectory("stock-sponge-bfs");var disk=new Columns(dir,c);var age=new AtomicLong(0);
        var removals=new LinkedHashSet<BlockPos>();var firstTimers=new LinkedHashSet<BlockPos>();var trace=new ArrayList<String>();var sounds=new AtomicInteger();
        var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var fref=new LiveFluidWorld[1];var coldTicks=new ArrayList<BlockPos>();
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds("minecraft:overworld");
        try{
            for(int pass=0;pass<2;pass++){
                boolean cold=pass==1;
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no block timer");}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){
                            check(cold&&c.staleOnly()&&t.tick().kind()==1&&wref[0].state(t.tick().position()).orElseThrow()==AIR,"cold stale water tick in original order");
                            coldTicks.add(t.tick().position());FlowingFluid.tick(fref[0],1,t.tick().position());
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        check(!cold&&e.block()!=null&&sounds.get()==0,"ordinary source outward only");var packed=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(packed.x(),packed.y(),packed.z());
                        if(at.equals(SOURCE)){
                            check(removals.size()==c.count&&e.block().stateId()==WET&&wref[0].updateFlags()==2,"native final wet after water");trace.add("S:wet:2");
                        }else{
                            check(c.water().contains(at)&&removals.add(at)&&e.block().stateId()==AIR&&wref[0].updateFlags()==11,"native ordered plain water edit");
                            trace.add("W:"+xyz(at)+":11");
                            var ticks=wref[0].spongeWaterTicks(at,AIR,11);check(ticks!=null,"real matched intermediate water receipt");
                            for(var timer:ticks){trace.add("T:"+xyz(timer));firstTimers.add(timer);}
                        }
                        try{check(finalReceipt(disk.read(CENTER).orElseThrow(),c).containsAll(removals),"entire pair saved before first outward");}catch(IOException x){throw new java.io.UncheckedIOException(x);}
                        pubs.sink("minecraft:overworld").accept(e);bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var random=new RandomGenerator(){public long nextLong(){throw new AssertionError("no sponge randomness");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(!cold&&p.equals(SOURCE)&&id.equals("minecraft:block.sponge.absorb")&&volume==1&&pitch==1&&sounds.incrementAndGet()<=2&&removals.size()==c.count,"two actual absorb sounds only after final wet");
                            trace.add("A:block.sponge.absorb");pubs.stockBlockSound("minecraft:overworld",p,id,volume,pitch,seeds.getAsLong());
                            if(sounds.get()==1){
                                var ticks=wref[0].spongeWaterTicks(SOURCE,WET,2);check(ticks!=null,"real queued inner neighbor receipt");
                                for(var timer:ticks){trace.add("T:"+xyz(timer));firstTimers.add(timer);}
                            }
                        }
                    },random,1,2,false,true,false);fref[0]=fluids;
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                    if(!cold){
                        beforeReceipt(disk.read(CENTER).orElseThrow(),c);
                        if(c.refuse()){
                            try{world.replace(SOURCE,DRY,3);throw new AssertionError("expected atomic source batch refusal");}
                            catch(IOException failure){check(failure.getMessage().contains("expected atomic BFS refusal"),"specific refusal");}
                            beforeReceipt(disk.read(CENTER).orElseThrow(),c);check(removals.isEmpty()&&firstTimers.isEmpty()&&sounds.get()==0&&pubs.drain().isEmpty(),"no partial publication/timers on refusal");
                            world.flush();world.flush();
                        }else check(world.replace(SOURCE,DRY,3).isPresent(),"actual ordinary sponge placement");
                        check(removals.size()==c.count&&sounds.get()==2&&world.state(SOURCE).orElseThrow()==WET,"complete actual placement receipt");
                        var output=pubs.drain();var cells=new HashMap<Long,Integer>();
                        for(var p:output)if(!p.light()&&p.effect()==null){
                            try{var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(p.body());cells.put(update.packedPosition(),update.stateId());}
                            catch(calcite.wire.ProtocolException x){var packet=PlayWorldPackets.readSectionBlocks(p.body());for(var block:packet.blocks())cells.put(packet.position().block(block.index()).pack(),block.stateId());}
                        }
                        var expected=new HashMap<Long,Integer>();expected.put(SOURCE.pack(),WET);for(var at:removals)expected.put(at.pack(),AIR);
                        check(cells.equals(expected),"coalesced packets contain exactly final stock cells");
                        var sound=output.stream().filter(p->p.effect()!=null).toList();check(sound.size()==2,"two sound packets");
                        var expectedSeeds=LiveBlockPublications.soundSeeds();
                        for(var packet:sound){
                            var expectedSound="78c608040000003400000064000000343f8000003f800000"+HexFormat.of().toHexDigits(expectedSeeds.getAsLong());
                            check(HexFormat.of().formatHex(packet.body()).equals(expectedSound),"native registered sound bytes "+HexFormat.of().formatHex(packet.body()));
                        }
                    }else{
                        check(finalReceipt(disk.read(CENTER).orElseThrow(),c).equals(removals),"cold exact source state");
                        if(c.staleOnly()){
                            age.set(4);sim.tickAt(true,4,0);check(coldTicks.isEmpty(),"stale source timers not early");
                            age.set(5);sim.tickAt(true,5,0);check(coldTicks.equals(List.copyOf(firstTimers)),"actual cold stale timer order "+coldTicks);
                        }
                    }
                }
                var after=disk.read(CENTER).orElseThrow();check(finalReceipt(after,c).equals(removals),"cold exact physical final cells");
                var queues=TICKS.read(CENTER,after.tag());var wanted=firstTimers.stream().map(p->new Saved(1,p,5,0)).toList();
                check(queues.blocks().isEmpty()&&queues.fluids().equals(cold&&c.staleOnly()?List.of():wanted),"physical ordered fluid queues "+queues.fluids()+" expected "+wanted);
            }
            check(disk.saves.get()==1,"one physical source batch");
            System.out.println(c.name()+"|"+removals.size()+"|"+String.join(";",trace)+"|"+String.join(";",firstTimers.stream().map(StockSourceSpongeReentrantTest::xyz).toList()));
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    /** Actual held frontier checks alone; unsupported general absorption is not invoked. */
    private static void guardControls()throws Exception{
        for(String guard:List.of("outer","shaped","remote","budget")){
            var c=new Case(guard.equals("budget")?"two":guard,0,false);var dir=Files.createTempDirectory("sponge-frontier-guard");var disk=new Columns(dir,c);var age=new AtomicLong(0);
            var wref=new LivePlayWorld[1];
            try{
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{throw new AssertionError("guard must not edit");});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError();}},1,2,false,true,false);
                    var owner=new LiveWaterBlocks(world,fluids,n->n,p->{throw new AssertionError();});owner.spongeNeighborBudget(guard.equals("budget")?0:512);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                    var at=guard.equals("remote")?new BlockPos(15,12,6):SOURCE;
                    for(var water:c.water())check(world.state(water).orElseThrow()==WATER,"real held guard water");
                    check(world.state(at).orElseThrow()==AIR&&owner.reentrantSourceSponge(at,AIR,DRY,3)==null,"strict sponge guard "+guard);
                }
                check(disk.saves.get()==0,"no special-path guard mutation");
            }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        }
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        private final Path dir;private final Case c;private boolean refuse;private final AtomicInteger saves=new AtomicInteger();
        Columns(Path dir,Case c){this.dir=dir;this.c=c;refuse=c.refuse();}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    for(var at:c.water())if(at.x()>>4==p.x()&&at.z()>>4==p.z()&&at.y()>>4==y)palette.set(at.x()&15,at.y()&15,at.z()&15,WATER);
                    if(p.equals(CENTER)&&y==0&&c.name().equals("shaped"))palette.set(8,12,6,state("glass"));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before,SOURCE)!=savedBlock(after,SOURCE)){
                beforeReceipt(before,c);finalReceipt(after,c);
                if(refuse){refuse=false;throw new IOException("expected atomic BFS refusal");}saves.incrementAndGet();
            }
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

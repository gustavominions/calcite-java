package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real saved tick owner: admitted ordinary attached lines only. */
public final class StockTripwireTickOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos NORTH=new BlockPos(4,6,4),SOUTH=new BlockPos(4,6,8),
            MIDDLE=new BlockPos(4,6,6),LAMP=NORTH.offset(1,0,0),
            GUARD=new BlockPos(10,6,4),GUARD_END=new BlockPos(10,6,8);
    private static final int STONE=state("stone"),HOOK=state("tripwire_hook"),WIRE=state("tripwire");
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int hook(String facing,boolean powered){
        return state("tripwire_hook","facing",facing,"attached","true","powered",""+powered);
    }
    private static int wire(boolean powered,boolean disarmed){
        return state("tripwire","attached","true","north","true","south","true","east","false","west","false","powered",""+powered,"disarmed",""+disarmed);
    }
    private static int lamp(boolean lit){return state("redstone_lamp","lit",""+lit);}
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static{
        for(int x:new int[]{4,10}){
            INITIAL.put(new BlockPos(x,6,3),STONE);INITIAL.put(new BlockPos(x,6,4),hook("south",false));
            for(int z=5;z<=7;z++)INITIAL.put(new BlockPos(x,6,z),wire(z==6,x==10&&z==6));
            INITIAL.put(new BlockPos(x,6,8),hook("north",false));INITIAL.put(new BlockPos(x,6,9),STONE);
        }
        INITIAL.put(LAMP,lamp(false));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+" expected "+R.commandText(s)+" actual "+R.commandText(w.state(p).orElseThrow()));
    }
    private record Observation(String kind,BlockPos pos,int state){}
    private static Observation row(String kind,BlockPos p,int s){return new Observation(kind,p,s);}
    private static void checkEdges(List<Observation> rows,boolean on){
        int near=hook(on?"south":"north",on),far=hook(on?"north":"south",on);
        var from=on?NORTH:SOUTH;var to=on?SOUTH:NORTH;
        var edges=rows.stream().filter(o->o.pos.equals(NORTH)||o.pos.equals(SOUTH)).toList();
        check(edges.equals(List.of(row("edit3",to,far),row("sound",to,far),row("event",to,far),
            row("sound",from,hook(on?"south":"north",!on)),row("event",from,hook(on?"south":"north",!on)),row("edit3",from,near))),
            "native hook state/sound/event order "+edges);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-tripwire-tick");var disk=new Columns(dir);var age=new AtomicLong();
        var touched=new AtomicBoolean(true);var draws=new AtomicInteger();
        var rng=new Random(0){@Override public long nextLong(){draws.incrementAndGet();return super.nextLong();}};
        try{
            for(int pass=0;pass<3;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var trace=new ArrayList<Observation>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(p.x(),p.y(),p.z());
                        trace.add(row("edit"+wref[0].updateFlags(),at,e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){
                            check(vol==.4f&&((id.equals("minecraft:block.tripwire.click_on")&&pitch==.6f)||(id.equals("minecraft:block.tripwire.click_off")&&pitch==.5f)),"native sound fields");
                            trace.add(row("sound",p,wref[0].state(p).orElseThrow()));
                        }
                    },rng,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;
                    blocks.tripwireVibrations((p,on)->{check(on==touched.get(),"source-less activation/deactivation");trace.add(row("event",p,world.state(p).orElseThrow()));});
                    blocks.plateEntities((box,living)->{
                        check(!living&&box.minX()==4.&&box.maxX()==5.&&box.minZ()==6.&&box.maxZ()==7.&&box.minY()==6.0625&&box.maxY()==6.15625,"native contact shape");
                        return touched.get()?1:0;
                    });
                    sim.bindRandomTicks(()->0,rng);sim.tickAt(false,age.get(),0);
                    for(var d:Direction.values()){
                        int hot=hook("south",true);
                        check(blocks.source(hot)&&blocks.weak(hot,NORTH,d,true)==15&&blocks.strong(hot,NORTH,d,true)==(d==Direction.SOUTH?15:0),"native hook signals");
                    }
                    if(pass==0){
                        world.scheduleBlock(HOOK,NORTH,2,0);world.scheduleBlock(HOOK,GUARD,2,0);world.scheduleBlock(WIRE,MIDDLE,3,0);
                        age.set(2);sim.tickAt(true,age.get(),0);
                        checkEdges(trace,true);expect(world,NORTH,hook("south",true));expect(world,SOUTH,hook("north",true));
                        expect(world,LAMP,lamp(true));expect(world,GUARD,hook("south",false));expect(world,GUARD_END,hook("north",false));
                        trace.clear();age.set(3);sim.tickAt(true,age.get(),0);
                        check(trace.isEmpty()&&world.hasBlockTick(WIRE,MIDDLE),"held contact repeats after 10");
                    }else if(pass==1){
                        expect(world,NORTH,hook("south",true));expect(world,SOUTH,hook("north",true));expect(world,MIDDLE,wire(true,false));
                        touched.set(false);age.set(12);sim.tickAt(true,age.get(),0);check(trace.isEmpty(),"no early release");
                        age.set(13);sim.tickAt(true,age.get(),0);
                        checkEdges(trace,false);expect(world,MIDDLE,wire(false,false));expect(world,NORTH,hook("south",false));expect(world,SOUTH,hook("north",false));
                        check(world.hasBlockTick(HOOK,SOUTH)&&world.hasBlockTick(WIRE,MIDDLE),"native source queues recheck");
                        trace.clear();age.set(14);sim.tickAt(true,age.get(),0);check(trace.isEmpty(),"unpowered wire source tick is quiet");
                        age.set(17);sim.tickAt(true,age.get(),0);expect(world,LAMP,lamp(false));trace.clear();
                    }else{
                        check(world.hasBlockTick(HOOK,SOUTH),"durable hook recheck");
                        age.set(23);sim.tickAt(true,age.get(),0);check(trace.isEmpty(),"steady hook only notices");
                        expect(world,LAMP,lamp(false));expect(world,MIDDLE,wire(false,false));
                    }
                }
                var queued=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag()).blocks();
                check(queued.size()==(pass==2?0:1),"physical queue count "+queued);
                if(pass==0)check(queued.getFirst().position().equals(MIDDLE)&&queued.getFirst().delay()==10,"saved wire deadline");
                if(pass==1)check(queued.getFirst().position().equals(SOUTH)&&queued.getFirst().delay()==6,"saved hook deadline");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("attached stock tripwire: two exact click edges, flags3 and source-less event order, weak/strong output, lamp power/release, disarmed refusal, durable 10/1/10 tick turns over two Anvil reopens");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

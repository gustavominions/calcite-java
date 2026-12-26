package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;

import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual random ordinary ice melt and held sensor receipt, without snow/drop authority. */
public final class StockThermalIceVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),ICE=new BlockPos(6,6,8);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_destroy"),"distance",new FloatTag(2),
            "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,0),FLYING=listener(EVENT,1,null,-1);
    private static final String PARTICLE="313b000000020000008006020000401a000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100";
    private static final String CLICK="78e007040000004400000034000000443f8000003f59999ae220a8397b1dcdaf";

    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static int state(String name,String... properties){
        var p=new LinkedHashMap<String,Tag>();for(int i=0;i<properties.length;i+=2)p.put(properties[i],new StringTag(properties[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int sense(String phase,int power){return state(SENSOR,"sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static CompoundTag listener(CompoundTag current,int delay,CompoundTag candidate,long tick){
        var sel=new LinkedHashMap<String,Tag>();if(candidate!=null)sel.put("event",candidate);sel.put("tick",new LongTag(tick));
        var m=new LinkedHashMap<String,Tag>();if(current!=null)m.put("event",current);
        m.put("selector",new CompoundTag(sel));m.put("event_delay",new IntTag(delay));return new CompoundTag(m);
    }
    private static CompoundTag row(CompoundTag listener,int freq){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+SENSOR),"x",new IntTag(POS.x()),"y",new IntTag(POS.y()),"z",new IntTag(POS.z()),
            "last_vibration_frequency",new IntTag(freq),"listener",listener));
    }
    private static void held(LivePlayWorld world,int source,CompoundTag data,int frequency,int sensor){
        check(world.state(ICE).orElseThrow()==source,"actual ice state: "+R.commandText(world.state(ICE).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,ICE)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical ice + receiver");
    }

    private static final int INITIAL=state("ice"),WATER=state("water");
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        int threshold=11-LightStates.vanilla26_4_1().dampening(INITIAL);
        for(boolean evaporates:List.of(false,true))for(boolean high:List.of(false,true))run(evaporates,high,threshold+(high?1:0));
        System.out.println("stock thermal ice: 4 actual held random/Anvil fixtures, 2 refused state+candidate writes/retries, water/air threshold exact, 4 vibration visual packets and 2 dry arrival sounds, no snow or drops");
    }
    private static void run(boolean evaporates,boolean high,int light)throws Exception{
        int next=high?(evaporates?0:WATER):INITIAL;
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("thermal-ice-vibration");
        var disk=new Columns(dir,high,light,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var draws=new AtomicInteger();var waterNotices=new AtomicInteger();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact thermal sensor particle");
                particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){public long nextLong(){throw new AssertionError("unexpected ice RNG");}
            public float nextFloat(){check(draws.getAndIncrement()==0,"one dry sensor sound draw");return .25f;}};
        try{
            for(int pass=0;pass<(high?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block timer");}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid timer before arrival");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                        public void beginTick()throws IOException{wref[0].flush();}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var at=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(at.x()==ICE.x()&&at.y()==ICE.y()&&at.z()==ICE.z()){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1&&waterNotices.get()==0,"native flags3 before explicit water notice");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,SELECTED,3);}
                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected ice drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("no duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var owner=new LiveThermalMelt(level,world,evaporates,(p,s,r)->{throw new AssertionError("no snow path");},(p,s)->{
                        check(!evaporates&&p.equals(ICE)&&s==WATER&&edits.get()==1&&waterNotices.incrementAndGet()==1,"native water neighbor after state publication");
                        blocks.fluidPlaced(p,s);
                    });owner.iceVibrations(vibrations::thermalIceCandidate);
                    var actual=new LiveRandomBlockTicks(level,world,fluids,false);actual.thermalMelt(owner);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,INITIAL,NONE,3,inactive);check(world.light(ICE,false)==light,"actual held thermal block light");
                        if(high){
                            try{actual.tick(ICE,random);throw new AssertionError("expected failed random melt");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected thermal refusal"),"actual denied ice write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),INITIAL,NONE,3);
                            check(edits.get()==0&&waterNotices.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed ice write no event/notice");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            check(edits.get()==1&&waterNotices.get()==(evaporates?0:1)&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"one durable melt and conditional water notice");
                        }else{
                            actual.tick(ICE,random);held(world,INITIAL,NONE,3,inactive);
                            check(edits.get()==0&&waterNotices.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"exact threshold no melt or post");
                        }
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.set(1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        check(particles.size()==2,"selected actual old-state ice destroy");
                        age.set(2);sim.tickAt(true,age.get(),0);held(world,next,NONE,12,active);
                        var sound=pubs.drain();check(draws.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after thermal destroy");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,high&&pass==0?SELECTED:NONE,high&&pass==1?12:3);
                var queue=TICKS.read(CENTER,doc.tag());
                check(queue.fluids().stream().filter(t->t.position().equals(ICE)).toList().equals(high&&!evaporates?List.of(new Saved(1,ICE,5-(pass==0?0:2),0)):List.of()),"physical water queue "+queue);
                if(high&&pass==1)check(queue.blocks().contains(new Saved(state(SENSOR),POS,30,0)),"physical sensor timer");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void reference(){
        for(boolean evaporates:List.of(false,true))for(int dampening:List.of(0,1,3))for(int light=0;light<16;light++){
            boolean melts=LiveThermalMelt.iceMeltReady(light,dampening);
            int next=evaporates?0:WATER;
            System.out.println((evaporates?1:0)+"|"+dampening+"|"+light+"|"+(melts&&LiveThermalMelt.validIceMelt(INITIAL,next)?1:0));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_destroy")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean high;private final int light,next;private boolean refuse;
        Columns(Path dir,boolean high,int light,int next){this.dir=dir;this.high=high;this.light=light;this.next=next;this.refuse=high;}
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
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(ICE.x(),ICE.y(),ICE.z(),INITIAL);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(light)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(high&&p.equals(CENTER)&&savedBlock(before,ICE)==INITIAL&&savedBlock(after,ICE)==next){
                diskReceipt(before,INITIAL,NONE,3);diskReceipt(after,next,SELECTED,3);if(refuse){refuse=false;throw new IOException("expected thermal refusal");}
            }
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

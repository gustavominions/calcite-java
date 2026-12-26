package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;
import calcite.game.WaterBlocks;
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

/** Real scheduled primary stock frosted-ice age increments and held sensor receipt. */
public final class StockFrostedAgeVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),ICE=new BlockPos(6,6,8);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
            "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,1),FLYING=listener(EVENT,1,null,-1);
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
        check(world.state(ICE).orElseThrow()==source,"actual frost state: "+R.commandText(world.state(ICE).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,ICE)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical ice + receiver");
    }

    private static int frosted(int age){return state("frosted_ice","age",""+age);}
    private static final class Draw implements RandomGenerator{
        int checks,delays,sounds;final int chance,delay;
        Draw(int chance,int delay){this.chance=chance;this.delay=delay;}
        public long nextLong(){throw new AssertionError("unexpected level RNG");}
        public int nextInt(int n){check(n==3&&checks++==0,"native readiness draw");return chance;}
        public int nextInt(int lo,int hi){check(lo==20&&hi==41&&checks==1&&delays++==0,"native delay draw");return delay;}
        public float nextFloat(){check(checks==1&&delays==1&&sounds++==0,"native dry arrival draw");return .25f;}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(int a=0;a<3;a++)run(a,true,a==0?0:2,20+a*10,true);
        run(2,false,2,40,false);
        System.out.println("stock frosted age: 4 held/Anvil scheduled cases, 3 refused writes/retries preserving delay draw, 6 exact visual packets and 3 exact dry sounds, dark reschedule/no event");
    }
    private static void run(int initialAge,boolean bright,int chance,int delay,boolean deny)throws Exception{
        int initial=frosted(initialAge),next=bright?frosted(initialAge+1):initial;
        check(LiveWaterBlocks.validFrostedAge(initial,frosted(initialAge+1)),"exact stock frost transition");
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("frosted-vibration");
        var disk=new Columns(dir,bright,deny,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var sourceTicks=new AtomicInteger();var random=new Draw(chance,delay);
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact frost receiver particle");
                particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        try{
            for(int pass=0;pass<(bright?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){
                            check(t.tick().position().equals(ICE)&&sourceTicks.incrementAndGet()==1,"one actual saved primary frost timer");
                            bref[0].tick(t.tick().kind(),t.tick().position());
                        }
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid timer");}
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
                            check(wref[0].updateFlags()==2&&edits.incrementAndGet()==1&&random.delays==0,"native age flags2 before delay");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,SELECTED,3);}
                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected displacement");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("not stock sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("no duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));fluids.frostedAgeVibrations(vibrations::frostedAgeCandidate);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);
                        check(world.light(ICE,false)==(bright?15:0),"actual held frost light");
                        age.incrementAndGet();
                        if(deny){
                            try{sim.tickAt(true,age.get(),0);throw new AssertionError("expected failed frost save");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected frost age refusal"),"actual denied age write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&random.checks==1&&random.delays==0&&random.sounds==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"denied age edit leaves candidate/delay absent");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            check(edits.get()==1&&random.delays==1&&particles.isEmpty()&&pubs.drain().isEmpty(),"retry exactly one commit then delay draw");
                        }else{
                            sim.tickAt(true,age.get(),0);held(world,initial,NONE,3,inactive);
                            check(edits.get()==0&&random.delays==1&&particles.isEmpty()&&pubs.drain().isEmpty(),"dark only reschedule");
                        }
                        check(sourceTicks.get()==1,"real timer consumed");
                        check(world.hasBlockTick(state("frosted_ice"),ICE),"real rescheduled frost timer");
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        check(particles.size()==2,"native selection and saved reload");
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=pubs.drain();check(random.sounds==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after frost age");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,bright&&pass==0?SELECTED:NONE,bright&&pass==1?11:3);
                var queue=TICKS.read(CENTER,doc.tag());
                check(queue.blocks().stream().filter(t->t.position().equals(ICE)).toList().equals(List.of(new Saved(state("frosted_ice"),ICE,delay-(pass==0?0:2),0))),"physical frost delay "+queue);
                if(bright&&pass==1)check(queue.blocks().contains(new Saved(state(SENSOR),POS,30,0)),"physical sensor queue");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Trace implements WaterBlocks.World{
        final int count,block,sky,dampening;final boolean end;
        final List<String> trace=new ArrayList<>();
        Trace(int count,int block,int sky,int dampening,boolean end){this.count=count;this.block=block;this.sky=sky;this.dampening=dampening;this.end=end;}
        public int state(BlockPos p){int d=0;for(var side:FlowingFluid.Direction.values())if(side.move(new BlockPos(0,0,0)).equals(p))return d<count?1:0;else d++;return 0;}
        public WaterBlocks.Kind kind(int s){return s==0?WaterBlocks.Kind.OTHER:WaterBlocks.Kind.FROSTED_ICE;}
        public int age(int s){return s-1;} public int withAge(int s,int a){return a+1;}
        public void set(BlockPos p,int s,int flags,int limit){check(flags==2&&limit==512,"native flags/limit");trace.add("set:"+(s-1));}
        public void gameEvent(BlockPos p,String e,int s){check(e.equals("block_change"),"native event");trace.add("post:"+(s-1));}
        public void schedule(BlockPos p,int s,int delay){trace.add("schedule:"+delay);}
        public boolean end(){return end;} public int blockLight(BlockPos p){return block;}
        public int localBrightness(BlockPos p){return Math.max(block,sky);} public int lightDampening(int s){return dampening;}
        public boolean containsWater(int s){throw new AssertionError();} public boolean waterSource(int s){throw new AssertionError();}
        public int air(){throw new AssertionError();} public int water(){throw new AssertionError();}
        public int sponge(){throw new AssertionError();} public int wetSponge(){throw new AssertionError();}
        public int withWaterlogged(int s,boolean wet){throw new AssertionError();} public boolean canSurvive(int s,BlockPos p){throw new AssertionError();}
        public void destroy(BlockPos p,boolean drops){throw new AssertionError();} public void dropResources(BlockPos p,int s){throw new AssertionError();}
        public void remove(BlockPos p){throw new AssertionError();} public void neighborChanged(BlockPos p,int source){throw new AssertionError();}
        public boolean evaporates(BlockPos p){throw new AssertionError();} public boolean hasScheduled(BlockPos p,int s){throw new AssertionError();}
        public void event(BlockPos p,int event,int data){throw new AssertionError();} public void sound(BlockPos p,String snd,float v,float pitch){throw new AssertionError();}
    }
    private static void reference(){
        for(int age=0;age<3;age++)for(boolean end:List.of(false,true))for(int chance=0;chance<3;chance++)
            for(int count:List.of(0,3,4,6))for(int block=0;block<16;block++)for(int sky:List.of(0,15))for(int dampening:List.of(0,1,3)){
                var world=new Trace(count,block,sky,dampening,end);var r=new Draw(chance,20+age*10);
                WaterBlocks.frostedTick(world,new BlockPos(0,0,0),age+1,r);
                check(r.checks==1&&r.delays==1,"native primary draws");
                System.out.println(age+"|"+(end?1:0)+"|"+chance+"|"+count+"|"+block+"|"+sky+"|"+dampening+"|"+String.join(",",world.trace));
            }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean bright;private final int initial,next;private boolean refuse;
        Columns(Path dir,boolean bright,boolean refuse,int initial,int next){this.dir=dir;this.bright=bright;this.refuse=refuse;this.initial=initial;this.next=next;}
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
                    if(p.equals(CENTER)&&y==0){
                        palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));
                        palette.set(ICE.x(),ICE.y(),ICE.z(),initial);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette)
                        .withLight(false,new NibbleLayer(bright?15:0)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));
                    f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(state("frosted_ice"),ICE,1,0)),List.of())).children());
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(bright&&p.equals(CENTER)&&savedBlock(before,ICE)==initial&&savedBlock(after,ICE)==next){
                diskReceipt(before,initial,NONE,3);diskReceipt(after,next,SELECTED,3);if(refuse){refuse=false;throw new IOException("expected frost age refusal");}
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

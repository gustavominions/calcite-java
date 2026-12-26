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

/** Actual existing berry growth source to bounded isolated calibrated stock recipient. */
public final class StockCalibratedBerrySourceTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor",CAL="calibrated_sculk_sensor";
    private static final BlockPos POS=new BlockPos(14,6,8),BERRY=new BlockPos(1,6,8);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(13),
            "pos",new ListTag(6,List.of(new DoubleTag(1.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,0),FLYING=listener(EVENT,12,null,-1);
    private static final String PARTICLE="313b0000000380000080060d00003ff8000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100";
    private static final String CLICK="78e007040000007400000034000000443f8000003f59999ae220a8397b1dcdaf";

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
    private record Case(boolean calibrated,String facing,int backWest,boolean accepts,int expectedInput){}
    private static int target(int power){return state("target","power",""+power);}
    private static List<Case> cases(){return List.of(new Case(true,"east",0,true,0),new Case(true,"east",target(11),true,11),
        new Case(true,"east",target(10),false,10),new Case(true,"east",state("redstone_block"),false,15),
        new Case(true,"west",target(10),true,0),new Case(false,"east",0,false,-1),new Case(true,"east",state("stone"),false,-1));}
    private static int sensor(Case c,String phase,int power){return c.calibrated()?state(CAL,"facing",c.facing(),"sculk_sensor_phase",phase,"power",""+power,"waterlogged","false"):sense(phase,power);}
    private static CompoundTag row(Case c,CompoundTag listener,int freq){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(c.calibrated()?CAL:SENSOR)),"x",new IntTag(POS.x()),"y",new IntTag(POS.y()),"z",new IntTag(POS.z()),"last_vibration_frequency",new IntTag(freq),"listener",listener));}
    private static void held(LivePlayWorld world,Case c,int source,CompoundTag data,int frequency,int sensor){
        check(world.state(BERRY).orElseThrow()==source,"actual berry state");check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(c,data,frequency)),"actual calibrated listener row");
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);}
    private static void diskReceipt(ChunkNbtDocument doc,Case c,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,BERRY)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(c,data,frequency)))),"actual physical source+calibrated saved listener");
    }
    private static int berry(int age){return state("sweet_berry_bush","age",""+age);}
    private static final class Draw implements RandomGenerator{
        int grow,sound;public long nextLong(){throw new AssertionError();}
        public int nextInt(int n){check(n==5&&grow++==0,"actual berry draw");return 0;}
        public float nextFloat(){check(sound++==0,"actual calibrated arrival draw");return .25f;}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(Case c:cases())run(c);
        System.out.println("calibrated berry: 7 physical held/Anvil cases, 3 accepted distance13 beyond ordinary radius8 (0, matched11, facing-away0), mismatched10/15, ordinary and unknown input rejected; 6 exact visual +3 dry arrival sounds and 10-tick timers");
    }
    private static void reference(){
        for(int face=2;face<6;face++)for(int input=0;input<16;input++)for(int frequency=1;frequency<=15;frequency++){
            System.out.println(face+"|"+input+"|"+frequency+"|"+(LiveSavedVibrations.calibratedAccepts(input,frequency)?1:0));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS+"|"+LiveSavedVibrations.CALIBRATED_LISTENER_RADIUS);
    }
    private static void run(Case c)throws Exception{
        int initial=berry(0),next=berry(1),inactive=sensor(c,"inactive",0),active=sensor(c,"active",3);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("calibrated-berry-vibration");var disk=new Columns(dir,c,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var random=new Draw();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact calibrated berry particle");
                particles.add(PlayParticlePackets.decode(bytes));return true;}catch(IOException failure){throw new AssertionError(failure);}
        });
        try{
            for(int pass=0;pass<(c.accepts()?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block timer");}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                        public void beginTick()throws IOException{wref[0].flush();}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var at=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(at.x()==BERRY.x()&&at.y()==BERRY.y()&&at.z()==BERRY.z()){
                            check(wref[0].updateFlags()==2&&edits.incrementAndGet()==1,"native berry flags2 before post");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),c,next,NONE,3);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError("no surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native calibrated click sound");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibr=new LiveSavedVibrations(level,world,blocks);vref[0]=vibr;vibr.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.berryGrowthVibrations(vibr::berryGrown);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,c,initial,NONE,3,inactive);
                        check(blocks.isolatedCalibratedBackSignal(POS,inactive).orElse(-1)==c.expectedInput(),"actual held back input "+c+" got "+blocks.isolatedCalibratedBackSignal(POS,inactive));
                        if(c.accepts()){
                            try{owner.tick(BERRY,random);throw new AssertionError("expected denied berry state write");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected cal berry refusal"),"actual denied state write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),c,initial,NONE,3);
                            check(edits.get()==0&&particles.isEmpty()&&random.grow==1&&random.sound==0,"no candidate before berry durability");
                            world.flush();world.flush();held(world,c,next,SELECTED,3,inactive);
                        }else{
                            owner.tick(BERRY,random);held(world,c,next,NONE,3,inactive);
                        }
                        check(edits.get()==1&&particles.isEmpty()&&random.grow==1&&random.sound==0&&pubs.drain().isEmpty(),"actual berry growth without immediate particle");
                    }else{
                        held(world,c,next,SELECTED,3,inactive);age.set(1);sim.tickAt(true,age.get(),0);held(world,c,next,FLYING,3,inactive);
                        check(particles.size()==2,"native selection and cold arrival visual");
                        for(int tick=2;tick<=13;tick++){age.set(tick);sim.tickAt(true,tick,0);}
                        held(world,c,next,NONE,11,active);
                        var sound=pubs.drain();check(random.sound==1&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact calibrated dry arrival body");
                        check(blocks.weak(active,POS,c.facing().equals("east")?calcite.game.FlowingFluid.Direction.EAST:calcite.game.FlowingFluid.Direction.WEST,true)==0,"native calibrated front signal suppression");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,c,next,c.accepts()&&pass==0?SELECTED:NONE,c.accepts()&&pass==1?11:3);
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().equals(c.accepts()&&pass==1?List.of(new Saved(state(CAL),POS,10,0)):List.of()),"real calibrated ten-tick queue");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private final int initial,next;private boolean refuse;
        Columns(Path dir,Case c,int initial,int next){this.dir=dir;this.c=c;this.initial=initial;this.next=next;this.refuse=c.accepts();}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sensor(c,"inactive",0));palette.set(POS.x()-1,POS.y(),POS.z(),c.backWest());palette.set(BERRY.x(),BERRY.y(),BERRY.z(),initial);palette.set(BERRY.x(),BERRY.y()-1,BERRY.z(),state("dirt"));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(9)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(c,NONE,3))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before,BERRY)==initial&&savedBlock(after,BERRY)==next){
                diskReceipt(before,c,initial,NONE,3);diskReceipt(after,c,next,NONE,3);if(refuse){refuse=false;throw new IOException("expected cal berry refusal");}
            }
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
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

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

/** Real scheduled, stock-facts fluid spread from two sources into a lit candle. */
public final class StockSourceCandleVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),CANDLE=new BlockPos(6,6,8),WATER=new BlockPos(5,6,8),SECOND=new BlockPos(6,6,7);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
            "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,1),FLYING=listener(EVENT,1,null,-1);
    private static final String PARTICLE="313b000000020000008006020000401a000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100";
    private static final String EXTINGUISH="78d001040000003400000034000000443f8000003f800000e220a8397b1dcdaf";
    private static final String CLICK="78e007040000004400000034000000443f8000003f59999a6e789e6aa1b965f4";

    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static int state(String name,String... properties){
        var p=new LinkedHashMap<String,Tag>();for(int i=0;i<properties.length;i+=2)p.put(properties[i],new StringTag(properties[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int sense(String phase,int power){return state(SENSOR,"sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static int candle(String name,int count,boolean lit,boolean wet){return state(name,"candles",""+count,"lit",""+lit,"waterlogged",""+wet);}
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
        check(world.state(CANDLE).orElseThrow()==source,"actual candle state: "+R.commandText(world.state(CANDLE).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,CANDLE)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical candle + receiver");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        var factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(factsPath==null)throw new IllegalStateException("verified CALCITE_TEST_FEATURE_FACTS required");
        var facts=StockFluidFacts.open(Path.of(factsPath));
        run(facts,"candle",1,true);run(facts,"red_candle",4,true);run(facts,"red_candle",4,false);
        System.out.println("source-water candle: 3 physical scheduled-flow cases, 2 denied writes/retries, 4 exact particles and 4 exact sounds; single source doesn't waterlog or post");
    }

    private static void run(StockFluidFacts facts,String name,int candles,boolean pair)throws Exception{
        int initial=candle(name,candles,true,false),next=candle(name,candles,false,true);
        int inactive=sense("inactive",0),active=sense("active",12);
        check(LiveFluidWorld.validSourceCandleDouse(initial,next),"exact candle transition");
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("candle-vibration");
        var disk=new Columns(dir,pair,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var draws=new AtomicInteger();var extinguishes=new AtomicInteger();var actualFlowTicks=new AtomicInteger();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact native-format source-water vibration");
                particles.add(PlayParticlePackets.decode(bytes));return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level RNG");}
            public float nextFloat(){check(draws.getAndIncrement()==0,"one dry sensor draw");return .25f;}
        };
        try{
            for(int pass=0;pass<(pair?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];var fref=new LiveFluidWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){
                            check(t.tick().kind()==1&&t.tick().position().equals(WATER),"real scheduled initial water source tick");
                            actualFlowTicks.incrementAndGet();FlowingFluid.tick(fref[0],1,t.tick().position());
                        }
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
                        if(at.x()==CANDLE.x()&&at.y()==CANDLE.y()&&at.z()==CANDLE.z()){
                            check(wref[0].updateFlags()==11&&edits.incrementAndGet()==1,"one native flags11 douse");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}
                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected displacement");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("not a registered stock sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("no duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            if(p.equals(CANDLE)){
                                check(edits.get()==1&&extinguishes.incrementAndGet()==1&&id.equals("minecraft:block.candle.extinguish")&&volume==1f&&pitch==1f,"state publication then native sound");
                                try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}
                                catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                            }else check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);fref[0]=fluids;
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));fluids.sourceCandleVibrations(vibrations::sourceCandleDoused);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);
                        age.incrementAndGet();
                        if(pair){
                            try{
                                sim.tickAt(true,age.get(),0);
                                throw new AssertionError("expected failed candle douse save");
                            }catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected candle source-water refusal"),"actual denied source-water write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed source water edit no post");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            var packets=pubs.drain();check(edits.get()==1&&extinguishes.get()==1&&draws.get()==0&&particles.isEmpty()&&
                                    packets.size()==1&&HexFormat.of().formatHex(packets.getFirst().body()).equals(EXTINGUISH),"durable douse and exactly one registered click");
                        }else{
                            sim.tickAt(true,age.get(),0);held(world,initial,NONE,3,inactive);
                            check(edits.get()==0&&extinguishes.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"ordinary non-source water cannot waterlog/post");
                        }
                        check(actualFlowTicks.get()==1,"one source tick");
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        check(particles.size()==2,"native selection and saved reload");
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=pubs.drain();check(draws.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after source-water event");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,pair?next:initial,pair&&pass==0?SELECTED:NONE,pair&&pass==1?11:3);
                var queue=TICKS.read(CENTER,doc.tag());
                check(queue.blocks().equals(pair&&pass==1?List.of(new Saved(state(SENSOR),POS,30,0)):List.of()),"physical sensor queue");
                if(pair)check(queue.fluids().stream().filter(t->t.position().equals(CANDLE)).toList().equals(List.of(new Saved(1,CANDLE,pass==0?5:3,0))),"one physical target water schedule "+queue);
                else check(queue.fluids().stream().noneMatch(t->t.position().equals(CANDLE)),"no target water timer");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void reference(){
        for(int i=0;i<R.blockTypeCount();i++){
            String block=R.blockName(i);
            if(!block.equals("minecraft:candle")&&!block.endsWith("_candle"))continue;
            String name=block.substring(10);
            for(int n=1;n<=4;n++)for(boolean lit:List.of(false,true))for(boolean wet:List.of(false,true)){
                int before=candle(name,n,lit,wet),next=candle(name,n,false,true);
                System.out.println(block+"|"+n+"|"+(lit?1:0)+"|"+(wet?1:0)+"|"+(LiveFluidWorld.validSourceCandleDouse(before,next)?1:0));
            }
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }

    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean pair;private final int initial,next;
        private boolean refuse=true;
        Columns(Path dir,boolean pair,int initial,int next){this.dir=dir;this.pair=pair;this.initial=initial;this.next=next;}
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
                        int rock=state("stone"),water=state("water");
                        palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));
                        palette.set(CANDLE.x(),CANDLE.y(),CANDLE.z(),initial);
                        palette.set(WATER.x(),WATER.y(),WATER.z(),water);
                        palette.set(SECOND.x(),SECOND.y(),SECOND.z(),pair?water:rock);
                        for(var at:List.of(CANDLE,WATER,SECOND))palette.set(at.x(),at.y()-1,at.z(),rock);
                        for(var at:List.of(new BlockPos(4,6,8),new BlockPos(5,6,7),new BlockPos(5,6,9),
                                new BlockPos(7,6,8),new BlockPos(6,6,9),new BlockPos(7,6,7),new BlockPos(6,6,6)))
                            palette.set(at.x(),at.y(),at.z(),rock);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));
                    f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(),List.of(new Saved(1,WATER,1,0)))).children());
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(p.equals(CENTER)&&refuse&&savedBlock(before,CANDLE)==initial&&savedBlock(after,CANDLE)==next){
                refuse=false;throw new IOException("expected candle source-water refusal");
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

package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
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

/** Actual stock weather owner, committed cauldron fills and physical ordinary listener resume. */
public final class StockPrecipitationVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),SOURCE=new BlockPos(6,6,8),FULL=new BlockPos(10,6,6),WRONG=new BlockPos(4,6,6);
    private static final int EMPTY=state("cauldron");
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
            "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,0),FLYING=listener(EVENT,1,null,-1);
    private static final String PARTICLE="313b000000020000008006020000401a000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100";
    private static final String SOUND="78e007040000004400000034000000443f8000003f59999ae220a8397b1dcdaf";

    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static int state(String name,String... properties){
        var p=new LinkedHashMap<String,Tag>();for(int i=0;i<properties.length;i+=2)p.put(properties[i],new StringTag(properties[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int sense(String phase,int power){return state(SENSOR,"sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static int layer(boolean snow,int n){return state(snow?"powder_snow_cauldron":"water_cauldron","level",""+n);}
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
        check(world.state(SOURCE).orElseThrow()==source,"actual source state: "+R.commandText(world.state(SOURCE).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,SOURCE)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical source and receiver");
    }
    private static final class Draw extends Random {
        private final ArrayDeque<Float> values=new ArrayDeque<>();
        Draw(float... floats){for(float f:floats)values.add(f);}
        @Override protected int next(int bits){throw new AssertionError("unexpected precipitation RNG");}
        @Override public float nextFloat(){check(!values.isEmpty(),"unexpected precipitation float");return values.removeFirst();}
        void done(){check(values.isEmpty(),"missing precipitation float");}
    }
    private static void tick(LivePrecipitation weather,BlockPos at,float... floats)throws IOException{
        var r=new Draw(floats);weather.tick(at.x(),at.z(),r);r.done();
    }

    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        var source=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(source==null)throw new IllegalStateException("verified local CALCITE_TEST_JIGSAW_BUNDLE required");
        var climate=StockSpawnSettings.load(Path.of(source));
        for(boolean cold:List.of(false,true))for(boolean layered:List.of(false,true))run(climate,cold,layered);
        System.out.println("stock cauldron vibration: 4 actual weather/Anvil fixtures, 4 denied writes and retries, 8 exact particles, 4 exact dry sounds, rain/snow thresholds and mismatched/full/dry refusals");
    }

    private static void run(StockSpawnSettings climate,boolean cold,boolean layered)throws Exception{
        int initial=layered?layer(cold,1):EMPTY,next=layer(cold,layered?2:1);
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var rain=new AtomicBoolean(false);
        var dir=Files.createTempDirectory("cauldron-vibration");
        var disk=new Columns(dir,cold,initial,next);
        var publications=new LiveBlockPublications();var seeds=publications.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var levelDraws=new AtomicInteger();
        publications.bindVibrationParticles((dimension,at,bytes)->{
            try{
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact native-format weather vibration");
                particles.add(PlayParticlePackets.decode(bytes));return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level RNG");}
            public float nextFloat(){check(levelDraws.getAndIncrement()==0,"one dry sensor draw");return .25f;}
        };
        try {
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid timer");}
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
                        if(at.x()==SOURCE.x()&&at.y()==SOURCE.y()&&at.z()==SOURCE.z()){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1,"one committed native flags3 weather edit");
                            try{
                                // Native posts after setBlock and neighbor publication, not before.
                                diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");
                            publications.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->publications.vibration(DIM,at,target,ticks));
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    var weather=new LivePrecipitation(level,world,fluids,climate,63,rain::get,()->0);
                    weather.cauldronVibrations(vibrations::cauldronFilled);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);
                        tick(weather,SOURCE);held(world,initial,NONE,3,inactive);
                        rain.set(true);
                        float threshold=cold?.1f:.05f;
                        tick(weather,SOURCE,threshold);held(world,initial,NONE,3,inactive);
                        tick(weather,FULL,0);tick(weather,WRONG,0);
                        check(world.state(FULL).orElseThrow()==layer(cold,3)&&world.state(WRONG).orElseThrow()==layer(!cold,1),"full and mismatch consume draw without post");
                        held(world,initial,NONE,3,inactive);
                        var accepted=new Draw(Math.nextDown(threshold));
                        try{
                            weather.tick(SOURCE.x(),SOURCE.z(),accepted);
                            throw new AssertionError("expected physical weather write refusal");
                        }catch(IOException failure){check(failure.getMessage().contains("expected precipitation fill refusal"),"actual refused source write");}
                        accepted.done();diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                        check(edits.get()==0&&levelDraws.get()==0&&particles.isEmpty()&&publications.drain().isEmpty(),"failed fill emits nothing");
                        world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                        check(edits.get()==1&&levelDraws.get()==0&&particles.isEmpty(),"source committed once and post does not draw");
                        sim.tickAt(true,age.get(),0);held(world,next,SELECTED,3,inactive);
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        check(particles.size()==2,"native selection and saved particle reload");
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=publications.drain();
                        check(levelDraws.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(SOUND),"one exact sensor sound after weather arrival");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,pass==0?SELECTED:NONE,pass==0?3:11);
                var queue=TICKS.read(CENTER,doc.tag());
                check(queue.fluids().isEmpty()&&queue.blocks().equals(pass==0?List.of():List.of(new Saved(state(SENSOR),POS,30,0))),"actual physical sensor timer");
            }
        } finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }

    private static void reference(){
        int[] states={EMPTY,layer(false,1),layer(false,2),layer(false,3),layer(true,1),layer(true,2),layer(true,3)};
        for(int a=0;a<states.length;a++)for(int b=0;b<states.length;b++)
            System.out.println("T|"+a+"|"+b+"|"+(LivePrecipitation.validFill(states[a],states[b])?1:0));
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
        for(boolean snow:List.of(false,true)){
            float limit=snow?.1f:.05f;
            float[] values={0,Math.nextDown(limit),limit,Math.nextUp(limit)};
            for(int i=0;i<values.length;i++)System.out.println("H|"+(snow?1:0)+"|"+i+"|"+(LivePrecipitation.handles(values[i],snow)?1:0));
        }
    }

    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean cold;private final int initial,next;
        private boolean refuse=true;
        Columns(Path dir,boolean cold,int initial,int next){this.dir=dir;this.cold=cold;this.initial=initial;this.next=next;}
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
                int biome=R.biomes().decode(new StringTag(cold?"minecraft:snowy_plains":"minecraft:plains"));
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){
                        palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(SOURCE.x(),SOURCE.y(),SOURCE.z(),initial);
                        palette.set(FULL.x(),FULL.y(),FULL.z(),layer(cold,3));palette.set(WRONG.x(),WRONG.y(),WRONG.z(),layer(!cold,1));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette)
                        .withPalette(RuntimePalette.Kind.BIOMES,R.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),biome)));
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
            if(p.equals(CENTER)&&refuse&&savedBlock(before,SOURCE)==initial&&savedBlock(after,SOURCE)==next){
                refuse=false;throw new IOException("expected precipitation fill refusal");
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

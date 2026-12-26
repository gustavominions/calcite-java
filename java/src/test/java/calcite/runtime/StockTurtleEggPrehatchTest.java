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

/** Actual stock turtle egg random pre-hatch cracks with pinned time and terrain. */
public final class StockTurtleEggPrehatchTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),SOURCE=new BlockPos(4,6,4);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag((float)Math.sqrt(32)),
            "pos",new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(6.5),new DoubleTag(4.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),SELECTED=listener(null,0,EVENT,0),FLYING=listener(EVENT,4,null,-1);
    private static final String PARTICLE="313b0000000200000080060500004012000000000000401a00000000000040120000000000000000000000000000000000000000000000000000000000000100";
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
        check(world.state(SOURCE).orElseThrow()==source,"actual dried ghast stage: "+R.commandText(world.state(SOURCE).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver");
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,SOURCE)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical stage + receiver");
    }
    private record Case(int eggs,int hatch,String support,String realm,long time,float draw,boolean accepts,boolean refuse){
        int state(int h){return StockTurtleEggPrehatchTest.state("turtle_egg","eggs",Integer.toString(eggs),"hatch",Integer.toString(h));}
        int before(){return state(hatch);}
        int after(){return state(accepts?hatch+1:hatch);}
        int draws(){return hatch==2?0:accepts?2:1;}
    }
    private static List<Case> cases(){return List.of(new Case(1,0,"sand","overworld",21062,.999f,true,true),
            new Case(4,1,"red_sand","overworld_caves",21904,.5f,true,false),new Case(2,0,"suspicious_sand","overworld",0,.001f,true,false),
            new Case(3,0,"sand","overworld",21905,.002f,false,false),new Case(2,1,"dirt","overworld",21062,0f,false,false),
            new Case(4,2,"sand","overworld",21062,0f,false,false),new Case(3,1,"sand","the_nether",21062,.001f,true,false));}
    private static final class Draw implements RandomGenerator{
        final Case c;int source,sound;boolean receiving;
        Draw(Case c){this.c=c;}
        public long nextLong(){throw new AssertionError("no extra native draw");}
        public int nextInt(int n){throw new AssertionError("no source int draw");}
        public float nextFloat(){if(receiving){check(sound++==0,"one native dry receiver click");return .25f;}
            int n=source++;if(n==0)return c.draw();check(n==1&&c.accepts(),"native crack pitch draw");return .25f;}
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null)throw new IllegalArgumentException("pinned official bundle needed");
        var environment=EnvironmentOracle.open(Path.of(bundle));
        for(String type:List.of("overworld","overworld_caves","the_nether","the_end"))for(long tick=-1;tick<24001;tick++){
            long day=Math.floorMod(tick,24000);float expected=type.startsWith("overworld")&&day>=21062&&day<21905?1f:.002f;
            check(Float.floatToRawIntBits(environment.turtleEggHatchChance("minecraft:"+type,tick,.4f,.8f))==Float.floatToRawIntBits(expected),"pinned exact turtle chance "+type+" "+tick);
        }
        var all=new ArrayList<Case>();for(int eggs=1;eggs<=4;eggs++)for(int hatch=0;hatch<3;hatch++)all.add(new Case(eggs,hatch,"sand","overworld",0,0f,hatch<2,false));
        for(var before:all)for(var after:all)check(LiveTurtleEggs.valid(before.before(),after.before())==(before.accepts()&&before.after()==after.before()),"exact 12x12 guard");
        for(Case c:cases())run(c,environment);
        System.out.println("stock turtle egg: 96008 pinned time/realm samples, 144 guard vectors, seven Anvil actual random cases, four cracks incl one denied source write, exact chance/sand order and crack sound/onPlace/flags2/post, 8 visuals+4 clicks; terminal birth untouched");
    }
    private static void run(Case c,EnvironmentOracle environment)throws Exception{
        int initial=c.before(),next=c.after(),inactive=sense("inactive",0),active=sense("active",5);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("turtle-egg-prehatch");var disk=new Columns(dir,c);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var stageSound=new AtomicInteger();var particlesEvent=new AtomicInteger();var random=new Draw(c);
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact diagonal dispenser particle");particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        try{
            for(int pass=0;pass<(c.accepts()?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}public void beginTick()throws IOException{wref[0].flush();}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var at=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(at.x()==SOURCE.x()&&at.y()==SOURCE.y()&&at.z()==SOURCE.z()){
                            check(wref[0].updateFlags()==2&&edits.incrementAndGet()==1&&stageSound.get()==1&&particlesEvent.get()==1,"wet sound then flags2 before post");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}catch(IOException x){throw new java.io.UncheckedIOException(x);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){
                            check(p.equals(SOURCE)&&id==2012&&data==15&&stageSound.get()==1&&edits.get()==0&&particlesEvent.incrementAndGet()==1,"native same-block onPlace growth event");
                            check(world.blockEntity(POS).orElseThrow().equals(row(NONE,3)),"onPlace before listener post");pubs.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            if(p.equals(SOURCE)){
                                check(c.accepts()&&id.equals("minecraft:entity.turtle.egg_crack")&&volume==.7f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.9f+.25f*.2f)&&stageSound.incrementAndGet()==1&&edits.get()==0&&random.source==2,"native crack sound before outward edit");
                                try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}catch(IOException x){throw new java.io.UncheckedIOException(x);}
                            }else check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry click");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;v.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var eggs=new LiveTurtleEggs(world,fluids);eggs.clock(()->environment.turtleEggHatchChance("minecraft:"+c.realm(),c.time(),.4f,.8f));eggs.vibrations(v::turtleEggCracked);
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.turtleEggs(eggs);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);
                        if(c.refuse()){
                            try{owner.tick(SOURCE,random);throw new AssertionError("expected denied egg write");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().toString().contains("expected turtle egg refusal"),"actual refusal");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&stageSound.get()==0&&particlesEvent.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"no effects on denial");
                            world.flush();world.flush();
                        }else owner.tick(SOURCE,random);
                        held(world,next,c.accepts()?SELECTED:NONE,3,inactive);
                        check(edits.get()==(c.accepts()?1:0)&&stageSound.get()==(c.accepts()?1:0)&&particlesEvent.get()==(c.accepts()?1:0)&&random.source==c.draws()&&random.sound==0&&particles.isEmpty(),"exact source chance/terrain receipt");
                        var output=pubs.drain();check(output.size()==(c.accepts()?2:0),"only crack and onPlace packets");
                        if(c.accepts()){
                            check(HexFormat.of().formatHex(output.get(0).body()).equals("78f208040000002400000034000000243f3333333f733333e220a8397b1dcdaf"),"exact native crack wire");
                            check(HexFormat.of().formatHex(output.get(1).body()).equals("30000007dc00000100000040060000000f00"),"exact native onPlace wire");
                        }
                        if(c.hatch()<2)System.out.println(c.eggs()+"|"+c.hatch()+"|"+c.support()+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(environment.turtleEggHatchChance("minecraft:"+c.realm(),c.time(),.4f,.8f)))+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(c.draw()))+"|"+random.source+"|"+(c.accepts()?"sound:entity.turtle.egg_crack,place:2012:15,set:"+(c.hatch()+1)+":2,post:"+c.hatch():""));
                    }else{
                        random.receiving=true;
                        held(world,next,SELECTED,3,inactive);age.set(1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        for(int tick=2;tick<=5;tick++){age.set(tick);sim.tickAt(true,tick,0);}
                        held(world,next,NONE,11,active);var sound=pubs.drain();check(sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals("78e007040000004400000034000000443f8000003f59999a6e789e6aa1b965f4")&&random.sound==1&&particles.size()==2,"exact diagonal arrival");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,c.accepts()&&pass==0?SELECTED:NONE,pass==1?11:3);
                var queues=TICKS.read(CENTER,doc.tag()).blocks();check(queues.equals(pass==1?List.of(new Saved(state(SENSOR),POS,30,0)):List.of()),"physical actual queue "+queues);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private boolean refuse;
        Columns(Path dir,Case c){this.dir=dir;this.c=c;refuse=c.refuse();}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(SOURCE.x(),SOURCE.y(),SOURCE.z(),c.before());palette.set(SOURCE.x(),SOURCE.y()-1,SOURCE.z(),state(c.support()));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(9)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before,SOURCE)==c.before()&&savedBlock(after,SOURCE)==c.after()&&c.accepts()){
                diskReceipt(before,c.before(),NONE,3);diskReceipt(after,c.after(),NONE,3);
                if(refuse){refuse=false;throw new IOException("expected turtle egg refusal");}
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

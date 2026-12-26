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

/** Actual random sweet berry growth and held saved stock sensor. */
public final class StockBerryGrowthVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),BERRY=new BlockPos(6,6,8);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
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
        check(world.state(BERRY).orElseThrow()==source,"actual berry state: "+R.commandText(world.state(BERRY).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,BERRY)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical berry + receiver");
    }

    private static int berry(int age){return state("sweet_berry_bush","age",""+age);}
    private static final class Draw implements RandomGenerator{
        int growth,sound;final int age,chance;
        Draw(int age,int chance){this.age=age;this.chance=chance;}
        public long nextLong(){throw new AssertionError("unexpected berry RNG");}
        public int nextInt(int n){check(age<3&&n==5&&growth++==0,"native one berry draw");return chance;}
        public float nextFloat(){check(growth==1&&sound++==0,"one dry sensor sound draw");return .25f;}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(int age=0;age<3;age++)run(age,0,9,true);
        run(3,0,9,false);run(2,0,8,false);run(1,1,9,false);
        System.out.println("stock berry growth: 6 actual held random/Anvil fixtures, 3 refused writes/retries, ripe no draw, dark/chance quiet; 6 visual +3 exact sensor arrival sounds");
    }
    private static void run(int initialAge,int chance,int light,boolean grows)throws Exception{
        int initial=berry(initialAge),next=grows?berry(initialAge+1):initial;
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("berry-growth-vibration");
        var disk=new Columns(dir,grows,light,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var random=new Draw(initialAge,chance);
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact berry sensor particle");
                particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        try{
            for(int pass=0;pass<(grows?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block timer");}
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
                        if(at.x()==BERRY.x()&&at.y()==BERRY.y()&&at.z()==BERRY.z()){
                            check(wref[0].updateFlags()==2&&edits.incrementAndGet()==1,"native flags2 before new-state post");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}
                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected berry destruction");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.berryGrowthVibrations(vibrations::berryGrown);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);check(world.light(BERRY.offset(0,1,0),false)==light,"actual light above berry");
                        if(grows){
                            try{owner.tick(BERRY,random);throw new AssertionError("expected failed random berry growth");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected berry refusal"),"actual denied berry write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&random.growth==1&&random.sound==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed growth no post/packet");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            check(edits.get()==1&&random.growth==1&&random.sound==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"one durable age then sensor post");
                        }else{
                            owner.tick(BERRY,random);held(world,initial,NONE,3,inactive);
                            check(edits.get()==0&&random.growth==(initialAge==3?0:1)&&random.sound==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"ripe/dark/chance refusal exact");
                        }
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.set(1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        age.set(2);sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=pubs.drain();check(random.sound==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after berry new-state post");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,grows&&pass==0?SELECTED:NONE,grows&&pass==1?11:3);
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().equals(grows&&pass==1?List.of(new Saved(state(SENSOR),POS,30,0)):List.of()),"physical sensor queue "+queue);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void reference(){
        for(int age=0;age<4;age++)for(int chance=0;chance<5;chance++)for(int light=0;light<16;light++){
            var random=new Draw(age,chance);int initial=berry(age),brightness=light;
            var result=VanillaAgeTick.tick(initial,()->brightness,random);int next=result.state()==initial?age:age+1;
            check(!result.blockChangeEvent()||LiveRandomBlockTicks.validBerryGrowth(initial,result.state()),"actual berry state predicate");
            System.out.println(age+"|"+chance+"|"+light+"|"+next+"|"+(result.blockChangeEvent()?1:0)+"|"+random.growth);
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean grows;private final int light,initial,next;private boolean refuse;
        Columns(Path dir,boolean grows,int light,int initial,int next){this.dir=dir;this.grows=grows;this.light=light;this.initial=initial;this.next=next;this.refuse=grows;}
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
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(BERRY.x(),BERRY.y(),BERRY.z(),initial);palette.set(BERRY.x(),BERRY.y()-1,BERRY.z(),state("dirt"));}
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
            if(grows&&p.equals(CENTER)&&savedBlock(before,BERRY)==initial&&savedBlock(after,BERRY)==next){
                diskReceipt(before,initial,NONE,3);diskReceipt(after,next,NONE,3);if(refuse){refuse=false;throw new IOException("expected berry refusal");}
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

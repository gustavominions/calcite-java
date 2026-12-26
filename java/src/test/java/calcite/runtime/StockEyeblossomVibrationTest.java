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

/** Actual random and scheduled stock unpotted flower turn and existing held receiver. */
public final class StockEyeblossomVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),FLOWER=new BlockPos(4,6,4),NEIGHBOR=new BlockPos(5,6,4);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag((float)Math.sqrt(32)),
            "pos",new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(6.5),new DoubleTag(4.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),FLYING=listener(EVENT,4,null,-1);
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
        check(world.state(FLOWER).orElseThrow()==source,"actual eyeblossom state: "+R.commandText(world.state(FLOWER).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,FLOWER)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical eyeblossom + receiver");
    }

    private record Case(boolean open,boolean scheduled,boolean potted,boolean refuse,boolean wool){
        int before(){return state((potted?"potted_":"")+(open?"open":"closed")+"_eyeblossom");}
        int next(){return state((potted?"potted_":"")+(open?"closed":"open")+"_eyeblossom");}
        boolean accepts(){return !potted&&!wool;}
        long sourceTick(){return scheduled?1:0;}
        int nativeId(){return (open?1:2)+(potted?2:0);}
        int nativeNext(){return (open?2:1)+(potted?2:0);}
    }
    private static List<Case> cases(){return List.of(new Case(false,false,false,true,false),
            new Case(true,true,false,false,false),new Case(false,false,true,false,false),
            new Case(false,false,false,false,true));}
    private static final class Draw implements RandomGenerator{
        int trail,schedule,sound;public long nextLong(){throw new AssertionError();}
        public double nextDouble(){return new double[]{.25,.75,0,.25}[trail++];}
        public int nextInt(int n){check(n==6&&schedule++==0,"one native neighbor delay");return 5;}
        public float nextFloat(){check(sound++==0,"one native dry click");return .25f;}
    }
    public static void main(String[] args)throws Exception{
        for(Case c:cases())run(c);
        System.out.println("stock eyeblossom: four actual Anvil cases, random open/scheduled close; potted and wool refusal preserve no selection, 1 failed save/retry, exact post/trail/queue/sound order, 4 vibration visuals+2 dry arrival sounds");
    }
    private static void run(Case c)throws Exception{
        int initial=c.before(),next=c.next(),inactive=sense("inactive",0),active=sense("active",5);
        var age=new AtomicLong(0);var selected=listener(null,0,EVENT,c.sourceTick());var dir=Files.createTempDirectory("eyeblossom-vibration");var disk=new Columns(dir,c,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var random=new Draw();var trail=new AtomicInteger();var flowerSound=new AtomicInteger();var trace=new ArrayList<String>();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact diagonal eyeblossom particle");particles.add(PlayParticlePackets.decode(bytes));return true;}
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
                        if(e.block()==null)return;var at=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(at.x()==FLOWER.x()&&at.y()==FLOWER.y()&&at.z()==FLOWER.z()){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1,"actual flags3 before post");trace.add("set:"+c.nativeNext()+":3");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void sound(BlockPos p,String id,float volume,float pitch){
                            String expect="block.eyeblossom."+(c.open()?"close":"open")+(c.scheduled()?"":"_long");
                            check(p.equals(FLOWER)&&id.equals(expect)&&volume==1&&pitch==1&&trail.get()==1&&random.schedule==(c.potted()?0:1),"native source sound after trail/scan");
                            check(flowerSound.incrementAndGet()==1,"one source sound");
                            if(!c.potted()){
                                check(wref[0].hasBlockTick(initial,NEIGHBOR),"queue before sound");trace.add("schedule:"+c.nativeId()+":10:0");
                            }
                            trace.add("sound:"+id);
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry click");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());}
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;v.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var flowers=new LiveEyeblossoms(level,world,fluids,blocks::blockKind);
                    flowers.clock(()->c.open()?-1:1);flowers.vibrations(v::eyeblossomTurned);
                    flowers.feedback(packet->{
                        check(edits.get()==1&&random.trail==4&&random.schedule==0&&flowerSound.get()==0,"post then trail before scan and sound");
                        check(world.blockEntity(POS).orElseThrow().equals(row(c.accepts()?selected:NONE,3)),"listener before trail");
                        if(c.accepts())trace.add("post:"+c.nativeId());
                        check(packet.particle().type()==PlayParticlePackets.Type.TRAIL&&packet.particle().options().equals(
                                new PlayParticlePackets.Trail(4.6875,7.25,4.3125,c.open()?6250335:16545810,15)),"native source trail");
                        check(trail.incrementAndGet()==1,"one trail");trace.add("trail:"+(c.open()?6250335:16545810)+":15");
                    });
                    blocks.eyeblossoms(flowers);
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.eyeblossoms(flowers);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);
                        if(c.scheduled()){
                            world.scheduleBlock(initial,FLOWER,1,0);age.set(1);sim.tickAt(true,1,0);
                        }else if(c.refuse()){
                            try{owner.tick(FLOWER,random);throw new AssertionError("expected denied flower write");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected flower refusal"),"actual refusal");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&particles.isEmpty()&&random.trail==0&&random.schedule==0&&flowerSound.get()==0,"no receipt on refusal");
                            world.flush();world.flush();
                        }else owner.tick(FLOWER,random);
                        held(world,next,c.accepts()?selected:NONE,3,inactive);
                        check(edits.get()==1&&random.trail==4&&random.schedule==(c.potted()?0:1)&&random.sound==0&&particles.isEmpty()&&flowerSound.get()==1,"one flags3 continuation");
                        check(world.hasBlockTick(initial,NEIGHBOR)==!c.potted(),"native neighbor schedule only unpotted");
                        if(!c.wool())System.out.println(c.nativeId()+"|"+(c.open()?-1:1)+"|"+(c.scheduled()?0:1)+"|"+String.join(",",trace));
                    }else{
                        held(world,next,selected,3,inactive);age.set(c.sourceTick()+1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        for(long tick=c.sourceTick()+2;tick<=c.sourceTick()+5;tick++){age.set(tick);sim.tickAt(true,tick,0);}
                        held(world,next,NONE,11,active);var sound=pubs.drain();check(sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK)&&random.sound==1&&particles.size()==2,"exact diagonal arrival");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,c.accepts()&&pass==0?selected:NONE,c.accepts()&&pass==1?11:3);
                var queues=TICKS.read(CENTER,doc.tag()).blocks();var expected=new ArrayList<Saved>();
                if(!c.potted())expected.add(new Saved(initial,NEIGHBOR,pass==0?10:5,0));
                if(c.accepts()&&pass==1)expected.add(new Saved(state(SENSOR),POS,30,0));
                check(new HashSet<>(queues).equals(new HashSet<>(expected))&&queues.size()==expected.size(),"physical flower/sensor queues "+queues+" vs "+expected);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private final int initial,next;private boolean refuse;
        Columns(Path dir,Case c,int initial,int next){this.dir=dir;this.c=c;this.initial=initial;this.next=next;this.refuse=c.refuse();}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(FLOWER.x(),FLOWER.y(),FLOWER.z(),initial);palette.set(FLOWER.x(),FLOWER.y()-1,FLOWER.z(),state("dirt"));palette.set(NEIGHBOR.x(),NEIGHBOR.y(),NEIGHBOR.z(),initial);palette.set(NEIGHBOR.x(),NEIGHBOR.y()-1,NEIGHBOR.z(),state("dirt"));if(c.wool())palette.set(2,6,8,state("white_wool"));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(9)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before,FLOWER)==initial&&savedBlock(after,FLOWER)==next){diskReceipt(before,initial,NONE,3);diskReceipt(after,next,NONE,3);if(refuse){refuse=false;throw new IOException("expected flower refusal");}}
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

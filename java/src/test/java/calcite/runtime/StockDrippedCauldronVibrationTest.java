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

/** Actual scheduled stock dry-tip cauldron drip and held ordinary saved receiver. */
public final class StockDrippedCauldronVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),CAULDRON=new BlockPos(6,6,8);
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
        check(world.state(CAULDRON).orElseThrow()==source,"actual cauldron state: "+R.commandText(world.state(CAULDRON).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,CAULDRON)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical cauldron + receiver");
    }

    private static final int EMPTY=state("cauldron"),LAVA=state("lava_cauldron"),WATER=state("water"),LAVAF=state("lava"),STONE=state("stone");
    private static int layer(int n){return state("water_cauldron","level",""+n);}
    private static final int TIP=state("pointed_dripstone","vertical_direction","down","thickness","tip","waterlogged","false");
    private record Case(int before,int source,boolean obstructed,int after,int event){}
    private static List<Case> cases(){return List.of(new Case(EMPTY,WATER,false,layer(1),1047),new Case(EMPTY,LAVAF,false,LAVA,1046),
            new Case(layer(1),WATER,false,layer(2),1047),new Case(layer(2),WATER,false,layer(3),1047),
            new Case(layer(3),WATER,false,layer(3),0),new Case(layer(1),LAVAF,false,layer(1),0),
            new Case(EMPTY,state("water","level","1"),false,EMPTY,0),new Case(EMPTY,WATER,true,EMPTY,0));}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(Case c:cases())run(c);
        System.out.println("stock cauldron drip: 8 actual saved scheduled/Anvil fixtures, 4 refused writes/retries, 4 exact level-event bodies, 8 vibration visuals and 4 arrival sounds; full/wrong/flowing/blocked no fill");
    }
    private static void reference(){
        var names=List.of(EMPTY,layer(1),layer(2),layer(3),LAVA,state("powder_snow_cauldron","level","1"));
        for(int i=0;i<names.size();i++)for(boolean water:List.of(false,true)){
            int next=LiveBlockUpdates.drippedCauldronResult(names.get(i),water);
            System.out.println(i+"|"+(water?1:0)+"|"+names.indexOf(next)+"|"+(next<0?0:water?1047:1046));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static void run(Case c)throws Exception{
        boolean filled=c.event()!=0;int initial=c.before(),next=c.after();
        if(filled)check(LiveBlockUpdates.validDrippedCauldron(initial,next),"actual valid fill");
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("dripped-cauldron-vibration");
        var disk=new Columns(dir,c,filled);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var draws=new AtomicInteger();var eventCount=new AtomicInteger();var sourceTicks=new AtomicInteger();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact drip sensor particle");
                particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){public long nextLong(){throw new AssertionError("unexpected drip level RNG");}
            public float nextFloat(){check(draws.getAndIncrement()==0,"one dry sensor sound draw");return .25f;}};
        try{
            for(int pass=0;pass<(filled?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){check(t.tick().position().equals(CAULDRON)&&sourceTicks.incrementAndGet()==1,"actual saved drip timer");bref[0].tick(t.tick().kind(),t.tick().position());}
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
                        if(at.x()==CAULDRON.x()&&at.y()==CAULDRON.y()&&at.z()==CAULDRON.z()){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1&&eventCount.get()==0,"native flags3 before post and level event");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}
                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){
                            check(p.equals(CAULDRON)&&id==c.event()&&data==0&&edits.get()==1&&eventCount.incrementAndGet()==1,"native level event after committed candidate");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,SELECTED,3);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                            pubs.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));blocks.drippedCauldronVibrations(vibrations::drippedCauldronFilled);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);age.set(1);
                        if(filled){
                            try{sim.tickAt(true,age.get(),0);throw new AssertionError("expected failed drip fill");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected drip refusal"),"actual denied fill write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&eventCount.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed fill no level event or listener selection");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            var packet=pubs.drain();check(edits.get()==1&&eventCount.get()==1&&draws.get()==0&&particles.isEmpty()&&packet.size()==1,"exact one durable drip level event");
                            String wire=HexFormat.of().formatHex(packet.getFirst().body());
                            check(wire.equals(c.event()==1047?"300000041700000180000080060000000000":"300000041600000180000080060000000000"),"independent native-format drip event body");
                            System.out.println("W|"+c.event()+"|"+wire);
                        }else{
                            sim.tickAt(true,age.get(),0);held(world,initial,NONE,3,inactive);
                            check(edits.get()==0&&eventCount.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"invalid drip no mutating or post");
                        }
                        check(sourceTicks.get()==1,"actual saved primary drip queue consumed");
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.set(2);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);check(particles.size()==2,"native selected saved receiver");
                        age.set(3);sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=pubs.drain();check(draws.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after drip fill");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,filled&&pass==0?SELECTED:NONE,filled&&pass==1?11:3);
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().equals(filled&&pass==1?List.of(new Saved(state(SENSOR),POS,30,0)):List.of()),"physical queue "+queue);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private boolean refuse;
        Columns(Path dir,Case c,boolean refuse){this.dir=dir;this.c=c;this.refuse=refuse;}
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
                        palette.set(CAULDRON.x(),CAULDRON.y(),CAULDRON.z(),c.before());
                        palette.set(CAULDRON.x(),CAULDRON.y()-1,CAULDRON.z(),STONE);
                        palette.set(CAULDRON.x(),CAULDRON.y()+3,CAULDRON.z(),TIP);
                        palette.set(CAULDRON.x(),CAULDRON.y()+4,CAULDRON.z(),STONE);
                        palette.set(CAULDRON.x(),CAULDRON.y()+5,CAULDRON.z(),c.source());
                        if(c.obstructed())palette.set(CAULDRON.x(),CAULDRON.y()+1,CAULDRON.z(),STONE);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));
                    int tickKind=R.blockStates().decode(new StringTag(R.blockName(R.blockType(c.before()))));
                    f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(tickKind,CAULDRON,1,0)),List.of())).children());
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(c.event()!=0&&p.equals(CENTER)&&savedBlock(before,CAULDRON)==c.before()&&savedBlock(after,CAULDRON)==c.after()){
                diskReceipt(before,c.before(),NONE,3);diskReceipt(after,c.after(),NONE,3);if(refuse){refuse=false;throw new IOException("expected drip refusal");}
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

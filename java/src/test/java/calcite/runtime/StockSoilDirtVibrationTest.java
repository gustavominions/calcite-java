package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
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

/** Actual ordinary farmland/path dirt conversion, existing physical loose-item lift and saved sensor. */
public final class StockSoilDirtVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),SOIL=new BlockPos(6,6,8);
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
            "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag NONE=listener(null,0,null,-1),FLYING=listener(EVENT,1,null,-1);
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
        check(world.state(SOIL).orElseThrow()==source,"actual soil state: "+R.commandText(world.state(SOIL).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,SOIL)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical soil + receiver");
    }

    private static int farmland(int moisture){return state("farmland","moisture",""+moisture);}
    private static final int DIRT=state("dirt"),PATH=state("dirt_path"),STONE=state("stone");
    private static final Vec3 BEFORE=new Vec3(SOIL.x()+.5,SOIL.y()+.9375,SOIL.z()+.5),AFTER=new Vec3(SOIL.x()+.5,SOIL.y()+1.0,SOIL.z()+.5);
    private record Case(int before,int after,boolean scheduled,boolean overhead,boolean rain,boolean item){}
    private static List<Case> cases(){return List.of(new Case(farmland(0),DIRT,false,false,false,true),
            new Case(PATH,DIRT,true,false,false,true),new Case(farmland(7),DIRT,true,true,false,false),
            new Case(farmland(0),farmland(7),false,false,true,true),new Case(farmland(1),farmland(0),false,false,false,true),
            new Case(farmland(4),farmland(4),true,false,false,true));}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(Case c:cases())run(c);
        System.out.println("stock soil dirt: 6 actual random/scheduled held Anvil fixtures, 3 denied writes/retries, 2 actual loose-item physical 1/16 lifts and existing callback on scheduled farmland, 6 visual +3 dry sounds; moisture/rain/survival refusal quiet");
    }
    private static void reference(){
        for(int moisture=0;moisture<8;moisture++)for(boolean wet:List.of(false,true))for(boolean rain:List.of(false,true))for(boolean crop:List.of(false,true)){
            int state=farmland(moisture);var result=VanillaRandomBlockTick.tick(state,new calcite.world.BlockPos(0,0,0),
                    p->p.x()==0&&p.y()==1&&p.z()==0&&crop?state("wheat"):wet&&p.x()==1&&p.y()==0&&p.z()==0?state("water"):0,
                    s->s==state("water"),()->rain,()->15,n->{throw new AssertionError("no farmland RNG");});
            int next=result.state()==DIRT?8:-1;for(int i=0;i<8;i++)if(result.state()==farmland(i))next=i;
            check(next>=0&&(!result.turnToDirt()||LiveSoilCover.validDirtConversion(state,result.state())),"native farmland result");
            System.out.println(moisture+"|"+(wet?1:0)+"|"+(rain?1:0)+"|"+(crop?1:0)+"|"+next+"|"+result.flags()+"|"+(result.turnToDirt()?1:0));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static void run(Case c)throws Exception{
        int initial=c.before(),next=c.after();boolean converts=next==DIRT;
        var selected=listener(null,0,EVENT,c.scheduled()?1:0);long due=c.scheduled()?1:0;
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("soil-dirt-vibration");
        var disk=new Columns(dir.resolve("region"),c);var sidecar=new ItemEntityAnvil(dir.resolve("entities"));
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var pushes=new AtomicInteger();var sounds=new AtomicInteger();var originalId=new UUID(17,19);
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact soil sensor visual");particles.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){public long nextLong(){throw new AssertionError("soil requires no random draw");}
            public float nextFloat(){check(sounds.getAndIncrement()==0,"one dry arrival draw");return .25f;}};
        try{
            for(int pass=0;pass<(converts?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];var iref=new LiveItemEntities[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){check(t.tick().position().equals(SOIL)&&c.scheduled(),"actual stored soil timer");bref[0].tick(t.tick().kind(),t.tick().position());}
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
                        if(at.x()==SOIL.x()&&at.y()==SOIL.y()&&at.z()==SOIL.z()&&e.block().stateId()==DIRT){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1&&pushes.get()==1,"existing lift before native outward flags3");
                            if(c.item())check(iref[0].views().getFirst().position().equals(AFTER),"actual lifted item before flags3");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("no duplicate surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry arrival sound");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),sidecar,new AtomicInteger(100)::incrementAndGet,()->originalId);iref[0]=items;items.activate(CENTER);
                    if(pass==0&&c.item()){
                        var drop=items.drop(null,new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),1,List.of()),BEFORE,new Vec3(0,0,0),20).orElseThrow();
                        check(drop.position().equals(BEFORE),"actual initial item position");items.flush(0,()->{});
                    }
                    java.util.function.Consumer<BlockPos> lift=p->{check(p.equals(SOIL)&&pushes.incrementAndGet()==1&&edits.get()==0,"one checked existing lift callback");items.pushResidentMobsUp(p);items.pushUp(p);};
                    blocks.soilPushUp(lift);blocks.soilDirtVibrations(vibrations::soilDirtChanged);
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.environment(p->c.rain(),()->0,lift);owner.soilDirtVibrations(vibrations::soilDirtChanged);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);if(c.item())check(items.views().getFirst().position().equals(BEFORE),"initial held item");
                        Runnable tick=()->{if(c.scheduled()){age.set(1);try{sim.tickAt(true,age.get(),0);}catch(IOException e){throw new java.io.UncheckedIOException(e);}}else owner.tick(SOIL,random);};
                        if(converts){
                            try{tick.run();throw new AssertionError("expected failed soil state write");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected soil refusal"),"actual denied soil write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&pushes.get()==0&&sounds.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed soil write no displacement or post");
                            if(c.item())check(items.views().getFirst().position().equals(BEFORE),"no live displacement on refusal");
                            world.flush();world.flush();held(world,next,selected,3,inactive);
                            check(edits.get()==1&&pushes.get()==1&&sounds.get()==0&&particles.isEmpty(),"one durable lift and dirt candidate");
                        }else{
                            tick.run();held(world,next,NONE,3,inactive);
                            check(edits.get()==0&&pushes.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"moisture/survival no lift or event");
                        }
                        if(c.item()){
                            check(items.views().getFirst().position().equals(converts?AFTER:BEFORE),"actual item displacement outcome");items.flush(1,()->{});
                        }
                    }else{
                        held(world,next,selected,3,inactive);
                        if(c.item())check(items.views().getFirst().position().equals(AFTER),"cold saved item reopens lifted");
                        age.set(due+1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        age.set(due+2);sim.tickAt(true,age.get(),0);held(world,next,NONE,11,active);
                        var sound=pubs.drain();check(sounds.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after soil conversion");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,converts&&pass==0?selected:NONE,converts&&pass==1?11:3);
                if(c.item())check(LiveItemEntities.savedPosition(sidecar.read(CENTER).entities().getFirst().children().get("Pos")).equals(converts?AFTER:BEFORE),"physical item owner position");
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().equals(converts&&pass==1?List.of(new Saved(state(SENSOR),POS,30,0)):List.of()),"physical sensor queue");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private boolean refuse;
        Columns(Path dir,Case c){this.dir=dir;this.c=c;this.refuse=c.after()==DIRT;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{Files.createDirectories(dir);var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(SOIL.x(),SOIL.y(),SOIL.z(),c.before());if(c.overhead())palette.set(SOIL.x(),SOIL.y()+1,SOIL.z(),STONE);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",new ListTag(10,List.of(row(NONE,3))));
                    if(c.scheduled()){int kind=R.blockStates().decode(new StringTag(R.blockName(R.blockType(c.before()))));f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(kind,SOIL,1,0)),List.of())).children());}
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(c.after()==DIRT&&p.equals(CENTER)&&savedBlock(before,SOIL)==c.before()&&savedBlock(after,SOIL)==DIRT){
                diskReceipt(before,c.before(),NONE,3);diskReceipt(after,DIRT,NONE,3);if(refuse){refuse=false;throw new IOException("expected soil refusal");}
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

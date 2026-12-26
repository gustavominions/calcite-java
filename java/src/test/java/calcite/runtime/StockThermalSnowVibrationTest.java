package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;

import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual random ordinary snow melt and checked existing empty stock loot receipt. */
public final class StockThermalSnowVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),SNOW=new BlockPos(6,6,8);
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
        check(world.state(SNOW).orElseThrow()==source,"actual snow state: "+R.commandText(world.state(SNOW).orElseThrow()));
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver "+world.blockEntity(POS));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int source,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,SNOW)==source&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency)))),"exact physical snow + receiver");
    }

    private static int snow(int layers){return state("snow","layers",""+layers);}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(bundle==null||registry==null)throw new IllegalStateException("verified local stock bundle and registry required");
        var verified=PinnedVanillaRegistrySnapshot.load(Path.of(registry));
        var shared=VerifiedVanillaBundle.open(Path.of(bundle));
        var loot=StockBlockLoot.load(shared,verified);var recipes=StockStationRecipes.load(shared,verified);
        for(int layers:List.of(1,4,8)){
            run(loot,layers,false,11);run(loot,layers,true,12);
        }
        productionOwner(loot,recipes);
        System.out.println("stock thermal snow: 6 checked random/Anvil fixtures plus actual TicketedStockWorld owner, pinned real empty natural loot, 3 denied state writes/retries, threshold11/12, 6 visual+3 exact sensor sounds, no invented snow drops");
    }
    /** Actual production TicketedStockWorld natural-loot owner and hook bind, with saved fixture rather than generated surface assets. */
    private static void productionOwner(StockBlockLoot loot,StockStationRecipes recipes)throws Exception{
        var root=Files.createTempDirectory("actual-stock-snow-natural-owner");
        var at=new BlockPos(6,64,8);var sensor=new BlockPos(8,64,8);int snow=snow(4);
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
            var dir=root.resolve("dimensions/minecraft/overworld/region");
            try(var f=AnvilRegionFile.open(dir,0,0,false)){
                var doc=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();var section=doc.section(4).orElseThrow();
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                palette.set(at.x(),0,at.z(),snow);palette.set(sensor.x(),0,sensor.z(),sense("inactive",0));
                doc=doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(12)));
                var below=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);below.set(at.x(),15,at.z(),state("stone"));
                doc=doc.withSection(doc.section(3).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),below));
                var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(sensor.x()),"y",new IntTag(sensor.y()),"z",new IntTag(sensor.z()),"last_vibration_frequency",new IntTag(3),"listener",NONE)))));
                doc.withTag(new CompoundTag(fields)).writeTo(f,AnvilCompression.DEFLATE,1);
            }
            var pubs=new LiveBlockPublications();pubs.bindVibrationParticles((d,p,b)->false);
            var noDraw=new RandomGenerator(){public long nextLong(){throw new AssertionError("natural snow loot must remain empty without RNG");}};
            var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,p->{throw new AssertionError("unexpected generation "+p);},owner->{
                var live=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),null,TICKS,n->R.blockStates().decode(new StringTag(n)),id->id==1||id==2?id:0,1,2,false,true,false,noDraw,
                    new LiveFluidWorld.Effects(){public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String name){}public void blockChanged(BlockPos p){throw new AssertionError("no surrogate");}},pubs.sink(DIM));
                live.bindStations(recipes);live.bindSavedVibrations(pubs,DIM);live.bindNaturalMelting(owner,loot,false);return live;
            },2,2,true,1,1,()->true,t->{});
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                owner.bindItems(save,new AtomicInteger(100)::incrementAndGet);var level=owner.level(DIM);var hooks=owner.liveHooks(DIM).orElseThrow();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                level.promoteWaitingBodies();level.settleBetweenTicks();
                check(level.blocksTicking(CENTER)&&hooks.world().state(at).orElseThrow()==snow,"actual production held natural snow");
                check(hooks.world().light(at,false)==12,"actual production snow light");
                owner.bindRules(save.stockGameRules());
                owner.stockGameRules().set("block_drops",0);
                hooks.randomTick(at,noDraw);
                check(hooks.world().state(at).orElseThrow()==0&&owner.liveItems(DIM).orElseThrow().views().isEmpty(),"actual stock natural removal no item under block_drops=0");
                var receiver=hooks.world().blockEntity(sensor).orElseThrow();var data=(CompoundTag)receiver.children().get("listener");var selector=(CompoundTag)data.children().get("selector");
                var selected=(CompoundTag)selector.children().get("event");
                check(selected!=null&&selected.children().get("game_event").equals(new StringTag("minecraft:block_destroy")),"actual production natural owner selected receiver");
                owner.checkpointEntities();
            }
            try(var f=AnvilRegionFile.openReadOnly(dir,0,0)){
                var doc=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(at.x(),0,at.z())==0,"actual production physical snow removed");
            }
            var entities=root.resolve("dimensions/minecraft/overworld/entities");if(Files.isDirectory(entities))check(new ItemEntityAnvil(entities).read(CENTER).entities().isEmpty(),"actual production no physical snow loot");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void run(StockBlockLoot loot,int layers,boolean high,int light)throws Exception{
        int initial=snow(layers),next=high?0:initial;
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("thermal-ice-vibration");
        var disk=new Columns(dir,high,light,initial,next);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particles=new ArrayList<PlayParticlePackets.Update>();
        var edits=new AtomicInteger();var draws=new AtomicInteger();var resolves=new AtomicInteger();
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
                        if(at.x()==SNOW.x()&&at.y()==SNOW.y()&&at.z()==SNOW.z()){
                            check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1&&resolves.get()==1,"native flags3 after actual loot resolution");
                            try{diskReceipt(disk.read(CENTER).orElseThrow(),next,NONE,3);}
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
                    var owner=new LiveThermalMelt(level,world,false,(p,s,r)->{throw new AssertionError("empty stock snow must use the checked receipt");},(p,s)->{throw new AssertionError("no ice path");});
                    owner.snowReceipt((p,s,r,after)->{
                        try{
                            var drops=loot.drops(s,null,r,new StockBlockLoot.BlockContext(false,(dx,dy,dz)->world.state(p.offset(dx,dy,dz))));
                            check(resolves.incrementAndGet()==1&&drops.isEmpty(),"actual verified stock snow natural loot has no entity/drop");
                            return TicketedStockWorld.commitEmptyNaturalSnow(world,p,s,drops,after);
                        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                    },vibrations::thermalSnowMelted);
                    var actual=new LiveRandomBlockTicks(level,world,fluids,false);actual.thermalMelt(owner);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,initial,NONE,3,inactive);check(world.light(SNOW,false)==light,"actual held thermal snow block light");
                        if(high){
                            try{actual.tick(SNOW,random);throw new AssertionError("expected failed random melt");}
                            catch(java.io.UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected snow refusal"),"actual denied snow write");}
                            diskReceipt(disk.read(CENTER).orElseThrow(),initial,NONE,3);
                            check(edits.get()==0&&resolves.get()==1&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"failed snow write no event");
                            world.flush();world.flush();held(world,next,SELECTED,3,inactive);
                            check(edits.get()==1&&resolves.get()==1&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"one durable snow removal and post");
                        }else{
                            actual.tick(SNOW,random);held(world,initial,NONE,3,inactive);
                            check(edits.get()==0&&resolves.get()==0&&draws.get()==0&&particles.isEmpty()&&pubs.drain().isEmpty(),"exact threshold no loot, melt or post");
                        }
                    }else{
                        held(world,next,SELECTED,3,inactive);
                        age.set(1);sim.tickAt(true,age.get(),0);held(world,next,FLYING,3,inactive);
                        check(particles.size()==2,"selected actual old-state snow destroy");
                        age.set(2);sim.tickAt(true,age.get(),0);held(world,next,NONE,12,active);
                        var sound=pubs.drain();check(draws.get()==1&&particles.size()==2&&sound.size()==1&&HexFormat.of().formatHex(sound.getFirst().body()).equals(CLICK),"exact dry arrival after thermal destroy");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,next,high&&pass==0?SELECTED:NONE,high&&pass==1?12:3);
                var queue=TICKS.read(CENTER,doc.tag());
                check(queue.fluids().isEmpty(),"no manufactured water queue");
                if(high&&pass==1)check(queue.blocks().contains(new Saved(state(SENSOR),POS,30,0)),"physical sensor timer");
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void reference(){
        for(int layers=1;layers<=8;layers++)for(int light=0;light<16;light++){
            boolean melts=LiveThermalMelt.snowMeltReady(light)&&LiveThermalMelt.validSnowMelt(snow(layers),0);
            System.out.println(layers+"|"+light+"|"+(melts?1:0));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_destroy")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean high;private final int light,initial,next;private boolean refuse;
        Columns(Path dir,boolean high,int light,int initial,int next){this.dir=dir;this.high=high;this.light=light;this.initial=initial;this.next=next;this.refuse=high;}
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
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(SNOW.x(),SNOW.y(),SNOW.z(),initial);palette.set(SNOW.x(),SNOW.y()-1,SNOW.z(),state("stone"));}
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
            if(high&&p.equals(CENTER)&&savedBlock(before,SNOW)==initial&&savedBlock(after,SNOW)==next){
                diskReceipt(before,initial,NONE,3);diskReceipt(after,next,NONE,3);if(refuse){refuse=false;throw new IOException("expected snow refusal");}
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

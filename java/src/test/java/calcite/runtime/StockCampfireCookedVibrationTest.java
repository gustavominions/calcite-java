package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.wire.PlayBlockEntityDataPacket;
import calcite.wire.PinnedVanillaRegistrySnapshot;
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

/** Real single-stack ordinary saved campfire recipe completion, involved physical owners. */
public final class StockCampfireCookedVibrationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor";
    private static final BlockPos POS=new BlockPos(8,6,8),FIRE=new BlockPos(6,6,8);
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
    private static void held(LivePlayWorld world,int state,CompoundTag source,CompoundTag data,int frequency,int sensor){
        check(world.state(FIRE).orElseThrow()==state&&world.blockEntity(FIRE).orElseThrow().equals(source),"actual campfire body");
        check(world.state(POS).orElseThrow()==sensor&&world.blockEntity(POS).orElseThrow().equals(row(data,frequency)),"exact held receiver");
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void diskReceipt(ChunkNbtDocument doc,int state,CompoundTag fire,CompoundTag data,int frequency)throws IOException{
        check(savedBlock(doc,FIRE)==state&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(data,frequency),fire))),"exact physical cooking body and receiver");
    }
    private static int fire(String name){return state(name,"facing","north","lit","true","signal_fire","false","waterlogged","false");}
    private static Stack stack(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static CompoundTag campfireRow(Stack item,int slot,int time,int total)throws IOException{
        List<Tag> list=new ArrayList<>();if(item!=null){var f=new LinkedHashMap<>(StockItemData.toSavedPlay(item).children());f.put("Slot",new ByteTag((byte)slot));list.add(new CompoundTag(f));}
        int[] times=new int[4],totals=new int[4];times[slot]=time;totals[slot]=total;
        return new CompoundTag(Map.of("id",new StringTag("minecraft:campfire"),"x",new IntTag(FIRE.x()),"y",new IntTag(FIRE.y()),"z",new IntTag(FIRE.z()),
            "Items",new ListTag(list.isEmpty()?0:10,list),"CookingTimes",new IntArrayTag(times),"CookingTotalTimes",new IntArrayTag(totals),"keep",new StringTag("opaque preserved")));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(bundle==null||registry==null)throw new IllegalStateException("verified local stock bundle and registry required");
        var recipes=StockStationRecipes.load(Path.of(bundle),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        run(recipes,"campfire","cod",0,true,true);run(recipes,"soul_campfire","beef",3,true,true);
        run(recipes,"campfire","cod",2,false,true);run(recipes,"soul_campfire","beef",1,true,false);
        System.out.println("stock cooked campfire: 4 real Anvil fixtures; 2 failed checked writes/cold retry, actual physical drops; exact block+Items update and 4 vibration visuals +2 dry sounds; not-ready and no-reservation controls");
    }
    private static void reference()throws Exception{
        for(String name:List.of("campfire","soul_campfire"))for(int slot=0;slot<4;slot++)for(int time:List.of(0,598,599)){
            var row=campfireRow(stack("cod"),slot,time,600);
            int checked=LiveStockStations.ordinaryCompletedSlot(row);
            System.out.println(name+"|"+slot+"|"+time+"|"+(checked==slot?1:0));
        }
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:block_change")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
    }
    private static void run(StockStationRecipes recipes,String family,String food,int slot,boolean ready,boolean reserve)throws Exception{
        var raw=stack(food);var recipe=Objects.requireNonNull(recipes.cooking(Heat.CAMPFIRE,raw));
        int state=fire(family),total=recipe.time();boolean completing=ready&&reserve;
        int beforeTime=ready?total-1:total-2;var before=campfireRow(raw,slot,beforeTime,total);
        var after=campfireRow(completing?null:raw,slot,reserve?beforeTime+1:beforeTime,total);
        check(LiveStockStations.ordinaryCompletedSlot(before)==(ready?slot:-1),"ordinary source threshold");
        check(LiveStockStations.litStockCampfire(state),"stock dry lit campfire");
        int inactive=sense("inactive",0),active=sense("active",12);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("stock-campfire-cooked");var entityDir=dir.resolve("entities");
        var disk=new Columns(dir.resolve("region"),state,before,after,completing);var sidecar=new ItemEntityAnvil(entityDir);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var particle=new ArrayList<PlayParticlePackets.Update>();
        var draws=new AtomicInteger();var reservations=new AtomicInteger();var dropsCommitted=new AtomicInteger();var updates=new AtomicInteger();
        pubs.bindVibrationParticles((dimension,at,bytes)->{
            try{check(dimension.equals(DIM)&&HexFormat.of().formatHex(bytes).equals(PARTICLE),"exact campfire vibration packet");particle.add(PlayParticlePackets.decode(bytes));return true;}
            catch(IOException failure){throw new AssertionError(failure);}
        });
        try{
            for(int pass=0;pass<(completing?3:1);pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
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
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("not duplicate block update surrogate");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&volume==1f&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native arrival sound");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("unexpected level draw");}public float nextFloat(){check(draws.getAndIncrement()==0,"one sensor click draw");return .25f;}},1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibr=new LiveSavedVibrations(level,world,blocks);vref[0]=vibr;vibr.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    var station=new LiveStockStations(world,level,blocks,recipes);sref[0]=station;
                    var itemOwner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),sidecar,new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
                    itemOwner.activate(CENTER);
                    station.drops((p,stacks)->{
                        reservations.incrementAndGet();check(p.equals(FIRE)&&stacks.equals(List.of(recipe.result())),"existing ordinary recipe result");
                        if(!reserve)return null;
                        var staged=itemOwner.prepareBlockDrops(p,stacks,new Random(42)).orElseThrow();
                        return ()->{check(itemOwner.views().isEmpty(),"no drop before checked cooking commit");staged.commit();dropsCommitted.incrementAndGet();};
                    });
                    station.cookedCampfireUpdate((p,s,data)->{
                        check(dropsCommitted.get()==1&&itemOwner.views().size()==1&&updates.incrementAndGet()==1,"slot commit and actual drop precede packet");
                        try{diskReceipt(disk.read(CENTER).orElseThrow(),state,after,SELECTED,3);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        pubs.cookedCampfire(DIM,p,s,data);
                    });
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(completing&&pass==0){
                        held(world,state,before,NONE,3,inactive);check(itemOwner.views().isEmpty(),"initial sidecar empty");
                        age.set(1);try{sim.tickAt(true,age.get(),0);throw new AssertionError("expected failed cooking save");}
                        catch(IOException failure){check(failure.getMessage().contains("expected cooked refusal"),"denied checked cooking write");}
                        diskReceipt(disk.read(CENTER).orElseThrow(),state,before,NONE,3);
                        check(itemOwner.views().isEmpty()&&dropsCommitted.get()==0&&updates.get()==0&&draws.get()==0&&particle.isEmpty()&&pubs.drain().isEmpty(),"denial no admission/packet/post");
                        age.set(0);
                    }else if(completing&&pass==1){
                        held(world,state,before,NONE,3,inactive);age.set(1);sim.tickAt(true,age.get(),0);
                        held(world,state,after,SELECTED,3,inactive);
                        check(itemOwner.views().size()==1&&itemOwner.views().getFirst().stack().equals(recipe.result())&&updates.get()==1&&particle.isEmpty(),"actual committed one recipe drop and pending candidate");
                        itemOwner.flush(1,()->{});check(sidecar.read(CENTER).entities().size()==1,"physical dropped item sidecar");
                        verifyPackets(pubs.drain(),state);
                    }else if(completing){
                        held(world,state,after,SELECTED,3,inactive);check(itemOwner.views().size()==1&&itemOwner.views().getFirst().stack().equals(recipe.result()),"cold actual drop survives");
                        age.set(2);sim.tickAt(true,age.get(),0);held(world,state,after,FLYING,3,inactive);
                        age.set(3);sim.tickAt(true,age.get(),0);held(world,state,after,NONE,11,active);
                        var packet=pubs.drain();check(packet.size()==1&&HexFormat.of().formatHex(packet.getFirst().body()).equals(CLICK)&&particle.size()==2&&draws.get()==1,"exact physical sensor arrival");
                    }else{
                        held(world,state,before,NONE,3,inactive);age.set(1);sim.tickAt(true,age.get(),0);held(world,state,after,NONE,3,inactive);
                        check(itemOwner.views().isEmpty()&&dropsCommitted.get()==0&&updates.get()==0&&particle.isEmpty()&&pubs.drain().isEmpty(),"not-ready or no-reservation does not publish completion");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();diskReceipt(doc,state,completing&&pass==0?before:after,completing&&pass==1?SELECTED:NONE,completing&&pass==2?11:3);
                check(sidecar.read(CENTER).entities().size()==(completing&&pass>0?1:0),"no phantom drop across physical reopen");
                if(completing&&pass==2)check(TICKS.read(CENTER,doc.tag()).blocks().contains(new Saved(state(SENSOR),POS,30,0)),"physical sensor queue");
            }
            check(reservations.get()==(completing?2:ready?1:0),"native-shaped completion timings and existing reservation attempts");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void verifyPackets(List<LiveBlockPublications.Packet> packets,int state)throws IOException{
        check(packets.size()==2&&packets.get(0).column().equals(CENTER)&&packets.get(1).column().equals(CENTER),"one section block + Items update");
        var data=PlayBlockEntityDataPacket.decode(packets.get(1).body());
        check(data.position().equals(new calcite.world.BlockPos(FIRE.x(),FIRE.y(),FIRE.z()))&&data.type()==R.blockEntityType("minecraft:campfire")&&
                data.updateTag().equals(new CompoundTag(Map.of("Items",new ListTag(0,List.of())))),"exact ordinary Items-only update packet");
        byte[] block=packets.getFirst().body();
        String blockBytes=HexFormat.of().formatHex(block),itemsBytes=HexFormat.of().formatHex(packets.get(1).body());
        check(blockBytes.equals(state==25066?"090000018000008006eac301":"0900000180000080068ac401")&&
                itemsBytes.equals("070000018000008006200a0900054974656d73000000000000"),"exact native registry/wire independently generated");
        System.out.println("W|"+state+"|"+blockBytes+"|"+itemsBytes);
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final int state;private final CompoundTag before,after;private final boolean completing;private boolean refuse;
        Columns(Path dir,int state,CompoundTag before,CompoundTag after,boolean completing){this.dir=dir;this.state=state;this.before=before;this.after=after;this.completing=completing;this.refuse=completing;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            Files.createDirectories(dir);var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),sense("inactive",0));palette.set(FIRE.x(),FIRE.y(),FIRE.z(),state);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(row(NONE,3),before)));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument old,ChunkNbtDocument done,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),old.bytes()),"physical CAS before save");
            if(completing&&p.equals(CENTER)&&old.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(NONE,3),before)))&&
                    done.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(SELECTED,3),after)))){
                if(refuse){refuse=false;throw new IOException("expected cooked refusal");}
            }
            write(done);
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

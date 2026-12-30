package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual ordinary stock native campfire placement/ticker and physical item owner. */
public final class StockCampfireOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private record Fire(String name,BlockPos pos,String kind,boolean lit,List<String> foods,int[] times){}
    private static final Fire A=new Fire("mixed",new BlockPos(4,4,4),"campfire",true,List.of("cod","salmon","beef","potato"),new int[]{599,598,599,597});
    private static final Fire B=new Fire("four",new BlockPos(10,4,10),"soul_campfire",false,List.of("chicken","mutton","porkchop","rabbit"),new int[]{599,599,599,599});
    private static final BlockPos SENSOR=new BlockPos(6,4,4);
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static int state(Fire fire,boolean lit){return state(fire.kind,"lit",Boolean.toString(lit));}
    private static CompoundTag row(BlockPos at,String id,Map<String,Tag> data){
        var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+id));f.put("x",new IntTag(at.x()));f.put("y",new IntTag(at.y()));f.put("z",new IntTag(at.z()));return new CompoundTag(f);
    }
    private static CompoundTag emptyFire(Fire f){return row(f.pos,"campfire",Map.of("Items",new ListTag(0,List.of()),"CookingTimes",new IntArrayTag(new int[4]),"CookingTotalTimes",new IntArrayTag(new int[4]),"keepPacked",new ByteTag((byte)0),"fixture:opaque",new IntTag(417)));}
    private static CompoundTag emptySensor(){return row(SENSOR,"sculk_sensor",Map.of("last_vibration_frequency",new IntTag(0),"listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)))));}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String spill(LiveItemEntities.View v)throws Exception{
        var p=v.position();var m=v.velocity();return "0,"+bits(p.x())+","+bits(p.y())+","+bits(p.z())+","+bits(m.x())+","+bits(m.y())+","+bits(m.z())+","+hex(StockItemData.toSavedPlay(v.stack()));
    }
    private static ScalarItemStacks.Stack stack(String name){return new ScalarItemStacks.Stack(StockItemData.id("minecraft:"+name),3,List.of());}
    private static void setup(LiveStockStations stations,LivePlayWorld world,Fire f)throws IOException{
        for(String item:f.foods)eq(stations.campfireUse(f.pos,stack(item)),1);
        eq(stations.campfireUse(f.pos,stack("cod")),0);eq(stations.campfireUse(f.pos,stack("dirt")),-1);
        check(world.blockEntityField(f.pos,"CookingTimes",new IntArrayTag(f.times)),"set authentic saved progress cut");
    }
    private static CompoundTag at(ChunkNbtDocument doc,BlockPos p){
        var list=(ListTag)doc.tag().children().get("block_entities");
        return list.elements().stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static String trace(String phase,Fire f,LiveStockStations stations,LivePlayWorld world,ChunkNbtDocument disk,String updated,String drops)throws Exception{
        var row=at(disk,f.pos);eq(row,world.blockEntity(f.pos).orElseThrow());var fields=row.children();
        eq(fields.get("keepPacked"),new ByteTag((byte)0));eq(fields.get("fixture:opaque"),new IntTag(417));
        int actual=SavedChunkFeed.decodeStock(disk,BOUNDS).world().block(f.pos.x(),f.pos.y(),f.pos.z());eq(actual,world.state(f.pos).orElseThrow());
        return phase+"	"+f.name+"	"+actual+"	"+Objects.toString(stations.campfireHint(f.pos),"-")+"	"+hex(fields.get("CookingTimes"))+"	"+
                hex(fields.get("CookingTotalTimes"))+"	"+hex(fields.get("Items"))+"	"+updated+"	"+drops;
    }
    private static String sensor(ChunkNbtDocument disk)throws Exception{
        var listener=(CompoundTag)at(disk,SENSOR).children().get("listener");var selector=(CompoundTag)listener.children().get("selector");var event=(CompoundTag)selector.children().get("event");
        return "sensor	"+((LongTag)selector.children().get("tick")).value()+"	"+hex(event.children().get("distance"))+"	"+hex(event.children().get("pos"))+"	"+hex(event.children().get("game_event"));
    }
    private static void replaceFallback(LivePlayWorld world)throws IOException{
        var fields=world.blockEntity(A.pos).orElseThrow().children();var items=((ListTag)fields.get("Items")).elements();eq(items.size(),2);
        var raw=new HashMap<String,Tag>(16);raw.put("Slot",new ByteTag((byte)3));raw.put("id",new StringTag("minecraft:dirt"));raw.put("count",new IntTag(1));
        check(world.blockEntityFields(A.pos,Map.of("Items",new ListTag(10,List.of(items.getFirst(),new CompoundTag(raw))),"CookingTimes",new IntArrayTag(new int[]{600,599,600,599}))),"actual held row fallback input");
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockCampfireOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-campfire-owner-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-campfire-owner");var disk=new Columns(dir.resolve("region"));Files.createDirectories(dir.resolve("region"));
        var sidecar=new ItemEntityAnvil(dir.resolve("entities"));var age=new AtomicLong();var trace=new ArrayList<String>();var random=new StockLevelRandom(7721);
        var bodySeeds=new RegionCounters.Seeds(3051L,0);var ids=new AtomicInteger(100);
        var updates=new LinkedHashMap<BlockPos,String>();var drops=new LinkedHashMap<BlockPos,String>();var coldBodies=new ArrayList<CompoundTag>();
        var seen=new AtomicInteger();var completions=new AtomicInteger();var placements=new AtomicInteger();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var vref=new LiveSavedVibrations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();var fluids=new LiveFluidWorld(world,shapes,facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("extra event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibr=new LiveSavedVibrations(level,world,blocks);vref[0]=pass==0?vibr:null;vibr.feedback((at,target,ticks)->true);
                    stations[0]=new LiveStockStations(world,level,blocks,recipes.stations());
                    var owner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),sidecar,ids::incrementAndGet,UUID::randomUUID);
                    owner.bindBodySeeds(bodySeeds,age::get);owner.activate(COL);stations[0].bindNativeCampfireSpills(owner);
                    stations[0].drops((p,stacks)->{throw new AssertionError("ordinary physical campfire used generic drops");});
                    var pubs=new LiveBlockPublications();
                    stations[0].campfireUpdates(p->{placements.incrementAndGet();});
                    stations[0].cookedCampfireUpdate((p,s,data)->{
                        try{
                            var row=world.blockEntity(p).orElseThrow();eq(row,at(disk.read(COL).orElseThrow(),p));eq(data.updateTag(),new CompoundTag(Map.of("Items",row.children().get("Items"))));
                            var views=owner.views();int start=seen.getAndSet(views.size());check(views.size()>start,"ordered native body admission precedes published update");
                            var group=new ArrayList<String>();for(var v:views.subList(start,views.size()))group.add(spill(v));
                            // Level.drop_stack_heard returns a LIFO representation;
                            // Network pops that stack, restoring the actual admission order.
                            Collections.reverse(group);drops.put(p,String.join(";",group));
                            completions.addAndGet(group.size());check(updates.put(p,hex(data.updateTag()))==null,"exact coalesced source update");
                            pubs.cookedCampfire(DIM,p,s,data);
                        }catch(Exception e){throw new RuntimeException(e);}
                    });
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        setup(stations[0],world,A);setup(stations[0],world,B);
                        trace.add(trace("0",A,stations[0],world,disk.read(COL).orElseThrow(),"-","-"));
                        trace.add(trace("0",B,stations[0],world,disk.read(COL).orElseThrow(),"-","-"));
                    }else{
                        eq(sidecar.read(COL).entities(),coldBodies);eq(owner.views().size(),seen.get());
                        trace.add(trace("cold",A,stations[0],world,disk.read(COL).orElseThrow(),"-","-"));
                        trace.add(trace("cold",B,stations[0],world,disk.read(COL).orElseThrow(),"-","-"));
                        eq(stations[0].campfireUse(A.pos,stack("beef")),1);
                        check(world.blockEntityField(A.pos,"CookingTimes",new IntArrayTag(new int[]{599,600,600,600})),"cold refilled first slot");
                    }
                    for(int t=pass==0?1:3;t<=(pass==0?2:4);t++){
                        updates.clear();drops.clear();
                        if(t==2){
                            vref[0]=null; // Remaining cuts exercise only the campfire owner, not sensor arrival.
                            check(world.replace(B.pos,state(B,true),2).isPresent(),"relight actual soul campfire");
                            replaceFallback(world);
                        }
                        age.set(t);sim.tickAt(true,t,0);
                        var actual=disk.read(COL).orElseThrow();
                        for(var fire:List.of(A,B))trace.add(trace(""+t,fire,stations[0],world,actual,updates.getOrDefault(fire.pos,"-"),drops.getOrDefault(fire.pos,"-")));
                        if(t==1)trace.add(sensor(actual));
                        var packets=pubs.drain();eq(packets.size(),2);var data=PlayBlockEntityDataPacket.decode(packets.getLast().body());
                        eq(hex(data.updateTag()),updates.values().iterator().next());
                        owner.flush(t,()->{});var saved=sidecar.read(COL).entities();eq(saved.size(),seen.get());
                        for(var item:saved){eq(item.children().get("PickupDelay"),new ShortTag((short)0));}
                        if(pass==0&&t==2)coldBodies.addAll(saved);
                    }
                }
            }
            trace.add("rng	"+random.nextLong());eq(placements.get(),9);eq(completions.get(),9);eq(seen.get(),9);
            if(args.length>0)for(var r:trace)System.out.println(r);else{
                var expected=nativeTrace();eq(trace.size(),expected.size());
                for(int i=0;i<trace.size();i++)eq(trace.get(i),expected.get(i));
            }
            System.out.println("2 real held normal/soul campfires, 9 ordered native spills, 4 coalesced block/data updates, same-source vibration selector, native cold hint and exact next RNG");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
                if(p.equals(COL)){states.put(SENSOR,state("sculk_sensor"));rows.add(emptySensor());for(var f:List.of(A,B)){states.put(f.pos,state(f,f.lit));rows.add(emptyFire(f));}}
                doc=ChunkNbtDocument.createFull(p,0);for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    for(var e:states.entrySet()){var at=e.getKey();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));if(p.equals(COL))f.put("block_entities",new ListTag(10,rows));doc=doc.withTag(new CompoundTag(f));write(doc);}
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual checked physical column");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

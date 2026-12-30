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

/** Native retained brewing ticker, level events and physical spilled reagent remainder. */
public final class StockBrewingLifecycleOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Case(String name,BlockPos pos,int time,int fuel,float speed,List<Tag> items){
        CompoundTag row(){return StockBrewingLifecycleOwnerTest.row(pos,Map.of("Items",StockBrewingLifecycleOwnerTest.items(items),"BrewTime",new IntTag(time),
                "total_brew_time",new IntTag(400),"Fuel",new IntTag(fuel),"total_fuel",new IntTag(20),"speed_multiplier",new FloatTag(speed)));}
    }
    private static ListTag items(List<Tag> items){return new ListTag(items.isEmpty()?0:10,items);}
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>(16);fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static Tag potion(int slot,String name,String potion){var fields=new HashMap<String,Tag>(16);fields.putAll(((CompoundTag)item(slot,name,1)).children());
        fields.put("components",new CompoundTag(Map.of("minecraft:potion_contents",new CompoundTag(Map.of("potion",new StringTag("minecraft:"+potion))))));return new CompoundTag(fields);}
    private static CompoundTag row(BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:brewing_stand"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static Case c(String name,int x,int y,int z,int time,int fuel,float speed,Tag... items){return new Case(name,new BlockPos(x,y,z),time,fuel,speed,List.of(items));}
    private static Tag water(){return potion(0,"potion","water");}
    private static final List<Case> CASES=List.of(
            c("warm_cancel",4,4,4,3,1,2,water(),item(3,"nether_wart",2)),
            c("last_turn",10,4,4,2,1,1,water(),item(3,"nether_wart",1)),
            c("dragon_one",4,4,10,1,0,1,potion(0,"splash_potion","awkward"),item(3,"dragon_breath",1)),
            c("dragon_many",10,4,10,1,0,1,potion(0,"splash_potion","water"),potion(2,"splash_potion","awkward"),item(3,"dragon_breath",2)),
            c("speed_zero",4,10,4,0,1,0,water(),item(3,"nether_wart",1)),
            c("speed_negative",10,10,4,0,1,-2,water(),item(3,"nether_wart",1)),
            c("fuel",4,10,10,0,0,-2,water(),item(3,"nether_wart",1),item(4,"blaze_powder",2)),
            c("visual",10,10,10,0,0,1,item(0,"glass_bottle",1)),
            c("warm_same",4,16,4,3,0,1,water(),item(3,"nether_wart",2)),
            c("cold_reagent",10,16,4,4,0,1,water(),item(3,"nether_wart",1)));
    private static final BlockPos DRAGON=CASES.get(3).pos,VISUAL=CASES.get(7).pos;
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String trace(Case c,int tick,int state,CompoundTag row,String event,String spill)throws Exception{
        var f=row.children();return tick+"\t"+c.name+"\t"+state+"\t"+hex(f.get("BrewTime"))+"\t"+hex(f.get("total_brew_time"))+"\t"+
                hex(f.get("Fuel"))+"\t"+hex(f.get("total_fuel"))+"\t"+hex(f.get("speed_multiplier"))+"\t"+hex(f.get("Items"))+"\t"+event+"\t"+spill;
    }
    private static void capture(ArrayList<String> trace,int tick,LivePlayWorld world,ChunkNbtDocument doc,Map<BlockPos,String> events,Map<BlockPos,String> spills)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();var saved=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        for(var c:CASES){var row=at(rows,c.pos);var state=saved.block(c.pos.x(),c.pos.y(),c.pos.z());
            eq(world.blockEntity(c.pos).orElseThrow(),row);eq(world.state(c.pos).orElseThrow(),state);
            trace.add(trace(c,tick,state,row,events.getOrDefault(c.pos,"-"),spills.getOrDefault(c.pos,"-")));}
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String spill(LiveItemEntities.View v)throws IOException{
        var p=v.position();var m=v.velocity();return "0,"+bits(p.x())+","+bits(p.y())+","+bits(p.z())+","+bits(m.x())+","+bits(m.y())+","+bits(m.z())+","+HexFormat.of().formatHex(NbtCodec.writeNetwork(StockItemData.toSavedPlay(v.stack())));
    }
    private static void replaceReagent(LivePlayWorld world,Case c,String name,int count)throws IOException{
        var old=((ListTag)world.blockEntity(c.pos).orElseThrow().children().get("Items")).elements();var out=new ArrayList<Tag>();boolean emitted=false;
        for(var tag:old){int slot=((ByteTag)((CompoundTag)tag).children().get("Slot")).value();if(!emitted&&slot>=3){out.add(item(3,name,count));emitted=true;}if(slot!=3)out.add(tag);}
        if(!emitted)out.add(item(3,name,count));check(world.blockEntityField(c.pos,"Items",items(out)),"checked warm physical reagent replacement");
    }
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockBrewingLifecycleOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-brewing-lifecycle-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-brewing-lifecycle");var disk=new Columns(dir.resolve("region"));Files.createDirectories(dir.resolve("region"));
        var sidecar=new ItemEntityAnvil(dir.resolve("entities"));var age=new AtomicLong();var trace=new ArrayList<String>();var random=new StockLevelRandom(7721);
        var bodySeeds=new RegionCounters.Seeds(3051L,0);var ids=new AtomicInteger(100);var observed=new HashMap<BlockPos,String>();var spilled=new HashMap<BlockPos,String>();var countEvents=new AtomicInteger();
        UUID coldDrop=null;
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var itemRef=new LiveItemEntities[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();var fluids=new LiveFluidWorld(world,shapes,facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){eventFrom(p,id,data,-1);}
                        public void eventFrom(BlockPos p,int id,int data,int except){
                            eq(id,1035);eq(data,0);eq(except,-1);check(observed.putIfAbsent(p,id+":"+data+":"+except)==null,"duplicate actual brewery receipt");countEvents.incrementAndGet();
                            try{
                                var row=world.blockEntity(p).orElseThrow();eq(row,at(((ListTag)disk.read(COL).orElseThrow().tag().children().get("block_entities")).elements(),p));eq(row.children().get("BrewTime"),new IntTag(0));
                                if(p.equals(DRAGON)){
                                    var views=itemRef[0].views();eq(views.size(),1);eq(StockItemData.name(views.getFirst().stack().item()),"minecraft:glass_bottle");
                                    spilled.put(p,spill(views.getFirst()));eq(world.state(p).orElseThrow(),state("brewing_stand")); // bottle visuals publish after completion event
                                }
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,recipes.stations());
                    var itemOwner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),sidecar,ids::incrementAndGet,UUID::randomUUID);itemRef[0]=itemOwner;
                    itemOwner.bindBodySeeds(bodySeeds,age::get);itemOwner.activate(COL);stations[0].bindNativeBrewingSpills(itemOwner);
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,age.get(),0);
                    if(pass==0)capture(trace,0,world,disk.read(COL).orElseThrow(),observed,spilled);
                    else {eq(itemOwner.views().size(),1);eq(itemOwner.views().getFirst().uuid(),coldDrop);}
                    int first=pass==0?1:3,last=pass==0?2:4;
                    for(int t=first;t<=last;t++){
                        observed.clear();spilled.clear();
                        if(t==2){replaceReagent(world,CASES.get(0),"gunpowder",2);replaceReagent(world,CASES.get(1),"gunpowder",1);replaceReagent(world,CASES.get(8),"nether_wart",3);
                            check(world.replace(VISUAL,state("brewing_stand"),2).isPresent(),"same-block visual change with retained native bottle cache");}
                        age.set(t);sim.tickAt(true,t,0);capture(trace,t,world,disk.read(COL).orElseThrow(),observed,spilled);
                        itemOwner.flush(t,()->{});var saved=sidecar.read(COL).entities();eq(saved.size(),1);
                        if(t==1){var item=saved.getFirst();eq(item.children().get("PickupDelay"),new ShortTag((short)0));coldDrop=itemOwner.views().getFirst().uuid();}
                    }
                    if(pass==0)replaceReagent(world,CASES.get(9),"gunpowder",1);
                }
                var cold=sidecar.read(COL).entities();eq(cold.size(),1);eq(cold.getFirst().children().get("PickupDelay"),new ShortTag((short)0));
            }
            trace.add("rng\t"+random.nextLong());eq(countEvents.get(),5);
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("10 real held brewing stands, 50 native lifecycle/clock/state/event/spill rows and exact next RNG, cold no-delay glass bottle and retained/retired recipe state");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
                if(p.equals(COL))for(var c:CASES){states.put(c.pos,state("brewing_stand"));rows.add(c.row());}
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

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

/** Native heater quickCheck, saved row ownership and real hopper input_set, cold physical continuation. */
public final class StockHeaterLifecycleOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Holder(String name,BlockPos pos,String kind,boolean lit,int burn,int burnTotal,int timer,int total,float speed,List<Tag> items){
        boolean hopper(){return kind.equals("hopper");}
        int state(){return hopper()?StockHeaterLifecycleOwnerTest.state(kind,"facing","down"):StockHeaterLifecycleOwnerTest.state(kind,"lit",Boolean.toString(lit));}
        CompoundTag row(){var f=new LinkedHashMap<String,Tag>();f.put("Items",new ListTag(items.isEmpty()?0:10,items));
            if(hopper())f.put("TransferCooldown",new IntTag(0));
            else{f.put("lit_time_remaining",new IntTag(burn));f.put("lit_total_time",new IntTag(burnTotal));f.put("cooking_time_spent",new IntTag(timer));f.put("cooking_total_time",new IntTag(total));f.put("speed_multiplier",new FloatTag(speed));f.put("RecipesUsed",new CompoundTag(Map.of()));}
            return StockHeaterLifecycleOwnerTest.row(kind,pos,f);}
    }
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>(16);fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+kind));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static Holder h(String name,int x,int y,int z,String kind,boolean lit,int burn,int totalBurn,int timer,int total,float speed,Tag... items){return new Holder(name,new BlockPos(x,y,z),kind,lit,burn,totalBurn,timer,total,speed,List.of(items));}
    private static final List<Holder> HOLDERS=List.of(
            h("warm",4,4,4,"furnace",true,20,20,199,200,1,item(0,"raw_iron",1)),
            h("steady_mismatch",10,4,4,"furnace",false,10,10,5,200,1,item(0,"iron_ore",2)),
            h("extinguish",4,4,10,"furnace",true,1,1,2,200,1),
            h("ignite_blast",10,4,10,"blast_furnace",false,0,0,9,100,1,item(0,"raw_iron",2),item(1,"coal",2)),
            h("smoker",4,10,4,"smoker",true,5,5,49,50,2,item(0,"beef",1)),
            h("blocked",10,10,4,"furnace",true,8,8,99,200,1,item(0,"raw_iron",1),item(2,"gold_ingot",1)),
            h("hopper_f",4,16,4,"furnace",false,0,0,0,0,1),
            h("hopper_h",4,17,4,"hopper",false,0,0,0,0,1,item(0,"raw_iron",1)));
    private static final BlockPos WARM=HOLDERS.getFirst().pos, HOPPER_F=HOLDERS.get(6).pos,HOPPER_H=HOLDERS.get(7).pos;
    private static final int HOPPER=R.blockStates().decode(new StringTag("minecraft:hopper"));
    private static final String IRON="minecraft:iron_ingot_from_smelting_raw_iron",GOLD="minecraft:gold_ingot_from_smelting_raw_gold";
    private static calcite.wire.ScalarItemStacks.Stack stack(String name){return new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String trace(Holder h,String phase,int state,CompoundTag row,LiveStockStations stations)throws Exception{
        var f=row.children();if(h.hopper())return phase+"\t"+h.name+"\t"+state+"\t-\t"+hex(f.get("TransferCooldown"))+"\t-\t-\t"+hex(f.get("Items"));
        var hint=stations.menu(h.pos).orElseThrow().cookingHintId();String times=hex(new IntArrayTag(new int[]{((IntTag)f.get("lit_time_remaining")).value(),((IntTag)f.get("lit_total_time")).value(),((IntTag)f.get("cooking_time_spent")).value(),((IntTag)f.get("cooking_total_time")).value()}));
        return phase+"\t"+h.name+"\t"+state+"\t"+(hint==null?"-":hint)+"\t"+times+"\t"+hex(f.get("speed_multiplier"))+"\t"+hex(f.get("RecipesUsed"))+"\t"+hex(f.get("Items"));
    }
    private static void capture(ArrayList<String> trace,String phase,LivePlayWorld world,ChunkNbtDocument doc,LiveStockStations stations)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();var saved=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        for(var h:HOLDERS){var row=at(rows,h.pos);var state=saved.block(h.pos.x(),h.pos.y(),h.pos.z());
            eq(world.blockEntity(h.pos).orElseThrow(),row);eq(world.state(h.pos).orElseThrow(),state);trace.add(trace(h,phase,state,row,stations));}
    }
    private static void setWarmRaw(LivePlayWorld world,String output,int progress)throws IOException{
        var slots=new ArrayList<Tag>();slots.add(item(0,"dirt",1));slots.add(item(2,output,1));
        check(world.blockEntityFields(WARM,Map.of("Items",new ListTag(10,slots),"cooking_time_spent",new IntTag(progress))),"actual raw holder input write");
    }
    private static CompoundTag worldRow(LivePlayWorld world,BlockPos p){return world.blockEntity(p).orElseThrow();}
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockHeaterLifecycleOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-heater-lifecycle-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-heater-lifecycle");var disk=new Columns(dir);var age=new AtomicLong();var trace=new ArrayList<String>();
        var litEdges=new ArrayList<BlockPos>();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("native heater/hopper has no scheduled wake "+t);}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null){
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        var h=HOLDERS.stream().filter(holder->holder.pos.equals(at)).findFirst().orElseThrow();check(!h.hopper(),"heater lit edge");
                        eq(wref[0].updateFlags(),3);litEdges.add(at);
                        try{var doc=disk.read(COL).orElseThrow();eq(SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x(),at.y(),at.z()),e.block().stateId());
                            eq(worldRow(wref[0],at),StockHeaterLifecycleOwnerTest.at(((ListTag)doc.tag().children().get("block_entities")).elements(),at));}catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());}});wref[0]=world;world.bind(sim);
                    var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("heater pure stock turn drew RNG");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("heater has no completion event "+id);}
                        public void eventFrom(BlockPos p,int id,int data,int except){throw new AssertionError("event "+id);}
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){}
                    },noRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,recipes.stations());blocks.bindStockHopperStations(recipes.stations());blocks.bindOrdinaryHopperRows();
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    blocks.resumeBlockEntity(world.blockEntity(HOPPER_H).orElseThrow());check(!world.hasBlockTick(HOPPER,HOPPER_H),"native row only");
                    capture(trace,pass==0?"0":"cold",world,disk.read(COL).orElseThrow(),stations[0]);
                    int first=pass==0?1:4,last=pass==0?3:5;
                    for(int t=first;t<=last;t++){
                        if(t==2)setWarmRaw(world,"iron_ingot",7);
                        if(t==3){
                            var menu=stations[0].menu(WARM).orElseThrow();eq(menu.cookingHintId(),IRON);
                            check(stations[0].commandSet(WARM,menu,2,null),"actual output clear");
                            disk.refuse.set(true);try{stations[0].commandSet(WARM,menu,0,stack("raw_gold"));throw new AssertionError("should reject physical input write");}
                            catch(IOException failure){check(failure.getMessage().contains("controlled heater"),failure.toString());}
                            eq(menu.cookingHintId(),IRON);eq(menu.slot(0),stack("dirt"));
                            check(stations[0].commandSet(WARM,menu,0,stack("raw_gold")),"real input_set retry");eq(menu.cookingHintId(),GOLD);
                            check(world.blockEntityField(WARM,"cooking_time_spent",new IntTag(199)),"author subsequent completion clock");
                        }
                        age.set(t);sim.tickAt(true,t,0);capture(trace,Integer.toString(t),world,disk.read(COL).orElseThrow(),stations[0]);
                        if(t==1)eq(stations[0].menu(HOPPER_F).orElseThrow().cookingHintId(),IRON); // hopper after heater's own no-input turn
                    }
                    if(pass==0){var menu=stations[0].menu(WARM).orElseThrow();eq(new ArrayList<>(menu.recipesUsed().keySet()),List.of(GOLD,IRON));setWarmRaw(world,"gold_ingot",5);}
                    else eq(stations[0].menu(HOPPER_F).orElseThrow().cookingHintId(),null);
                }
                var cold=disk.read(COL).orElseThrow();eq(TICKS.read(COL,cold.tag()).blocks(),List.of());
            }
            eq(litEdges,List.of(HOLDERS.get(2).pos,HOLDERS.get(3).pos,HOLDERS.get(4).pos));
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("8 held native heater/hopper rows, 56 exact hint/clock/state/recipe-used/cold cuts, real input_set failure/retry, native lit flags3 and no completion event");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final AtomicBoolean refuse=new AtomicBoolean();Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
                if(p.equals(COL))for(var h:HOLDERS){states.put(h.pos,h.state());rows.add(h.row());}
                doc=ChunkNbtDocument.createFull(p,0);for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    for(var e:states.entrySet()){var at=e.getKey();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));if(p.equals(COL))f.put("block_entities",new ListTag(10,rows));doc=doc.withTag(new CompoundTag(f));write(doc);}
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual checked physical column");if(refuse.getAndSet(false))throw new IOException("controlled heater input write refusal");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}

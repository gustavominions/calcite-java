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

/** Native ordinary hopper block-entity row timing, real schedule and cold continuation. */
public final class StockHopperTimingOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Holder(String name,BlockPos pos,String kind,String facing,int cooldown,List<Tag> items){
        int state(){return kind.equals("hopper")?StockHopperTimingOwnerTest.state(kind,"facing",facing,"enabled",name.equals("disabled_h")?"false":"true"):StockHopperTimingOwnerTest.state(kind);}
        CompoundTag row(){var fields=new LinkedHashMap<String,Tag>();fields.put("Items",new ListTag(items.isEmpty()?0:10,items));
            if(kind.equals("hopper"))fields.put("TransferCooldown",new IntTag(cooldown));
            if(name.equals("legacy_h"))fields.put("CustomName",new StringTag("legacy"));
            if(kind.equals("furnace")){for(var key:List.of("lit_time_remaining","lit_total_time","cooking_time_spent","cooking_total_time"))fields.put(key,new IntTag(0));fields.put("speed_multiplier",new FloatTag(1));fields.put("RecipesUsed",new CompoundTag(Map.of()));}
            return StockHopperTimingOwnerTest.row(kind,pos,fields);}
    }
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>(16);fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+kind));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static Holder h(String name,int x,int y,int z,String kind,String facing,int cool,Tag... items){return new Holder(name,new BlockPos(x,y,z),kind,facing,cool,List.of(items));}
    private static Holder e(String name,int x,int y,int z,String kind,Tag... items){return h(name,x,y,z,kind,"east",0,items);}
    private static final List<Holder> HOLDERS=List.of(
            e("receiver_first_b",5,4,4,"hopper"),e("receiver_first_a",4,4,4,"hopper",item(0,"stone",2)),e("receiver_first_c",6,4,4,"barrel"),
            e("sender_first_a",4,10,4,"hopper",item(0,"stone",2)),e("sender_first_b",5,10,4,"hopper"),e("sender_first_c",6,10,4,"barrel"),
            h("long_wait_b",5,16,4,"hopper","east",10),e("long_wait_a",4,16,4,"hopper",item(0,"stone",1)),e("long_wait_c",6,16,4,"barrel"),
            e("duplex_h",4,4,10,"hopper",item(0,"stone",2)),e("duplex_in",4,5,10,"barrel",item(0,"coal",3)),e("duplex_out",5,4,10,"barrel"),
            h("disabled_h",4,10,10,"hopper","east",2,item(0,"stone",2)),e("disabled_out",5,10,10,"barrel"),
            h("full_h",4,16,10,"hopper","east",-1,item(0,"dirt",64),item(1,"dirt",64),item(2,"dirt",64),item(3,"dirt",64),item(4,"dirt",64)),e("full_in",4,17,10,"barrel",item(0,"coal",3)),
            h("heater_after_h",4,23,4,"hopper","down",0,item(0,"iron_ore",2)),e("heater_after_f",4,22,4,"furnace",item(1,"coal",2)),
            e("heater_before_f",4,22,10,"furnace",item(1,"coal",2)),h("heater_before_h",4,23,10,"hopper","down",0,item(0,"iron_ore",2)));
    private static final Holder LEGACY=e("legacy_h",10,28,10,"hopper",item(0,"stone",2)),LEGACY_OUT=e("legacy_out",11,28,10,"barrel");
    private static final BlockPos POWER=new BlockPos(3,10,10),SOLID=new BlockPos(5,16,10),OLD_WAKE=new BlockPos(4,4,4);
    private static final int HOPPER=R.blockStates().decode(new StringTag("minecraft:hopper"));
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String trace(Holder h,int tick,int state,CompoundTag row)throws Exception{
        var f=row.children();int cooldown=h.kind.equals("hopper")?((IntTag)f.get("TransferCooldown")).value():-99;
        String times=h.kind.equals("furnace")?hex(new IntArrayTag(new int[]{((IntTag)f.get("lit_time_remaining")).value(),((IntTag)f.get("lit_total_time")).value(),((IntTag)f.get("cooking_time_spent")).value(),((IntTag)f.get("cooking_total_time")).value()})):"-";
        return tick+"\t"+h.name+"\t"+state+"\t"+cooldown+"\t"+times+"\t"+hex(f.get("Items"));
    }
    private static void capture(ArrayList<String> trace,int tick,LivePlayWorld world,ChunkNbtDocument doc)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();var saved=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        for(var h:HOLDERS){var row=at(rows,h.pos);var state=saved.block(h.pos.x(),h.pos.y(),h.pos.z());
            eq(world.blockEntity(h.pos).orElseThrow(),row);eq(world.state(h.pos).orElseThrow(),state);trace.add(trace(h,tick,state,row));}
    }
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockHopperTimingOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-hopper-timing-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-hopper-timing");var disk=new Columns(dir);var age=new AtomicLong();var trace=new ArrayList<String>();
        var oldWakeCount=new AtomicInteger();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){if(t.tick().position().equals(OLD_WAKE))oldWakeCount.incrementAndGet();else eq(t.tick().position(),LEGACY.pos);bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("hopper ticker drew RNG");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event "+id);}
                        public void eventFrom(BlockPos p,int id,int data,int except){throw new AssertionError("event "+id);}
                        public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                        public void blockChanged(BlockPos p){}
                    },noRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,recipes.stations());blocks.bindStockHopperStations(recipes.stations());blocks.bindOrdinaryHopperRows();
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(var h:HOLDERS)if(h.kind.equals("hopper")){blocks.resumeBlockEntity(world.blockEntity(h.pos).orElseThrow());check(!world.hasBlockTick(HOPPER,h.pos),"native row created a synthetic wake "+h.name);}
                    blocks.resumeBlockEntity(world.blockEntity(LEGACY.pos).orElseThrow());check(world.hasBlockTick(HOPPER,LEGACY.pos),"legacy named owner lost wake");
                    if(pass==0){capture(trace,0,world,disk.read(COL).orElseThrow());world.scheduleBlock(HOPPER,OLD_WAKE,1,0);}
                    int first=pass==0?1:7,last=pass==0?6:12;
                    for(int t=first;t<=last;t++){
                        if(t==3)check(world.replace(POWER,0,3).isPresent(),"actual hopper power release");
                        age.set(t);sim.tickAt(t!=4,t,0);capture(trace,t,world,disk.read(COL).orElseThrow());
                        for(var h:HOLDERS)if(h.kind.equals("hopper"))check(!world.hasBlockTick(HOPPER,h.pos),"native row rescheduled "+h.name+" at "+t);
                    }
                }
                var cold=disk.read(COL).orElseThrow();var queue=TICKS.read(COL,cold.tag());
                check(queue.blocks().stream().allMatch(t->t.position().equals(LEGACY.pos)),"cold synthetic native wake "+queue);
            }
            eq(oldWakeCount.get(),1);
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("20 held native hopper/holder/heater rows, 260 exact initial/tick/frozen/cold cuts, stale wake drained, no new native scheduled wakes and legacy named fallback retained");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();var all=new ArrayList<>(HOLDERS);all.add(LEGACY);all.add(LEGACY_OUT);
                if(p.equals(COL)){
                    for(var h:all){states.put(h.pos,h.state());rows.add(h.row());}
                    states.put(POWER,state("redstone_block"));states.put(SOLID,state("stone"));
                }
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

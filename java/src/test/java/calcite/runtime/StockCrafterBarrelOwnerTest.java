package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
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

/** Native nonempty stock crafter -> ordinary same-column barrel, physical tick and cold rows. */
public final class StockCrafterBarrelOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Case(String name,BlockPos pos,String orientation,Direction front,List<Tag> grid,List<Tag> barrel,int[] disabled){
        BlockPos target(){return front.move(pos);}
        BlockPos power(){return pos.offset(-1,0,0);}
        int state(boolean t,boolean c){return crafter(orientation,t,c);}
        CompoundTag source(){return row("crafter",pos,Map.of("Items",new ListTag(10,grid),"disabled_slots",new IntArrayTag(disabled),
                "triggered",new IntTag(0),"crafting_ticks_remaining",new IntTag(0)));}
        CompoundTag destination(){return row("barrel",target(),Map.of("Items",new ListTag(10,barrel)));}
    }
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>();fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+kind));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static final List<Case> CASES=List.of(
            new Case("planks",new BlockPos(4,4,4),"east_up",Direction.EAST,List.of(item(4,"oak_log",3)),List.of(item(0,"oak_planks",63)),new int[]{0,1}),
            new Case("cake",new BlockPos(4,10,4),"north_up",Direction.NORTH,List.of(item(0,"milk_bucket",1),item(1,"milk_bucket",1),item(2,"milk_bucket",1),item(3,"sugar",2),item(4,"egg",2),item(5,"sugar",2),item(6,"wheat",2),item(7,"wheat",2),item(8,"wheat",2)),List.of(item(0,"bucket",15)),new int[0]),
            new Case("honey",new BlockPos(4,16,4),"up_north",Direction.UP,List.of(item(0,"honey_bottle",2),item(1,"honey_bottle",2),item(3,"honey_bottle",2),item(4,"honey_bottle",2)),List.of(item(0,"glass_bottle",63)),new int[]{8}));
    private static final Case FULL=new Case("full",new BlockPos(11,22,11),"east_up",Direction.EAST,List.of(item(4,"oak_log",1)),
            java.util.stream.IntStream.range(0,27).mapToObj(i->item(i,"cobblestone",64)).toList(),new int[0]);
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static int crafter(String orientation,boolean triggered,boolean crafting){return state("crafter","orientation",orientation,"triggered",""+triggered,"crafting",""+crafting);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String trace(Case c,String phase,int state,CompoundTag source,CompoundTag dest,int signal)throws Exception{
        return c.name+"\t"+phase+"\t"+state+"\t"+((IntTag)source.children().get("triggered")).value()+"\t"+
                StockEmptyCrafter.remaining(source)+"\t"+signal+"\t"+hex(source.children().get("Items"))+"\t"+hex(dest.children().get("Items"));
    }
    private static String live(Case c,String phase,LivePlayWorld world)throws Exception{
        int state=world.state(c.pos).orElseThrow(()->new AssertionError("missing physical state "+c.name+" "+phase));
        var source=world.blockEntity(c.pos).orElseThrow();var target=world.blockEntity(c.target()).orElseThrow();
        var signal=StockEmptyCrafter.signal(world,c.pos,state);
        check(signal.isPresent(),"canonical source "+c.name+" "+phase+" "+source+" slots="+StockCrafterGrid.read(source,9));
        return trace(c,phase,state,source,target,signal.orElseThrow());
    }
    private static String cold(Case c,ChunkNbtDocument doc)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        CompoundTag source=at(rows,c.pos),dest=at(rows,c.target());int state=SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(c.pos.x(),c.pos.y(),c.pos.z());
        int signal=StockEmptyCrafter.disabled(source)+((ListTag)source.children().get("Items")).elements().size();
        return trace(c,"final",state,source,dest,signal);
    }
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockCrafterBarrelOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-crafter-barrel-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-crafter-barrel");var disk=new Columns(dir);var age=new AtomicLong();var trace=new ArrayList<String>();
        try{
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{stations[0].tick(cols,null,null,null,null,null,bref[0].crafters);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("full barrel route drew RNG");}};
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                    public void event(BlockPos p,int id,int data){throw new AssertionError("event "+id);}
                    public void eventFrom(BlockPos p,int id,int data,int except){throw new AssertionError("unexpected spill/failure "+id);}
                    public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                    public void blockChanged(BlockPos p){}
                },noRandom,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                stations[0]=new LiveStockStations(world,level,blocks,recipes.stations());blocks.crafters.bindRecipes(recipes);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                for(var c:CASES){trace.add(live(c,"initial",world));check(world.replace(c.power(),state("redstone_block"),3).isPresent(),"signal");trace.add(live(c,"rise",world));}
                check(world.replace(FULL.power(),state("redstone_block"),3).isPresent(),"full signal");
                for(int t=1;t<=4;t++){age.set(t);sim.tickAt(true,t,0);}
                for(var c:CASES){trace.add(live(c,"due",world));eq(StockEmptyCrafter.remaining(world.blockEntity(c.pos).orElseThrow()),5);}
                var refused=world.blockEntity(FULL.pos).orElseThrow();eq(refused.children().get("Items"),FULL.source().children().get("Items"));
                eq(world.blockEntity(FULL.target()),Optional.of(FULL.destination()));eq(StockEmptyCrafter.remaining(refused),0);
                for(int t=5;t<=9;t++){age.set(t);sim.tickAt(true,t,0);}
                for(var c:CASES)eq(StockEmptyCrafter.remaining(world.blockEntity(c.pos).orElseThrow()),0);
            }
            var saved=disk.read(COL).orElseThrow();for(var c:CASES)trace.add(cold(c,saved));
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("3 real stock crafter→barrel success paths, 12 native trigger/recipe/countdown/cold rows, full output fence; no RNG, spill or synthetic receipts");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();var all=new ArrayList<>(CASES);all.add(FULL);
                if(p.equals(COL))for(var c:all){states.put(c.pos,c.state(false,false));states.put(c.target(),state("barrel"));rows.add(c.source());rows.add(c.destination());}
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

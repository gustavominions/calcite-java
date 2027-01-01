package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual persisted scheduled ordinary dropper -> current held canonical
 * single chest/barrel. Native RNG and rows plus physical commit/cold proof. */
public final class StockScheduledDropperTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,2,false);
    private static final ChunkPos CENTER=new ChunkPos(-1,-1);
    private static final BlockPos SOURCE=new BlockPos(-8,-55,-8);
    private static final int DROP=REG.blockStates().decode(new StringTag("minecraft:dropper"));
    private enum Control { NONE,ABSENT,COMPARATOR,NO_RISING,WRITE_FAILURE }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int state(String name,String... props){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<props.length;i+=2)fields.put(props[i],new StringTag(props[i+1]));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private record Row(String holder,Direction front,int pattern,long seed,String a,String b,String afterA,String afterB,long terminal){
        static Row parse(String text){
            var a=text.split("\\t",-1);return new Row(a[0],Direction.valueOf(a[1].toUpperCase(Locale.ROOT)),Integer.parseInt(a[2]),
                    Long.parseLong(a[3]),a[4],a[5],a[6],a[7],Long.parseLong(a[8]));
        }
        BlockPos target(){return front.move(SOURCE);}
        int dropState(){return state("dropper","facing",front.name().toLowerCase(Locale.ROOT),"triggered","false");}
        int targetState(){return holder.equals("barrel")?state("barrel","facing","north","open","false"):state("chest","facing","north","type","single","waterlogged","false");}
    }
    private static ListTag items(String summary){
        var rows=new ArrayList<Tag>();
        for(String s:summary.split(",")){
            if(s.isEmpty())continue;var p=s.split(":");
            var fields=new HashMap<String,Tag>(16);
            fields.put("Slot",new ByteTag((byte)Integer.parseInt(p[0])));fields.put("id",new StringTag(p[1]+":"+p[2]));fields.put("count",new IntTag(Integer.parseInt(p[3])));
            rows.add(new CompoundTag(fields));
        }
        return new ListTag(rows.isEmpty()?0:10,rows);
    }
    private static CompoundTag row(String name,BlockPos p,String summary){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"x",new IntTag(p.x()),"y",new IntTag(p.y()),
                "z",new IntTag(p.z()),"Items",items(summary)));
    }
    private static CompoundTag physical(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(CompoundTag.class::cast)
                .filter(r->new IntTag(p.x()).equals(r.children().get("x"))&&new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).findFirst().orElseThrow();
    }
    private static final class Disk implements TicketedStockChunks.Storage {
        final Path dir;int pairWrites;boolean refuse;
        Disk(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        ChunkNbtDocument empty(ChunkPos p){
            var doc=ChunkNbtDocument.createFull(p,-4);
            for(int y=-4;y<-2;y++)doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),
                    new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0)));
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            return doc.withTag(new CompoundTag(fields));
        }
        void seed(Row row,Control control)throws IOException{
            var doc=empty(CENTER);var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            palette.set(SOURCE.x()&15,SOURCE.y()&15,SOURCE.z()&15,row.dropState());
            var target=row.target();palette.set(target.x()&15,target.y()&15,target.z()&15,
                    control==Control.ABSENT?state("stone"):row.targetState());
            if(control==Control.COMPARATOR){
                var at=SOURCE.offset(0,0,-1);if(at.equals(target))at=SOURCE.offset(1,0,0);
                palette.set(at.x()&15,at.y()&15,at.z()&15,state("comparator","facing","north","mode","compare","powered","false"));
            }
            doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
            var f=new LinkedHashMap<>(doc.tag().children());var rows=new ArrayList<Tag>();rows.add(row("dropper",SOURCE,row.a()));
            if(control!=Control.ABSENT)rows.add(row(row.holder(),target,row.b()));
            f.put("block_entities",new ListTag(10,rows));
            var pending=control==Control.NO_RISING?List.<ScheduledBlockTicks.Saved>of():List.of(new ScheduledBlockTicks.Saved(DROP,SOURCE,1,0));
            f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(pending,List.of())).children());
            pairWrites=0;write(doc.withTag(new CompoundTag(f)));
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){doc=empty(p);write(doc);}
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            eq(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),true);
            // The dropper pair receipt itself leaves the terrain and tick
            // fields alone; later scheduled-queue checkpoint is separate.
            if(p.equals(CENTER)&&Objects.equals(before.tag().children().get("block_ticks"),after.tag().children().get("block_ticks"))
                    &&!Objects.equals(before.tag().children().get("block_entities"),after.tag().children().get("block_entities"))){
                if(refuse){refuse=false;throw new IOException("expected dropper pair refusal");}
                pairWrites++;
            }
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated generated,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();} public void shutdown(){} public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
    private static void install(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
        for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
        level.promoteWaitingBodies();level.settleBetweenTicks();
        eq(level.fullResident(CENTER),true);
    }
    private static void live(Disk disk,Row row,Control control,StockCraftingRecipes recipes,StockFluidFacts facts)throws Exception{
        disk.seed(row,control);var age=new AtomicLong();var entered=new AtomicInteger();var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        var rng=new StockLevelRandom(row.seed());long initial=rng.snapshot().seed();
        try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){eq(t.tick().position(),SOURCE);eq(t.tick().kind(),DROP);entered.incrementAndGet();bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
            install(level);
            var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("no ejection");}
                public void event(BlockPos p,int id,int data){throw new AssertionError("no insertion animation");}
                public void sound(BlockPos p,String id){throw new AssertionError("no insertion sound");}
                public void blockChanged(BlockPos p){throw new AssertionError("no fluid effect");}
            },rng,1,2,false,true,false);
            var blocks=new LiveBlockUpdates(world,n->REG.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
            blocks.crafters.bindRecipes(recipes);blocks.bindStockHopperStations(recipes.stations());blocks.bindOrdinaryHopperRows();
            sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
            eq(level.stockDropperTickReady(CENTER),true);
            eq(world.blockEntity(SOURCE).orElseThrow().children().get("Items"),items(row.a()));
            if(control==Control.NO_RISING){
                var power=SOURCE.offset(0,0,-1);if(power.equals(row.target()))power=SOURCE.offset(1,0,0);
                eq(world.replace(power,state("redstone_block"),3).isPresent(),true);
                eq(world.state(SOURCE).orElseThrow(),row.dropState());eq(world.hasBlockTick(DROP,SOURCE),false);
            }
            if(control==Control.WRITE_FAILURE)disk.refuse=true;
            age.set(1);
            try{
                sim.tickAt(true,1,0);
                if(control==Control.WRITE_FAILURE)throw new AssertionError("expected physical save failure");
            }catch(UncheckedIOException failure){
                if(control!=Control.WRITE_FAILURE||!failure.getCause().getMessage().equals("expected dropper pair refusal"))throw failure;
            }catch(IOException failure){
                if(control!=Control.WRITE_FAILURE||!failure.getMessage().equals("expected dropper pair refusal"))throw failure;
            }
            eq(entered.get(),control==Control.NO_RISING?0:1);
            eq(rng.snapshot().seed(),control==Control.NONE?row.terminal():initial);
            String a=control==Control.NONE?row.afterA():row.a();String b=control==Control.NONE?row.afterB():row.b();
            eq(world.blockEntity(SOURCE).orElseThrow().children().get("Items"),items(a));
            if(control!=Control.ABSENT)eq(world.blockEntity(row.target()).orElseThrow().children().get("Items"),items(b));
            eq(disk.pairWrites,control==Control.NONE&&row.pattern()!=2?1:0);
            var physical=disk.read(CENTER).orElseThrow();
            eq(physical(physical,SOURCE).children().get("Items"),items(a));
            if(control!=Control.ABSENT)eq(physical(physical,row.target()).children().get("Items"),items(b));
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null)StandaloneSkip.missing("stock play assets");
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        List<Row> rows;
        if(args.length>0)rows=Files.readAllLines(Path.of(args[0])).stream().map(Row::parse).toList();
        else try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockScheduledDropperTest.class.getResourceAsStream("/calcite/runtime/scheduled-dropper-native.tsv")),java.nio.charset.StandardCharsets.UTF_8))){
            rows=in.lines().map(Row::parse).toList();
        }
        eq(rows.size(),48);var root=Files.createTempDirectory("stock-scheduled-dropper");int cold=0,moved=0,full=0;
        try{
            var disk=new Disk(root);
            for(var row:rows){
                live(disk,row,Control.NONE,recipes,facts);
                // Independent physical MCA reopen, not an in-memory row.
                var saved=new Disk(root).read(CENTER).orElseThrow();
                eq(physical(saved,SOURCE).children().get("Items"),items(row.afterA()));
                eq(physical(saved,row.target()).children().get("Items"),items(row.afterB()));
                eq(TICKS.read(CENTER,saved.tag()).blocks().isEmpty(),true);
                if(row.pattern()==2)full++;else moved++;
                if(row.pattern()==0){
                    try(var level=new TicketedStockLevel(2,1,new Disk(root),p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,()->1L,BOUNDS)){
                        install(level);var play=new LivePlayWorld(level,false,e->{});
                        eq(play.blockEntity(SOURCE).orElseThrow().children().get("Items"),items(row.afterA()));
                        eq(play.blockEntity(row.target()).orElseThrow().children().get("Items"),items(row.afterB()));cold++;
                    }
                }
            }
            var test=rows.stream().filter(r->r.pattern()==0&&r.front()==Direction.EAST).findFirst().orElseThrow();
            for(var control:List.of(Control.ABSENT,Control.COMPARATOR,Control.NO_RISING,Control.WRITE_FAILURE))live(disk,test,control,recipes,facts);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(moved,36);eq(full,12);eq(cold,12);
        System.out.println("48 actual saved scheduled native dropper turns: 36 two-row transfers, 12 silent full stops, 48 physical Anvil readbacks, 12 actual cold FULL reopens, four refusal controls, exact slot order/RNG");
    }
}

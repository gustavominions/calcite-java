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

/** Native nonempty stock crafter -> balanced same-column crafter chain, physical tick and cold rows. */
public final class StockCrafterChainOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Holder(BlockPos pos,String kind,String orientation,List<Tag> items,int[] disabled,String loot){
        int state(){return kind.equals("crafter")?crafter(orientation,false,false):StockCrafterChainOwnerTest.state(kind);}
        CompoundTag row(){
            var fields=new LinkedHashMap<String,Tag>();fields.put("Items",new ListTag(items.isEmpty()?0:10,items));
            if(kind.equals("crafter")){fields.put("disabled_slots",new IntArrayTag(disabled));fields.put("triggered",new IntTag(0));fields.put("crafting_ticks_remaining",new IntTag(0));}
            if(loot!=null){fields.put("LootTable",new StringTag(loot));fields.put("LootTableSeed",new LongTag(73));}
            return StockCrafterChainOwnerTest.row(kind,pos,fields);
        }
    }
    private record Case(String name,Holder source,Holder dest,BlockPos power){}
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>();fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+kind));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static Holder holder(int x,int y,int z,String orientation,List<Tag> items,int... disabled){return new Holder(new BlockPos(x,y,z),"crafter",orientation,items,disabled,null);}
    private static Case link(String name,Holder source,Holder target){return new Case(name,source,target,source.pos.offset(-1,0,0));}
    private static final Holder CHAIN=holder(5,4,4,"east_up",List.of(),0,2,3,5,6,7,8);
    private static final Case SECOND=new Case("second",CHAIN,new Holder(new BlockPos(6,4,4),"barrel","",List.of(item(0,"stick",62)),new int[0],null),new BlockPos(5,4,3));
    private static final List<Case> CASES=List.of(
            link("chain",holder(4,4,4,"east_up",List.of(item(4,"oak_log",2))),CHAIN),
            link("balance",holder(4,10,4,"north_up",List.of(item(4,"oak_log",3)),0,1),
                    holder(4,10,3,"east_up",List.of(item(0,"oak_planks",4),item(1,"oak_planks",1)),3,5,6,7,8)),
            link("cake",holder(4,16,4,"up_north",List.of(item(0,"milk_bucket",1),item(1,"milk_bucket",1),item(2,"milk_bucket",1),item(3,"sugar",2),item(4,"egg",2),item(5,"sugar",2),item(6,"wheat",2),item(7,"wheat",2),item(8,"wheat",2))),
                    holder(4,17,4,"east_up",List.of(item(0,"bucket",15),item(1,"bucket",1),item(4,"stone",2)),3,5,6,7,8)));
    // First candidate can accept one unit, not all of them: no partial mutation.
    private static final Case PARTIAL=link("partial",holder(10,10,10,"east_up",List.of(item(4,"oak_log",1))),
            holder(11,10,10,"east_up",List.of(item(0,"oak_planks",63)),1,2,3,4,5,6,7,8));
    private static final Case LOOT=link("loot",holder(10,18,10,"east_up",List.of(item(4,"oak_log",1))),
            new Holder(new BlockPos(11,18,10),"crafter","east_up",List.of(),new int[0],"minecraft:chests/simple_dungeon"));
    private static final Case COMPARATOR=link("comparator",holder(10,24,10,"east_up",List.of(item(4,"oak_log",1))),
            holder(11,24,10,"east_up",List.of(),0,2,3,5,6,7,8));
    private static final List<Case> FENCES=List.of(PARTIAL,LOOT,COMPARATOR);
    private static final BlockPos COMPARATOR_POS=new BlockPos(11,24,11);
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static int crafter(String orientation,boolean triggered,boolean crafting){return state("crafter","orientation",orientation,"triggered",""+triggered,"crafting",""+crafting);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static int signal(CompoundTag row){return StockEmptyCrafter.disabled(row)+((ListTag)row.children().get("Items")).elements().size();}
    private static int triggered(CompoundTag row){return ((IntTag)row.children().get("triggered")).value();}
    private static String trace(Case c,String phase,int state,CompoundTag source,int targetState,CompoundTag dest)throws Exception{
        boolean balanced=c.dest.kind.equals("crafter");
        return c.name+"\t"+phase+"\t"+state+"\t"+triggered(source)+"\t"+StockEmptyCrafter.remaining(source)+"\t"+signal(source)+"\t"+
                targetState+"\t"+(balanced?triggered(dest):-1)+"\t"+(balanced?StockEmptyCrafter.remaining(dest):-1)+"\t"+
                (balanced?signal(dest):-1)+"\t"+hex(source.children().get("Items"))+"\t"+hex(dest.children().get("Items"));
    }
    private static String live(Case c,String phase,LivePlayWorld world)throws Exception{
        int state=world.state(c.source.pos).orElseThrow();int targetState=world.state(c.dest.pos).orElseThrow();
        var source=world.blockEntity(c.source.pos).orElseThrow();var target=world.blockEntity(c.dest.pos).orElseThrow();
        eq(StockEmptyCrafter.signal(world,c.source.pos,state).orElseThrow(),signal(source));
        if(c.dest.kind.equals("crafter"))eq(StockEmptyCrafter.signal(world,c.dest.pos,targetState).orElseThrow(),signal(target));
        return trace(c,phase,state,source,targetState,target);
    }
    private static String cold(Case c,ChunkNbtDocument doc)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        CompoundTag source=at(rows,c.source.pos),dest=at(rows,c.dest.pos);var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        var p=c.source.pos;var q=c.dest.pos;
        return trace(c,"final",world.block(p.x(),p.y(),p.z()),source,world.block(q.x(),q.y(),q.z()),dest);
    }
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockCrafterChainOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-crafter-chain-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-crafter-chain");var disk=new Columns(dir);var age=new AtomicLong();var trace=new ArrayList<String>();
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
                var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("complete balanced craft drew RNG");}};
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
                check(blocks.hasStockOutputComparator(COMPARATOR.dest.pos),"visible comparator fence");
                for(var c:CASES){trace.add(live(c,"initial",world));check(world.replace(c.power,state("redstone_block"),3).isPresent(),"signal");trace.add(live(c,"rise",world));}
                for(var c:FENCES)check(world.replace(c.power,state("redstone_block"),3).isPresent(),"fence signal");
                for(int t=1;t<=4;t++){age.set(t);sim.tickAt(true,t,0);}
                for(var c:CASES){trace.add(live(c,"due",world));eq(StockEmptyCrafter.remaining(world.blockEntity(c.source.pos).orElseThrow()),5);}
                for(var c:FENCES){var refused=world.blockEntity(c.source.pos).orElseThrow();eq(refused.children().get("Items"),c.source.row().children().get("Items"));
                    eq(world.blockEntity(c.dest.pos),Optional.of(c.dest.row()));eq(StockEmptyCrafter.remaining(refused),0);}
                trace.add(live(SECOND,"filled",world));check(world.replace(SECOND.power,state("redstone_block"),3).isPresent(),"second pulse");trace.add(live(SECOND,"rise",world));
                for(int t=5;t<=8;t++){age.set(t);sim.tickAt(true,t,0);}
                trace.add(live(SECOND,"due",world));eq(StockEmptyCrafter.remaining(world.blockEntity(SECOND.source.pos).orElseThrow()),5);
                for(int t=9;t<=13;t++){age.set(t);sim.tickAt(true,t,0);}
                for(var c:CASES)eq(StockEmptyCrafter.remaining(world.blockEntity(c.source.pos).orElseThrow()),0);
                eq(StockEmptyCrafter.remaining(world.blockEntity(SECOND.source.pos).orElseThrow()),0);
            }
            var saved=disk.read(COL).orElseThrow();for(var c:CASES)trace.add(cold(c,saved));trace.add(cold(SECOND,saved));
            var rows=((ListTag)saved.tag().children().get("block_entities")).elements();
            for(var c:FENCES){eq(at(rows,c.source.pos).children().get("Items"),c.source.row().children().get("Items"));
                eq(at(rows,c.dest.pos),c.dest.row());eq(StockEmptyCrafter.remaining(at(rows,c.source.pos)),0);}
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("4 real stock crafter executions, 16 native balanced/grid/remainder/countdown/cold rows, partial/loot/comparator fences; no RNG, spill or synthetic receipts");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();var all=new ArrayList<>(CASES);all.add(SECOND);all.addAll(FENCES);
                if(p.equals(COL)){
                    var unique=new LinkedHashSet<Holder>();for(var c:all){unique.add(c.source);unique.add(c.dest);}
                    for(var h:unique){states.put(h.pos,h.state());rows.add(h.row());}
                    states.put(COMPARATOR_POS,state("comparator","facing","north"));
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

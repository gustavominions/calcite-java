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

/** Native ordinary hopper sided station holder transfer owner, physical wake and cold rows. */
public final class StockHopperStationsOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private record Case(String name,BlockPos hopper,BlockPos station,String facing,String kind,List<Tag> input,List<Tag> target,int progress,int total,float speed){
        int hopperState(){return state("hopper","facing",facing);}
        int stationState(){return state(kind);}
        CompoundTag hopperRow(){return row("hopper",hopper,Map.of("Items",items(input),"TransferCooldown",new IntTag(0)));}
        CompoundTag stationRow(){var fields=new LinkedHashMap<String,Tag>();fields.put("Items",items(target));fields.put("speed_multiplier",new FloatTag(speed));
            if(kind.equals("brewing_stand")){fields.put("BrewTime",new IntTag(progress));fields.put("total_brew_time",new IntTag(total));fields.put("Fuel",new IntTag(0));fields.put("total_fuel",new IntTag(20));}
            else{fields.put("cooking_time_spent",new IntTag(progress));fields.put("cooking_total_time",new IntTag(total));fields.put("lit_time_remaining",new IntTag(0));fields.put("lit_total_time",new IntTag(0));fields.put("RecipesUsed",new CompoundTag(Map.of()));}
            return row(kind,station,fields);}
    }
    private static ListTag items(List<Tag> items){return new ListTag(items.isEmpty()?0:10,items);}
    private static Tag item(int slot,String name,int count){var fields=new HashMap<String,Tag>();fields.put("Slot",new ByteTag((byte)slot));
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(count));return new CompoundTag(fields);}
    private static Tag potion(int slot){var fields=new HashMap<String,Tag>(16);fields.putAll(((CompoundTag)item(slot,"potion",1)).children());
        fields.put("components",new CompoundTag(Map.of("minecraft:potion_contents",new CompoundTag(Map.of("potion",new StringTag("minecraft:water"))))));return new CompoundTag(fields);}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> data){var f=new LinkedHashMap<String,Tag>(data);f.put("id",new StringTag("minecraft:"+kind));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);}
    private static Case make(String name,int x,int y,int z,int dx,int dy,int dz,String facing,String kind,List<Tag> hopper,List<Tag> station,int progress,int total,float speed){return new Case(name,new BlockPos(x,y,z),new BlockPos(x+dx,y+dy,z+dz),facing,kind,hopper,station,progress,total,speed);}
    private static final List<Case> CASES=List.of(
            make("furnace_top",4,5,4,0,-1,0,"down","furnace",List.of(item(0,"iron_ore",3)),List.of(),37,777,2),
            make("blast_merge",10,5,4,0,-1,0,"down","blast_furnace",List.of(item(0,"iron_ore",2)),List.of(item(0,"iron_ore",2)),7,50,2),
            make("smoker_miss",4,5,10,0,-1,0,"down","smoker",List.of(item(0,"dirt",2)),List.of(),13,123,1),
            make("furnace_fuel",9,4,10,1,0,0,"east","furnace",List.of(item(0,"dirt",1),item(1,"coal",2)),List.of(),0,200,1),
            make("bucket_one",3,10,4,1,0,0,"east","furnace",List.of(item(0,"bucket",2)),List.of(),0,200,1),
            make("output_priority",10,10,4,0,1,0,"east","blast_furnace",List.of(),List.of(item(1,"bucket",1),item(2,"iron_ingot",1)),0,200,1),
            make("coal_refusal",4,10,10,0,1,0,"east","furnace",List.of(),List.of(item(1,"coal",2)),0,200,1),
            make("water_bucket",10,10,10,0,1,0,"east","smoker",List.of(),List.of(item(1,"water_bucket",1)),0,200,1),
            make("brew_reagent",4,17,4,0,-1,0,"down","brewing_stand",List.of(item(0,"dirt",1),item(1,"nether_wart",2)),List.of(),0,400,1),
            make("brew_bottle",9,16,4,1,0,0,"east","brewing_stand",List.of(item(0,"glass_bottle",2)),List.of(),0,400,1),
            make("brew_fuel",3,16,10,1,0,0,"east","brewing_stand",List.of(item(0,"blaze_powder",2)),List.of(),0,400,1),
            make("brew_pull",10,16,10,0,1,0,"east","brewing_stand",List.of(),List.of(item(0,"glass_bottle",1),item(3,"glass_bottle",1),item(4,"blaze_powder",1)),0,400,1),
            make("brew_reagent_refused",4,22,4,0,1,0,"east","brewing_stand",List.of(),List.of(item(3,"nether_wart",2)),0,400,1),
            make("brew_potion",9,22,4,1,0,0,"east","brewing_stand",List.of(potion(0)),List.of(),0,400,1));
    private static final Case FULL=make("full",3,22,10,1,0,0,"east","furnace",List.of(item(0,"coal",2)),List.of(item(1,"coal",64)),0,200,1);
    private static final Case COMPARATOR=make("comparator",9,22,10,1,0,0,"east","smoker",List.of(item(0,"coal",2)),List.of(),0,200,1);
    private static final List<Case> FENCES=List.of(FULL,COMPARATOR);
    private static final BlockPos COMPARATOR_POS=new BlockPos(10,22,11);
    private static int state(String name,String... kv){var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String hex(Tag t)throws Exception{return HexFormat.of().formatHex(NbtCodec.writeNetwork(t));}
    private static String trace(Case c,String phase,int hopperState,int stationState,CompoundTag hopper,CompoundTag station)throws Exception{
        var f=station.children();boolean brew=c.kind.equals("brewing_stand");return c.name+"\t"+phase+"\t"+hopperState+"\t"+stationState+"\t"+
            ((IntTag)hopper.children().get("TransferCooldown")).value()+"\t"+hex(f.get(brew?"BrewTime":"cooking_time_spent"))+"\t"+hex(f.get(brew?"total_brew_time":"cooking_total_time"))+"\t"+
            hex(f.get(brew?"Fuel":"lit_time_remaining"))+"\t"+hex(f.get(brew?"total_fuel":"lit_total_time"))+"\t"+hex(f.get("speed_multiplier"))+"\t"+
            hex(hopper.children().get("Items"))+"\t"+hex(f.get("Items"));
    }
    private static String live(Case c,String phase,LivePlayWorld world)throws Exception{
        return trace(c,phase,world.state(c.hopper).orElseThrow(),world.state(c.station).orElseThrow(),world.blockEntity(c.hopper).orElseThrow(),world.blockEntity(c.station).orElseThrow());
    }
    private static String cold(Case c,ChunkNbtDocument doc)throws Exception{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();var h=c.hopper;var p=c.station;
        return trace(c,"second",world.block(h.x(),h.y(),h.z()),world.block(p.x(),p.y(),p.z()),at(rows,h),at(rows,p));
    }
    private static CompoundTag at(List<Tag> rows,BlockPos p){
        return rows.stream().filter(t->t instanceof CompoundTag r&&new IntTag(p.x()).equals(r.children().get("x"))&&
                new IntTag(p.y()).equals(r.children().get("y"))&&new IntTag(p.z()).equals(r.children().get("z"))).map(CompoundTag.class::cast).findFirst().orElseThrow();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(StockHopperStationsOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-hopper-stations-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){StandaloneSkip.missing("stock play assets");return;}
        var path=Path.of(assets);var registry=PinnedVanillaRegistrySnapshot.load(path.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(path.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(path.resolve("features.gz"));
        var dir=Files.createTempDirectory("stock-hopper-stations");var disk=new Columns(dir);var age=new AtomicLong();var trace=new ArrayList<String>();
        try{
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("station hopper transfer drew RNG");}};
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                    public void event(BlockPos p,int id,int data){throw new AssertionError("event "+id);}
                    public void eventFrom(BlockPos p,int id,int data,int except){throw new AssertionError("unexpected spill/failure "+id);}
                    public void sound(BlockPos p,String id){throw new AssertionError("extra sound");}
                    public void blockChanged(BlockPos p){}
                },noRandom,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                blocks.bindStockHopperStations(recipes.stations());sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                for(var c:CASES)trace.add(live(c,"initial",world));
                var all=new ArrayList<>(CASES);all.addAll(FENCES);for(var c:all)blocks.resumeBlockEntity(world.blockEntity(c.hopper).orElseThrow());
                check(blocks.hasStockOutputComparator(COMPARATOR.station),"visible comparator fence");
                age.set(1);sim.tickAt(true,1,0);for(var c:CASES)trace.add(live(c,"first",world));
                for(int t=2;t<=9;t++){age.set(t);sim.tickAt(true,t,0);}
                for(var c:FENCES){eq(world.blockEntity(c.hopper).orElseThrow(),c.hopperRow());eq(world.blockEntity(c.station).orElseThrow(),c.stationRow());}
            }
            var saved=disk.read(COL).orElseThrow();for(var c:CASES)trace.add(cold(c,saved));
            var rows=((ListTag)saved.tag().children().get("block_entities")).elements();for(var c:FENCES){eq(at(rows,c.hopper),c.hopperRow());eq(at(rows,c.station),c.stationRow());}
            if(args.length>0)for(var r:trace)System.out.println(r);else eq(trace,nativeTrace());
            System.out.println("14 real sided hopper/station pairs, 42 native transfer/clock/cold rows, full/comparator fences; no RNG, spills or synthetic receipts");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){var states=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();var all=new ArrayList<>(CASES);all.addAll(FENCES);
                if(p.equals(COL)){
                    for(var c:all){states.put(c.hopper,c.hopperState());states.put(c.station,c.stationState());rows.add(c.hopperRow());rows.add(c.stationRow());}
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

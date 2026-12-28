package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Native ordinary managed redstone circuits: target release feeds a real
 * comparator OutputSignal, repeater and lamp; observer sees the source edge;
 * existing lever/wire input and a second dynamic wire circuit coexist with
 * scheduled water and a saved item. Actual journal cut and cold mid-pulse.
 */
public final class ManagedRedstoneRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String NAME="local:adopted",TYPE="minecraft:overworld";
    private static final long SEED=0;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(SEED),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final IntArrayTag COW=new IntArrayTag(new int[]{2,4,6,8}),ITEM=new IntArrayTag(new int[]{2,4,6,9});
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{for(int z=0;z<=4;z++)for(int x=0;x<=4;x++)HALO.add(new ChunkPos(x,z));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path folder(Path root){return root.resolve("dimensions/local/adopted");}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static ItemEntityAnvil entities(Path root){return new ItemEntityAnvil(folder(root).resolve("entities"));}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(){return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",COW,"Pos",vector(40,200,40),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),"Invulnerable",new ByteTag((byte)1),"Health",new FloatTag(10),"Age",new IntTag(0)));}
    private static CompoundTag item(){return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",ITEM,"Pos",vector(WET.x()+.5,WET.y()+.25,WET.z()+.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));}
    private static SavedWorldClocks clocks(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(600),"rate",new FloatTag(1.5f)))))));}
    private static final calcite.game.BlockPos TARGET=new calcite.game.BlockPos(35,100,40),COMP=TARGET.offset(1,0,0),REP=TARGET.offset(2,0,0),LAMP=TARGET.offset(3,0,0),OBSERVER=TARGET.offset(-1,0,0),LEFT=TARGET.offset(-2,0,0),LEVER=new calcite.game.BlockPos(40,130,40),WIRE=LEVER.offset(1,0,0),REP2=LEVER.offset(2,0,0),LAMP2=LEVER.offset(3,0,0),TARGET2=new calcite.game.BlockPos(39,160,40),WIRE2=TARGET2.offset(1,0,0),REP3=TARGET2.offset(2,0,0),LAMP3=TARGET2.offset(3,0,0),WATER=new calcite.game.BlockPos(40,180,40),WET=WATER.offset(1,0,0);
    private static int target(boolean on){return state("target",Map.of("power",on?"15":"0"));}
    private static int comparator(boolean on){return state("comparator",Map.of("facing","west","mode","compare","powered",Boolean.toString(on)));}
    private static int repeater(boolean on){return state("repeater",Map.of("facing","west","delay","1","locked","false","powered",Boolean.toString(on)));}
    private static int lamp(boolean on){return state("redstone_lamp",Map.of("lit",Boolean.toString(on)));}
    private static int observer(boolean on){return state("observer",Map.of("facing","east","powered",Boolean.toString(on)));}
    private static int wire(int power){return state("redstone_wire",Map.of("north","none","south","none","east","side","west","side","power",Integer.toString(power)));}
    private static int lever(){return state("lever",Map.of("face","floor","facing","north","powered","true"));}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,Map<String,String> properties){var p=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->p.put(k,new StringTag(v)));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));}
    private static void existingFixture(Path dir,Path assets)throws Exception{
        ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",dir.toString()});
    }
    private static void authoredCircuit(Path root)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var pos:List.of(COMP,REP,LEVER,WIRE,REP2,WIRE2,REP3))blocks.put(pos.offset(0,-1,0),id("stone"));
        blocks.put(TARGET,target(true));blocks.put(COMP,comparator(false));blocks.put(REP,repeater(false));blocks.put(LAMP,lamp(false));blocks.put(OBSERVER,observer(false));blocks.put(LEFT,lamp(false));
        blocks.put(LEVER,lever());blocks.put(WIRE,wire(15));blocks.put(REP2,repeater(false));blocks.put(LAMP2,lamp(false));
        blocks.put(TARGET2,target(true));blocks.put(WIRE2,wire(15));blocks.put(REP3,repeater(false));blocks.put(LAMP3,lamp(false));
        var inner=Set.of(WATER,WET);for(var pos:inner)for(var d:calcite.game.FlowingFluid.Direction.values()){var p=d.move(pos);if(!inner.contains(p))blocks.put(p,id("stone"));}
        blocks.put(WATER,id("water"));
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
        for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
        bt.add(new Saved(id("comparator"),COMP,1,0));bt.add(new Saved(id("target"),TARGET,8,0));bt.add(new Saved(id("repeater"),REP2,2,-1));bt.add(new Saved(id("repeater"),REP3,2,-1));bt.add(new Saved(id("target"),TARGET2,6,0));ft.add(new Saved(1,WATER,3,0));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,ft)).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);while(!handle.ready()){check(System.nanoTime()-deadline<0,"adopted actual held FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static byte[] raw(Path root,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder(root).resolve("region"),0,0)){return file.read(at).orElseThrow();}
    }
    private static void setup(Path root,Path assets,Path fixture)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));authoredCircuit(root);
        entities(root).initializeIfAbsent(AT,List.of(cow(),item()),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static int block(WorldChunk world,calcite.game.BlockPos pos){return world.block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        var ordinary=q.blocks().stream().filter(r->r.position().y()<0).toList();check(ordinary.size()==2,"unrelated future blocks lost");for(var tick:ordinary)check(tick.delay()==90-elapsed,"elapsed block delay differs: "+tick);
        var stale=q.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==90-elapsed,"elapsed fluid delay differs: "+tick);
        check(block(world,TARGET)==target(elapsed<8)&&block(world,COMP)==comparator(elapsed>=1&&elapsed<10),"native target/comparator state differs at "+elapsed);
        var be=(ListTag)doc.tag().children().get("block_entities");check(be.elements().size()==1,"actual comparator sidecar lost");
        var row=(CompoundTag)be.elements().getFirst();check(row.children().get("OutputSignal").equals(new IntTag(elapsed>=1&&elapsed<10?15:0)),"native comparator OutputSignal differs at "+elapsed);
        check(block(world,REP)==repeater(elapsed>=3&&elapsed<12)&&block(world,LAMP)==lamp(elapsed>=3&&elapsed<16),"native comparator repeater/lamp state differs at "+elapsed);
        check(block(world,OBSERVER)==observer(elapsed>=10&&elapsed<12)&&block(world,LEFT)==lamp(elapsed>=10&&elapsed<16),"native observer/lamp pulse differs at "+elapsed);
        check(block(world,LEVER)==lever()&&block(world,WIRE)==wire(15)&&block(world,REP2)==repeater(elapsed>=2)&&block(world,LAMP2)==lamp(elapsed>=2),"native powered lever/wire circuit differs");
        check(block(world,TARGET2)==target(elapsed<6)&&block(world,WIRE2)==wire(elapsed<6?15:0)&&block(world,REP3)==repeater(elapsed>=2&&elapsed<8)&&block(world,LAMP3)==lamp(elapsed>=2&&elapsed<12),"native wire release circuit differs at "+elapsed);
        check(block(world,WET)==(elapsed<3?0:state("water",Map.of("level","1"))),"native scheduled water state differs");
        var remaining=q.blocks().stream().filter(t->t.position().y()>=0).toList();
        if(elapsed==5)check(remaining.equals(List.of(new Saved(id("target"),TARGET,3,0),new Saved(id("target"),TARGET2,1,0))),"exact retained source release rows differ: "+remaining);
        if(elapsed==11)check(remaining.equals(List.of(new Saved(id("redstone_lamp"),LAMP3,1,0),new Saved(id("repeater"),REP,1,-2),new Saved(id("observer"),OBSERVER,1,0))),"exact cold mid-pulse priorities/order differ: "+remaining);
        if(elapsed==20)check(q.blocks().size()==2&&q.fluids().size()==2,"native circuit queues did not fully drain: "+q);
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual saved age differs");
        var rs=entities(root).read(AT).entities();check(rs.size()==2,"actual managed resident roster differs");
        var dropped=rs.stream().filter(r->ITEM.equals(r.children().get("UUID"))).findFirst().orElseThrow();double y=((DoubleTag)((ListTag)dropped.children().get("Pos")).elements().get(1)).value();
        check(elapsed==0?y==180.25:y>180.25,"actual item did not react to native water entry: "+y);
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture);state(root,0);byte[] old=raw(root,AT);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);for(int i=0;i<5;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"actual adopted terrain changed before compound recovery");state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,5);await(world,handle);for(int i=0;i<6;i++)handle.residentTick();
            }
            state(root,11);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);for(int i=0;i<9;i++)handle.residentTick();
            }
            state(root,20);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("native target/comparator OutputSignal/repeater/lamp and observer pulse + lever/wire + dynamic wire release + real saved item/water / compound journal cut and cold mid-pulse close/reopen / exact unrelated queues and root intact");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

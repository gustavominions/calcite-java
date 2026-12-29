package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Existing stock heat station row phase. Three independent furnace families
 * consume real stock fuel, complete recipes, publish ordinary lit state and
 * persist the exact inventory/timer/recipe sidecars through cold recovery. */
public final class ManagedHeatRuntimeTest {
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
    private static CompoundTag item(){return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",ITEM,"Pos",vector(40.5,180.25,40.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));}
    private static SavedWorldClocks clocks(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(6000),"rate",new FloatTag(1f)))))));}
    private record Heat(calcite.game.BlockPos pos,String kind,String input,String output,String recipe,int total,int burn,String fuel,int fuelTime,int count){}
    private static final List<Heat> HEAT=List.of(
            new Heat(new calcite.game.BlockPos(35,100,40),"furnace","raw_iron","iron_ingot","iron_ingot_from_smelting_raw_iron",200,0,"coal",1600,2),
            new Heat(new calcite.game.BlockPos(40,100,40),"blast_furnace","raw_gold","gold_ingot","gold_ingot_from_blasting_raw_gold",100,3,null,0,1),
            new Heat(new calcite.game.BlockPos(45,100,40),"smoker","beef","cooked_beef","cooked_beef_from_smoking",100,0,"coal",800,1),
            new Heat(new calcite.game.BlockPos(36,100,43),"furnace","raw_iron","iron_ingot","iron_ingot_from_smelting_raw_iron",200,0,"bamboo",50,1),
            new Heat(new calcite.game.BlockPos(41,100,43),"smoker","beef","cooked_beef","cooked_beef_from_smoking",100,0,"bamboo",25,1));
    private static int station(Heat h,boolean lit){return state(h.kind(),Map.of("lit",Boolean.toString(lit),"facing","north"));}
    private static CompoundTag stack(int slot,String name,int count){return new CompoundTag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+name),"count",new IntTag(count)));}
    private static CompoundTag heatRow(Heat h){
        var items=new ArrayList<Tag>();items.add(stack(0,h.input(),h.count()));if(h.fuel()!=null)items.add(stack(1,h.fuel(),1));
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:"+h.kind()));fields.put("x",new IntTag(h.pos().x()));fields.put("y",new IntTag(h.pos().y()));fields.put("z",new IntTag(h.pos().z()));
        fields.put("Items",new ListTag(10,items));fields.put("lit_time_remaining",new IntTag(h.burn()));fields.put("lit_total_time",new IntTag(h.burn()));
        fields.put("cooking_time_spent",new IntTag(h.total()-2));fields.put("cooking_total_time",new IntTag(h.total()));fields.put("speed_multiplier",new FloatTag(h.total()==200?1:2));fields.put("RecipesUsed",new CompoundTag(Map.of()));
        return new CompoundTag(fields);
    }
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,Map<String,String> properties){var p=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->p.put(k,new StringTag(v)));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));}
    private static void existingFixture(Path dir,Path assets)throws Exception{
        ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",dir.toString()});
    }
    private static void authoredCircuit(Path root)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        // Author the actual existing canonical heat station palette and
        // sidecar; ordinary generic placement is not the managed row owner.
        var middle=area.get(AT);var source=middle.originalDocument();var body=middle.world();
        var rows=new ArrayList<Tag>();for(var h:HEAT){
            var pos=h.pos();body.setBlock(pos.x()&15,pos.y(),pos.z()&15,station(h,h.burn()==0));rows.add(heatRow(h));
        }
        source=source.withSection(body.copySectionPalettes(source.section(100>>4).orElseThrow(),R.blockStates(),R.biomes()));
        var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
        if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,rows));source=source.withTag(new CompoundTag(authored));
        area.put(AT,SavedChunkFeed.decodeStock(source,BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var h:HEAT)blocks.put(h.pos(),station(h,h.burn()>0));
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
        for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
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
        entities(root).initializeIfAbsent(AT,List.of(item()),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static int block(WorldChunk world,calcite.game.BlockPos pos){return world.block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        var ordinary=q.blocks().stream().filter(r->r.position().y()<0).toList();check(ordinary.size()==2,"unrelated future blocks lost");for(var tick:ordinary)check(tick.delay()==90-elapsed,"elapsed block delay differs: "+tick);
        var stale=q.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==90-elapsed,"elapsed fluid delay differs: "+tick);
        var be=(ListTag)doc.tag().children().get("block_entities");check(be.elements().size()==HEAT.size(),"actual heat sidecars missing");
        for(var h:HEAT){
            var row=(CompoundTag)be.elements().stream().filter(t->t instanceof CompoundTag c&&new IntTag(h.pos().x()).equals(c.children().get("x"))).findFirst().orElseThrow();
            check(ManagedHeatStation.canonical(row),"noncanonical heat result");
            var expected=new LinkedHashMap<>(heatRow(h).children());var items=new ArrayList<Tag>();
            int burn=elapsed==0?h.burn():h.fuel()!=null?h.fuelTime()-(elapsed-1):Math.max(0,h.burn()-elapsed);
            int progress=elapsed==0?h.total()-2:elapsed==1?h.total()-1:elapsed==2?0:h.count()>1?1:0;
            check(block(world,h.pos())==station(h,burn>0),"actual lit property differs "+h.kind()+"/"+elapsed);
            int left=h.count()-(elapsed>=2?1:0);if(left>0)items.add(stack(0,h.input(),left));
            if(elapsed==0&&h.fuel()!=null)items.add(stack(1,h.fuel(),1));
            if(elapsed>=2)items.add(stack(2,h.output(),1));
            expected.put("Items",new ListTag(items.isEmpty()?0:10,items));expected.put("lit_time_remaining",new IntTag(burn));expected.put("lit_total_time",new IntTag(elapsed>0&&h.fuel()!=null?h.fuelTime():h.burn()));
            expected.put("cooking_time_spent",new IntTag(progress));expected.put("RecipesUsed",new CompoundTag(elapsed>=2?Map.of("minecraft:"+h.recipe(),new IntTag(1)):Map.of()));
            check(row.children().equals(expected),"actual durable heat row differs "+h.kind()+"/"+elapsed+": "+row);
        }
        check(q.blocks().size()==2&&q.fluids().size()==2,"unrelated future queues changed");
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual saved age differs");
        var rs=entities(root).read(AT).entities();check(rs.size()==1,"actual managed resident roster differs");
        var dropped=rs.getFirst();check(ITEM.equals(dropped.children().get("UUID"))&&((ShortTag)dropped.children().get("Age")).value()==elapsed,"actual item age differs");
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
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"actual adopted terrain changed before compound recovery");state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,1);await(world,handle);for(int i=0;i<2;i++)handle.residentTick();
            }
            state(root,3);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("actual native managed five furnace/blast/smoker row owners, bamboo 50/25 ticks; fuel, progress, physical inventory and recipe records, lit states; compound cut at1 cold completion at2 and stop at3, item/clock and unrelated queues");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

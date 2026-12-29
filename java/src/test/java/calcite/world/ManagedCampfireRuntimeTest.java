package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual lit stock campfire and soul campfire cook slots, another
 * extinguished campfire cools two slots. Source-native spilled item draws,
 * constructor bodies and compound journal are real. */
public final class ManagedCampfireRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String NAME="local:adopted",TYPE="minecraft:overworld";
    private static final long SEED=0;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    private static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));}
    private static final CompoundTag DESC=descriptor(SEED);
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
    private static final calcite.game.BlockPos A=new calcite.game.BlockPos(35,100,40),B=new calcite.game.BlockPos(40,100,40),C=new calcite.game.BlockPos(45,100,40);
    private static int fire(calcite.game.BlockPos pos,boolean alternate){return state(pos.equals(B)?"soul_campfire":"campfire",Map.of("facing","north","lit",Boolean.toString(pos.equals(C)?alternate:!alternate),"signal_fire","false","waterlogged","false"));}
    private static CompoundTag food(int slot,String name){return new CompoundTag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+name),"count",new IntTag(1)));}
    private static CompoundTag campfire(calcite.game.BlockPos pos,int elapsed){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:campfire"));fields.put("x",new IntTag(pos.x()));fields.put("y",new IntTag(pos.y()));fields.put("z",new IntTag(pos.z()));
        var items=new ArrayList<Tag>();int[] times=new int[4],totals=new int[4];
        if(pos.equals(A)){
            if(elapsed==0)items.add(food(0,"cod"));if(elapsed<2)items.add(food(1,"beef"));items.add(food(2,"potato"));
            times[0]=Math.min(600,599+elapsed);times[1]=Math.min(600,598+elapsed);times[2]=elapsed;totals[0]=totals[1]=totals[2]=600;
        }else if(pos.equals(B)){
            if(elapsed==0)items.add(food(3,"salmon"));times[3]=Math.min(600,599+elapsed);totals[3]=600;
        }else{
            items.add(food(0,"porkchop"));items.add(food(1,"chicken"));times[0]=Math.max(0,5-2*elapsed);times[1]=Math.max(0,1-2*elapsed);totals[0]=totals[1]=600;
        }
        fields.put("Items",new ListTag(items.isEmpty()?0:10,items));fields.put("CookingTimes",new IntArrayTag(times));fields.put("CookingTotalTimes",new IntArrayTag(totals));return new CompoundTag(fields);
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
        var middle=area.get(AT);var source=middle.originalDocument();var body=middle.world();
        for(var pos:List.of(A,B,C))body.setBlock(pos.x()&15,pos.y(),pos.z()&15,fire(pos,true));
        source=source.withSection(body.copySectionPalettes(source.section(100>>4).orElseThrow(),R.blockStates(),R.biomes()));
        var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
        if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,List.of(campfire(A,0),campfire(B,0),campfire(C,0))));
        source=source.withTag(new CompoundTag(authored));area.put(AT,SavedChunkFeed.decodeStock(source,BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var pos:List.of(A,B,C))blocks.put(pos,fire(pos,false));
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
    private static void setup(Path root,Path assets,Path fixture)throws Exception{setup(root,assets,fixture,SEED);}
    private static void setup(Path root,Path assets,Path fixture,long seed)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,descriptor(seed),assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));authoredCircuit(root);
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static int block(WorldChunk world,calcite.game.BlockPos pos){return world.block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        var ordinary=q.blocks().stream().filter(r->r.position().y()<0).toList();check(ordinary.size()==2,"unrelated future blocks lost");for(var tick:ordinary)check(tick.delay()==90-elapsed,"elapsed block delay differs: "+tick);
        var stale=q.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==90-elapsed,"elapsed fluid delay differs: "+tick);
        for(var pos:List.of(A,B,C))check(block(world,pos)==fire(pos,false),"campfire state unexpectedly changed");
        var be=(ListTag)doc.tag().children().get("block_entities");
        check(be.elements().equals(List.of(campfire(A,elapsed),campfire(B,elapsed),campfire(C,elapsed))),"actual stock campfire row differs at "+elapsed+": "+be);
        check(q.blocks().size()==2&&q.fluids().size()==2,"synthetic campfire scheduled work");
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual saved age differs");
        var rs=entities(root).read(AT).entities();int count=elapsed==0?0:elapsed==1?2:3;check(rs.size()==count,"actual cooked output body count differs "+rs);
        var kinds=new HashSet<String>();var ids=new HashSet<IntArrayTag>();
        for(var row:rs){
            var f=row.children();var stack=(CompoundTag)f.get("Item");String kind=((StringTag)stack.children().get("id")).value();
            check(ids.add((IntArrayTag)f.get("UUID"))&&kinds.add(kind)&&new IntTag(1).equals(stack.children().get("count"))&&new ShortTag((short)0).equals(f.get("PickupDelay")),"actual spill identity/count/delay differs");
            if(elapsed==1){
                var pos=kind.equals("minecraft:cooked_cod")?A:B;var location=(ListTag)f.get("Pos");double x=((DoubleTag)location.elements().get(0)).value(),y=((DoubleTag)location.elements().get(1)).value(),z=((DoubleTag)location.elements().get(2)).value();
                check(x>=pos.x()+.125&&x<pos.x()+.875&&y>=pos.y()&&y<pos.y()+.75&&z>=pos.z()+.125&&z<pos.z()+.875&&new ShortTag((short)0).equals(f.get("Age")),"actual native spilled position/initial age differs");
                var motion=(ListTag)f.get("Motion");double vx=((DoubleTag)motion.elements().get(0)).value(),vy=((DoubleTag)motion.elements().get(1)).value(),vz=((DoubleTag)motion.elements().get(2)).value();
                check(Math.abs(vx)<=.11485000171139836&&Math.abs(vy-.2)<=.11485000171139836&&Math.abs(vz)<=.11485000171139836,"native spill triangle differs");
            }
        }
        check(kinds.equals(elapsed==0?Set.of():elapsed==1?Set.of("minecraft:cooked_cod","minecraft:cooked_salmon"):Set.of("minecraft:cooked_cod","minecraft:cooked_salmon","minecraft:cooked_beef")),"actual cooked outputs differ");
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    private static final String NATIVE_OWN_SEED="""
5|7290623622710776197|0|4630237643302823178,4636745515669672055,4630937201313803844,13808685369889606405,4597462554654089352,4575152548957424017
5|7290623622710776197|1|4630933634102994644,4636741425118173560,4630866713681876549,13790890036720950357,4595012469957081702,13815034467852445951
12|-8590490343445807669|0|4630160279909063001,4636764053975858853,4630912022072237790,13804012480614652515,4597875942722129608,13804265562131062141
12|-8590490343445807669|1|4630887820919251137,4636763434957748990,4630914087603747916,4582080511724855622,4594499368887568648,13811094413100295581
77|-5650013551197871815|0|4630182584468918433,4636774270807594348,4630907533645479807,4568190907609861242,4598089020254467822,13791992415990602239
77|-5650013551197871815|1|4630922128494557001,4636772640529558850,4630933622827771467,13814092285752660520,4596862126701369743,13799597768033147315
""";
    private static String spillBits(Path root,String name)throws Exception{
        var rows=entities(root).read(AT).entities();
        for(var row:rows){
            var f=row.children();var item=(CompoundTag)f.get("Item");
            if(!new StringTag(name).equals(item.children().get("id")))continue;
            var bits=new StringJoiner(",");
            for(String field:List.of("Pos","Motion"))for(var value:((ListTag)f.get(field)).elements())
                bits.add(Long.toUnsignedString(Double.doubleToRawLongBits(((DoubleTag)value).value())));
            check(new ShortTag((short)0).equals(f.get("Age")),"new native spilled body did not originate in this owner turn");
            return bits.toString();
        }
        throw new AssertionError("actual native spill missing: "+name);
    }
    private static String nativeSpill(long seed,int index){
        for(String row:NATIVE_OWN_SEED.strip().split("\n")){
            var fields=row.split("\\|");if(Long.parseLong(fields[0])!=seed||Integer.parseInt(fields[2])!=index)continue;
            check(Long.parseLong(fields[1])==StockLevelRandom.dimensionSeed(seed,NAME),"native dimension seed mapping "+seed);
            return fields[3];
        }
        throw new AssertionError("native spill reference missing");
    }
    private static void seedQuery(TicketedStockWorld.MultiDimension.ManagedHeadless h,long seed)throws IOException{
        var wanted=StockPlayerCommands.execute("seed",List.of(),1,true,4,new StockPlayerCommands.World(seed,"easy"),0,TYPE,Optional.empty()).orElseThrow().getFirst();
        var actual=h.query("seed");
        check(actual.result().orElseThrow()==(int)seed&&Arrays.equals(actual.packet(),wanted)&&h.seed()==seed,"actual own-seed query");
    }
    private static String seedRun(Path root,Path assets,Path fixture,Path journal,long seed)throws Exception{
        setup(root,assets,fixture,seed);state(root,0);byte[] old=raw(root,AT);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,descriptor(seed),assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);seedQuery(h,seed);h.residentTick();
            lease.residentWitness(()->{throw new IOException("controlled own-level seed spill cut");});
        }catch(IOException failure){check(failure.toString().contains("controlled own-level seed")||failure.toString().contains("retained"),failure.toString());}
        check(Arrays.equals(old,raw(root,AT)),"actual own-level spill terrain changed before recovery");state(root,0);
        String cod;
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,descriptor(seed),assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            state(root,1);cod=spillBits(root,"minecraft:cooked_cod");var salmon=spillBits(root,"minecraft:cooked_salmon");
            check(cod.equals(nativeSpill(seed,0))&&salmon.equals(nativeSpill(seed,1)),"physical native spill vectors seed "+seed+" cod "+cod+" salmon "+salmon);
            check(!cod.equals(nativeSpill(77,0)),"global seed supplied the private level stream");
            await(world,h);seedQuery(h,seed);h.residentTick();
        }
        state(root,2);
        // Native dynamic world publication initializes the level source on
        // each cold open. The newly cooked beef is its first draw, while
        // the prior cod/salmon bodies retain their actual physical motion.
        check(spillBits(root,"minecraft:cooked_beef").equals(nativeSpill(seed,0)),"native cold level source was not initialized from own seed "+seed);
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root seed/time changed");}
        return cod;
    }
    private static void seeds(Path tmp,Path assets,Path fixture)throws Exception{
        String first=seedRun(tmp.resolve("seed5"),assets,fixture,tmp.resolve("journal5"),5);
        String second=seedRun(tmp.resolve("seed12"),assets,fixture,tmp.resolve("journal12"),12);
        String again=seedRun(tmp.resolve("seed5-again"),assets,fixture,tmp.resolve("journal5-again"),5);
        check(first.equals(again)&&!first.equals(second),"same realm seed reproducibility/different realm seeds were not distinguished");
        System.out.println("native dynamic Anvil seed5/12/5, same dimension ID, root77 untouched; 9 physical campfire spill rows (54 raw f64), native /seed packets, own seed on cold realm publication, compound cuts and exact local clock");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            if(args.length>=1&&args[0].equals("seeds")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");if(args.length!=2)existingFixture(fixture,assets);
                seeds(tmp,assets,fixture);return;
            }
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
            System.out.println("actual native managed campfire + soul campfire four-slot timers and unlit cooling / cod/salmon/beef recipe outputs as native constructor spill bodies, pickupDelay0 and triangle motion / compound journal cut1 cold completion2/3, exact slots and clock");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

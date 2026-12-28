package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual mixed native BE phase: both cooking output construction
 * and existing stationary hopper suction act on the same item ledger in
 * interleaved saved row order, with a cold compound journal cut. */
public final class ManagedCampfireHopperRuntimeTest {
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
    private static final calcite.game.BlockPos H1=new calcite.game.BlockPos(35,120,40),H2=new calcite.game.BlockPos(45,120,40);
    private static final IntArrayTag FIRST=new IntArrayTag(new int[]{9,8,7,1}),SECOND=new IntArrayTag(new int[]{9,8,7,2});
    private static int hopper(boolean enabled){return state("hopper",Map.of("enabled",Boolean.toString(enabled),"facing","down"));}
    private static CompoundTag hopperRow(calcite.game.BlockPos pos,int elapsed){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:hopper"));fields.put("x",new IntTag(pos.x()));fields.put("y",new IntTag(pos.y()));fields.put("z",new IntTag(pos.z()));
        var items=new ArrayList<Tag>();String name=pos.equals(H1)?"cooked_cod":"cooked_beef";
        if(pos.equals(H1)){if(elapsed>0)items.add(stack(0,name,4));}
        else for(int i=0;i<5;i++)items.add(stack(i,name,i==0&&elapsed==0?62:64));
        fields.put("Items",new ListTag(items.isEmpty()?0:10,items));
        fields.put("TransferCooldown",new IntTag(pos.equals(H1)&&elapsed>0?9-elapsed:0));return new CompoundTag(fields);
    }
    private static CompoundTag stack(int slot,String name,int count){return new CompoundTag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+name),"count",new IntTag(count)));}
    private static CompoundTag stationary(calcite.game.BlockPos pos,IntArrayTag uuid,String food,int count){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",uuid,"Pos",vector(pos.x()+.5,pos.y()+1.25,pos.z()+.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+food),"count",new IntTag(count)))));
    }
    private static List<Tag> rows(int elapsed){return List.of(campfire(A,elapsed),hopperRow(H1,elapsed),campfire(B,elapsed),hopperRow(H2,elapsed),campfire(C,elapsed));}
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
        for(var pos:List.of(H1,H2))body.setBlock(pos.x()&15,pos.y(),pos.z()&15,hopper(false));
        for(int sec:List.of(100>>4,120>>4))source=source.withSection(body.copySectionPalettes(source.section(sec).orElseThrow(),R.blockStates(),R.biomes()));
        var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
        if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,rows(0)));
        source=source.withTag(new CompoundTag(authored));area.put(AT,SavedChunkFeed.decodeStock(source,BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var pos:List.of(A,B,C))blocks.put(pos,fire(pos,false));
        for(var pos:List.of(H1,H2))blocks.put(pos,hopper(true));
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
    private static void setup(Path root,Path assets,Path fixture,boolean moving)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));authoredCircuit(root);
        var first=stationary(H1,FIRST,"cooked_cod",4);
        if(moving){var row=new LinkedHashMap<>(first.children());row.put("Motion",vector(.1,0,0));first=new CompoundTag(row);}
        entities(root).initializeIfAbsent(AT,List.of(first,stationary(H2,SECOND,"cooked_beef",5)),1,()->{});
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
        check(be.elements().equals(rows(elapsed)),"actual stock campfire row differs at "+elapsed+": "+be);
        check(q.blocks().size()==2&&q.fluids().size()==2,"synthetic campfire scheduled work");
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual saved age differs");
        for(var pos:List.of(H1,H2))check(block(world,pos)==hopper(true),"actual hopper state changed unexpectedly");
        var rs=entities(root).read(AT).entities();int count=elapsed==0?2:elapsed==1?3:4;check(rs.size()==count,"actual joint item roster count differs "+rs);
        var kinds=new HashSet<String>();var ids=new HashSet<IntArrayTag>();
        for(var row:rs){
            var f=row.children();var stack=(CompoundTag)f.get("Item");String kind=((StringTag)stack.children().get("id")).value();
            check(ids.add((IntArrayTag)f.get("UUID")),"duplicate actual item UUID");
            if(f.get("UUID").equals(FIRST)||f.get("UUID").equals(SECOND)){
                boolean first=f.get("UUID").equals(FIRST);var h=first?H1:H2;
                check((!first||elapsed==0)&&kind.equals(first?"minecraft:cooked_cod":"minecraft:cooked_beef")&&new IntTag(first?4:elapsed==0?5:3).equals(stack.children().get("count"))&&
                    vector(h.x()+.5,h.y()+1.25,h.z()+.5).equals(f.get("Pos"))&&new ShortTag((short)elapsed).equals(f.get("Age")),"mixed stationary suction identity/count/age differs");continue;
            }
            check(kinds.add(kind)&&new IntTag(1).equals(stack.children().get("count"))&&new ShortTag((short)0).equals(f.get("PickupDelay")),"actual spill identity/count/delay differs");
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
    private static Map<String,Tag> gameplay(byte[] raw)throws IOException{
        var doc=ChunkNbtDocument.read(raw);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove("LastUpdate");
        var normalized=new ArrayList<Tag>();for(var section:doc.sections()){
            var sectionFields=new LinkedHashMap<>(section.tag().children());sectionFields.remove("SkyLight");sectionFields.remove("BlockLight");
            if(sectionFields.size()>1)normalized.add(new CompoundTag(sectionFields));
        }
        fields.put("sections",new ListTag(10,normalized));return fields;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture,false);state(root,0);byte[] old=raw(root,AT);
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
            Path refused=tmp.resolve("moving"),refusedJournal=tmp.resolve("moving-journal");
            setup(refused,assets,fixture,true);byte[] refusedTerrain=raw(refused,AT),refusedClock=Files.readAllBytes(clock(refused));
            var refusedBodies=entities(refused).read(AT).entities();
            try(var save=SavedWorldStart.open(refused);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,refusedJournal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);try{handle.residentTick();throw new AssertionError("moving suction was silently admitted");}
                catch(IOException failure){check(failure.getMessage().contains("stationary suction box"),failure.toString());}
            }
            check(gameplay(refusedTerrain).equals(gameplay(raw(refused,AT))),"unproved moving suction changed terrain gameplay");
            check(Arrays.equals(refusedClock,Files.readAllBytes(clock(refused))),"unproved moving suction changed clock");
            check(refusedBodies.equals(entities(refused).read(AT).entities()),"unproved moving suction changed physical bodies: "+refusedBodies+" -> "+entities(refused).read(AT).entities());
            System.out.println("actual mixed native managed campfire + hopper interleaved row order, shared cooked_cod/cooked_beef additions and full/partial suction removals, exact distinct UUIDs, physical item/terrain/clock cut1 cold completion2/3");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

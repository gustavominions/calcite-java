package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real saved passive top/bottom slab and canonical top/bottom stair
 * chambers. Two native sources wet the actual block, then that waterlogged
 * source supplies a previously dry outlet and a real saved item. Verify
 * native source conversion enabled/disabled plus compound cold recovery. */
public final class ManagedWaterloggedRuntimeTest {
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
    private record Holder(calcite.game.BlockPos pos,String name,Map<String,String> traits){
        calcite.game.BlockPos left(){return pos.offset(-1,0,0);}calcite.game.BlockPos right(){return pos.offset(1,0,0);}calcite.game.BlockPos outlet(){return pos.offset(0,0,1);}
        int stock(boolean wet){var p=new LinkedHashMap<>(traits);p.put("waterlogged",Boolean.toString(wet));return state(name,p);}
    }
    private static final List<Holder> HOLDERS=List.of(
            new Holder(new calcite.game.BlockPos(38,100,38),"oak_slab",Map.of("type","bottom")),
            new Holder(new calcite.game.BlockPos(44,120,44),"waxed_oxidized_cut_copper_slab",Map.of("type","top")),
            new Holder(new calcite.game.BlockPos(38,140,38),"stone_brick_stairs",Map.of("facing","north","half","bottom","shape","straight")),
            new Holder(new calcite.game.BlockPos(44,160,44),"oak_stairs",Map.of("facing","north","half","top","shape","straight")));
    private static final calcite.game.BlockPos WET=HOLDERS.getFirst().outlet();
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
        for(var holder:HOLDERS){
            var inner=Set.of(holder.pos,holder.left(),holder.right(),holder.outlet());
            for(var pos:inner)for(var d:calcite.game.FlowingFluid.Direction.values()){
                var p=d.move(pos);if(!inner.contains(p))blocks.put(p,id("stone"));
            }
            blocks.put(holder.left(),id("water"));blocks.put(holder.right(),id("water"));blocks.put(holder.pos,holder.stock(false));
        }
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
        for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
        for(var holder:HOLDERS)ft.add(new Saved(1,holder.left(),2,0));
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
    private static void setup(Path root,Path assets,Path fixture,boolean conversion,boolean alreadyAuthored)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("water_source_conversion",conversion?1:0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));if(!alreadyAuthored)authoredCircuit(root);
        entities(root).initializeIfAbsent(AT,List.of(cow(),item()),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static int block(WorldChunk world,calcite.game.BlockPos pos){return world.block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed,boolean conversion)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());
        check(q.blocks().size()==2,"unrelated future blocks lost");for(var tick:q.blocks())check(tick.delay()==90-elapsed,"actual elapsed block delay differs: "+tick);
        var stale=q.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==90-elapsed,"actual elapsed fluid delay differs: "+tick);
        var fluid=q.fluids().stream().filter(r->r.position().y()>=0).toList();
        if(elapsed==0)check(fluid.equals(HOLDERS.stream().map(h->new Saved(1,h.left(),2,0)).toList()),"initial waterlogging queue differs");
        if(elapsed==3&&conversion)check(fluid.equals(HOLDERS.stream().flatMap(h->List.of(h.left(),h.right(),h.pos).stream().map(pos->new Saved(1,pos,4,0))).toList()),"exact native wet holder continuation order differs: "+fluid);
        if(elapsed>=36||elapsed>=3&&!conversion)check(fluid.isEmpty(),"stable private wet holder queues did not drain: "+fluid);
        var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        for(var holder:HOLDERS){
            check(block(world,holder.pos)==holder.stock(conversion&&elapsed>=2),"native wet holder facts differ: "+holder.name+" at "+elapsed);
            check(block(world,holder.outlet())==(conversion&&elapsed>=7?state("water",Map.of("level","1")):0),"native wet holder outlet differs: "+holder.name+" at "+elapsed);
        }
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual adopted saved age differs");
        var rs=entities(root).read(AT).entities();check(rs.size()==2,"actual managed resident roster differs");
        var dropped=rs.stream().filter(r->ITEM.equals(r.children().get("UUID"))).findFirst().orElseThrow();double y=((DoubleTag)((ListTag)dropped.children().get("Pos")).elements().get(1)).value();
        check(conversion&&elapsed>=7?y>100.25:y==100.25,"actual saved item wet outlet interaction differs: "+y);
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture,true,false);state(root,0,true);byte[] old=raw(root,AT);
            Path authored=tmp.resolve("authored");Files.createDirectories(authored);Files.copy(folder(root).resolve("region/r.0.0.mca"),authored.resolve("r.0.0.mca"));
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);for(int i=0;i<3;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"actual adopted terrain changed before compound recovery");state(root,0,true);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,3,true);await(world,handle);for(int i=0;i<33;i++)handle.residentTick();
            }
            state(root,36,true);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            Path disabled=tmp.resolve("disabled"),disabledJournal=tmp.resolve("disabled-journal");setup(disabled,assets,authored,false,true);
            try(var save=SavedWorldStart.open(disabled);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,disabledJournal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);for(int i=0;i<8;i++)handle.residentTick();
            }
            state(disabled,8,false);
            System.out.println("native source-conversion waterlogged four passive slabs/stairs, wet holders spread into actual saved item outlet / compound journal cut cold recovery / source conversion disabled retains dry holders / unrelated queues retained");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

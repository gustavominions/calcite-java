package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Native private stock fluid channels across actual held FULL columns.
 * A water line crosses the x edge and reaches a saved item; a corner pool
 * transfers pending work to four physical columns; lava crosses the z edge
 * with its native 30-tick delay. A real journal cut after the first cross
 * resumes exact foreign-column queues without any new chunk admission. */
public final class ManagedCrossColumnFluidRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2),B=new ChunkPos(3,2),C=new ChunkPos(2,3),D=new ChunkPos(3,3);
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
    private static final calcite.game.BlockPos WATER=new calcite.game.BlockPos(49,100,40),WET=WATER.offset(-2,0,0),CORNER=new calcite.game.BlockPos(47,120,47),DIAGONAL=CORNER.offset(1,0,1),LAVA=new calcite.game.BlockPos(40,140,46);
    private static final List<calcite.game.BlockPos> LINE=List.of(WATER,WATER.offset(-1,0,0),WET,WATER.offset(-3,0,0),WATER.offset(-4,0,0));
    private static final List<calcite.game.BlockPos> POOL=List.of(CORNER,CORNER.offset(1,0,0),CORNER.offset(0,0,1),DIAGONAL);
    private static final List<calcite.game.BlockPos> LAVA_LINE=List.of(LAVA,LAVA.offset(0,0,1),LAVA.offset(0,0,2),LAVA.offset(0,0,3));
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
        for(var channel:List.of(LINE,POOL,LAVA_LINE)){
            var inner=Set.copyOf(channel);
            for(var pos:inner)for(var d:calcite.game.FlowingFluid.Direction.values()){
                var p=d.move(pos);if(!inner.contains(p))blocks.put(p,id("stone"));
            }
            var source=channel.getFirst();blocks.put(source,source.equals(LAVA)?id("lava"):id("water"));
        }
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        for(var at:List.of(AT,B,C,D)){
            var doc=area.get(at).originalDocument();var old=CODEC.read(at,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
            for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),150,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),150,row.priority()));
            if(at.equals(AT)){ft.add(new Saved(1,CORNER,3,0));ft.add(new Saved(2,LAVA,3,0));}else if(at.equals(B))ft.add(new Saved(1,WATER,2,0));
            var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,ft)).children());writes.put(at,doc.withTag(new CompoundTag(fields)));
        }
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
    private static int block(Map<ChunkPos,WorldChunk> worlds,calcite.game.BlockPos pos){return worlds.get(new ChunkPos(pos.x()>>4,pos.z()>>4)).block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed)throws Exception{
        var worlds=new LinkedHashMap<ChunkPos,WorldChunk>();var queues=new LinkedHashMap<ChunkPos,SavedChunkTicks.Queues>();
        for(var at:List.of(AT,B,C,D)){var doc=ChunkNbtDocument.read(raw(root,at));worlds.put(at,SavedChunkFeed.decodeStock(doc,BOUNDS).world());queues.put(at,CODEC.read(at,doc.tag()));
            check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"actual saved column age differs at "+at);}
        var old=queues.get(AT);check(old.blocks().size()==2,"unrelated future blocks lost");for(var tick:old.blocks())check(tick.delay()==150-elapsed,"actual elapsed block delay differs: "+tick);
        var stale=old.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==150-elapsed,"actual elapsed fluid delay differs: "+tick);
        for(int i=0;i<LINE.size();i++)check(block(worlds,LINE.get(i))==(i==0||elapsed>=2+(i-1)*5?state("water",Map.of("level",Integer.toString(i))):0),"cross-column water line differs at "+i+" turn "+elapsed);
        for(int i=0;i<POOL.size();i++){int depth=i==3?2:i==0?0:1;check(block(worlds,POOL.get(i))==(i==0||elapsed>=3+(depth-1)*5?state("water",Map.of("level",Integer.toString(depth))):0),"cross-column corner water differs at "+i+" turn "+elapsed);}
        for(int i=0;i<LAVA_LINE.size();i++)check(block(worlds,LAVA_LINE.get(i))==(i==0||elapsed>=3+(i-1)*30?state("lava",Map.of("level",Integer.toString(i*2))):0),"cross-column lava line differs at "+i+" turn "+elapsed);
        if(elapsed==8){
            var active=queues.get(AT).fluids().stream().filter(t->t.position().y()>=0).toList();
            check(active.equals(List.of(new Saved(2,LAVA.offset(0,0,1),25,0),new Saved(2,LAVA,25,0),new Saved(1,WET,4,0))),"exact primary transferred queues differ: "+active);
            check(queues.get(B).fluids().equals(List.of(new Saved(1,WATER.offset(-1,0,0),4,0),new Saved(1,CORNER.offset(1,0,0),5,0))),"exact east FULL queues differ: "+queues.get(B));
            check(queues.get(C).fluids().equals(List.of(new Saved(1,CORNER.offset(0,0,1),5,0))),"exact south FULL queues differ: "+queues.get(C));
            check(queues.get(D).fluids().equals(List.of(new Saved(1,DIAGONAL,5,0))),"exact diagonal FULL queues differ: "+queues.get(D));
        }
        if(elapsed==96)for(var row:queues.entrySet())check(row.getValue().fluids().stream().noneMatch(t->t.position().y()>=0),"stable cross-column queues did not drain: "+row);
        var rs=entities(root).read(AT).entities();check(rs.size()==2,"actual managed resident roster differs");var dropped=rs.stream().filter(r->ITEM.equals(r.children().get("UUID"))).findFirst().orElseThrow();
        double y=((DoubleTag)((ListTag)dropped.children().get("Pos")).elements().get(1)).value();check(elapsed==0?y==100.25:y>100.25,"actual item did not react to foreign-column water: "+y);
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture);state(root,0);var old=new LinkedHashMap<ChunkPos,byte[]>();for(var at:HALO)old.put(at,raw(root,at));
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);for(int i=0;i<8;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            for(var row:old.entrySet())check(Arrays.equals(row.getValue(),raw(root,row.getKey())),"actual cross-column terrain changed before compound recovery at "+row.getKey());state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    for(var at:List.of(AT,B,C,D))check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c."+at.x()+"."+at.z()+".chunk")),"actual foreign-column terrain absent from joint checkpoint: "+at);
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,8);await(world,handle);for(int i=0;i<88;i++)handle.residentTick();
            }
            state(root,96);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("native water lines and diagonal pool across four physical FULL columns, lava across z edge / actual saved item receives foreign-column water / exact joint journal cut and 96 turns cold drain / unrelated queues retained");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

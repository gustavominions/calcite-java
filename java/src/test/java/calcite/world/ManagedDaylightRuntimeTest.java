package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual native managed daylight block-entity phase, exact local clock
 * independent of root time, direct redstone output and durable native
 * delayed lamp continuation through an interrupted compound journal. */
public final class ManagedDaylightRuntimeTest {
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
    private static final calcite.game.BlockPos DAY=new calcite.game.BlockPos(35,100,40),DAY_LAMP=DAY.offset(1,0,0),INVERTED=new calcite.game.BlockPos(43,100,40),NIGHT_LAMP=INVERTED.offset(1,0,0);
    private static int detector(int power,boolean inverted){return state("daylight_detector",Map.of("power",Integer.toString(power),"inverted",Boolean.toString(inverted)));}
    private static int lamp(boolean on){return state("redstone_lamp",Map.of("lit",Boolean.toString(on)));}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,Map<String,String> properties){var p=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->p.put(k,new StringTag(v)));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));}
    private static void existingFixture(Path dir,Path assets)throws Exception{
        ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",dir.toString()});
    }
    private static void authoredCircuit(Path root)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        // The ordinary editor does not own detector placement. Author a
        // legitimate existing saved row with an actual stock palette and
        // native empty additional data, then use the real physical light/
        // editor owner for current detector strengths and neighboring lamps.
        var middle=area.get(AT);var source=middle.originalDocument();var body=middle.world();
        var rows=new ArrayList<Tag>();for(var pos:List.of(DAY,INVERTED)){
            body.setBlock(pos.x()&15,pos.y(),pos.z()&15,detector(pos.equals(DAY)?1:14,pos.equals(INVERTED)));
            rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:daylight_detector"),"x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z()))));
        }
        source=source.withSection(body.copySectionPalettes(source.section(DAY.y()>>4).orElseThrow(),R.blockStates(),R.biomes()));
        var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
        if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,rows));source=source.withTag(new CompoundTag(authored));
        area.put(AT,SavedChunkFeed.decodeStock(source,BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        blocks.put(DAY,detector(0,false));blocks.put(DAY_LAMP,lamp(false));blocks.put(INVERTED,detector(15,true));blocks.put(NIGHT_LAMP,lamp(true));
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
        check(block(world,DAY)==detector(elapsed<20?0:15,false)&&block(world,INVERTED)==detector(elapsed<20?15:0,true),"native local daylight strength differs at "+elapsed);
        check(block(world,DAY_LAMP)==lamp(elapsed>=20)&&block(world,NIGHT_LAMP)==lamp(elapsed<24),"native real daylight neighbor lamp differs at "+elapsed);
        var be=(ListTag)doc.tag().children().get("block_entities");check(be.elements().size()==2,"actual daylight sidecars missing");
        for(var at:List.of(DAY,INVERTED))check(be.elements().stream().anyMatch(raw->raw instanceof CompoundTag row&&row.children().equals(Map.of("id",new StringTag("minecraft:daylight_detector"),"x",new IntTag(at.x()),"y",new IntTag(at.y()),"z",new IntTag(at.z())))),"exact native detector row changed");
        var remaining=q.blocks().stream().filter(t->t.position().y()>=0).toList();
        if(elapsed==20)check(remaining.equals(List.of(new Saved(id("redstone_lamp"),NIGHT_LAMP,4,0))),"native delayed lamp continuation differs: "+remaining);
        else check(remaining.isEmpty(),"unexpected daylight scheduled row: "+remaining);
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
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);for(int i=0;i<20;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"actual adopted terrain changed before compound recovery");state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().contains("/entities/c."))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,20);await(world,handle);for(int i=0;i<4;i++)handle.residentTick();
            }
            state(root,24);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("actual native managed daylight row phase (local noon root dawn) / normal/inverted 15/0 and actual lit/release lamp / resident item age, unchanged exact sidecars and unrelated queue / compound journal cut at20 + cold delayed callback to24");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

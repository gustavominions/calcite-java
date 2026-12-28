package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual saved stock jukebox clock metadata and native non-audio control.
 * Warm ending loses real weak power, comparator still reads the record, cold
 * expired clock disappears silently and another record advances a visual note.
 * No playback, sound bytes, playlist or recording lookup. */
public final class ManagedJukeboxRuntimeTest {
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
    private static final calcite.game.BlockPos A=new calcite.game.BlockPos(35,100,40),B=new calcite.game.BlockPos(40,100,40),C=new calcite.game.BlockPos(45,100,40),COMP=A.offset(-1,0,0),LAMP=A.offset(1,0,0);
    private static int box(boolean record){return state("jukebox",Map.of("has_record",Boolean.toString(record)));}
    private static int comparator(boolean powered){return state("comparator",Map.of("facing","east","mode","compare","powered",Boolean.toString(powered)));}
    private static int lamp(boolean lit){return state("redstone_lamp",Map.of("lit",Boolean.toString(lit)));}
    private static CompoundTag jukebox(calcite.game.BlockPos p,Long clock){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:jukebox"));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        fields.put("RecordItem",new CompoundTag(Map.of("id",new StringTag("minecraft:music_disc_cat"),"count",new IntTag(1))));
        if(clock!=null)fields.put("ticks_since_song_started",new LongTag(clock));return new CompoundTag(fields);
    }
    private static CompoundTag comp(int output){return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"x",new IntTag(COMP.x()),"y",new IntTag(COMP.y()),"z",new IntTag(COMP.z()),"OutputSignal",new IntTag(output)));}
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
        for(var pos:List.of(A,B,C))body.setBlock(pos.x()&15,pos.y(),pos.z()&15,box(false));
        body.setBlock(COMP.x()&15,COMP.y(),COMP.z()&15,comparator(true));
        source=source.withSection(body.copySectionPalettes(source.section(100>>4).orElseThrow(),R.blockStates(),R.biomes()));
        var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
        if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,List.of(jukebox(A,3718L),jukebox(B,3720L),jukebox(C,0L),comp(0))));
        source=source.withTag(new CompoundTag(authored));area.put(AT,SavedChunkFeed.decodeStock(source,BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var pos:List.of(A,B,C))blocks.put(pos,box(true));blocks.put(COMP,comparator(false));blocks.put(COMP.offset(0,-1,0),id("stone"));blocks.put(LAMP,lamp(true));
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
        for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
        bt.add(new Saved(id("comparator"),COMP,1,0));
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
        for(var pos:List.of(A,B,C))check(block(world,pos)==box(true),"record-bearing stock block changed");
        check(block(world,COMP)==comparator(elapsed>0)&&block(world,LAMP)==lamp(elapsed<7),"actual jukebox comparator / weak power differs at "+elapsed);
        var be=(ListTag)doc.tag().children().get("block_entities");
        check(be.elements().equals(List.of(jukebox(A,elapsed<3?Long.valueOf(3718+elapsed):null),jukebox(B,elapsed==0?3720L:null),jukebox(C,(long)elapsed),comp(elapsed>0?2:0))),"actual stock RecordItem/elapsed row differs at "+elapsed+": "+be);
        var remaining=q.blocks().stream().filter(t->t.position().y()>=0).toList();
        if(elapsed==0)check(remaining.equals(List.of(new Saved(id("comparator"),COMP,1,0))),"initial comparator queue differs");
        else if(elapsed>=3&&elapsed<7)check(remaining.equals(List.of(new Saved(id("redstone_lamp"),LAMP,7-elapsed,0))),"actual warm stop lamp release row differs "+remaining);
        else check(remaining.isEmpty(),"unexpected jukebox scheduled row "+remaining);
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
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);for(int i=0;i<4;i++)handle.residentTick();
            }
            state(root,7);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("actual native managed jukebox clock metadata, one visual note and warm stop control only / cold expired row silent / actual retained comparator signal2 and delayed lamp release / journal cut1 cold stop3 and reopen release7, RecordItems and resident/clock intact");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

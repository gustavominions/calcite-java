package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual native block-entity suction of physical stationary item bodies.
 * One hopper consumes the full stack and removes its actual entity sidecar;
 * another absorbs only two items into a full inventory and keeps the remainder
 * without cooldown. Compound terrain/entity/clock journal survives a cold cut. */
public final class ManagedHopperSuctionRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2),NEXT=new ChunkPos(3,2);
    private static final String NAME="local:adopted",TYPE="minecraft:overworld";
    private static final long SEED=0;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(SEED),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final IntArrayTag COW=new IntArrayTag(new int[]{2,4,6,8}),ITEM=new IntArrayTag(new int[]{2,4,6,9});
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{for(int z=0;z<=4;z++)for(int x=0;x<=5;x++)HALO.add(new ChunkPos(x,z));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path folder(Path root){return root.resolve("dimensions/local/adopted");}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static ItemEntityAnvil entities(Path root){return new ItemEntityAnvil(folder(root).resolve("entities"));}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item(){return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",ITEM,"Pos",vector(40.5,180.25,40.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));}
    private static SavedWorldClocks clocks(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(6000),"rate",new FloatTag(1f)))))));}
    private static final calcite.game.BlockPos A=new calcite.game.BlockPos(40,100,40),B=new calcite.game.BlockPos(48,100,40);
    private static final List<calcite.game.BlockPos> STORES=List.of(A,B);
    private static final IntArrayTag FIRST=new IntArrayTag(new int[]{7,2,8,1}),SECOND=new IntArrayTag(new int[]{7,2,8,2});
    private static int storeState(calcite.game.BlockPos pos,boolean alternate){return state("hopper",Map.of("enabled",Boolean.toString(!alternate),"facing","down"));}
    private static CompoundTag stack(int slot,int count){return new CompoundTag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:stone"),"count",new IntTag(count)));}
    private static CompoundTag expected(calcite.game.BlockPos pos,int elapsed){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:hopper"));fields.put("x",new IntTag(pos.x()));fields.put("y",new IntTag(pos.y()));fields.put("z",new IntTag(pos.z()));
        var items=new ArrayList<Tag>();
        if(pos.equals(B)){for(int i=0;i<5;i++)items.add(stack(i,i==0&&elapsed==0?62:64));}else if(elapsed>0)items.add(stack(0,4));
        fields.put("Items",new ListTag(items.isEmpty()?0:10,items));fields.put("TransferCooldown",new IntTag(pos.equals(A)&&elapsed>0?9-elapsed:0));
        return new CompoundTag(fields);
    }
    private static CompoundTag item(calcite.game.BlockPos pos,int count,IntArrayTag id){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",id,"Pos",vector(pos.x()+.5,pos.y()+1.25,pos.z()+.5),
                "Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(count)))));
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
        // Actual existing saved canonical store rows; B before A in one
        // native row order, and CROSS in the adjacent physical FULL column.
        for(var at:List.of(AT,NEXT)){
            var middle=area.get(at);var source=middle.originalDocument();var body=middle.world();var rows=new ArrayList<Tag>();
            for(var pos:STORES)if(pos.x()>>4==at.x()){
                body.setBlock(pos.x()&15,pos.y(),pos.z()&15,storeState(pos,true));rows.add(expected(pos,0));
            }
            var sections=STORES.stream().filter(pos->pos.x()>>4==at.x()).map(pos->pos.y()>>4).distinct().toList();
            for(int section:sections)source=source.withSection(body.copySectionPalettes(source.section(section).orElseThrow(),R.blockStates(),R.biomes()));
            var authored=new LinkedHashMap<>(source.tag().children());var heights=new LinkedHashMap<String,Tag>();
            if(authored.get("Heightmaps") instanceof CompoundTag old)heights.putAll(old.children());
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))heights.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
            authored.put("Heightmaps",new CompoundTag(heights));authored.put("block_entities",new ListTag(10,rows));source=source.withTag(new CompoundTag(authored));area.put(at,SavedChunkFeed.decodeStock(source,BOUNDS));
        }
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<calcite.game.BlockPos,Integer>();
        for(var pos:STORES)blocks.put(pos,storeState(pos,false));
        for(var row:blocks.entrySet()){
            var pos=row.getKey();var edit=LiveChunkEditor.replace(area,new BlockPos(pos.x(),pos.y(),pos.z()),row.getValue(),true).orElseThrow();
            for(var change:edit.changes()){area.put(change.position(),SavedChunkFeed.decodeStock(change.document(),BOUNDS));writes.put(change.position(),change.document());}
        }
        for(var at:List.of(AT,NEXT)){
            var doc=area.get(at).originalDocument();var old=CODEC.read(at,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
            for(var row:old.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));for(var row:old.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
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
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));
        var generation=StockWorldGeneration.open(StockWorldInitializer.settings(0,true,false),TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var at:HALO)if(!file.hasChunk(at)){
                var cohort=generation.begin(at);while(cohort.advance()){}
                var actual=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
                check(actual.entities().isEmpty()&&actual.pois().isEmpty()&&!SavedPostProcessing.hasMarks(actual.document())&&!SavedPendingBlockEntity.waiting(actual.document()),"additional FULL not settled");
                var fields=new LinkedHashMap<>(actual.document().tag().children());fields.put("LastUpdate",new LongTag(100));var doc=actual.document().withTag(new CompoundTag(fields));
                file.writePreflightCompressed(at,AnvilCompression.DEFLATE.compress(doc.bytes()),AnvilCompression.DEFLATE,1);
            }
            file.force();
        }
        authoredCircuit(root);
        entities(root).initializeIfAbsent(AT,List.of(item(A,4,FIRST)),1,()->{});
        entities(root).initializeIfAbsent(NEXT,List.of(item(B,5,SECOND)),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static int block(WorldChunk world,calcite.game.BlockPos pos){return world.block(pos.x()&15,pos.y(),pos.z()&15);}
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var q=CODEC.read(AT,doc.tag());var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        var ordinary=q.blocks().stream().filter(r->r.position().y()<0).toList();check(ordinary.size()==2,"unrelated future blocks lost");for(var tick:ordinary)check(tick.delay()==90-elapsed,"elapsed block delay differs: "+tick);
        var stale=q.fluids().stream().filter(r->r.position().y()<0).toList();check(stale.size()==2,"unrelated future fluids lost");for(var tick:stale)check(tick.delay()==90-elapsed,"elapsed fluid delay differs: "+tick);
        for(var at:List.of(AT,NEXT)){
            var physical=ChunkNbtDocument.read(raw(root,at));var body=SavedChunkFeed.decodeStock(physical,BOUNDS).world();
            var be=(ListTag)physical.tag().children().get("block_entities");
            for(var pos:STORES)if(pos.x()>>4==at.x()){
                var row=(CompoundTag)be.elements().stream().filter(t->t instanceof CompoundTag c&&new IntTag(pos.x()).equals(c.children().get("x"))&&new IntTag(pos.y()).equals(c.children().get("y"))).findFirst().orElseThrow();
                check(ManagedHopperContainer.canonical(row)&&row.equals(expected(pos,elapsed)),"actual native hopper row differs "+pos+"/"+elapsed+": "+row);
                check(block(body,pos)==storeState(pos,false),"unexpected store state change");
            }
            check(physical.tag().children().get("LastUpdate").equals(new LongTag(at.equals(NEXT)&&elapsed>1?101:100+elapsed)),"actual saved age differs");
            var saved=entities(root).read(at);
            if(at.equals(AT)&&elapsed>0)check(saved.entities().isEmpty()&&saved.digest().isEmpty(),"full suction did not physically retire sole item sidecar");
            else{
                check(saved.entities().size()==1,"wrong actual suction source roster");
                var row=saved.entities().getFirst();var pos=at.equals(AT)?A:B;
                check(row.children().get("UUID").equals(at.equals(AT)?FIRST:SECOND)&&row.children().get("Pos").equals(vector(pos.x()+.5,pos.y()+1.25,pos.z()+.5))&&
                        ((ShortTag)row.children().get("Age")).value()==elapsed&&((CompoundTag)row.children().get("Item")).children().get("count").equals(new IntTag(at.equals(AT)?4:elapsed==0?5:3)),
                        "actual stationary remainder differs: "+row);
            }
        }
        check(q.blocks().size()==2&&q.fluids().size()==2,"synthetic hopper ticks or unrelated queue changes");
        var wanted=clocks();for(int i=0;i<elapsed;i++)wanted=wanted.tick(true,true);check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(wanted.clocks()),"actual local clock differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        if(args.length==2&&args[0].equals("prepare")){existingFixture(Path.of(args[1]),assets);return;}
        Path tmp=Files.createTempDirectory("adopted-overworld"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)existingFixture(fixture,assets);
            setup(root,assets,fixture);state(root,0);byte[] old=raw(root,AT),oldNext=raw(root,NEXT);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT,NEXT));var world=world(save,assets);var handle=world.openManaged(lease)){
                check(lease.adoptedOverworld(),"existing physical terrain not adopted");await(world,handle);handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled adopted queue/entity/clock cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled adopted")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT))&&Arrays.equals(oldNext,raw(root,NEXT)),"actual adopted terrain changed before compound recovery");state(root,0);
            int batches=0;for(var raw:OfflineWorldRecovery.journals(journal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.2.2.chunk"))){batches++;
                    check(batch.records().stream().anyMatch(r->r.key().endsWith("/region/c.3.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.2.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.3.2.chunk"))&&batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"actual adopted joint checkpoint incomplete");}
            }
            check(batches==1,"actual adopted durable batch absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT,NEXT));var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,1);await(world,handle);for(int i=0;i<2;i++)handle.residentTick();
            }
            state(root,3);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("actual native managed hopper stationary body suction / full 4 removes physical sidecar and cooldown8; partial 2/5 preserves 3 with cooldown0 / two FULL+two entity slots and clock compound cut1 cold continuation3, no synthetic queues");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

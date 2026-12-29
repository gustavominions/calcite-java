package calcite.world;

import calcite.runtime.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** The real private saved button callback, both attached neighbor waves,
 * exact sound/seed and source-less post in the physical empty-listener halo.
 * No player interaction, arrows or arbitrary pressure-plate ownership. */
public final class ManagedButtonRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String NAME="local:button",TYPE="minecraft:overworld";
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(0),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{for(int z=0;z<=4;z++)for(int x=0;x<=4;x++)HALO.add(new ChunkPos(x,z));}
    private record Button(String name,String face,String facing,BlockPos pos,BlockPos support,BlockPos lamp,int release,boolean initiallyPowered){}
    private static final List<Button> CIRCUIT=List.of(
            new Button("stone_button","floor","north",new BlockPos(35,8,35),new BlockPos(35,7,35),new BlockPos(36,8,35),1,true),
            new Button("polished_blackstone_button","wall","east",new BlockPos(44,8,35),new BlockPos(43,8,35),new BlockPos(42,8,35),2,true),
            new Button("stone_button","ceiling","south",new BlockPos(35,8,44),new BlockPos(35,9,44),new BlockPos(35,10,44),7,true),
            new Button("polished_blackstone_button","floor","west",new BlockPos(44,8,44),new BlockPos(44,7,44),new BlockPos(45,8,44),3,false));
    private static final IntArrayTag COW=new IntArrayTag(new int[]{2,4,6,8});
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path folder(Path root){return root.resolve("dimensions/local/button");}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(){return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",COW,"Pos",vector(40,200,40),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),"Invulnerable",new ByteTag((byte)1),"Health",new FloatTag(10),"Age",new IntTag(0)));}
    private static int id(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,Map<String,String> properties){var p=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->p.put(k,new StringTag(v)));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));}
    private static int button(Button b,boolean on){return state(b.name,Map.of("face",b.face,"facing",b.facing,"powered",Boolean.toString(on)));}
    private static int lamp(boolean on){return state("redstone_lamp",Map.of("lit",Boolean.toString(on)));}
    private static byte[] raw(Path root,ChunkPos at)throws Exception{try(var file=AnvilRegionFile.openReadOnly(folder(root).resolve("region"),0,0)){return file.read(at).orElseThrow();}}
    private static SavedWorldClocks clocks(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(600),"rate",new FloatTag(1.5f)))))));}
    private static void setup(Path root,Path assets,Path fixture,List<Button> buttons)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        Files.copy(fixture.resolve("r.0.0.mca"),folder(root).resolve("region/r.0.0.mca"));
        new ItemEntityAnvil(folder(root).resolve("entities")).initializeIfAbsent(AT,List.of(cow()),1,()->{});
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",clocks().pack(),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();
        for(var b:buttons){blocks.put(b.support,id("stone"));blocks.put(b.pos,button(b,b.initiallyPowered));blocks.put(b.lamp,lamp(b.initiallyPowered));}
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var sources=new LinkedHashSet<ChunkPos>();sources.add(AT);for(var b:buttons)sources.add(new ChunkPos(b.pos.x()>>4,b.pos.z()>>4));
        for(var at:sources){
            var doc=area.get(at).originalDocument();var q=CODEC.read(at,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
            for(var row:q.blocks())bt.add(new Saved(row.kind(),row.position(),90,row.priority()));
            for(var row:q.fluids())ft.add(new Saved(row.kind(),row.position(),90,row.priority()));
            for(var b:buttons)if((b.pos.x()>>4)==at.x()&&(b.pos.z()>>4)==at.z())bt.add(new Saved(id(b.name),new calcite.game.BlockPos(b.pos.x(),b.pos.y(),b.pos.z()),b.release,0));
            var next=new LinkedHashMap<>(doc.tag().children());next.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,ft)).children());writes.put(at,doc.withTag(new CompoundTag(next)));
        }
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,CODEC,unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless h)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);while(!h.ready()){check(System.nanoTime()-deadline<0,"private FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static void state(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);var world=loaded.world();var q=CODEC.read(AT,doc.tag());
        var expected=new HashSet<Saved>();
        for(var b:CIRCUIT){
            boolean powered=b.initiallyPowered&&elapsed<b.release,lit=b.initiallyPowered&&elapsed<b.release+4;
            check(world.block(b.pos.x()&15,b.pos.y(),b.pos.z()&15)==button(b,powered),"actual native button state "+b+" at "+elapsed);
            check(world.block(b.lamp.x()&15,b.lamp.y(),b.lamp.z()&15)==lamp(lit),"actual attached lamp state "+b+" at "+elapsed);
            var light=loaded.block().get((b.lamp.y()>>4)-(BOUNDS.minY()>>4)+1);
            var source=light==null?0:light.get(b.lamp.x()&15,b.lamp.y()&15,b.lamp.z()&15);
            if(lit)check(source==15,"lit receiver has no physical emission");
            if(elapsed>=11)check(source==0,"retired receiver retained light");
            if(elapsed<b.release)expected.add(new Saved(id(b.name),new calcite.game.BlockPos(b.pos.x(),b.pos.y(),b.pos.z()),b.release-elapsed,0));
            else if(lit)expected.add(new Saved(id("redstone_lamp"),new calcite.game.BlockPos(b.lamp.x(),b.lamp.y(),b.lamp.z()),b.release+4-elapsed,0));
        }
        check(new HashSet<>(q.blocks().stream().filter(r->r.position().y()>=0).toList()).equals(expected),"wrong exact saved button/lamp queue at "+elapsed+": "+q.blocks());
        check(q.blocks().stream().filter(r->r.position().y()<0).count()==2&&q.blocks().stream().filter(r->r.position().y()<0).allMatch(r->r.delay()==90-elapsed)&&
                q.fluids().size()==2&&q.fluids().stream().allMatch(r->r.delay()==90-elapsed),"unrelated future rows lost");
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"native terrain age differs");
        var rows=new ItemEntityAnvil(folder(root).resolve("entities")).read(AT).entities();
        check(rows.size()==1&&COW.equals(rows.getFirst().children().get("UUID")),"actual resident changed identity");
        var want=clocks();for(int i=0;i<elapsed;i++)want=want.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(want.clocks()),"actual own clock differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-button"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");
            if(args.length==0)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
            setup(root,assets,fixture,CIRCUIT);state(root,0);byte[] old=raw(root,AT);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                await(world,h);for(int i=0;i<3;i++)h.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled managed button cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled managed button")||failure.toString().contains("retained"),failure.toString());}
            check(Arrays.equals(old,raw(root,AT)),"native button changed physical file before journal recovery");state(root,0);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                state(root,3);await(world,h);for(int i=0;i<9;i++)h.residentTick();
            }
            state(root,12);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            // A ready FULL halo is not authority to dispatch past the
            // block-ticking boundary. Prove refusal before the actual turn.
            Path edgeRoot=tmp.resolve("edge-world"),edgeJournal=tmp.resolve("edge-journal");
            var edge=new Button("stone_button","floor","north",new BlockPos(50,8,35),new BlockPos(50,7,35),new BlockPos(51,8,35),1,true);
            setup(edgeRoot,assets,fixture,List.of(edge));var edgeAt=new ChunkPos(3,2);byte[] edgeTerrain=raw(edgeRoot,edgeAt),edgeClock=Files.readAllBytes(clock(edgeRoot));
            try(var save=SavedWorldStart.open(edgeRoot);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,edgeJournal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                await(world,h);try{h.residentTick();throw new AssertionError("button post escaped block-ticking dispatch radius");}
                catch(IOException refused){check(refused.getMessage().contains("unsupported due block/fluid"),refused.toString());}
                check(h.localState().clock().totalTicks()==600,"refused button advanced actual local time");
            }
            check(Arrays.equals(edgeTerrain,raw(edgeRoot,edgeAt))&&Arrays.equals(edgeClock,Files.readAllBytes(clock(edgeRoot))),"refused button changed physical source");
            System.out.println("private native stone/polished blackstone floor/wall/ceiling releases and stale unpowered row; attached support lamp, exact sound and source-less post; 12 real turns, actual light, cold compound cut and queues; incomplete dispatch refused before turn");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

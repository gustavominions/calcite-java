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
    private record Driver(String name,BlockPos pos,int start,int due){}
    private record Receiver(String name,BlockPos pos,boolean initialOpen,boolean initialPower,int openAt,int closeAt){}
    private static final List<Driver> DRIVERS=List.of(
            new Driver("stone_button",new BlockPos(35,8,35),state("stone_button",Map.of("face","floor","facing","north","powered","true")),1),
            new Driver("target",new BlockPos(44,8,35),state("target",Map.of("power","15")),2),
            new Driver("observer",new BlockPos(35,8,44),state("observer",Map.of("facing","west","powered","false")),3),
            new Driver("observer",new BlockPos(44,8,44),state("observer",Map.of("facing","west","powered","false")),4));
    private static final List<Receiver> RECEIVERS=List.of(
            new Receiver("oak_fence_gate",new BlockPos(36,8,35),true,true,-1,1),
            new Receiver("iron_trapdoor",new BlockPos(45,8,35),true,true,-1,2),
            new Receiver("oak_trapdoor",new BlockPos(43,8,35),false,true,-1,2), // already manually closed: silent power edge
            new Receiver("bamboo_trapdoor",new BlockPos(36,8,44),false,false,3,5),
            new Receiver("cherry_fence_gate",new BlockPos(45,8,44),false,false,4,6));
    private static final List<Receiver> DOORS=List.of(
            new Receiver("iron_door",new BlockPos(36,8,35),true,true,-1,1),
            new Receiver("waxed_oxidized_copper_door",new BlockPos(45,7,35),true,true,-1,2),
            new Receiver("oak_door",new BlockPos(43,8,35),false,true,-1,2), // unchanged open bit: both halves, no feedback
            new Receiver("bamboo_door",new BlockPos(36,7,44),false,false,3,5),
            new Receiver("cherry_door",new BlockPos(45,8,44),false,false,4,6));
    private static boolean paired(Receiver r){return r.name.endsWith("_door");}
    private static int door(Receiver r,boolean open,boolean powered,String half){
        return state(r.name,Map.of("facing","east","half",half,"hinge","right","open",Boolean.toString(open),"powered",Boolean.toString(powered)));
    }
    private static int receiver(Receiver r,boolean open,boolean powered){
        if(paired(r))return door(r,open,powered,"lower");
        var facts=new LinkedHashMap<String,String>();facts.put("facing","north");facts.put("open",Boolean.toString(open));facts.put("powered",Boolean.toString(powered));
        if(r.name.endsWith("_trapdoor")){facts.put("half","bottom");facts.put("waterlogged","false");}else facts.put("in_wall","false");
        return state(r.name,facts);
    }
    private static void authorReceivers(Path root,List<Receiver> receivers,boolean invalid)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();
        for(var d:DRIVERS){blocks.put(new BlockPos(d.pos.x(),d.pos.y()-1,d.pos.z()),id("stone"));blocks.put(d.pos,d.start);}
        for(var r:receivers){
            blocks.put(new BlockPos(r.pos.x(),r.pos.y()-1,r.pos.z()),id("stone"));blocks.put(r.pos,receiver(r,r.initialOpen,r.initialPower));
            if(paired(r))blocks.put(new BlockPos(r.pos.x(),r.pos.y()+1,r.pos.z()),door(r,r.initialOpen,r.initialPower,"upper"));
        }
        if(invalid&&paired(receivers.getFirst())){
            var first=receivers.getFirst();blocks.put(new BlockPos(first.pos.x(),first.pos.y()+1,first.pos.z()),
                    door(first,!first.initialOpen,first.initialPower,"upper"));
        }else if(invalid)blocks.put(receivers.getFirst().pos,state("oak_trapdoor",Map.of("facing","north","half","bottom","open","true","powered","true","waterlogged","true")));
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>(old.blocks());
        for(var d:DRIVERS)bt.add(new Saved(id(d.name),new calcite.game.BlockPos(d.pos.x(),d.pos.y(),d.pos.z()),d.due,0));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,old.fluids())).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static void receiverState(Path root,List<Receiver> receivers,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var world=SavedChunkFeed.decodeStock(doc,BOUNDS).world();var q=CODEC.read(AT,doc.tag());
        for(var r:receivers){
            boolean open=r.openAt<0?r.initialOpen&&elapsed<r.closeAt:elapsed>=r.openAt&&elapsed<r.closeAt;
            boolean power=r.openAt<0?r.initialPower&&elapsed<r.closeAt:open;
            int actual=world.block(r.pos.x()&15,r.pos.y(),r.pos.z()&15);
            if(paired(r))check(world.block(r.pos.x()&15,r.pos.y()+1,r.pos.z()&15)==door(r,open,power,"upper"),"actual paired upper differs at "+elapsed+": "+r);
            check(actual==receiver(r,open,power),"actual powered receiver differs at "+elapsed+": "+r+" got "+actual);
        }
        var expected=new HashSet<Saved>();
        for(var d:DRIVERS){
            int delay=elapsed<d.due?d.due-elapsed:d.name.equals("observer")&&elapsed<d.due+2?d.due+2-elapsed:0;
            if(delay>0)expected.add(new Saved(id(d.name),new calcite.game.BlockPos(d.pos.x(),d.pos.y(),d.pos.z()),delay,0));
        }
        check(new HashSet<>(q.blocks().stream().filter(t->t.position().y()>=0).toList()).equals(expected),"wrong receiver continuation "+q.blocks());
        check(q.blocks().stream().filter(t->t.position().y()<0).count()==2&&q.blocks().stream().filter(t->t.position().y()<0).allMatch(t->t.delay()==90-elapsed)&&
                q.fluids().size()==2&&q.fluids().stream().allMatch(t->t.delay()==90-elapsed)&&doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),
                "unrelated native queue/terrain age differs");
        var want=clocks();for(int i=0;i<elapsed;i++)want=want.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(want.clocks())&&
                COW.equals(new ItemEntityAnvil(folder(root).resolve("entities")).read(AT).entities().getFirst().children().get("UUID")),"actual clock/resident differs");
    }
    private static void receivers(Path root,Path assets,Path fixture,Path journal,List<Receiver> receivers)throws Exception{
        setup(root,assets,fixture,List.of());authorReceivers(root,receivers,false);receiverState(root,receivers,0);byte[] old=raw(root,AT);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);for(int i=0;i<4;i++)h.residentTick();
            lease.residentWitness(()->{throw new IOException("controlled dry receiver cut");});
        }catch(IOException failure){check(failure.toString().contains("controlled dry receiver")||failure.toString().contains("retained"),failure.toString());}
        check(Arrays.equals(old,raw(root,AT)),"receiver changed physical file before journal recovery");receiverState(root,receivers,0);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            receiverState(root,receivers,4);await(world,h);for(int i=0;i<4;i++)h.residentTick();
        }
        receiverState(root,receivers,8);
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
        Path wetRoot=root.resolveSibling("wet-receiver"),wetJournal=journal.resolveSibling("wet-journal");
        setup(wetRoot,assets,fixture,List.of());authorReceivers(wetRoot,receivers,true);byte[] wetTerrain=raw(wetRoot,AT),wetClock=Files.readAllBytes(clock(wetRoot));
        try(var save=SavedWorldStart.open(wetRoot);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,wetJournal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);try{h.residentTick();throw new AssertionError("invalid receiver widened managed scope");}
            catch(IOException refused){check(refused.getMessage().contains("unsupported due block/fluid"),refused.toString());}
            check(h.localState().clock().totalTicks()==600,"refused wet receiver advanced time");
        }
        check(Arrays.equals(wetTerrain,raw(wetRoot,AT))&&Arrays.equals(wetClock,Files.readAllBytes(clock(wetRoot))),"waterlogged receiver changed before refusal");
        if(paired(receivers.getFirst()))System.out.println("actual intact stock doors, lower/upper power edges, iron and waxed copper close, already closed oak silent, bamboo/cherry open and cold close; 5 pairs, 8 turns with durable journal interruption, exact old-state feedback, two ordered block updates and physical clock/entity/queues; inconsistent halves refused before turn");
        else System.out.println("actual dry stock trapdoor/fence gate powered receiver transitions: stone button nested close, iron close + silent oak, bamboo/cherry observer open/cold close; exact source-less state ordering, level pitch and shared native sound seeds; 8 actual turns and compound physical recovery; waterlogged receiver refused before turn");
    }
    private static final String[] PLATES={"stone","polished_blackstone","oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar","light_weighted","heavy_weighted"};
    private static BlockPos platePos(int i){return new BlockPos(34+2*(i%5),8,34+2*(i/5));}
    private static String plateName(int i){return PLATES[i]+"_pressure_plate";}
    private static int plateState(int i,int power){return i>=15?state(plateName(i),Map.of("power",Integer.toString(power))):state(plateName(i),Map.of("powered",Boolean.toString(power>0)));}
    private static CompoundTag plateBody(int n,int slot,String kind,int age){
        var p=platePos(slot);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+kind));f.put("UUID",new IntArrayTag(new int[]{2,4,6,n}));
        f.put("Pos",vector(p.x()+.5,p.y()+.0625,p.z()+.5));f.put("Motion",vector(0,0,0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(kind.equals("cow")){
            f.put("NoAI",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("PersistenceRequired",new ByteTag((byte)1));
        }else if(kind.equals("item")){
            f.put("Age",new ShortTag((short)age));f.put("Health",new ShortTag((short)5));f.put("PickupDelay",new ShortTag((short)0));
            f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(1))));
        }else{
            f.put("Age",new ShortTag((short)age));f.put("Value",new ShortTag((short)5));f.put("Count",new IntTag(1));f.put("Health",new ShortTag((short)5));
        }
        return new CompoundTag(f);
    }
    private static void authorPlates(Path root,boolean invalidSupport)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();
        for(int i=0;i<PLATES.length;i++){
            var p=platePos(i);if(!invalidSupport||i!=0)blocks.put(new BlockPos(p.x(),p.y()-1,p.z()),id("stone"));blocks.put(p,plateState(i,i==3?0:15));
        }
        var lamp=platePos(2);blocks.put(new BlockPos(lamp.x(),lamp.y()-2,lamp.z()),lamp(true)); // support strong power
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>(old.blocks());
        for(int i=0;i<PLATES.length;i++){var p=platePos(i);bt.add(new Saved(id(plateName(i)),new calcite.game.BlockPos(p.x(),p.y(),p.z()),1,0));}
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,old.fluids())).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
        var storage=new ItemEntityAnvil(folder(root).resolve("entities"));
        var rows=List.of(plateBody(8,0,"cow",0),plateBody(9,1,"item",0),plateBody(10,2,"item",5998),
                plateBody(11,15,"cow",0),plateBody(12,15,"item",5998),plateBody(13,15,"experience_orb",0),plateBody(14,16,"experience_orb",0));
        storage.write(Map.of(AT,storage.read(AT)),Map.of(AT,rows),1,()->{});
    }
    private static void plateState(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);var world=loaded.world();var q=CODEC.read(AT,doc.tag());
        var expected=new HashSet<Saved>();
        for(int i=0;i<PLATES.length;i++){
            var p=platePos(i);int power=elapsed==0?(i==3?0:15):switch(i){case 0->15;case 2->elapsed<21?15:0;case 15->elapsed<11?3:2;case 16->1;default->0;};
            int actual=world.block(p.x()&15,p.y(),p.z()&15);
            check(actual==plateState(i,power),"physical plate "+i+" at "+elapsed+": "+R.commandText(actual)+" expected "+power);
            int period=i>=15?10:20;
            int delay=elapsed==0?1:power>0?period-(elapsed-1)%period:0;
            if(delay>0)expected.add(new Saved(id(plateName(i)),new calcite.game.BlockPos(p.x(),p.y(),p.z()),delay,0));
        }
        var lamp=platePos(2);
        if(elapsed>=21&&elapsed<25)expected.add(new Saved(id("redstone_lamp"),new calcite.game.BlockPos(lamp.x(),lamp.y()-2,lamp.z()),25-elapsed,0));
        check(world.block(lamp.x()&15,lamp.y()-2,lamp.z()&15)==lamp(elapsed<25),"physical attached-support lamp "+elapsed);
        check(new HashSet<>(q.blocks().stream().filter(t->t.position().y()>=0).toList()).equals(expected),"wrong plate continuation "+q.blocks()+" expected "+expected);
        check(q.blocks().stream().filter(t->t.position().y()<0).count()==2&&q.blocks().stream().filter(t->t.position().y()<0).allMatch(t->t.delay()==90-elapsed)&&
                q.fluids().size()==2&&q.fluids().stream().allMatch(t->t.delay()==90-elapsed)&&doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"unrelated rows changed");
        var want=clocks();for(int i=0;i<elapsed;i++)want=want.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(want.clocks()),"private clock changed");
        var rows=new ItemEntityAnvil(folder(root).resolve("entities")).read(AT).entities();
        check(rows.size()==(elapsed<2?7:5),"unexpected actual resident roster at "+elapsed+" "+rows);
        var ids=new HashSet<Tag>();for(var row:rows)ids.add(row.children().get("UUID"));
        check(ids.contains(new IntArrayTag(new int[]{2,4,6,8}))&&ids.contains(new IntArrayTag(new int[]{2,4,6,13}))&&ids.contains(new IntArrayTag(new int[]{2,4,6,14})),"live resident identity changed");
    }
    private static void plates(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture,List.of());authorPlates(root,false);plateState(root,0);byte[] old=raw(root,AT);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);for(int i=0;i<11;i++)h.residentTick();
            lease.residentWitness(()->{throw new IOException("controlled plate cut");});
        }catch(IOException failure){check(failure.toString().contains("controlled plate")||failure.toString().contains("retained"),failure.toString());}
        check(Arrays.equals(old,raw(root,AT)),"managed pressure plate changed physical file before journal recovery");plateState(root,0);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            plateState(root,11);await(world,h);for(int i=11;i<25;i++)h.residentTick();
        }
        plateState(root,25);
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
        Path bad=root.resolveSibling("bad-support"),badJournal=journal.resolveSibling("bad-journal");
        setup(bad,assets,fixture,List.of());authorPlates(bad,true);
        byte[] terrain=raw(bad,AT),clock=Files.readAllBytes(clock(bad));
        var storage=new ItemEntityAnvil(folder(bad).resolve("entities"));var bodies=storage.read(AT).digest();
        try(var save=SavedWorldStart.open(bad);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,badJournal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);
            try{h.residentTick();throw new AssertionError("unsupported plate support advanced");}
            catch(IOException refused){check(refused.getMessage().contains("unsupported due block/fluid"),refused.toString());}
            check(h.localState().clock().totalTicks()==600,"refused plate advanced time");
        }
        check(Arrays.equals(terrain,raw(bad,AT))&&Arrays.equals(clock,Files.readAllBytes(clock(bad)))&&storage.read(AT).digest().equals(bodies),"refused plate changed physical sources");
        System.out.println("17 stock saved plate families, physical cow/loose-item/orb count, living-only and weighted strength, expiry->release, attached support lamp, native 10/20 continuation, old terrain before compound cut; 25 turns and physical cold recovery; invalid support refused before turn");
    }
    private static final String[] BULBS={"copper_bulb","exposed_copper_bulb","weathered_copper_bulb","oxidized_copper_bulb",
            "waxed_copper_bulb","waxed_exposed_copper_bulb","waxed_weathered_copper_bulb","waxed_oxidized_copper_bulb"};
    private static final LightStates BULB_LIGHT=LightStates.vanilla26_4_1();
    private static BlockPos bulbPos(int i){return new BlockPos(40,8+i*18,40);}
    private static int bulbState(int i,boolean lit,boolean on){return state(BULBS[i],Map.of("lit",Boolean.toString(lit),"powered",Boolean.toString(on)));}
    private static int pulse(boolean east,boolean on){return state("observer",Map.of("facing",east?"east":"west","powered",Boolean.toString(on)));}
    private static void authorBulbs(Path root)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();var drivers=new ArrayList<Saved>();
        for(int i=0;i<BULBS.length;i++){
            var p=bulbPos(i);blocks.put(p,bulbState(i,(i&1)!=0,false));
            for(boolean east:List.of(false,true)){
                var source=new BlockPos(p.x()+(east?1:-1),p.y(),p.z());blocks.put(source,pulse(east,false));
                drivers.add(new Saved(id("observer"),new calcite.game.BlockPos(source.x(),source.y(),source.z()),east?5:1,0));
            }
        }
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>(old.blocks());bt.addAll(drivers);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,old.fluids())).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static void bulbState(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);var world=loaded.world();var q=CODEC.read(AT,doc.tag());
        var expected=new HashSet<Saved>();
        for(int i=0;i<BULBS.length;i++){
            var p=bulbPos(i);boolean lit=((i&1)!=0)^(elapsed>=1&&elapsed<5);boolean powered=elapsed>=1&&elapsed<3||elapsed>=5&&elapsed<7;
            int actual=world.block(p.x()&15,p.y(),p.z()&15),wanted=bulbState(i,lit,powered);
            check(actual==wanted,"physical copper bulb "+i+" "+elapsed+" actual "+R.commandText(actual)+" expected "+R.commandText(wanted));
            var light=loaded.block().get((p.y()>>4)-(BOUNDS.minY()>>4)+1);int emission=light==null?0:light.get(p.x()&15,p.y()&15,p.z()&15);
            check(emission==BULB_LIGHT.emission(wanted),"physical copper bulb emission "+i+" "+elapsed+" "+emission);
            for(boolean east:List.of(false,true)){
                int due=east?5:1;var source=new BlockPos(p.x()+(east?1:-1),p.y(),p.z());
                boolean pulsed=elapsed>=due&&elapsed<due+2;
                check(world.block(source.x()&15,source.y(),source.z()&15)==pulse(east,pulsed),"actual pulse "+i+" "+elapsed+" "+east);
                int delay=elapsed<due?due-elapsed:pulsed?due+2-elapsed:0;
                if(delay>0)expected.add(new Saved(id("observer"),new calcite.game.BlockPos(source.x(),source.y(),source.z()),delay,0));
            }
        }
        check(new HashSet<>(q.blocks().stream().filter(t->t.position().y()>=0).toList()).equals(expected),"wrong bulb continuation "+q.blocks());
        check(q.blocks().stream().filter(t->t.position().y()<0).count()==2&&q.blocks().stream().filter(t->t.position().y()<0).allMatch(t->t.delay()==90-elapsed)&&
                q.fluids().size()==2&&q.fluids().stream().allMatch(t->t.delay()==90-elapsed)&&doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"unrelated rows changed");
        var want=clocks();for(int i=0;i<elapsed;i++)want=want.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(want.clocks())&&
                COW.equals(new ItemEntityAnvil(folder(root).resolve("entities")).read(AT).entities().getFirst().children().get("UUID")),"actual clock/resident changed");
    }
    private static void bulbs(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture,List.of());authorBulbs(root);bulbState(root,0);byte[] old=raw(root,AT);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);h.residentTick();h.residentTick();
            lease.residentWitness(()->{throw new IOException("controlled copper bulb cut");});
        }catch(IOException failure){check(failure.toString().contains("controlled copper bulb")||failure.toString().contains("retained"),failure.toString());}
        check(Arrays.equals(old,raw(root,AT)),"managed copper bulb changed physical file before journal recovery");bulbState(root,0);
        for(int checkpoint:List.of(4,6,8)){
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                bulbState(root,checkpoint-2);await(world,h);h.residentTick();h.residentTick();
            }
            bulbState(root,checkpoint);
        }
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
        System.out.println("eight copper bulb stock kinds, actual 16 rising and 16 falling edges from 16 saved observer drivers; native on/off packet ordering, constant pitch, silent falls, all physical emissions, compound cut and 3 cold readmissions across 8 turns");
    }
    private record Wire(BlockPos pos,String north,String east,String south,String west){}
    private record TorchCircuit(String name,BlockPos torch,BlockPos support,BlockPos repeater,List<Wire> wires){}
    private static final List<TorchCircuit> TORCHES=List.of(
        new TorchCircuit("redstone_wall_torch",new BlockPos(41,30,40),new BlockPos(40,30,40),new BlockPos(40,30,41),List.of(
                new Wire(new BlockPos(41,30,41),"side","none","side","none"),
                new Wire(new BlockPos(41,30,42),"side","none","none","side"),
                new Wire(new BlockPos(40,30,42),"side","side","none","none"))));
    private static final TorchCircuit STEPPED_FLOOR=new TorchCircuit("redstone_torch",new BlockPos(40,8,40),new BlockPos(40,7,40),new BlockPos(40,7,41),List.of(
                new Wire(new BlockPos(41,8,40),"none","none","side","side"),
                new Wire(new BlockPos(41,8,41),"side","none","side","none"),
                new Wire(new BlockPos(41,8,42),"side","none","none","side"),
                new Wire(new BlockPos(40,7,42),"side","up","none","none")));
    private static final Button FLOOR_DRIVER=new Button("stone_button","wall","west",new BlockPos(39,7,40),new BlockPos(40,7,40),new BlockPos(40,8,40),5,true);
    private static final BlockPos FLOOR_TORCH=new BlockPos(40,8,40);
    private static int torchState(TorchCircuit c,boolean lit){
        return c.name.equals("redstone_torch")?state(c.name,Map.of("lit",Boolean.toString(lit))):state(c.name,Map.of("lit",Boolean.toString(lit),"facing","east"));
    }
    private static int repeaterState(boolean powered){return state("repeater",Map.of("powered",Boolean.toString(powered),"locked","false","delay","1","facing","south"));}
    private static int wireState(Wire w,int power){return state("redstone_wire",Map.of("power",Integer.toString(power),"north",w.north,"east",w.east,"south",w.south,"west",w.west));}
    private static void authorTorches(Path root,boolean vertical)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();var drivers=new ArrayList<Saved>();
        if(!vertical){
        blocks.put(FLOOR_DRIVER.support,id("stone"));blocks.put(FLOOR_DRIVER.pos,button(FLOOR_DRIVER,true));
        blocks.put(FLOOR_TORCH,state("redstone_torch",Map.of("lit","true")));
        drivers.add(new Saved(id("redstone_torch"),new calcite.game.BlockPos(FLOOR_TORCH.x(),FLOOR_TORCH.y(),FLOOR_TORCH.z()),1,0));
        drivers.add(new Saved(id("stone_button"),new calcite.game.BlockPos(FLOOR_DRIVER.pos.x(),FLOOR_DRIVER.pos.y(),FLOOR_DRIVER.pos.z()),5,0));
        }
        var circuits=new ArrayList<>(TORCHES);if(vertical)circuits.add(STEPPED_FLOOR);
        for(var c:circuits){
            blocks.put(c.support,id("stone"));blocks.put(c.torch,torchState(c,true));
            blocks.put(new BlockPos(c.repeater.x(),c.repeater.y()-1,c.repeater.z()),id("stone"));blocks.put(c.repeater,repeaterState(true));
            for(int i=0;i<c.wires.size();i++){var w=c.wires.get(i);blocks.put(new BlockPos(w.pos.x(),w.pos.y()-1,w.pos.z()),id("stone"));blocks.put(w.pos,wireState(w,15-i));}
            drivers.add(new Saved(id(c.name),new calcite.game.BlockPos(c.torch.x(),c.torch.y(),c.torch.z()),1,0));
        }
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>();var ft=new ArrayList<Saved>();
        for(var t:old.blocks())bt.add(new Saved(t.kind(),t.position(),300,t.priority()));
        for(var t:old.fluids())ft.add(new Saved(t.kind(),t.position(),300,t.priority()));
        bt.addAll(drivers);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,ft)).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static void torchCheckpoint(Path root,int elapsed,boolean vertical)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);var world=loaded.world();var q=CODEC.read(AT,doc.tag());
        var expected=new HashSet<Saved>();
        if(!vertical){
        int ft=world.block(FLOOR_TORCH.x()&15,FLOOR_TORCH.y(),FLOOR_TORCH.z()&15);
        check(ft==state("redstone_torch",Map.of("lit","true")),"floor torch relight lost "+elapsed);
        check(world.block(FLOOR_DRIVER.pos.x()&15,FLOOR_DRIVER.pos.y(),FLOOR_DRIVER.pos.z()&15)==button(FLOOR_DRIVER,elapsed==0),"native floor support button");
        if(elapsed==0){
            expected.add(new Saved(id("redstone_torch"),new calcite.game.BlockPos(FLOOR_TORCH.x(),FLOOR_TORCH.y(),FLOOR_TORCH.z()),1,0));
            expected.add(new Saved(id("stone_button"),new calcite.game.BlockPos(FLOOR_DRIVER.pos.x(),FLOOR_DRIVER.pos.y(),FLOOR_DRIVER.pos.z()),5,0));
        }
        }
        var circuits=new ArrayList<>(TORCHES);if(vertical)circuits.add(STEPPED_FLOOR);
        for(var c:circuits){
            boolean lit=elapsed==0||elapsed>=217;
            boolean repeater=elapsed==0||elapsed>=219;
            var p=c.torch;int actual=world.block(p.x()&15,p.y(),p.z()&15),want= torchState(c,lit);
            check(actual==want,"physical torch "+c.name+" "+elapsed+": "+R.commandText(actual));
            var light=loaded.block().get((p.y()>>4)-(BOUNDS.minY()>>4)+1);int emission=light==null?0:light.get(p.x()&15,p.y()&15,p.z()&15);
            check(emission==BULB_LIGHT.emission(want),"physical torch emission "+elapsed+" "+emission);
            p=c.repeater;actual=world.block(p.x()&15,p.y(),p.z()&15);
            check(actual==repeaterState(repeater),"physical repeater "+c.name+" "+elapsed+": "+R.commandText(actual));
            for(int i=0;i<c.wires.size();i++){var w=c.wires.get(i);p=w.pos;actual=world.block(p.x()&15,p.y(),p.z()&15);
                check(actual==wireState(w,lit?15-i:0),"physical wire "+c.name+" "+i+" at "+elapsed+": "+R.commandText(actual));}
            if(elapsed<217)expected.add(new Saved(id(c.name),new calcite.game.BlockPos(c.torch.x(),c.torch.y(),c.torch.z()),elapsed==0?1:217-elapsed,0));
            if(elapsed==217)expected.add(new Saved(id("repeater"),new calcite.game.BlockPos(c.repeater.x(),c.repeater.y(),c.repeater.z()),2,-1));
        }
        check(new HashSet<>(q.blocks().stream().filter(t->t.position().y()>=0).toList()).equals(expected),"wrong torch continuation "+q.blocks()+" expected "+expected);
        check(q.blocks().stream().filter(t->t.position().y()<0).count()==2&&q.blocks().stream().filter(t->t.position().y()<0).allMatch(t->t.delay()==300-elapsed)&&
                q.fluids().size()==2&&q.fluids().stream().allMatch(t->t.delay()==300-elapsed)&&doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"unrelated rows changed");
        var clocks=clocks();for(int i=0;i<elapsed;i++)clocks=clocks.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root))).clocks().clocks().equals(clocks.clocks())&&
                COW.equals(new ItemEntityAnvil(folder(root).resolve("entities")).read(AT).entities().getFirst().children().get("UUID")),"actual clock/resident changed");
    }
    private static void torches(Path root,Path assets,Path fixture,Path journal,boolean vertical)throws Exception{
        setup(root,assets,fixture,List.of());authorTorches(root,vertical);torchCheckpoint(root,0,vertical);byte[] old=raw(root,AT);
        try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
            await(world,h);for(int i=0;i<59;i++)h.residentTick();
            lease.residentWitness(()->{throw new IOException("controlled torch burnout cut");});
        }catch(IOException failure){check(failure.toString().contains("controlled torch burnout")||failure.toString().contains("retained"),failure.toString());}
        check(Arrays.equals(old,raw(root,AT)),"managed torch changed physical file before journal recovery");torchCheckpoint(root,0,vertical);
        int elapsed=59;
        for(int checkpoint:List.of(149,217)){
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                torchCheckpoint(root,elapsed,vertical);await(world,h);for(int i=elapsed;i<checkpoint;i++)h.residentTick();
            }
            elapsed=checkpoint;torchCheckpoint(root,checkpoint,vertical);
        }
        try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
        System.out.println(vertical?"actual floor and wall oscillators, descending/ascending wire power, eight off edges each in 56 ticks, native burnout 1502/160 and physical 217-turn cold recovery":
                "actual floor support off/relight and wall torch oscillator with delayed repeater feedback; eight wall off edges within 56 ticks, native burnout 1502/160 and physical retry after cold compound recovery; exact wires, lighting, queue, entity and clock across 217 turns");
    }
    private static final BlockPos STEP_DRIVER=new BlockPos(38,70,40),STEP_BULB=new BlockPos(41,71,40);
    private static final Wire LOWER_STEP=new Wire(new BlockPos(39,70,40),"none","up","none","side"),
            UPPER_STEP=new Wire(new BlockPos(40,71,40),"none","side","none","side");
    private static void authorAscent(Path root)throws Exception{
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();for(var at:HALO)area.put(at,SavedChunkFeed.decodeStock(ChunkNbtDocument.read(raw(root,at)),BOUNDS));
        var writes=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var blocks=new LinkedHashMap<BlockPos,Integer>();
        blocks.put(STEP_DRIVER,pulse(false,false));
        for(var w:List.of(LOWER_STEP,UPPER_STEP)){
            blocks.put(new BlockPos(w.pos.x(),w.pos.y()-1,w.pos.z()),id("stone"));blocks.put(w.pos,wireState(w,0));
        }
        blocks.put(STEP_BULB,bulbState(0,false,false));
        for(var row:blocks.entrySet()){
            var edit=LiveChunkEditor.replace(area,row.getKey(),row.getValue(),true).orElseThrow();
            for(var changed:edit.changes()){area.put(changed.position(),SavedChunkFeed.decodeStock(changed.document(),BOUNDS));writes.put(changed.position(),changed.document());}
        }
        var doc=area.get(AT).originalDocument();var old=CODEC.read(AT,doc.tag());var bt=new ArrayList<Saved>(old.blocks());
        bt.add(new Saved(id("observer"),new calcite.game.BlockPos(STEP_DRIVER.x(),STEP_DRIVER.y(),STEP_DRIVER.z()),1,0));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(CODEC.pack(100,new SavedChunkTicks.Queues(bt,old.fluids())).children());writes.put(AT,doc.withTag(new CompoundTag(fields)));
        try(var file=AnvilRegionFile.open(folder(root).resolve("region"),0,0,false)){
            for(var row:writes.entrySet())file.writePreflightCompressed(row.getKey(),AnvilCompression.DEFLATE.compress(row.getValue().bytes()),AnvilCompression.DEFLATE,1);
            file.force();
        }
    }
    private static void ascentState(Path root,int elapsed)throws Exception{
        var doc=ChunkNbtDocument.read(raw(root,AT));var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);var world=loaded.world();var q=CODEC.read(AT,doc.tag());
        boolean on=elapsed>=1&&elapsed<3;
        check(world.block(STEP_DRIVER.x()&15,STEP_DRIVER.y(),STEP_DRIVER.z()&15)==pulse(false,on),"native step driver "+elapsed);
        for(var w:List.of(LOWER_STEP,UPPER_STEP)){
            var p=w.pos;int actual=world.block(p.x()&15,p.y(),p.z()&15);int want=wireState(w,on?w==LOWER_STEP?15:14:0);
            check(actual==want,"native upward power "+w+" "+elapsed+" "+R.commandText(actual));
        }
        int actual=world.block(STEP_BULB.x()&15,STEP_BULB.y(),STEP_BULB.z()&15),want=bulbState(0,elapsed>=1,on);
        check(actual==want,"native upward bulb "+elapsed+" "+R.commandText(actual));
        var light=loaded.block().get((STEP_BULB.y()>>4)-(BOUNDS.minY()>>4)+1);int emitted=light==null?0:light.get(STEP_BULB.x()&15,STEP_BULB.y()&15,STEP_BULB.z()&15);
        check(emitted==BULB_LIGHT.emission(want),"native upward bulb physical emission "+elapsed);
        var rows=q.blocks().stream().filter(t->t.position().y()>=0).toList();
        var expected=elapsed>=3?List.<Saved>of():List.of(new Saved(id("observer"),new calcite.game.BlockPos(STEP_DRIVER.x(),STEP_DRIVER.y(),STEP_DRIVER.z()),elapsed==0?1:2,0));
        check(rows.equals(expected),"native upward continuation "+elapsed+" "+rows);
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(100+elapsed)),"upward source age");
    }
    private static void ascent(Path root,Path assets,Path fixture,Path journal)throws Exception{
        setup(root,assets,fixture,List.of());authorAscent(root);ascentState(root,0);
        int elapsed=0;
        for(int checkpoint:List.of(1,3)){
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var h=world.openManaged(lease)){
                await(world,h);for(int i=elapsed;i<checkpoint;i++)h.residentTick();
            }
            elapsed=checkpoint;ascentState(root,checkpoint);
        }
        System.out.println("independent ascending observer pulse 15/14 then 0/0, actual copper bulb flags3 rising/silent fall and level light; cold between edges");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-button"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            if(args.length>=1&&(args[0].equals("torches")||args[0].equals("vertical"))){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
                boolean vertical=args[0].equals("vertical");
                torches(root,assets,fixture,journal,vertical);
                if(vertical)ascent(tmp.resolve("ascent"),assets,fixture,tmp.resolve("ascent-journal"));
                return;
            }
            if(args.length>=1&&args[0].equals("bulbs")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
                bulbs(root,assets,fixture,journal);return;
            }
            if(args.length>=1&&args[0].equals("plates")){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
                plates(root,assets,fixture,journal);return;
            }
            if(args.length>=1&&(args[0].equals("receivers")||args[0].equals("doors"))){
                Path fixture=args.length==2?Path.of(args[1]):tmp.resolve("fixture");
                if(args.length!=2)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
                receivers(root,assets,fixture,journal,args[0].equals("doors")?DOORS:RECEIVERS);return;
            }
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

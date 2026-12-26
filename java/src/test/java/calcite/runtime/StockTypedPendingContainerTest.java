package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Typed packed stock container load and actual FULL block-body promotion, separate from DUMMY. */
public final class StockTypedPendingContainerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(503);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+15);
    private record Case(String id,String block,CompoundTag input,CompoundTag loaded){}
    private static List<Case> cases()throws IOException{
        var result=new ArrayList<Case>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockTypedPendingContainerTest.class
                .getResourceAsStream("/calcite/runtime/stock-typed-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("#")||line.isBlank())continue;
                var cols=line.split("\\|",4);assert cols.length==4;
                result.add(new Case(cols[0],cols[1],compound(cols[2]),compound(cols[3])));
            }
        }
        assert result.size()==54;return List.copyOf(result);
    }
    private static CompoundTag compound(String snbt){
        var read=CommandSnbtPrefix.read(snbt,0).orElseThrow();assert read.translation()==null&&read.end()==snbt.length();
        return (CompoundTag)read.value();
    }
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int state(String name){
        if(name.equals("minecraft:comparator"))
            return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),
                    "properties",new CompoundTag(Map.of("powered",new StringTag("true"),"facing",new StringTag("north"))))));
        if(name.endsWith("campfire")||name.endsWith("furnace")||name.endsWith("smoker"))
            return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),
                    "properties",new CompoundTag(Map.of("lit",new StringTag("false"))))));
        return block(name);
    }
    private static int lecternState(boolean hasBook){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lectern"),
                "properties",new CompoundTag(Map.of("has_book",new StringTag(Boolean.toString(hasBook)),"powered",new StringTag("false"))))));
    }
    private static int state(Case c){
        return c.id().equals("minecraft:lectern")?lecternState(c.input().children().containsKey("Book")):state(c.block());
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag packed(ChunkPos at,Case c,int x,int z){
        var f=new LinkedHashMap<>(c.input().children());f.put("id",new StringTag(c.id()));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(1));
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static CompoundTag loaded(ChunkPos at,Case c,int x,int z){
        var f=new LinkedHashMap<>(c.loaded().children());
        f.put("components",new CompoundTag(Map.of()));f.put("id",new StringTag(c.id()));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",b(1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static RuntimePalette palette(){
        return new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
    }
    private static ChunkNbtDocument known(ChunkPos at,List<Case> cases){
        var palette=palette();var rows=new ArrayList<Tag>();
        for(int n=0;n<cases.size();n++){palette.set(x(n),8,z(n),state(cases.get(n)));rows.add(packed(at,cases.get(n),x(n),z(n)));}
        palette.set(1,8,15,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(List<Case> cases){
        var palette=palette();for(int n=0;n<16;n++)palette.set(x(n),8,z(n),block("minecraft:hopper"));
        palette.set(x(0),8,z(0),block("minecraft:stone"));
        palette.set(x(9),8,z(9),block("minecraft:shulker_box"));
        palette.set(x(11),8,z(11),state("minecraft:furnace"));
        palette.set(x(12),8,z(12),state("minecraft:campfire"));
        palette.set(x(13),8,z(13),state("minecraft:brewing_stand"));
        palette.set(x(14),8,z(14),state("minecraft:smoker"));
        var hopper=cases.getFirst();var rows=new ArrayList<Tag>();
        rows.add(packed(B,hopper,x(0),z(0))); // wrong block
        rows.add(packed(B,hopper,x(1),z(1)));rows.add(packed(B,hopper,x(1),z(1))); // duplicate
        rows.add(set(packed(B,hopper,x(2),z(2)),"fixture:extra",MARKER));
        rows.add(set(packed(B,hopper,x(3),z(3)),"keepPacked",i(1)));
        rows.add(set(packed(B,hopper,x(4),z(4)),"x",new LongTag(B.x()*16+x(4))));
        rows.add(set(packed(B,hopper,x(5),z(5)),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(packed(B,hopper,x(6),z(6)),"lock",new CompoundTag(Map.of())));
        rows.add(set(packed(B,hopper,x(7),z(7)),"components",new CompoundTag(Map.of("minecraft:custom_data",new CompoundTag(Map.of())))));
        rows.add(set(packed(B,hopper,x(8),z(8)),"Items",compound("{v:[{Slot:0b,id:\"minecraft:not_an_item\"}]}").children().get("v")));
        rows.add(set(set(packed(B,hopper,x(9),z(9)),"id",new StringTag("minecraft:shulker_box")),"fixture:extra",MARKER)); // unsupported field, not a refused plain type
        rows.add(set(packed(B,hopper,x(10),z(10)),"TransferCooldown",new FloatTag(Float.NaN)));
        rows.add(set(packed(B,cases.get(2),x(11),z(11)),"RecipesUsed",new CompoundTag(Map.of("Invalid recipe",i(1)))));
        rows.add(set(packed(B,cases.get(7),x(12),z(12)),"CookingTimes",new LongArrayTag(new long[]{1})));
        rows.add(set(packed(B,cases.get(5),x(13),z(13)),"speed_multiplier",new DoubleTag(Double.POSITIVE_INFINITY)));
        rows.add(set(packed(B,cases.get(4),x(14),z(14)),"CustomName",compound("{text:literal,color:red}"))); // rich station name unsupported
        rows.add(loaded(B,hopper,x(15),z(15))); // already active canonical row
        for(int n=16;n<23;n++)palette.set(x(n),8,z(n),block("minecraft:purple_shulker_box"));
        palette.set(x(22),8,z(22),block("minecraft:chest"));
        var shulker=cases.get(9);
        rows.add(set(packed(B,shulker,x(16),z(16)),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(packed(B,shulker,x(17),z(17)),"lock",new CompoundTag(Map.of())));
        rows.add(set(packed(B,shulker,x(18),z(18)),"CustomName",compound("{text:literal,color:red}"))); // rich name remains unsupported
        rows.add(set(packed(B,shulker,x(19),z(19)),"Items",compound("{v:[{Slot:0b,id:\"minecraft:stone\",components:{}}]}").children().get("v")));
        rows.add(packed(B,shulker,x(20),z(20)));rows.add(packed(B,cases.get(10),x(20),z(20))); // duplicate
        rows.add(set(packed(B,shulker,x(21),z(21)),"Items",new StringTag("invalid")));
        rows.add(packed(B,shulker,x(22),z(22))); // wrong block
        for(int n=23;n<27;n++)palette.set(x(n),8,z(n),state("minecraft:comparator"));
        for(int n=27;n<31;n++)palette.set(x(n),8,z(n),state("minecraft:oak_shelf"));
        palette.set(x(31),8,z(31),state("minecraft:chiseled_bookshelf"));
        var comp=cases.get(26);var book=cases.get(30);var shelf=cases.get(33);
        rows.add(set(packed(B,comp,x(23),z(23)),"OutputSignal",new StringTag("wrong")));
        rows.add(set(packed(B,comp,x(24),z(24)),"OutputSignal",new FloatTag(Float.NaN)));
        rows.add(set(packed(B,comp,x(25),z(25)),"Items",new ListTag(0,List.of()))); // comparator has no inventory
        rows.add(set(packed(B,comp,x(26),z(26)),"fixture:extra",MARKER));
        rows.add(set(packed(B,shelf,x(27),z(27)),"align_items_to_bottom",new StringTag("wrong")));
        rows.add(set(packed(B,shelf,x(28),z(28)),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(packed(B,shelf,x(29),z(29)),"Items",compound("{v:[{Slot:0b,id:\"minecraft:stone\",components:{}}]}").children().get("v")));
        rows.add(packed(B,book,x(30),z(30))); // wrong block
        rows.add(set(packed(B,book,x(31),z(31)),"last_interacted_slot",new DoubleTag(Double.NaN)));
        for(int n=32;n<36;n++)palette.set(x(n),8,z(n),state("minecraft:decorated_pot"));
        for(int n=36;n<40;n++)palette.set(x(n),8,z(n),state("minecraft:sculk_sensor"));
        palette.set(x(40),8,z(40),state("minecraft:calibrated_sculk_sensor"));
        palette.set(x(41),8,z(41),state("minecraft:calibrated_sculk_sensor"));
        var pot=cases.get(38);var sensor=cases.get(43);var cal=cases.get(44);
        rows.add(set(packed(B,pot,x(32),z(32)),"sherds",compound("{back:brick}"))); // incomplete
        rows.add(set(packed(B,pot,x(33),z(33)),"Items",new ListTag(0,List.of())));
        rows.add(set(packed(B,pot,x(34),z(34)),"item",compound("{id:stone,components:{}}")));
        rows.add(set(packed(B,pot,x(35),z(35)),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(packed(B,sensor,x(36),z(36)),"listener",compound("{selector:{tick:1L},event_delay:3}")));
        rows.add(set(packed(B,sensor,x(37),z(37)),"listener",compound("{selector:{tick:1L,candidate:{}},event_delay:0}")));
        rows.add(set(packed(B,sensor,x(38),z(38)),"listener",compound("{selector:{tick:1L},event:{},event_delay:0}")));
        rows.add(set(packed(B,sensor,x(39),z(39)),"last_vibration_frequency",new FloatTag(Float.NaN)));
        rows.add(set(packed(B,cal,x(40),z(40)),"listener",compound("{selector:{tick:1L},event_delay:wrong}"))); // wrong delay tag
        rows.add(set(packed(B,cal,x(41),z(41)),"Items",new ListTag(0,List.of())));
        for(int n=42;n<51;n++)palette.set(x(n),8,z(n),lecternState(true));
        palette.set(x(51),8,z(51),lecternState(false));
        var lectern=cases.get(48);var emptyLectern=cases.get(52);
        rows.add(set(packed(B,lectern,x(42),z(42)),"Book",new CompoundTag(Map.of("id",new StringTag("minecraft:written_book"),"count",i(1)))));
        rows.add(set(packed(B,lectern,x(43),z(43)),"Book",compound("{id:writable_book,count:1}")));
        rows.add(set(packed(B,lectern,x(44),z(44)),"Page",new StringTag("wrong")));
        rows.add(set(packed(B,lectern,x(45),z(45)),"Book",new StringTag("wrong")));
        rows.add(set(packed(B,lectern,x(46),z(46)),"fixture:extra",MARKER));
        rows.add(set(packed(B,lectern,x(47),z(47)),"Items",new ListTag(0,List.of())));
        rows.add(set(packed(B,lectern,x(48),z(48)),"components",new CompoundTag(Map.of("fixture:unknown",MARKER))));
        rows.add(packed(B,lectern,x(49),z(49)));rows.add(packed(B,lectern,x(49),z(49))); // duplicates
        rows.add(packed(B,emptyLectern,x(50),z(50))); // has_book true without Book
        rows.add(packed(B,lectern,x(51),z(51))); // has_book false with Book
        palette.set(x(52),8,z(52),lecternState(true));palette.set(x(53),8,z(53),lecternState(true));
        var canonicalBook=(CompoundTag)lectern.input().children().get("Book");
        rows.add(set(packed(B,lectern,x(52),z(52)),"Book",set(canonicalBook,"components",new CompoundTag(Map.of("fixture:opaque",MARKER)))));
        rows.add(set(packed(B,lectern,x(53),z(53)),"Book",set(canonicalBook,"components",new CompoundTag(Map.of("minecraft:writable_book_content",
                compound("{pages:[{raw:plain,filtered:alternate}]}")))))); // non-plain page
        return body(B,palette,rows);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void verify(ChunkNbtDocument doc,List<Case> cases,String edit,boolean pending){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==cases.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var actual=(CompoundTag)rows.get(n);
            var want=pending?packed(A,c,x(n),z(n)):loaded(A,c,x(n),z(n));
            assert actual.equals(want): "pending typed "+n+": "+actual;
            assert palette.get(x(n),8,z(n))==state(c);
        }
        assert SavedPendingBlockEntity.waiting(doc)==pending;
        assert palette.get(1,8,15)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,List<Case> cases){
        assert packet.blockEntities().size()==cases.size():packet.blockEntities();
        for(int n=0;n<cases.size();n++)assert packet.blockEntities().get(n).equals(
                FreshStockLighting.project(A,loaded(A,cases.get(n),x(n),z(n))).orElseThrow()):"projection "+n;
    }
    private static int numeric(Map<String,Tag> data,String key){return ((IntTag)data.get(key)).value();}
    private static calcite.wire.ScalarItemStacks.Stack[] slots(Map<String,Tag> data,int size){
        var slots=new calcite.wire.ScalarItemStacks.Stack[size];
        if(!data.containsKey("Items"))return slots; // native empty shulker omission
        for(var item:((ListTag)data.get("Items")).elements()){
            var stack=(CompoundTag)item;int slot=Byte.toUnsignedInt(((ByteTag)stack.children().get("Slot")).value());
            slots[slot]=StockItemData.fromSavedPlay(stack).stack();
        }
        return slots;
    }
    private static void menus(LivePlayWorld world,TicketedStockLevel level,List<Case> cases,StockStationRecipes recipes)throws IOException{
        var stations=new LiveStockStations(world,level,null,recipes);
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));var expected=c.loaded().children();
            switch(c.id()){
                case "minecraft:hopper","minecraft:shulker_box" -> {
                    var kind=c.id().endsWith("hopper")?StockStorageMenu.Kind.HOPPER:StockStorageMenu.Kind.SHULKER;
                    var menu=new StockStorageMenu(world,List.of(p),kind,null);var slots=slots(expected,kind.size);
                    for(int k=0;k<slots.length;k++)assert Objects.equals(menu.slot(k),slots[k]);
                }
                case "minecraft:furnace","minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand" -> {
                    var menu=stations.menu(p).orElseThrow();boolean brew=c.id().endsWith("brewing_stand");var slots=slots(expected,menu.size());
                    for(int k=0;k<slots.length;k++)assert Objects.equals(menu.slot(k),slots[k]);
                    var data=brew?new int[]{numeric(expected,"BrewTime"),numeric(expected,"Fuel")}:
                            new int[]{numeric(expected,"lit_time_remaining"),numeric(expected,"lit_total_time"),numeric(expected,"cooking_time_spent"),numeric(expected,"cooking_total_time")};
                    assert menu.speed()==((FloatTag)expected.get("speed_multiplier")).value()&&Arrays.equals(menu.data(),data);
                    if(brew)assert menu.totalBrew()==numeric(expected,"total_brew_time")&&menu.totalFuel()==numeric(expected,"total_fuel");
                    else{
                        var used=new LinkedHashMap<String,Integer>();((CompoundTag)expected.get("RecipesUsed")).children().forEach((k,v)->used.put(k,((IntTag)v).value()));
                        assert menu.recipesUsed().equals(used);
                    }
                }
            }
        }
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static void signals(LivePlayWorld world,List<Case> cases)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid");}
            public void event(BlockPos p,int id,int data){}
            public void sound(BlockPos p,String id){}
            public void blockChanged(BlockPos p){}
        },new Random(7),1,2,false,false,false);
        var blocks=new LiveBlockUpdates(world,StockTypedPendingContainerTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        for(int n=26;n<29;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int st=world.state(p).orElseThrow();
            int expected=numeric(cases.get(n).loaded().children(),"OutputSignal");
            assert blocks.weak(st,p,Direction.NORTH,true)==expected&&blocks.strong(st,p,Direction.NORTH,true)==expected;
            assert blocks.weak(st,p,Direction.SOUTH,true)==0;
        }
        for(int n=30;n<=32;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int st=world.state(p).orElseThrow();
            int expected=numeric(cases.get(n).loaded().children(),"last_interacted_slot")+1;
            assert analog.output(p,st,Direction.NORTH).orElseThrow()==expected;
        }
        int[] pots={8,1,0,0,8};
        for(int n=38;n<48;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int st=world.state(p).orElseThrow();
            assert analog.output(p,st,Direction.NORTH).orElseThrow()==(n<43?pots[n-38]:0);
        }
        int[] lecterns={8,15,1,15,0,15};
        for(int n=48;n<54;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int st=world.state(p).orElseThrow();
            assert analog.output(p,st,Direction.NORTH).orElseThrow()==lecterns[n-48];
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_SERVER_JAR");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(bundle==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR and CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var recipes=StockStationRecipes.load(Path.of(bundle),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var cases=cases();var tmp=Files.createTempDirectory("stock-typed-pending-container");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A,cases);var untouched=controls(cases);var stale=known(C,cases);write(folder,original);write(folder,untouched);write(folder,stale);
            var around=new ArrayList<TicketSavedData.Restored>();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var at=new ChunkPos(A.x()+dx,A.z()+dz);if(!at.equals(A))write(folder,body(at,palette(),List.of()));
                around.add(new TicketSavedData.Restored(at,new Ticket(Type.PREGEN,33)));
            }
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(log);
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                verifyPacket(loaded.packet(),cases);assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.afterMarks(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                var oldVersion=set(original.tag(),"DataVersion",i(1));
                assert SavedPendingBlockEntity.afterMarks(original.withTag(oldVersion),preview.world()).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1360L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.afterMarks(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale typed packed plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1360);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1360);level.restoreTickets(around);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var full=level.full(A).orElseThrow();verify(full.document(),cases,"minecraft:stone",true);verifyPacket(full.packet(),cases);
                    byte[] first=full.packet().encode();
                    for(var ticket:around)if(!ticket.position().equals(A))TicketedStockReadinessTest.install(level,ticket.position());
                    // Ordinary halo light completion may already persist this column;
                    // the pending rows must nevertheless remain exactly the loaded before-images.
                    var preBody=ChunkNbtDocument.read(raw(folder,A));verify(preBody,cases,"minecraft:stone",true);
                    assert preBody.tag().children().get("block_entities").equals(original.tag().children().get("block_entities"));
                    assert !level.blocksTicking(A);
                    first=level.full(A).orElseThrow().packet().encode();
                    time.set(1361);owner.rescueTick(1361);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.FORCED,32))));
                    level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),cases,"minecraft:stone",false);verifyPacket(active.packet(),cases);
                    assert Arrays.equals(first,active.packet().encode()); // preview already had the exact typed public view
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,cases,"minecraft:stone",false);
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1361));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);var control=ChunkNbtDocument.read(afterB);
                    assert control.tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var plan=SavedPendingBlockEntity.afterMarks(control,SavedChunkFeed.decodeStock(control,BOUNDS).world());
                    if(plan.isPresent()){
                        var beforeRows=((ListTag)control.tag().children().get("block_entities")).elements();
                        var afterRows=((ListTag)plan.orElseThrow().tag().children().get("block_entities")).elements();
                        for(int k=0;k<beforeRows.size();k++)if(!beforeRows.get(k).equals(afterRows.get(k)))
                            System.err.println("control "+k+" changed "+beforeRows.get(k)+" -> "+afterRows.get(k));
                    }
                    assert plan.isEmpty();
                    var live=new LivePlayWorld(level,true,published->{});menus(live,level,cases,recipes);signals(live,cases);
                    assert Arrays.equals(committed.bytes(),raw(folder,A)); // menu hydration is read-only
                    time.set(1362);owner.rescueTick(1362);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,cases,"minecraft:glass",false);
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var preview=storage.load(A).orElseThrow();verify(preview.document(),cases,"minecraft:glass",false);verifyPacket(preview.packet(),cases);
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1363L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    verifyPacket(level.full(A).orElseThrow().packet(),cases);var live=new LivePlayWorld(level,true,published->{});menus(live,level,cases,recipes);signals(live,cases);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock typed pending container: 54 native loaded stock cases (17 shulker colors, 12 signals/shelves, 10 pots/idle sensors, 6 lecterns), 57 untouched controls, read-only packet and actual block-body promotion/menus, exact durable journal/cold; no gameplay ticks or proto expansion");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

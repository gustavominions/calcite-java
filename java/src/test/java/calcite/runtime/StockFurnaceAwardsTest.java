package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Legitimate CAL-3028 result take via the real stock furnace, book and experience owners. */
public final class StockFurnaceAwardsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final BlockPos FURNACE=new BlockPos(COLUMN.x()*16+4,-60,COLUMN.z()*16+4),
            GLASS=new BlockPos(COLUMN.x()*16+8,-60,COLUMN.z()*16+4);
    private static final Vec3 FEET=new Vec3(FURNACE.x()+.5,-59,FURNACE.z()-.5);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    // The native CAL-3028 fixture's six textual saved keys. The native
    // compound traverses by JavaHashMap order, captured independently below.
    private static final List<String> KEYS=List.of("minecraft:oak_planks","minecraft:iron_ingot_from_smelting_raw_iron",
            "minecraft:stick","minecraft:gold_ingot_from_smelting_raw_gold","minecraft:crafting_table",
            "minecraft:gold_ingot_from_blasting_raw_gold");
    private static final List<Integer> COUNTS=List.of(2,10,1,3,4,17);
    private static final List<String> ALL=java.util.stream.Stream.concat(KEYS.stream(),java.util.stream.Stream.of("minecraft:glass")).toList();
    private static final UUID PLAYER=new UUID(1737,3028);
    private static final class Tape extends Random {
        final float[] values;int i;
        Tape(float... values){this.values=values;}
        @Override public float nextFloat(){assert i<values.length:"unexpected XP draw";return values[i++];}
        @Override protected int next(int bits){throw new AssertionError("unexpected XP RNG method");}
    }
    private static Stack stack(String item,int count){return new Stack(StockItemData.id("minecraft:"+item),count,List.of());}
    private static CompoundTag slotted(Stack stack,int slot)throws Exception{
        var fields=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());fields.put("Slot",new ByteTag((byte)slot));
        return new CompoundTag(fields);
    }
    private static CompoundTag saved(BlockPos p,Stack result,Map<String,Tag> used)throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:furnace"),"x",new IntTag(p.x()),
                "y",new IntTag(p.y()),"z",new IntTag(p.z()),"Items",new ListTag(10,List.of(slotted(result,2))),
                "RecipesUsed",new CompoundTag(used),"CustomName",new StringTag("smelter")));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root)throws Exception{
        var used=new LinkedHashMap<String,Tag>();for(int i=0;i<KEYS.size();i++)used.put(KEYS.get(i),new IntTag(COUNTS.get(i)));
        var doc=ChunkNbtDocument.createFull(COLUMN,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,List.of(saved(FURNACE,stack("iron_ingot",8),used),
                saved(GLASS,stack("glass",5),Map.of("minecraft:glass",new IntTag(5))))));
        doc=doc.withTag(new CompoundTag(fields));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        int state=R.blockStates().decode(new StringTag("minecraft:furnace"));
        for(var p:List.of(FURNACE,GLASS))palette.set(p.x()&15,p.y()&15,p.z()&15,state);
        doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var region=AnvilRegionFile.open(terrain(root),COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    /** Fixture-only display numbering; actual authenticated stock recipe IDs and XP come from the server JAR. */
    private static PlayerRecipeBook.Catalog catalog()throws Exception{
        var rows=new ArrayList<PlayerRecipeBook.Recipe>();
        for(int i=0;i<ALL.size();i++){
            String key=ALL.get(i);boolean cooking=i==1||i==3||i==5||i==6;
            String ingredient=i==1?"raw_iron":i==3||i==5?"raw_gold":i==6?"sand":i==0?"oak_log":"oak_planks";
            String result=i==1?"iron_ingot":i==3||i==5?"gold_ingot":i==6?"glass":i==0?"oak_planks":i==2?"stick":"crafting_table";
            var input=new PlayRecipeBookPackets.Item(StockItemData.id("minecraft:"+ingredient));
            var output=new PlayRecipeBookPackets.Stack(StockItemData.id("minecraft:"+result),i==0||i==2?4:1);
            var station=new PlayRecipeBookPackets.Item(StockItemData.id(i==5?"minecraft:blast_furnace":cooking?"minecraft:furnace":"minecraft:crafting_table"));
            PlayRecipeBookPackets.Display display=cooking?new PlayRecipeBookPackets.Furnace(input,PlayRecipeBookPackets.SimpleSlot.ANY_FUEL,
                    output,station,i==5?100:200,i==1?.7f:i==6?.1f:1f):
                    new PlayRecipeBookPackets.Shapeless(List.of(input),output,station);
            var category=cooking?(i==5?PlayRecipeBookPackets.Category.BLAST_FURNACE_MISC:PlayRecipeBookPackets.Category.FURNACE_MISC):
                    PlayRecipeBookPackets.Category.CRAFTING_MISC;
            var entry=new PlayRecipeBookPackets.Entry(i,display,OptionalInt.empty(),category,Optional.empty(),false,false);
            rows.add(new PlayerRecipeBook.Recipe(key,false,true,List.of(entry)));
        }
        return new PlayerRecipeBook.Catalog(rows);
    }
    private static String name(byte[] packet)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private static int idx(List<byte[]> packets,String key)throws Exception{
        for(int i=0;i<packets.size();i++)if(name(packets.get(i)).equals(key))return i;return -1;
    }
    private static void click(StockPlayInventoryOwner stock,int container,int state,int button,List<byte[]> packets)throws Exception{
        stock.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                new PlayContainerPackets.Header(container,state,(short)2,(byte)button,PlayContainerPackets.Input.PICKUP.ordinal()),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),packets::add);
    }
    private static int open(StockPlayInventoryOwner stock,LiveStockStations stations,BlockPos at,List<byte[]> packets)throws Exception{
        packets.clear();assert stock.openStation(stations,at,StockStationMenu.Kind.FURNACE,()->true,packets::add);
        for(byte[] packet:packets)if(name(packet).equals("container_set_content"))
            return PlayContainerPackets.readContent(packet,ITEMS.stockMapCodec()).state();
        throw new AssertionError("furnace open content absent");
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            if(System.nanoTime()>stop)throw new AssertionError("held furnace column unavailable");
            Thread.sleep(1);
        }
    }
    private static void take(PreparedCohortService.TicketedWorld owner,PlayerRecipeBook book)throws Exception{
        var live=owner.liveHooks(DIM).orElseThrow();var stations=live.stations();
        var items=owner.liveItems(DIM).orElseThrow();var stats=new PlayerStatistics(false);
        var stock=new StockPlayInventoryOwner(null,0,()->true);stock.bindStatistics(stats);stock.ingress().attach();
        var tracker=new LiveOrbTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:experience_orb"));
        var packets=new ArrayList<byte[]>();var receipts=new ArrayList<StockStationMenu.Cooked>();
        var random=new Tape(.25f);
        stock.bindStationAwards(()->random,receipt->{
            receipts.add(receipt);
            StockFurnaceAwards.complete(receipt,items,FEET,()->{
                owner.flushItemTransfers(DIM);
                packets.addAll(tracker.refresh(items.orbViews(),items.orbCollections(),FEET,ignored->true));
            },keys->{
                var grant=StockRecipeBookEdit.grantCooked(book,keys);
                assert grant.changed().equals(keys);packets.addAll(grant.packets());
            });
        });
        var nativeUsed=new LinkedHashMap<String,Integer>();
        try(var in=Objects.requireNonNull(StockFurnaceAwardsTest.class.getResourceAsStream("/calcite/runtime/stock-heater-award-order-native.tsv"))){
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var pair=line.split("\t");nativeUsed.put(pair[0],Integer.parseInt(pair[1]));
            }
        }
        var nativeKeys=List.copyOf(nativeUsed.keySet());
        var furnace=stations.menu(FURNACE).orElseThrow();
        assert furnace.recipesUsed().equals(nativeUsed)&&List.copyOf(furnace.recipesUsed().keySet()).equals(nativeKeys);
        int state=open(stock,stations,FURNACE,packets);
        packets.clear();click(stock,1,state,1,packets);
        assert receipts.size()==1&&List.copyOf(receipts.getFirst().recipes().keySet()).equals(nativeKeys);
        assert receipts.getFirst().experience().equals(List.of(3,7,17)):receipts;
        assert random.i==0:"integral cooking XP drew randomness";
        assert furnace.slot(2).equals(stack("iron_ingot",4))&&furnace.recipesUsed().isEmpty();
        assert stats.value("minecraft:crafted","minecraft:iron_ingot")==4;
        assert items.orbViews().stream().map(LiveExperienceOrbs.View::value).toList().equals(List.of(3,7,17));
        assert items.orbViews().stream().allMatch(o->o.position().equals(FEET));
        int add=idx(packets,"recipe_book_add"),update=idx(packets,"container_set_slot");
        assert add>0&&update>add&&idx(packets,"add_entity")<add&&idx(packets,"set_experience")==-1;
        var learned=PlayRecipeBookPackets.readAdd(packets.get(add));
        assert learned.entries().stream().map(PlayRecipeBookPackets.Entry::displayId).toList().equals(nativeKeys.stream().map(KEYS::indexOf).toList());
        for(String key:KEYS)assert book.knows(key)&&book.highlighted(key);
        assert ((CompoundTag)live.world().blockEntity(FURNACE).orElseThrow().children().get("RecipesUsed")).children().isEmpty();
        state=PlayContainerPackets.readSlot(packets.get(update),ITEMS.stockMapCodec()).state();
        packets.clear();click(stock,1,state,0,packets);
        assert furnace.slot(2)==null&&receipts.size()==1&&random.i==0&&items.orbViews().size()==3;
        assert stats.value("minecraft:crafted","minecraft:iron_ingot")==8;
        assert idx(packets,"recipe_book_add")==-1;
        stock.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        state=open(stock,stations,GLASS,packets);
        packets.clear();click(stock,2,state,0,packets);
        assert receipts.size()==2&&receipts.get(1).experience().equals(List.of(1))&&random.i==1;
        assert book.knows("minecraft:glass")&&stats.value("minecraft:crafted","minecraft:glass")==5;
        assert items.orbViews().stream().map(LiveExperienceOrbs.View::value).toList().equals(List.of(3,7,17,1));
        assert stations.menu(GLASS).orElseThrow().recipesUsed().isEmpty();
        // The strict fraction boundary is rejected, even though the recipe is still awarded.
        var probe=new StockStationMenu(StockStationMenu.Kind.FURNACE,owner.crafting().orElseThrow().stations());
        probe.restoreData(new int[]{0,0,0,200},1,Map.of("minecraft:glass",5));
        var boundary=new Tape(.5f);var missed=probe.claimCooked(boundary);
        assert boundary.i==1&&missed.experience().isEmpty()&&missed.recipes().containsKey("minecraft:glass");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalog=catalog();var book=new PlayerRecipeBook(catalog);var temp=Files.createTempDirectory("stock-furnace-awards");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(DIM);
                    try(var hold=level.holdSpawn(COLUMN)){load(level);take(owner,book);}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
                var entities=(ListTag)doc.tag().children().get("block_entities");
                for(var t:entities.elements())if(t instanceof CompoundTag entity&&entity.children().get("id").equals(new StringTag("minecraft:furnace"))){
                    assert ((CompoundTag)entity.children().get("RecipesUsed")).children().isEmpty();
                    assert ((ListTag)entity.children().get("Items")).elements().isEmpty();
                    assert entity.children().get("CustomName").equals(new StringTag("smelter"));
                }
            }
            var orbs=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(COLUMN).entities();
            var values=new ArrayList<Integer>();for(var orb:orbs){
                if(!orb.children().get("id").equals(new StringTag("minecraft:experience_orb")))continue;
                values.add((int)((ShortTag)orb.children().get("Value")).value());
            }
            values.sort(Integer::compareTo);assert values.equals(List.of(1,3,7,17)):values;
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(PLAYER,new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"recipeBook",book.pack())));
            var loaded=PlayerRecipeBook.fromSaved(catalog,saves.load(PLAYER).orElseThrow().data()).orElseThrow();
            for(String key:ALL)assert loaded.knows(key)&&loaded.highlighted(key);
            System.out.println("CAL-3028 furnace: six ordinary recipe grants, native-map per-recipe 3/7/17 XP, exact fractional glass draw, real owner orb pairing before book/slot, repeat take and saved receipt/orb/book continuity");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Real native visible-slot listener, transient menu receipts, packet order and cold progress. */
public final class StockInventoryListenerOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=1760000000000L;
    private static final UUID PLAYER=new UUID(63,1966);
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final BlockPos BARREL=new BlockPos(COLUMN.x()*16+4,-60,COLUMN.z()*16+4);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static Stack item(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){
        if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual));
    }
    private record Row(String label,List<String> changes,List<String> learned,List<byte[]> packets,int xp,byte[] progress,byte[] book){}
    private static List<String> list(String value){return value.isEmpty()?List.of():List.of(value.split(";"));}
    private static byte[] hex(String value){return HexFormat.of().parseHex(value);}
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockInventoryListenerOwnerTest.class.getResourceAsStream("stock-inventory-listener-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",-1);eq(7,f.length);
                out.add(new Row(f[0],list(f[1]),list(f[2]),list(f[3]).stream().map(StockInventoryListenerOwnerTest::hex).toList(),
                        Integer.parseInt(f[4]),hex(f[5]),hex(f[6])));
            }
        }
        eq(13,out.size());return List.copyOf(out);
    }
    private static String tell(Stack stack){return stack==null?"-":StockItemData.name(stack.item())+"/"+stack.count();}
    private static String name(byte[] packet)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag slotted(Stack stack,int slot)throws Exception{
        var m=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());m.put("Slot",new ByteTag((byte)slot));return new CompoundTag(m);
    }
    private static void seed(Path root)throws Exception{
        int state=R.blockStates().decode(new StringTag("minecraft:barrel"));
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(COLUMN)){
                var stacks=List.<Tag>of(slotted(item("diamond"),0),slotted(item("oak_log"),1),slotted(item("gold_ingot"),2),slotted(item("iron_ingot"),3),slotted(item("amethyst_shard"),4));
                fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:barrel"),
                        "x",new IntTag(BARREL.x()),"y",new IntTag(BARREL.y()),"z",new IntTag(BARREL.z()),"Items",new ListTag(10,stacks))))));
                doc=doc.withTag(new CompoundTag(fields));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                palette.set(BARREL.x()&15,BARREL.y()&15,BARREL.z()&15,state);
                doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>stop)throw new AssertionError("held region unavailable "+p);Thread.sleep(1);
        }
    }
    private static final class Owner{
        final StockPlayInventoryOwner stock;
        final PlayerAdvancementLedger ledger;
        final PlayerRecipeBook book;
        final List<String> changes=new ArrayList<>(),learned=new ArrayList<>();
        final List<byte[]> packets=new ArrayList<>();
        long now;int xp,container,state;
        byte[] previous;
        Owner(StockPlayInventoryOwner stock,PlayerAdvancementLedger ledger,PlayerRecipeBook book,byte[] previous){
            this.stock=stock;this.ledger=ledger;this.book=book;this.previous=previous;
            stock.bindInventoryReceipts((stack,output)->{
                changes.add(tell(stack));
                ledger.inventoryChanged(stock.inventory(),stack,now,r->reward(r,output));
            });
        }
        void reward(PlayerAdvancementLedger.Reward reward,java.util.function.Consumer<byte[]> sink){
            xp+=reward.experience();
            for(String recipe:reward.recipes())try{
                var result=StockRecipeBookEdit.apply(book,true,recipe,k->{
                    eq(true,book.knows(k));learned.add(k);
                    for(var nested:ledger.recipe(k,now))reward(nested,sink);
                });
                result.packets().forEach(sink);
            }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        void verify(Row row,Integer ownChangedSlot)throws Exception{
            try{
                eq(row.changes,changes);eq(row.learned,learned);eq(row.xp,xp);
                var found=new ArrayList<byte[]>();int last=-1,slot=-1;
                for(int i=0;i<packets.size();i++){
                    var packet=packets.get(i);
                    switch(name(packet)){
                        case "recipe_book_add"->{found.add(packet);last=i;}
                        case "container_set_content"->{var c=PlayContainerPackets.readContent(packet,ITEMS.stockMapCodec());container=c.container();state=c.state();}
                        case "container_set_slot"->{var s=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());if(s.container()==container){
                            state=s.state();if(ownChangedSlot!=null&&ownChangedSlot==s.slot())slot=i;
                        }}
                        default->{}
                    }
                }
                eq(row.packets.size(),found.size());for(int i=0;i<found.size();i++)bytes(row.packets.get(i),found.get(i),row.label+" packet "+i);
                if(ownChangedSlot!=null&&last>=0){if(slot<0||last>=slot)throw new AssertionError("reward did not precede its owner slot update");}
                byte[] current=ledger.snapshot();if(current!=null)previous=current;
                if(current==null&&row.label.startsWith("cold-")){
                    // Native parses and reserializes chronology on a cold
                    // open. Our established no-dirty-write contract retains
                    // the preceding physical bytes until a new grant.
                    eq(calcite.data.JsonReader.parseDocument(new String(row.progress,StandardCharsets.UTF_8)),
                            calcite.data.JsonReader.parseDocument(new String(previous,StandardCharsets.UTF_8)));
                }else bytes(row.progress,previous,row.label+" progress");
                bytes(row.book,NbtCodec.writeNetwork(book.pack()),row.label+" book");
                xp=0;changes.clear();learned.clear();packets.clear();
            }catch(AssertionError failure){throw new AssertionError(row.label,failure);}
        }
        void click(int slot,int button,PlayContainerPackets.Input input)throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                    new PlayContainerPackets.Header(container,state,(short)slot,(byte)button,input.ordinal()),
                    new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),packets::add);
        }
        void open(LivePlayWorld live)throws Exception{
            eq(true,stock.openStorage(live,List.of(BARREL),StockStorageMenu.Kind.BARREL,()->live.state(BARREL).isPresent(),packets::add));
        }
        void close()throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(container),packets::add);
            eq(false,stock.tableOpen());container=0;stock.ingress().broadcast(packets::add);
        }
        void persist(Path root)throws Exception{
            var save=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"recipeBook",book.pack())),
                    stock.inventory(),stock.selected());save.save(PLAYER,data);
            var snapshot=ledger.snapshot();if(snapshot!=null)new PlayerProgressFiles(root).saveAdvancementsSnapshot(PLAYER,snapshot,
                    bytes-> {if(!Arrays.equals(snapshot,bytes))throw new AssertionError("nonidentical held progress save");});
        }
    }
    private static void actual(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,StockCraftingRecipes crafting,
                               StockAdvancementCatalog catalog,PlayerRecipeBook.Catalog recipes,List<Row> rows,boolean cold)throws Exception{
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);
                var holds=new ArrayList<AutoCloseable>();
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz)));
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)load(level,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
                    var live=world.liveHooks(DIM).orElseThrow().world();
                    CompoundTag data=cold?PlayerSaveFiles.readOnly(root.resolve("players/data")).load(PLAYER).orElseThrow().data():null;
                    var stock=new StockPlayInventoryOwner(data,0,()->true,crafting);stock.ingress().attach();
                    var ledger=new PlayerAdvancementLedger(catalog,cold?new PlayerProgressFiles(root).load(PlayerProgressFiles.Kind.ADVANCEMENTS,PLAYER).orElseThrow():null);
                    var book=cold?PlayerRecipeBook.fromSaved(recipes,data).orElseThrow():new PlayerRecipeBook(recipes);
                    var owner=new Owner(stock,ledger,book,cold?Files.readAllBytes(root.resolve("players/advancements/"+PLAYER+".json")):null);
                    if(!cold){stock.inventory().setMenuSlot(9,item("emerald"));stock.inventory().setMenuSlot(36,item("coal"));}
                    owner.now=cold?NOW+4000:NOW;
                    stock.startInventoryReceipts(owner.packets::add);
                    eq(false,stock.pollsInventoryAdvancements());owner.verify(rows.get(cold?8:0),null);
                    owner.now=cold?NOW+5000:NOW+1000;
                    owner.open(live);owner.verify(rows.get(cold?9:1),null);
                    var swap=PlayContainerPackets.Input.SWAP;
                    owner.now=cold?NOW+6000:NOW+2000;
                    owner.click(0,1,swap);owner.verify(rows.get(cold?10:2),cold?null:55);
                    if(cold){
                        // An actually new criterion now serializes the cold
                        // native loaded order along with the newly gained rows.
                        owner.now=NOW+7000;owner.click(4,4,swap);owner.verify(rows.get(11),58);
                        owner.close();eq(item("diamond"),stock.inventory().menuSlot(37));
                        eq(item("amethyst_shard"),stock.inventory().menuSlot(40));
                        owner.packets.clear();owner.now=NOW+8000;
                        var give=stock.prepareGive(item("redstone"),1);eq(List.of(),give.overflow());give.commit();
                        stock.broadcastCommandInventory(owner.packets::add);
                        owner.verify(rows.get(12),41);
                    }
                    else{
                        // No owner tick or periodic poll between entering and leaving the real
                        // inventory. The diamond recipe grants must nevertheless survive.
                        owner.click(0,1,swap);owner.verify(rows.get(3),null);eq(null,stock.inventory().menuSlot(37));
                        owner.click(1,0,PlayContainerPackets.Input.QUICK_MOVE);owner.verify(rows.get(4),62);
                        owner.click(2,2,swap);owner.verify(rows.get(5),56);
                        owner.click(3,3,swap);owner.verify(rows.get(6),57);
                        owner.now=NOW+3000;owner.close();owner.verify(rows.get(7),null);
                    }
                    owner.persist(root);live.flush();
                }finally{for(var h:holds)h.close();}
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var jar=assets.resolve("server-26.4.1.jar");
        var catalog=StockAdvancementCatalog.load(jar,registry);var crafting=StockCraftingRecipes.load(jar,registry);
        var recipes=PinnedStockRecipeBook.load(assets.resolve("recipe-book.tsv")).catalog();var rows=rows();
        var temp=Files.createTempDirectory("stock-inventory-listener");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);seed(root);
            actual(root,assets,registry,crafting,catalog,recipes,rows,false);
            bytes(rows.get(7).progress,Files.readAllBytes(root.resolve("players/advancements/"+PLAYER+".json")),"first physical grant");
            actual(root,assets,registry,crafting,catalog,recipes,rows,true);
            bytes(rows.get(12).progress,Files.readAllBytes(root.resolve("players/advancements/"+PLAYER+".json")),"cold physical grant");
            var saved=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(PLAYER).orElseThrow();
            bytes(rows.get(12).book,NbtCodec.writeNetwork((CompoundTag)saved.data().children().get("recipeBook")),"cold physical book");
            int recipesCount=rows.stream().mapToInt(r->r.learned.size()).sum(),packets=rows.stream().mapToInt(r->r.packets.size()).sum();
            System.out.println("13 native menu listener stages, "+recipesCount+" ordered recipe grants and "+packets+
                    " exact packets; real transient hold released before a tick, cold physical ledger/book/inventory, no duplicate");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

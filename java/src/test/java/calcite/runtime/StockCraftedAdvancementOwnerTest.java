package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Component;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Native actual stock recipe listener/award output plus real result-slot owner and cold saves. */
public final class StockCraftedAdvancementOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final BlockPos TABLE=new BlockPos(3,80,3),SMITH=new BlockPos(6,80,3),BARREL=new BlockPos(9,80,3);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int TABLE_STATE=R.blockStates().decode(new StringTag("minecraft:crafting_table")),SMITH_STATE=R.blockStates().decode(new StringTag("minecraft:smithing_table")),BARREL_STATE=R.blockStates().decode(new StringTag("minecraft:barrel"));
    private record Row(String label,String recipe,List<Stack> grid,long now,int grants,int finished,int xp,byte[] snapshot){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String label){if(!Arrays.equals(a,b))throw new AssertionError(label+"\nexpected="+(a==null?"-":new String(a,StandardCharsets.UTF_8))+"\nactual="+(b==null?"-":new String(b,StandardCharsets.UTF_8)));}
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockCraftedAdvancementOwnerTest.class.getResourceAsStream("stock-crafted-advancement-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",-1);eq(8,f.length);
                var grid=new ArrayList<Stack>();
                if(!f[2].equals("-"))for(var cell:f[2].split(",")){
                    var v=cell.split("=");grid.add(v[0].equals("-")?null:stack(v[0],Integer.parseInt(v[1])));
                }
                out.add(new Row(f[0],f[1],Collections.unmodifiableList(grid),Long.parseLong(f[3]),Integer.parseInt(f[4]),
                        Integer.parseInt(f[5]),Integer.parseInt(f[6]),f[7].equals("-")?null:HexFormat.of().parseHex(f[7])));
            }
        }
        return List.copyOf(out);
    }
    private static StockPlayInventoryOwner.CraftReceipt receipt(Row row){
        return new StockPlayInventoryOwner.CraftReceipt(row.recipe,row.grid,row.recipe.equals("minecraft:decorated_pot"));
    }
    private static void result(Row row,PlayerAdvancementLedger ledger,byte[] before,List<PlayerAdvancementLedger.Reward> rewards)throws Exception{
        eq(row.finished,rewards.size());
        eq(row.xp,rewards.stream().mapToInt(PlayerAdvancementLedger.Reward::experience).sum());
        check(rewards.stream().allMatch(r->r.recipes().isEmpty()),"unexpected attached recipe action");
        bytes(row.grants==0?before:row.snapshot,ledger.snapshot(),row.label);
    }
    private static void detached(StockAdvancementCatalog catalog,List<Row> rows)throws Exception{
        var chain=new PlayerAdvancementLedger(catalog,null);
        int plans=0,grants=0,finishes=0,experience=0;
        for(var l:catalog.triggeredBy("minecraft:recipe_crafted"))if(catalog.craftedPlan(l.criterion().conditions())!=null)plans++;
        eq(27,plans);
        for(var row:rows){
            var ledger=row.label.startsWith("chain-")?chain:new PlayerAdvancementLedger(catalog,null);
            var before=ledger.snapshot();
            result(row,ledger,before,ledger.crafted(receipt(row),row.now));
            grants+=row.grants;finishes+=row.finished;experience+=row.xp;
            if(row.label.equals("chain-2")){
                var data=calcite.data.JsonReader.parseDocument(new String(ledger.snapshot(),StandardCharsets.UTF_8));
                chain=new PlayerAdvancementLedger(catalog,new HistoricalPlayerProgress.Loaded(data,MinecraftProtocol.DATA_VERSION,HistoricalPlayerProgress.Fallback.NONE));
            }
        }
        eq(34,rows.size());eq(37,grants);eq(22,finishes);eq(150,experience);
        var pot=catalog.definition("minecraft:adventure/craft_decorated_pot_using_only_sherds");
        var unverified=new PlayerAdvancementLedger(new StockAdvancementCatalog(Map.of(pot.id(),pot),Map.of()),null);
        eq(List.of(),unverified.crafted(receipt(rows.getFirst()),rows.getFirst().now));eq(null,unverified.snapshot());
        check(catalog.triggeredBy("minecraft:crafter_recipe_crafted").stream().allMatch(l->catalog.craftedPlan(l.criterion().conditions())==null),"remote crafter selected");
        System.out.println("27 exact verified stock recipe plans; "+rows.size()+" native rows, "+grants+" criteria, "+finishes+" completions, "+experience+" XP; synthetic and crafter unselected");
    }
    private static String name(byte[] packet)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private static final class View {
        final StockPlayInventoryOwner stock;
        final List<byte[]> packets=new ArrayList<>();
        final Stack[] slots=new Stack[100];
        int container,state;
        View(StockPlayInventoryOwner stock){this.stock=stock;}
        void read()throws Exception{
            for(var packet:packets)switch(name(packet)){
                case "container_set_content" -> {
                    var c=PlayContainerPackets.readContent(packet,ITEMS.stockMapCodec());
                    if(container==0||c.container()==container){container=c.container();state=c.state();Arrays.fill(slots,null);c.slots().toArray(slots);}
                }
                case "container_set_slot" -> {
                    var s=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());
                    if(s.container()==container){state=s.state();slots[s.slot()]=s.stack();}
                }
                default -> {}
            }
            packets.clear();
        }
        void click(int slot,int button,PlayContainerPackets.Input input)throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                    new PlayContainerPackets.Header(container,state,(short)slot,(byte)button,input.ordinal()),
                    new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),packets::add);
            read();
        }
        void close()throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(container),packets::add);
            check(!stock.tableOpen(),"menu remained open");
        }
    }
    /** Fill only the fixture-authorized carried slots; never discard a prior result. */
    private static void input(StockPlayInventoryOwner owner,int index,Stack stack)throws Exception{
        var inv=owner.inventory();int slot=36+index;
        if(inv.menuSlot(slot)!=null){
            int empty=9;while(empty<36&&inv.menuSlot(empty)!=null)empty++;
            check(empty<36,"no stock inventory room");
            inv.setMenuSlot(empty,inv.menuSlot(slot));
        }
        inv.setMenuSlot(slot,stack);
    }
    private static void take(Row row,StockPlayInventoryOwner stock,LivePlayWorld world,LiveStockStations stations,
                             List<StockPlayInventoryOwner.CraftReceipt> receipts)throws Exception{
        var view=new View(stock);int beforePreview=receipts.size();
        var veto=new boolean[]{row.label.equals("all-sherds")};
        if(veto[0])stock.withClickGate(()->true,(h,slots,cursor)->{
            if(h.slot()==0&&veto[0]){veto[0]=false;return true;}
            return false;
        });
        boolean trim=row.label.startsWith("fresh-")||row.label.startsWith("chain-");
        if(trim){
            for(int i=0;i<3;i++)input(stock,i,row.grid.get(i));
            check(stock.openStation(stations,SMITH,StockStationMenu.Kind.SMITHING,
                    ()->world.state(SMITH).orElse(-1)==SMITH_STATE,view.packets::add),"admitted smithing owner");
            view.read();for(int i=0;i<3;i++)view.click(i,i,PlayContainerPackets.Input.SWAP);
            var made=view.slots[3];
            check(made!=null&&made.item()==StockItemData.id("minecraft:iron_chestplate")&&
                    ITEMS.effective(made,Component.TRIM) instanceof calcite.wire.StockItemOrnaments.Trim,"stock smithing preview");
            eq(beforePreview,receipts.size());
            int prior=receipts.size();view.click(3,0,PlayContainerPackets.Input.QUICK_MOVE);
            eq(prior+1,receipts.size());eq(receipt(row),receipts.getLast());
            eq(null,view.slots[0]);eq(null,view.slots[1]);eq(null,view.slots[2]);eq(null,view.slots[3]);
            check(has(stock,made),"result missing from real carried inventory");
        }else{
            int[] positions={2,4,6,8};
            for(int i=0;i<4;i++)input(stock,i,row.grid.get(positions[i]-1));
            check(stock.openTable(()->world.state(TABLE).orElse(-1)==TABLE_STATE,view.packets::add),"admitted table owner");
            view.read();for(int i=0;i<4;i++)view.click(positions[i],i,PlayContainerPackets.Input.SWAP);
            var made=view.slots[0];check(made!=null&&made.item()==StockItemData.id("minecraft:decorated_pot"),"stock pot preview");
            eq(beforePreview,receipts.size());
            int prior=receipts.size();
            if(veto[0]){view.click(0,0,PlayContainerPackets.Input.QUICK_MOVE);eq(false,veto[0]);eq(prior,receipts.size());eq(made,view.slots[0]);}
            view.click(0,0,PlayContainerPackets.Input.QUICK_MOVE);
            eq(prior+1,receipts.size());eq(receipt(row),receipts.getLast());
            check(has(stock,made),"pot result missing");eq(null,view.slots[0]);
        }
        int prior=receipts.size();view.click(trim?3:0,0,PlayContainerPackets.Input.QUICK_MOVE);eq(prior,receipts.size());
        view.close();
    }
    private static void unverifiedPreview(StockCraftingRecipes crafting,LivePlayWorld world,LiveStockStations stations,Row row)throws Exception{
        var stock=new StockPlayInventoryOwner(null,0,()->true,crafting);
        stock.ingress().attach();var seen=new ArrayList<StockPlayInventoryOwner.CraftReceipt>();stock.bindCraftReceipts(seen::add);
        var view=new View(stock);
        for(int i=0;i<3;i++)input(stock,i,row.grid.get(i));
        check(stock.openStation(stations,SMITH,StockStationMenu.Kind.SMITHING,()->world.state(SMITH).orElse(-1)==SMITH_STATE,view.packets::add),
                "existing non-selected smithing owner");
        view.read();for(int i=0;i<3;i++)view.click(i,i,PlayContainerPackets.Input.SWAP);
        eq(null,view.slots[3]);view.click(3,0,PlayContainerPackets.Input.QUICK_MOVE);eq(List.of(),seen);
        for(int i=0;i<3;i++)eq(row.grid.get(i),view.slots[i]);
        view.close();
    }
    private static int hotbar(StockPlayInventoryOwner owner,Stack wanted){
        for(int n=36;n<=44;n++)if(wanted.equals(owner.inventory().menuSlot(n)))return n;
        throw new AssertionError("result not in expected reverse hotbar order");
    }
    private static void persistBarrel(StockPlayInventoryOwner stock,LivePlayWorld world,Stack wanted)throws Exception{
        var view=new View(stock);int slot=hotbar(stock,wanted);
        check(stock.openStorage(world,List.of(BARREL),StockStorageMenu.Kind.BARREL,()->world.state(BARREL).isPresent()&&R.blockType(world.state(BARREL).getAsInt())==R.blockType(BARREL_STATE),view.packets::add),"held barrel");
        view.read();view.click(0,slot-36,PlayContainerPackets.Input.SWAP);
        eq(wanted,view.slots[0]);eq(null,stock.inventory().menuSlot(slot));view.close();
        eq(wanted,new StockStorageMenu(world,List.of(BARREL),StockStorageMenu.Kind.BARREL,null).slot(0));
    }
    private static void persistDrop(StockPlayInventoryOwner stock,PreparedCohortService.TicketedWorld world,UUID player,Stack wanted)throws Exception{
        int slot=hotbar(stock,wanted);var entities=world.liveItems(DIM).orElseThrow();var at=new Vec3(7.5,81,6.5);
        var toss=new LiveItemTransfers(entities,player,()->new LiveItemTransfers.Toss(at,new Vec3(0,0,0)));
        stock.withItemTransfers(()->toss);
        stock.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                new PlayContainerPackets.Header(0,1,(short)slot,(byte)1,PlayContainerPackets.Input.THROW.ordinal()),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),ignored->{});
        eq(null,stock.inventory().menuSlot(slot));check(entities.views().stream().anyMatch(v->wanted.equals(v.stack())),"actual dropped stock armor");
        world.flushItemTransfers(DIM);
    }
    private static boolean has(StockPlayInventoryOwner owner,Stack wanted){
        for(int slot=9;slot<=44;slot++)if(wanted.equals(owner.inventory().menuSlot(slot)))return true;
        return false;
    }
    private static Stack trimmed(String material,String pattern,String item,int count){
        var a=calcite.wire.StockItemOrnaments.Named.parse(calcite.wire.StockItemOrnaments.Registry.MATERIAL,material);
        var b=calcite.wire.StockItemOrnaments.Named.parse(calcite.wire.StockItemOrnaments.Registry.PATTERN,pattern);
        return new Stack(StockItemData.id(item),count,List.of(new ScalarItemStacks.Change(Component.TRIM,new calcite.wire.StockItemOrnaments.Trim(a,b))));
    }
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void refused(Checked action,String label)throws Exception{
        try{action.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("unexpected admitted: "+label);
    }
    private static void nativeTrimCodec(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var trimmable=new HashSet<Integer>();
        for(var g:registry.tagGroups())if(g.registry().equals("minecraft:item"))for(var tag:g.tags())
            if(tag.name().equals("minecraft:trimmable_armor"))for(int item:tag.ids())trimmable.add(item);
        eq(29,trimmable.size());var simple=trimmed("diamond","coast","minecraft:iron_chestplate",1);
        var trim=ITEMS.effective(simple,Component.TRIM);
        for(int i=0;i<ITEMS.itemCount();i++)eq(trimmable.contains(i),ITEMS.liveStockTrim(StockItemData.name(i),1,trim));
        int compared=0,rawBytes=0;
        try(var in=Objects.requireNonNull(StockCraftedAdvancementOwnerTest.class.getResourceAsStream("stock-trim-owner-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");eq(5,f.length);
                var item=trimmed(f[0],f[1],"minecraft:iron_chestplate",1);
                var w=new PacketWriter();ITEMS.stockMapCodec().write(w,item);
                var wire=HexFormat.of().parseHex(f[2]);bytes(wire,w.toByteArray(),"native trim wire "+f[0]+":"+f[1]);
                var r=new PacketReader(wire);eq(item,ITEMS.stockMapCodec().read(r));r.finish();
                var saved=StockItemData.toSavedPlay(item);var nativeNbt=HexFormat.of().parseHex(f[3]);
                eq(NbtCodec.readNetwork(nativeNbt),saved);
                check(Arrays.equals(nativeNbt,NbtCodec.writeNetwork(saved)),"native trim NBT bytes differ: "+f[0]+":"+f[1]);
                eq(item,StockItemData.fromOwnedStockPlay(saved).stack());
                eq(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSavedPlay(saved).status());
                var hash=(Map<?,?>)calcite.data.JsonReader.parseTree(new String(HexFormat.of().parseHex(f[4]),StandardCharsets.UTF_8));
                var body=(Map<?,?>)hash.get("hash");var added=(Map<?,?>)body.get("added");
                int expected=Integer.parseInt(((calcite.data.JsonReader.NumberToken)added.get("minecraft:trim")).text());
                eq(Map.of(ITEMS.componentId(Component.TRIM),expected),StockItemData.hashVisiblePlay(item).added());
                compared++;rawBytes+=wire.length+nativeNbt.length;
            }
        }
        eq(198,compared);
        var bad=List.of(trimmed("diamond","coast","minecraft:stone",1),trimmed("diamond","coast","minecraft:iron_chestplate",2),
                new Stack(simple.item(),1,List.of(new ScalarItemStacks.Change(Component.TRIM,null))),
                new Stack(simple.item(),1,List.of(new ScalarItemStacks.Change(Component.TRIM,trim),new ScalarItemStacks.Change(Component.TRIM,trim))));
        for(var item:bad){refused(()->ITEMS.stockMapCodec().write(new PacketWriter(),item),"invalid named trim");refused(()->StockItemData.toSavedPlay(item),"invalid saved trim");}
        refused(()->ITEMS.writeCreative((short)36,simple),"creative trim");
        var wireTrim=(calcite.wire.StockItemOrnaments.Trim)trim;
        var foreignCreative=new PacketWriter().varInt(1).varInt(simple.item()).varInt(1).varInt(0)
                .varInt(ITEMS.componentId(Component.TRIM)).varInt(2)
                .varInt(((calcite.wire.StockItemOrnaments.Named)wireTrim.material()).index()+1)
                .varInt(((calcite.wire.StockItemOrnaments.Named)wireTrim.pattern()).index()+1).toByteArray();
        try{
            PlayCreativeSlotPackets.decodeStack(new PlayCreativeSlotPackets.Request((short)36,foreignCreative),ITEMS.creativeDecoder());
            throw new AssertionError("creative decoder accepted trim");
        }catch(PlayCreativeSlotPackets.UnsupportedStack|ProtocolException expected){}
        var saved=StockItemData.toSavedPlay(simple);
        var nested=new CompoundTag(Map.of("id",new StringTag("minecraft:bundle"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:bundle_contents",new ListTag(10,List.of(saved))))));
        eq(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSavedPlay(nested).status());
        var unknown=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_chestplate"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:trim",new CompoundTag(Map.of(
                        "material",new StringTag("minecraft:diamond"),"pattern",new StringTag("test:unknown")))))));
        check(StockItemData.fromOwnedStockPlay(unknown).status()!=StockItemData.Read.DecodedStatus.OK,"foreign trim holder");
        var inline=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_chestplate"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:trim",new CompoundTag(Map.of(
                        "material",new StringTag("minecraft:diamond"),"pattern",new CompoundTag(Map.of(
                                "asset_id",new StringTag("minecraft:coast"),"description",new StringTag("custom")))))))));
        check(StockItemData.fromOwnedStockPlay(inline).status()!=StockItemData.Read.DecodedStatus.OK,"inline trim holder");
        System.out.println("198 native named armor trims: "+rawBytes+" exact wire/NBT bytes and hashes; all 29 stock armor tag IDs; prior supplied/guest/nested/creative/foreign/inline guards");
    }
    private static void physical(StockAdvancementCatalog catalog,StockCraftingRecipes crafting,
                                 PinnedVanillaRegistrySnapshot registry,Path assets,List<Row> rows)throws Exception{
        var tmp=Files.createTempDirectory("stock-craft-advancement");var root=tmp.resolve("world");
        int actual=0,claimFiles=0,playerSaves=0;var persisted=new HashMap<UUID,byte[]>();
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var pubs=new LiveBlockPublications();
                try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);
                    var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var hooks=world.liveHooks(DIM).orElseThrow();var live=hooks.world();
                        check(live.replace(TABLE,TABLE_STATE).isPresent()&&live.replace(SMITH,SMITH_STATE).isPresent()&&
                                live.replace(BARREL,BARREL_STATE).isPresent(),"physical table, smithing and barrel blocks");
                        unverifiedPreview(crafting,live,hooks.stations(),rows.stream().filter(r->r.label.equals("fresh-bolt")).findFirst().orElseThrow());
                        var progress=new PlayerProgressFiles(root);var playerFiles=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                        var chainId=new UUID(63,99);
                        var chain=new PlayerAdvancementLedger(catalog,null);CompoundTag chainData=null;
                        for(var row:rows){
                            boolean chaining=row.label.startsWith("chain-");
                            boolean real=chaining||row.label.startsWith("fresh-")||Set.of("all-sherds","same-sherds","one-brick").contains(row.label);
                            if(!real)continue;
                            var player=chaining?chainId:new UUID(63,actual+1);
                            var ledger=chaining?chain:new PlayerAdvancementLedger(catalog,null);
                            var stock=new StockPlayInventoryOwner(chaining?chainData:null,0,()->true,crafting);
                            stock.ingress().attach();
                            stock.enableVerifiedStockTrim();
                            var receipts=new ArrayList<StockPlayInventoryOwner.CraftReceipt>();var rewards=new ArrayList<PlayerAdvancementLedger.Reward>();
                            stock.bindCraftReceipts(r->{receipts.add(r);rewards.addAll(ledger.crafted(r,row.now));});
                            var before=ledger.snapshot();
                            take(row,stock,live,hooks.stations(),receipts);
                            result(row,ledger,before,rewards);actual++;
                            if(row.label.equals("fresh-bolt"))persistBarrel(stock,live,trimmed("diamond","bolt","minecraft:iron_chestplate",1));
                            if(row.label.equals("fresh-coast"))persistDrop(stock,world,player,trimmed("diamond","coast","minecraft:iron_chestplate",1));
                            var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),
                                    stock.inventory(),stock.selected());
                            playerFiles.save(player,data);playerSaves++;
                            var read=playerFiles.load(player).orElseThrow().data();
                            var restored=new StockPlayInventoryOwner(read,0,()->true,crafting);
                            for(int slot=9;slot<=45;slot++)eq(stock.inventory().menuSlot(slot),restored.inventory().menuSlot(slot));
                            if(chaining)chainData=read;
                            if(row.grants>0){
                                var snapshot=ledger.snapshot();var published=new ArrayList<byte[]>();
                                progress.saveAdvancementsSnapshot(player,snapshot,published::add);
                                eq(1,published.size());bytes(row.snapshot,published.getFirst(),row.label+" durable receipt");
                                persisted.put(player,snapshot);claimFiles++;
                            }
                            if(row.label.equals("chain-2"))
                                chain=new PlayerAdvancementLedger(catalog,progress.load(PlayerProgressFiles.Kind.ADVANCEMENTS,chainId).orElseThrow());
                        }
                        live.flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            var center=new ChunkPos(0,0);
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,center).orElseThrow();
                var blockEntities=(ListTag)doc.tag().children().get("block_entities");
                var barrel=(CompoundTag)blockEntities.elements().stream().filter(t->t instanceof CompoundTag b&&
                        new StringTag("minecraft:barrel").equals(b.children().get("id"))).findFirst().orElseThrow();
                var stored=(CompoundTag)((ListTag)barrel.children().get("Items")).elements().getFirst();
                eq(trimmed("diamond","bolt","minecraft:iron_chestplate",1),StockItemData.fromOwnedStockPlay(stored).stack());
            }
            var entityRows=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(center).entities();
            check(entityRows.stream().anyMatch(t->t.children().get("Item") instanceof CompoundTag item&&
                    trimmed("diamond","coast","minecraft:iron_chestplate",1).equals(StockItemData.fromOwnedStockPlay(item).stack())),"cold physical trimmed drop absent");
            var coldFiles=new PlayerProgressFiles(root);
            for(var e:persisted.entrySet()){
                bytes(e.getValue(),Files.readAllBytes(root.resolve("players/advancements/"+e.getKey()+".json")),"cold physical");
                var cold=new PlayerAdvancementLedger(catalog,coldFiles.load(PlayerProgressFiles.Kind.ADVANCEMENTS,e.getKey()).orElseThrow());
                eq(null,cold.snapshot());
            }
            eq(30,actual);eq(28,claimFiles);eq(30,playerSaves);eq(21,persisted.size());
            System.out.println(actual+" actual table/smithing result takes, "+claimFiles+" ordered advancement publications; "+persisted.size()+" unique physical advancement files; "+playerSaves+" cold player inventories; actual barrel and item drop cold; unselected smithing refusal");
        }finally{try(var p=Files.walk(tmp)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        var config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var jar=assets.resolve("server-26.4.1.jar");
        var catalog=StockAdvancementCatalog.load(jar,registry);var crafting=StockCraftingRecipes.load(jar,registry);
        var rows=rows();detached(catalog,rows);nativeTrimCodec(registry);physical(catalog,crafting,registry,assets,rows);
    }
}

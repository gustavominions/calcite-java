package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Actual native potion-slot onTake, stock menu clicks and cold physical saves. */
public final class StockBrewedAdvancementOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=1760000000000L;
    private static final String ID="minecraft:nether/brew_potion";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Stack WATER=potion("potion","water"),AWKWARD=potion("potion","awkward"),
            SPLASH=potion("splash_potion","swiftness"),LINGER=potion("lingering_potion","strength"),
            GLASS=item("glass_bottle",1),EMPTY=item("potion",1),WART=item("nether_wart",2);
    private record Row(String label,Stack taken,int grants,Stack bottle,Stack reagent,Stack cursor,Stack hotbar,
                       Stack lastHotbar,Stack offhand,byte[] snapshot,Stack secondHotbar,Stack thrown,List<String> effects){}
    private record Case(String label,Stack bottle,int slot,int button,PlayContainerPackets.Input click,Stack cursor,
                        Stack hotbar,boolean full,boolean physical,long now){}
    private static final PlayContainerPackets.Input PICK=PlayContainerPackets.Input.PICKUP,QUICK=PlayContainerPackets.Input.QUICK_MOVE,
            SWAP=PlayContainerPackets.Input.SWAP,THROW=PlayContainerPackets.Input.THROW,CLONE=PlayContainerPackets.Input.CLONE;
    private static final List<Case> CASES=List.of(
            new Case("water-pickup",WATER,0,0,PICK,null,null,false,true,NOW),
            new Case("repeat-pickup",AWKWARD,0,1,PICK,null,null,false,true,NOW+1000),
            new Case("cold-repeat",SPLASH,0,0,QUICK,null,null,false,true,NOW+2000),
            new Case("awkward-shift",AWKWARD,0,0,QUICK,null,null,false,true,NOW),
            new Case("glass-pickup",GLASS,0,0,PICK,null,null,false,true,NOW),
            new Case("splash-swap",SPLASH,0,0,SWAP,null,null,false,true,NOW),
            new Case("linger-offhand",LINGER,0,40,SWAP,null,null,false,true,NOW),
            new Case("hotbar-exchange",WATER,0,0,SWAP,null,AWKWARD,false,true,NOW),
            new Case("cursor-exchange",WATER,0,0,PICK,AWKWARD,null,false,true,NOW),
            new Case("insert",null,0,0,PICK,WATER,null,false,true,NOW),
            new Case("full-shift",WATER,0,0,QUICK,null,null,true,true,NOW),
            new Case("reagent-take",WATER,3,0,PICK,null,null,false,true,NOW),
            new Case("empty-potion",EMPTY,0,0,PICK,null,null,false,true,NOW),
            new Case("throw",WATER,0,0,THROW,null,null,false,true,NOW),
            new Case("clone",WATER,0,2,CLONE,null,null,false,false,NOW),
            new Case("overflow-hotbar",WATER,0,0,SWAP,null,item("glass_bottle",3),false,true,NOW),
            new Case("overflow-offhand",SPLASH,0,40,SWAP,null,item("glass_bottle",3),false,true,NOW),
            new Case("overflow-glass",GLASS,0,0,SWAP,null,item("glass_bottle",3),false,true,NOW),
            new Case("overflow-thrown",LINGER,0,0,SWAP,null,item("glass_bottle",3),true,true,NOW));
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Stack potion(String name,String potion){return new Stack(StockItemData.id("minecraft:"+name),1,
            List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:"+potion,List.of()))));}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){
        if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual));
    }
    private static Stack parse(String v){
        if(v.equals("-"))return null;var f=v.split("/");
        var name=f[0].substring("minecraft:".length());
        if(f[2].equals("-"))return item(name,Integer.parseInt(f[1]));
        return potion(name,f[2].substring("minecraft:".length()));
    }
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockBrewedAdvancementOwnerTest.class.getResourceAsStream("stock-brewed-advancement-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",-1);eq(13,f.length);
                out.add(new Row(f[0],parse(f[1]),Integer.parseInt(f[2]),parse(f[3]),parse(f[4]),parse(f[5]),parse(f[6]),
                        parse(f[7]),parse(f[8]),f[9].equals("-")?null:HexFormat.of().parseHex(f[9]),
                        parse(f[10]),parse(f[11]),f[12].equals("-")?List.of():List.of(f[12].split(";"))));
            }
        }
        eq(CASES.size(),out.size());return List.copyOf(out);
    }
    private static boolean potionContents(Stack stack){
        return stack!=null&&ITEMS.effective(stack,Component.POTION_CONTENTS) instanceof PotionValue;
    }
    private static void detached(List<Row> rows,StockAdvancementCatalog catalog)throws Exception{
        eq(true,catalog.brewedPotionPlan());
        PlayerAdvancementLedger chain=new PlayerAdvancementLedger(catalog,null);int grants=0;
        for(int i=0;i<rows.size();i++){
            var row=rows.get(i);var ledger=i<3?chain:new PlayerAdvancementLedger(catalog,null);
            var prior=ledger.snapshot();var rewards=ledger.brewed(row.taken,CASES.get(i).now);
            eq(row.grants,rewards.size());
            eq(true,rewards.stream().allMatch(r->r.experience()==0&&r.recipes().isEmpty()));
            bytes(row.grants>0?row.snapshot:prior,ledger.snapshot(),row.label);
            grants+=rewards.size();
            if(i==1)chain=new PlayerAdvancementLedger(catalog,new HistoricalPlayerProgress.Loaded(
                    calcite.data.JsonReader.parseDocument(new String(ledger.snapshot(),StandardCharsets.UTF_8)),
                    MinecraftProtocol.DATA_VERSION,HistoricalPlayerProgress.Fallback.NONE));
        }
        var def=catalog.definition(ID);var synthetic=new PlayerAdvancementLedger(new StockAdvancementCatalog(Map.of(ID,def),Map.of()),null);
        eq(List.of(),synthetic.brewed(WATER,NOW));eq(null,synthetic.snapshot());
        var removed=new Stack(WATER.item(),1,List.of(new Change(Component.POTION_CONTENTS,null)));
        var fresh=new PlayerAdvancementLedger(catalog,null);
        eq(List.of(),fresh.brewed(removed,NOW));eq(null,fresh.snapshot());
        System.out.println("native stock brewed potion: "+rows.size()+" menu receipts, "+grants+" ordered criterion completions; synthetic and removed component controls");
    }
    private static BlockPos stand(int i){return new BlockPos(COLUMN.x()*16+2+(i%4)*3,-60,COLUMN.z()*16+2+(i/4)*3);}
    private static int block(boolean present){
        var fields=Map.<String,Tag>of("has_bottle_0",new StringTag(Boolean.toString(present)),
                "has_bottle_1",new StringTag("false"),"has_bottle_2",new StringTag("false"));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:brewing_stand"),"properties",new CompoundTag(fields))));
    }
    private static CompoundTag slotted(Stack stack,int slot)throws Exception{
        var fields=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());fields.put("Slot",new ByteTag((byte)slot));return new CompoundTag(fields);
    }
    private static CompoundTag saved(BlockPos pos,Stack bottle,Stack reagent)throws Exception{
        var items=new ArrayList<Tag>();if(bottle!=null)items.add(slotted(bottle,0));if(reagent!=null)items.add(slotted(reagent,3));
        return new CompoundTag(Map.of("id",new StringTag("minecraft:brewing_stand"),"x",new IntTag(pos.x()),"y",new IntTag(pos.y()),
                "z",new IntTag(pos.z()),"Items",new ListTag(items.isEmpty()?0:10,items),"BrewTime",new IntTag(0),
                "Fuel",new IntTag(0),"total_brew_time",new IntTag(400),"total_fuel",new IntTag(20),"speed_multiplier",new FloatTag(1)));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root)throws Exception{
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(COLUMN)){
                var entities=new ArrayList<Tag>();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int i=0;i<CASES.size();i++){
                    var pos=stand(i);var bottle=CASES.get(i).bottle;
                    if(i==3){
                        // The actual stock tick finishes a water+wart brew;
                        // the native fixture begins at its resulting state.
                        var fields2=new LinkedHashMap<>(saved(pos,WATER,item("nether_wart",3)).children());
                        fields2.put("BrewTime",new IntTag(1));fields2.put("Fuel",new IntTag(7));
                        entities.add(new CompoundTag(fields2));
                    }else entities.add(saved(pos,bottle,WART));
                    palette.set(pos.x()&15,pos.y()&15,pos.z()&15,block(bottle!=null));
                    palette.set(pos.x()&15,(pos.y()-1)&15,pos.z()&15,R.blockStates().decode(new StringTag("minecraft:stone")));
                }
                fields.put("block_entities",new ListTag(10,entities));doc=doc.withTag(new CompoundTag(fields));
                doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static String name(byte[] packet)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private static final class View{
        final StockPlayInventoryOwner stock;final List<byte[]> packets=new ArrayList<>();
        int container,state;Stack cursor;
        View(StockPlayInventoryOwner stock){this.stock=stock;}
        void read()throws Exception{
            for(var packet:packets)switch(name(packet)){
                case "container_set_content"->{var c=PlayContainerPackets.readContent(packet,ITEMS.stockMapCodec());container=c.container();state=c.state();cursor=c.cursor();}
                case "container_set_slot"->{var s=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());if(s.container()==container)state=s.state();}
                case "set_cursor_item"->cursor=PlayContainerPackets.readCursor(packet,ITEMS.stockMapCodec());
                default->{}
            }
            packets.clear();
        }
        void click(int slot,int button,PlayContainerPackets.Input click)throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                    new PlayContainerPackets.Header(container,state,(short)slot,(byte)button,click.ordinal()),
                    new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),packets::add);
            read();
            // An acknowledged empty client prediction can suppress an empty
            // cursor correction. Read the actual held screen, not stale remote state.
            stock.repairDirectUse(calcite.game.PlayerBlockUse.Hand.MAIN,packets::add);read();
        }
        void close()throws Exception{
            stock.receiveInventory(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(container),packets::add);
            eq(false,stock.tableOpen());
        }
    }
    private static void verify(Row row,View view,StockStationMenu menu)throws Exception{
        eq(row.bottle,menu.slot(0));eq(row.reagent,menu.slot(3));
        eq(row.cursor,view.cursor);eq(row.hotbar,view.stock.inventory().menuSlot(36));
        eq(row.lastHotbar,view.stock.inventory().menuSlot(44));eq(row.offhand,view.stock.inventory().menuSlot(45));
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>end)throw new AssertionError("held column unavailable "+p);Thread.sleep(1);
        }
    }
    private static void physical(List<Row> rows,StockAdvancementCatalog catalog,StockCraftingRecipes crafting,
                                 PinnedVanillaRegistrySnapshot registry,Path assets)throws Exception{
        var temp=Files.createTempDirectory("stock-brewed-advancement");var root=temp.resolve("world");
        var chainId=new UUID(63,1);var snapshots=new LinkedHashMap<UUID,byte[]>();int did=0,saves=0,claims=0;
        var chain=new PlayerAdvancementLedger(catalog,null);
        try{
            StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var saved=SavedWorldStart.open(root)){
                saved.registry(registry);var pubs=new LiveBlockPublications();
                try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(saved)){
                    world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);
                    var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz)));
                        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)load(level,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
                        var live=world.liveHooks(DIM).orElseThrow();var progress=new PlayerProgressFiles(root);
                        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                        for(int i=0;i<rows.size();i++){
                            var row=rows.get(i);var c=CASES.get(i);eq(row.label,c.label);
                            if(!c.physical)continue; // existing virtual station CLONE is not implemented, not new admission.
                            var pos=stand(i);UUID id=i<3?chainId:new UUID(63,i+1);
                            var ledger=i<3?chain:new PlayerAdvancementLedger(catalog,null);
                            var owner=new StockPlayInventoryOwner(null,0,()->true,crafting);owner.ingress().attach();
                            var stats=new PlayerStatistics(false);owner.bindStatistics(stats);
                            var view=new View(owner);var actual=new ArrayList<Stack>();var awards=new ArrayList<PlayerAdvancementLedger.Reward>();
                            owner.bindBrewedReceipts(taken->{
                                // Real saved station owner has already accepted its new bottle fields,
                                // even though client correction packets have not been sent.
                                var contents=live.world().blockEntity(pos).orElseThrow().children().get("Items");
                                if(!(contents instanceof ListTag))throw new AssertionError("no committed station inventory");
                                if(c.label.equals("overflow-thrown"))eq(0,stats.value("minecraft:custom","minecraft:drop"));
                                actual.add(taken);awards.addAll(ledger.brewed(taken,c.now));
                            });
                            if(c.full)for(int n=9;n<=44;n++)owner.inventory().setMenuSlot(n,item("stone",64));
                            if(c.hotbar!=null)owner.inventory().setMenuSlot(c.button==40?45:36,c.hotbar);
                            if(c.click==THROW){
                                var toss=new LiveItemTransfers(world.liveItems(DIM).orElseThrow(),id,()->new LiveItemTransfers.Toss(
                                        new Vec3(pos.x()+.5,pos.y()+1,pos.z()+.5),new Vec3(0,0,0)));
                                owner.withItemTransfers(()->toss);
                            }
                            if(!owner.openStation(live.stations(),pos,StockStationMenu.Kind.BREWING_STAND,
                                    ()->live.world().state(pos).isPresent(),view.packets::add))throw new AssertionError("station did not open "+row.label);
                            view.read();eq(List.of(),actual);
                            var menu=live.stations().menu(pos).orElseThrow();
                            if(i==3){
                                eq(WATER,menu.slot(0));eq(null,ledger.snapshot());
                                live.stations().tickManagedStation(pos,live.world().blockEntity(pos).orElseThrow());
                                eq(AWKWARD,menu.slot(0));eq(WART,menu.slot(3));eq(List.of(),actual);eq(null,ledger.snapshot());
                                owner.broadcastTable(view.packets::add);view.read();
                            }
                            if(c.cursor!=null){
                                owner.inventory().setMenuSlot(36,c.cursor);view.click(32,0,PICK);eq(c.cursor,view.cursor);eq(List.of(),actual);
                            }
                            // A vetoed first take preserves both the station and the ledger.
                            if(i==0){
                                var veto=new boolean[]{true};owner.withClickGate(()->true,(h,slots,cursor)->{
                                    if(veto[0]){veto[0]=false;return true;}return false;
                                });
                                view.click(c.slot,c.button,c.click);eq(c.bottle,menu.slot(0));eq(List.of(),actual);
                            }
                            // An actual occupied overflow must refuse unchanged
                            // if its physical throw owner is absent, even when
                            // the native slot accepts this bottle type.
                            if(c.label.equals("overflow-thrown")){
                                var priorSource=owner.inventory().menuSlot(36);
                                view.click(c.slot,c.button,c.click);
                                eq(c.bottle,menu.slot(0));eq(priorSource,owner.inventory().menuSlot(36));
                                eq(List.of(),actual);eq(0,stats.value("minecraft:custom","minecraft:drop"));
                                var toss=new LiveItemTransfers(world.liveItems(DIM).orElseThrow(),id,()->new LiveItemTransfers.Toss(
                                        new Vec3(pos.x()+.5,pos.y()+1,pos.z()+.5),new Vec3(0,0,0)));
                                owner.withItemTransfers(()->toss);
                                eq(List.of("brewed","thrown"),row.effects);
                            }
                            byte[] prior=ledger.snapshot();
                            view.click(c.slot,c.button,c.click);
                            try{verify(row,view,menu);}catch(AssertionError e){throw new AssertionError(row.label,e);}
                            eq(potionContents(row.taken)?List.of(row.taken):List.of(),actual);
                            eq(row.grants,awards.size());bytes(row.grants>0?row.snapshot:prior,ledger.snapshot(),row.label);
                            eq(row.secondHotbar,owner.inventory().menuSlot(37));
                            if(row.thrown!=null){
                                eq(1,stats.value("minecraft:dropped",StockItemData.name(row.thrown.item())));
                                eq(1,stats.value("minecraft:custom","minecraft:drop"));
                                world.flushItemTransfers(DIM);
                            }else eq(0,stats.value("minecraft:custom","minecraft:drop"));
                            view.close();did++;
                            var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),
                                    owner.inventory(),owner.selected());
                            players.save(id,data);saves++;
                            var restored=new StockPlayInventoryOwner(players.load(id).orElseThrow().data(),0,()->true,crafting);
                            for(int n=9;n<=45;n++)eq(owner.inventory().menuSlot(n),restored.inventory().menuSlot(n));
                            if(row.grants>0){
                                var witness=new ArrayList<byte[]>();progress.saveAdvancementsSnapshot(id,ledger.snapshot(),witness::add);
                                eq(1,witness.size());bytes(row.snapshot,witness.getFirst(),row.label);snapshots.put(id,row.snapshot);claims++;
                            }
                            if(i==1)chain=new PlayerAdvancementLedger(catalog,progress.load(PlayerProgressFiles.Kind.ADVANCEMENTS,id).orElseThrow());
                        }
                        live.world().flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(region,COLUMN).orElseThrow();
                var entities=(ListTag)doc.tag().children().get("block_entities");
                for(int i=0;i<rows.size();i++){
                    if(!CASES.get(i).physical)continue;var pos=stand(i);var row=rows.get(i);
                    var found=(CompoundTag)entities.elements().stream().filter(t->t instanceof CompoundTag b&&
                            new IntTag(pos.x()).equals(b.children().get("x"))&&new IntTag(pos.z()).equals(b.children().get("z"))).findFirst().orElseThrow();
                    eq(saved(pos,row.bottle,row.reagent).children().get("Items"),found.children().get("Items"));
                }
            }
            var coldProgress=new PlayerProgressFiles(root);
            for(var e:snapshots.entrySet()){
                bytes(e.getValue(),Files.readAllBytes(root.resolve("players/advancements/"+e.getKey()+".json")),"cold physical advancement");
                var cold=new PlayerAdvancementLedger(catalog,coldProgress.load(PlayerProgressFiles.Kind.ADVANCEMENTS,e.getKey()).orElseThrow());
                eq(List.of(),cold.brewed(WATER,NOW+3000));eq(null,cold.snapshot());
            }
            var drops=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(COLUMN).entities();
            eq(true,drops.stream().anyMatch(t->t.children().get("Item") instanceof CompoundTag item&&
                    WATER.equals(StockItemData.fromOwnedStockPlay(item).stack())));
            // The occupied hotbar overflow's exact displaced lingering potion
            // remains a distinct physical item with the actual player's thrower.
            var tossed=drops.stream().filter(t->t.children().get("Item") instanceof CompoundTag item&&
                    LINGER.equals(StockItemData.fromOwnedStockPlay(item).stack())).findFirst().orElseThrow();
            eq(new IntArrayTag(new int[]{0,63,0,CASES.size()}),tossed.children().get("Thrower"));
            eq(new ShortTag((short)40),tossed.children().get("PickupDelay"));
            System.out.println(did+" actual selected station clicks; "+claims+" durable native criterion writes; "+saves+
                    " cold player inventories and "+did+" cold station rows; actual thrown potion in entity region");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var jar=assets.resolve("server-26.4.1.jar");
        var catalog=StockAdvancementCatalog.load(jar,registry);var crafting=StockCraftingRecipes.load(jar,registry);var rows=rows();
        detached(rows,catalog);physical(rows,catalog,crafting,registry,assets);
    }
}

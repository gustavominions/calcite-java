package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.wire.StockItemTransient.MapStep;
import calcite.world.*;
import java.util.*;
import java.nio.file.*;
import java.io.IOException;
import java.time.Clock;

public final class StockExplorerMapScaleOwnerTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(
            new Change(Component.MAP_ID,new NumberValue(id)),new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));}
    private static void mapFile(Path path,CompoundTag data)throws IOException{
        Files.createDirectories(path.getParent());
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))))));
    }
    private static void refusal(ProtocolAction action)throws Exception{
        try{action.run();throw new AssertionError("scope expanded");}catch(ProtocolException expected){}
    }
    @FunctionalInterface interface ProtocolAction{void run()throws Exception;}
    private static byte[] wire(Stack stack,StackCodec<Stack> codec)throws Exception{
        var w=new PacketWriter();codec.write(w,stack);return w.toByteArray();
    }
    private static String hashes(HashedStack value){
        var a=new TreeMap<>(value.added());
        return a.get(ITEMS.componentId(Component.MAP_ID))+" "+a.get(ITEMS.componentId(Component.MAP_DECORATIONS));
    }
    private static final class Table {
        final StockPlayInventoryOwner owner;
        final ArrayList<byte[]> sent=new ArrayList<>();
        final Stack[] slots=new Stack[46];
        final int id;
        int state;
        Table(StockPlayInventoryOwner owner)throws Exception{
            this.owner=owner;owner.ingress().attach();eq(owner.openTable(()->true,sent::add),true);
            var opened=PlayContainerPackets.readContent(sent.getLast(),ITEMS.stockMapCodec());
            id=opened.container();state=opened.state();opened.slots().toArray(slots);
        }
        void click(int slot,int button,Input input,Predictions pred)throws Exception{
            sent.clear();
            var body=PlayContainerPackets.writeClick(new Header(id,state,(short)slot,(byte)button,input.ordinal()),pred,BOUNDS);
            owner.receiveTable(PlayContainerPackets.CLICK_ID,body,sent::add);
            for(var packet:sent){
                if(new PacketReader(packet).varInt()==new PacketReader(PlayContainerPackets.writeContent(
                        new ContentUpdate<>(id,state,Arrays.asList(new Stack[46]),null),ITEMS.stockMapCodec())).varInt()){
                    var all=PlayContainerPackets.readContent(packet,ITEMS.stockModelCodec());
                    eq(all.container(),id);state=all.state();all.slots().toArray(slots);
                }else {
                    var one=PlayContainerPackets.readSlot(packet,ITEMS.stockModelCodec());
                    eq(one.container(),id);state=one.state();slots[one.slot()]=one.stack();
                }
            }
        }
        void click(int slot,int button,Input input)throws Exception{click(slot,button,input,new Predictions(Map.of(),HashedStack.EMPTY));}
    }
    private static String exercise(Path root,StockCraftingRecipes recipes)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        var source=new StockMapScaling.MapData("minecraft:overworld",0,0,0,false,false,false);
        var f=folder.resolve("3.dat");mapFile(f,source.packedData());var before=Files.readAllBytes(f);
        var index=folder.resolve("last_id.dat");mapFile(index,new CompoundTag(Map.of("map",new IntTag(3))));
        byte[] oldIndex=Files.readAllBytes(index);
        var path=root.resolve("players/data");var files=new PlayerSaveFiles(path,Clock.systemUTC());
        var inv=new PlayerInventory<Stack>();var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
        for(int i=0;i<9;i++)inv.setSlot(i,0,i==4?map(3):paper);
        UUID uuid=new UUID(2026,3);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            var owner=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,recipes,maps,files.stockInventory());
            var table=new Table(owner);
            for(int i=0;i<9;i++)table.click(i+1,i,Input.SWAP);
            var preview=table.slots[0];
            eq(preview!=null,true);eq(ITEMS.effective(preview,Component.MAP_POST_PROCESSING),MapStep.SCALE);
            eq(ITEMS.effective(preview,Component.MAP_ID),new NumberValue(3));
            eq(Files.exists(folder.resolve("4.dat")),false);eq(Arrays.equals(oldIndex,Files.readAllBytes(index)),true);
            var previewWire=wire(preview,ITEMS.stockMapResultCodec());
            out.add(HexFormat.of().formatHex(previewWire));
            refusal(()->wire(preview,ITEMS.stockMapCodec()));
            refusal(()->ITEMS.stockMapResultCodec().read(new PacketReader(previewWire)));
            refusal(()->StockItemData.toSavedPlay(preview));
            refusal(()->ITEMS.writeCreative((short)36,preview));
            var hashed=StockItemData.hashVisibleMapResult(preview);
            out.add(hashes(hashed));
            // Exact result prediction is compared on an unrelated no-op click.
            table.click(35,0,Input.PICKUP,new Predictions(Map.of((short)0,hashed),HashedStack.EMPTY));
            // Throw cannot allocate until its separate drop transaction exists.
            table.click(0,0,Input.THROW);eq(Files.exists(folder.resolve("4.dat")),false);
            eq(table.slots[0]!=null,true);
            // No destination: insertion planning must not allocate a map ID.
            var stone=new Stack(StockItemData.id("minecraft:stone"),64,List.of());
            for(int i=0;i<PlayerInventory.SLOTS;i++)owner.inventory().setSlot(i,0,stone);
            table.click(0,0,Input.QUICK_MOVE);
            eq(Files.exists(folder.resolve("4.dat")),false);
            eq(Arrays.equals(oldIndex,Files.readAllBytes(index)),true);
            owner.inventory().setSlot(8,0,null);
            table.click(0,0,Input.QUICK_MOVE);
            eq(table.slots[0],null);for(int i=1;i<=9;i++)eq(table.slots[i],null);
            var crafted=owner.inventory().slot(8,0);
            eq(crafted!=null,true);eq(ITEMS.effective(crafted,Component.MAP_POST_PROCESSING),null);
            eq(ITEMS.effective(crafted,Component.MAP_ID),new NumberValue(4));
            eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(crafted)),true);
            out.add(HexFormat.of().formatHex(wire(crafted,ITEMS.stockMapCodec())));
            var scaled=maps.snapshot(4);
            eq(scaled.scale(),1);eq(scaled.centerX(),64);eq(scaled.centerZ(),64);eq(scaled.locked(),false);
            eq(Files.exists(folder.resolve("4.dat")),true);
            var packets=new ArrayList<byte[]>();try(var carrier=maps.carrier(owner,()->true,
                    ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",0,0,0,false))){
                carrier.tick(group->{packets.addAll(group);return true;});
            }
            eq(packets.size(),1);out.add(HexFormat.of().formatHex(packets.getFirst()));

            // A changed target tuple on the source cannot become proven just
            // because the owner runs the legitimate scaling recipe.
            var changed=new Mark("minecraft:mansion",16,20,180);
            var other=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,recipes,maps,files.stockInventory());
            other.inventory().setSlot(4,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(
                    new Change(Component.MAP_ID,new NumberValue(3)),new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",changed))))));
            var rejected=new Table(other);for(int i=0;i<9;i++)rejected.click(i+1,i,Input.SWAP);
            rejected.click(0,0,Input.QUICK_MOVE);
            var unproven=other.inventory().slot(8,0);
            eq(ITEMS.effective(unproven,Component.MAP_ID),new NumberValue(5));
            eq(other.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(unproven)),false);
            try(var carrier=maps.carrier(other,()->true,
                    ()->new StockLockedMapDelivery.Pose("other","minecraft:overworld",0,0,0,false))){
                carrier.tick(group->{throw new AssertionError("changed target published");});
            }
        }
        eq(Arrays.equals(before,Files.readAllBytes(f)),true);
        try(var world=SavedWorldStart.open(root)){
            eq(world.stockMapScaling().snapshot(4).scale(),1);
        }
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2){calcite.test.StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        var recipes=StockCraftingRecipes.load(Path.of(args[0]),PinnedVanillaRegistrySnapshot.load(Path.of(args[1])));
        var root=Files.createTempDirectory("stock-explorer-scale");
        try{
            var out=exercise(root,recipes);
            if(args.length>2&&args[2].equals("--native-table"))System.out.print(out);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                    "85629aa3102f28d283ee660a10e6ea8b81055d6bc17db02c5e75a67cbb01f3de");
                System.out.println("actual 3x3 map extending: bounded preview/hash, blocked throw/full destination, successful new map/target, changed source refused, cold reopen");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

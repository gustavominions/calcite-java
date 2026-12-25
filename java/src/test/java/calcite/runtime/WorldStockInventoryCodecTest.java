package calcite.runtime;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.nio.file.*;
import java.util.*;

public final class WorldStockInventoryCodecTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final PlayContainerPackets.Predictions EMPTY=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void bytes(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("packet/save bytes differ");}
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void refuse(Checked run)throws Exception{
        try{run.run();throw new AssertionError("unsupported inventory admitted");}catch(ProtocolException expected){}
    }
    private static void click(StockPlayInventoryOwner owner,int slot,PlayContainerPackets.Input input,List<byte[]> output)throws Exception {
        byte[] body=PlayContainerPackets.writeClick(new PlayContainerPackets.Header(0,1,(short)slot,(byte)0,input.ordinal()),EMPTY,BOUNDS);
        owner.receiveInventory(PlayContainerPackets.CLICK_ID,body,output::add);
    }
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("world-stock-inventory");
        try{
            SavedWorldStartTest.setUp(root);
            var world=SavedWorldStart.open(root);
            try(world){
                var storage=world.stockPlayerInventory();
                eq(storage,world.stockPlayerInventory());eq(storage.stockCodec(),ITEMS);
                var fixture=tag(Map.of("Inventory",new ListTag(10,List.of(tag(Map.of("Slot",new ByteTag((byte)0),
                        "id",new StringTag("minecraft:oak_log"),"count",new IntTag(2))))),
                        "equipment",tag(Map.of("offhand",tag(Map.of("id",new StringTag("minecraft:shield"),"count",new IntTag(1)))))));
                // This is the actual admitted stock inventory constructor now used
                // by PreparedWorldPlay, supplied the owning saved world's codec.
                var direct=new StockPlayInventoryOwner(fixture,0,()->true);
                var bound=new StockPlayInventoryOwner(fixture,0,()->true,null,world.stockMapScaling(),storage);
                eq(bound.initialContent(),direct.initialContent());
                eq(bound.held(),stack("oak_log",2));
                direct.ingress().attach();bound.ingress().attach();
                var directPackets=new ArrayList<byte[]>();var boundPackets=new ArrayList<byte[]>();
                for(int slot:new int[]{36,1}){
                    click(direct,slot,PlayContainerPackets.Input.PICKUP,directPackets);
                    click(bound,slot,PlayContainerPackets.Input.PICKUP,boundPackets);
                }
                click(direct,0,PlayContainerPackets.Input.QUICK_MOVE,directPackets);
                click(bound,0,PlayContainerPackets.Input.QUICK_MOVE,boundPackets);
                eq(boundPackets.size(),directPackets.size());
                if(boundPackets.isEmpty())throw new AssertionError("no actual inventory packet result");
                for(int n=0;n<directPackets.size();n++)bytes(boundPackets.get(n),directPackets.get(n));
                eq(bound.initialContent(),direct.initialContent());
                eq(bound.inventory().menuSlot(44),stack("oak_planks",8));
                bytes(NbtCodec.writeNamed(new Named("",storage.write(fixture,bound.inventory(),bound.selected()))),
                        NbtCodec.writeNamed(new Named("",StockPlayerSlots.write(fixture,direct.inventory(),direct.selected()))));
                // The explicit named holder has no stock wire codec and does not
                // become the world's admission codec when it is created.
                var registry=new TypedItemEntityRegistry(List.of(new TypedItemEntityRegistry.Named("probe:item",tag(Map.of()))),
                        List.of(),GeneratedStateCodec.stock(),Map.of(),false);
                var fileOwner=PlayerSaveFiles.readOnly(root.resolve("players/data"));
                var declared=fileOwner.declaredInventory(registry);
                try{declared.stockCodec();throw new AssertionError("declared stack wire codec exists");}
                catch(IllegalStateException expected){}
                eq(world.stockPlayerInventory(),storage);
                var custom=tag(Map.of("Inventory",new ListTag(10,List.of(tag(Map.of("Slot",new ByteTag((byte)0),
                        "id",new StringTag("probe:item"),"count",new IntTag(1)))))));
                refuse(()->new StockPlayInventoryOwner(custom,0,()->true,null,world.stockMapScaling(),storage));
            }
            try{world.stockPlayerInventory();throw new AssertionError("closed world storage exposed");}
            catch(IllegalStateException expected){}
        }finally{
            try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
        System.out.println("world stock inventory codec: actual saved world holder, same initialized stock content and click bytes, exact retained save, no typed wire");
    }
}

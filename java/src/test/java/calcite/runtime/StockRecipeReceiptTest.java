package calcite.runtime;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockRecipeReceiptTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Predictions EMPTY=new Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
    private record Seen(StockPlayInventoryOwner.CraftReceipt receipt,int crafted) {}

    public static void main(String[] args)throws Exception{
        if(args.length!=2){System.err.println("requires pinned registry export and server bundle");System.exit(77);}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var catalog=StockCraftingRecipes.load(Path.of(args[1]),registry);
        var owner=new StockPlayInventoryOwner(null,0,()->true,catalog);
        var ledger=new PlayerStatistics(false);
        owner.bindStatistics(ledger);
        var seen=new ArrayList<Seen>();
        owner.bindCraftReceipts(receipt->seen.add(new Seen(receipt,
                ledger.value("minecraft:crafted","minecraft:white_dye"))));
        owner.ingress().attach();
        var bone=stack("bone_meal",1);
        var lily=stack("lily_of_the_valley",1);
        var paper=stack("paper",1);
        var dye=stack("white_dye",1);
        owner.inventory().setMenuSlot(36,bone);
        owner.inventory().setMenuSlot(37,lily);
        owner.inventory().setMenuSlot(38,paper);
        player(owner,36,Input.PICKUP);
        player(owner,2,Input.PICKUP);
        require(dye.equals(owner.inventory().menuSlot(0))&&seen.isEmpty(),"preview does not emit a craft");
        player(owner,38,Input.PICKUP);
        player(owner,0,Input.PICKUP);
        require(seen.isEmpty()&&bone.equals(owner.inventory().menuSlot(2)),"incompatible cursor does not emit a craft");
        player(owner,38,Input.PICKUP);
        player(owner,0,Input.PICKUP);
        require(owner.inventory().menuSlot(2)==null,"accepted craft used its ingredient");
        require(seen.equals(List.of(expected("white_dye",1,null,bone,null,null))),"bone meal receipt preserves position and counted result");
        player(owner,0,Input.PICKUP);
        require(seen.size()==1,"repeated empty-result take emits nothing");
        player(owner,39,Input.PICKUP);
        require(dye.equals(owner.inventory().menuSlot(39)),"first actual result matches");
        player(owner,37,Input.PICKUP);
        player(owner,3,Input.PICKUP);
        require(dye.equals(owner.inventory().menuSlot(0))&&seen.size()==1,"same second result, no receipt until taken");
        player(owner,0,Input.QUICK_MOVE);
        require(seen.equals(List.of(expected("white_dye",1,null,bone,null,null),
                expected("white_dye_from_lily_of_the_valley",2,null,null,lily,null))),
                "identical output does not collapse distinct registered IDs");
        require(stack("white_dye",2).equals(owner.inventory().menuSlot(39)),"quick move result commits normally");
        try{seen.getLast().receipt().grid().set(0,bone);throw new AssertionError("mutable receipt");}
        catch(UnsupportedOperationException expected){}

        var bench=new StockPlayInventoryOwner(null,0,()->true,catalog);
        var tableReceipts=new ArrayList<StockPlayInventoryOwner.CraftReceipt>();
        bench.bindCraftReceipts(tableReceipts::add);
        var coal=stack("coal",1);
        var stick=stack("stick",1);
        bench.inventory().setMenuSlot(36,coal);
        bench.inventory().setMenuSlot(37,stick);
        require(bench.openTable(()->true,ignored->{}),"table opened");
        table(bench,37,Input.PICKUP);
        table(bench,2,Input.PICKUP);
        table(bench,38,Input.PICKUP);
        table(bench,5,Input.PICKUP);
        require(tableReceipts.isEmpty(),"shaped table preview does not emit a receipt");
        table(bench,0,Input.QUICK_MOVE);
        table(bench,0,Input.QUICK_MOVE);
        require(tableReceipts.equals(List.of(new StockPlayInventoryOwner.CraftReceipt("minecraft:torch",
                Arrays.asList(null,coal,null,null,stick,null,null,null,null),false))),"one exact shaped table receipt");
        require(bench.inventory().menuSlot(44).equals(stack("torch",4)),"shaped result unchanged");
        System.out.println("Stock recipe receipts: distinct official IDs, detached positioned grids, deployed owner takes only.");
    }

    private static Seen expected(String id,int crafted,Stack... grid){
        return new Seen(new StockPlayInventoryOwner.CraftReceipt("minecraft:"+id,Arrays.asList(grid),false),crafted);
    }
    private static void player(StockPlayInventoryOwner owner,int slot,Input input)throws Exception{
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,click(0,slot,input),ignored->{});
    }
    private static void table(StockPlayInventoryOwner owner,int slot,Input input)throws Exception{
        owner.receiveTable(PlayContainerPackets.CLICK_ID,click(1,slot,input),ignored->{});
    }
    private static byte[] click(int container,int slot,Input input)throws Exception{
        return PlayContainerPackets.writeClick(new Header(container,1,(short)slot,(byte)0,input.ordinal()),EMPTY,BOUNDS);
    }
    private static Stack stack(String item,int count){return new Stack(StockItemData.id("minecraft:"+item),count,List.of());}
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}

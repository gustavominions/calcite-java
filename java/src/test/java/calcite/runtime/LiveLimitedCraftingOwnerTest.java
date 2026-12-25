package calcite.runtime;

import calcite.game.PlayerCrafting;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockGameRules;
import calcite.world.StockItemData;
import java.util.*;

public final class LiveLimitedCraftingOwnerTest {
    private static final String PLANKS="minecraft:oak_planks",SECOND="minecraft:fixture_second",
            BUNDLE="minecraft:black_bundle",ROCKET="minecraft:firework_rocket",STICK="minecraft:stick";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final PlayContainerPackets.Predictions EMPTY=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static PlayerCrafting.Ingredient<Stack> ingredient(String name){
        int id=stack(name,1).item();return new PlayerCrafting.Ingredient<>(s->s.item()==id);
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    // Test-only detached catalog fixture: direct identity-keyed ordinary entries and
    // the real production transmute and rocket implementations. No stock bundle or
    // registry verification path is relaxed. The first two recipes intentionally
    // match the same grid, to distinguish book rejection from recipe filtering.
    private static StockCraftingRecipes fixture()throws Exception {
        var first=new PlayerCrafting.Recipe<>(1,1,List.of(ingredient("oak_log")),true,stack("oak_planks",4));
        var second=new PlayerCrafting.Recipe<>(1,1,List.of(ingredient("oak_log")),true,stack("birch_planks",4));
        var shaped=new PlayerCrafting.Recipe<>(1,2,List.of(ingredient("oak_planks"),ingredient("oak_planks")),false,stack("stick",4));
        var transmute=new StockCraftingRecipes.Transmute(ingredient("bundle"),ingredient("black_dye"),
                stack("black_bundle",1).item(),1,1,1,false,List.of());
        var rocketType=Class.forName("calcite.runtime.StockCraftingRecipes$Rocket");
        var rocketCtor=rocketType.getDeclaredConstructors()[0];rocketCtor.setAccessible(true);
        var rocket=rocketCtor.newInstance(ingredient("paper"),ingredient("gunpowder"),
                ingredient("firework_star"),stack("firework_rocket",3));
        var entryType=Class.forName("calcite.runtime.StockCraftingRecipes$DynamicEntry");
        var entryCtor=entryType.getDeclaredConstructors()[0];entryCtor.setAccessible(true);
        var ctor=StockCraftingRecipes.class.getDeclaredConstructor(List.class,Map.class,List.class,int.class,
                StockStationRecipes.class);ctor.setAccessible(true);
        return ctor.newInstance(List.of(first,second,shaped),Map.of(first,PLANKS,second,SECOND,shaped,STICK),
                List.of(entryCtor.newInstance(BUNDLE,transmute),entryCtor.newInstance(ROCKET,rocket)),0,null);
    }
    private static PlayerRecipeBook book()throws Exception {
        return new PlayerRecipeBook(new PlayerRecipeBook.Catalog(List.of(
                new PlayerRecipeBook.Recipe(PLANKS,false,true,List.of()),
                new PlayerRecipeBook.Recipe(SECOND,false,true,List.of()),
                new PlayerRecipeBook.Recipe(BUNDLE,false,true,List.of()),
                new PlayerRecipeBook.Recipe(STICK,false,true,List.of()),
                new PlayerRecipeBook.Recipe(ROCKET,true,false,List.of()))));
    }
    private static StockPlayInventoryOwner owner(StockCraftingRecipes catalog,StockGameRules rules,PlayerRecipeBook book)throws Exception {
        var owner=new StockPlayInventoryOwner(null,0,()->true,catalog);
        owner.bindCraftUsability(()->rules.flag("limited_crafting"),book::usableForLimitedCrafting);
        owner.ingress().attach();return owner;
    }
    private static void click(StockPlayInventoryOwner owner,int container,int slot,PlayContainerPackets.Input input)throws Exception {
        byte[] body=PlayContainerPackets.writeClick(new PlayContainerPackets.Header(container,1,(short)slot,(byte)0,input.ordinal()),EMPTY,BOUNDS);
        owner.receiveInventory(PlayContainerPackets.CLICK_ID,body,ignored->{});
    }
    private static void grid(StockPlayInventoryOwner owner,Stack... inputs) {
        for(int i=1;i<=4;i++)owner.inventory().setMenuSlot(i,i<=inputs.length?inputs[i-1]:null);
        owner.ingress().commandGridChanged(ignored->{});
    }
    public static void main(String[] args)throws Exception {
        var catalog=fixture();
        var rules=new StockGameRules(new NbtCodec.CompoundTag(Map.of()),false);
        var book=book();
        var owner=owner(catalog,rules,book);
        var stats=new PlayerStatistics(false);owner.bindStatistics(stats);
        rules.set("limited_crafting",1);
        book.grant(List.of(SECOND)); // second matches, but first's locked identity wins.
        grid(owner,stack("oak_log",2));
        eq(owner.inventory().menuSlot(0),null);
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(owner.inventory().menuSlot(1),stack("oak_log",2));
        eq(stats.value("minecraft:crafted",PLANKS),0);
        book.grant(List.of(PLANKS));
        owner.ingress().broadcast(ignored->{});
        eq(owner.inventory().menuSlot(0),stack("oak_planks",4));
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(owner.inventory().menuSlot(1),null);
        eq(stats.value("minecraft:crafted",PLANKS),8);
        book.remove(List.of(PLANKS));grid(owner,stack("oak_log",1));
        eq(owner.inventory().menuSlot(0),null);
        rules.set("limited_crafting",0);owner.ingress().broadcast(ignored->{});
        eq(owner.inventory().menuSlot(0),stack("oak_planks",4));
        rules.set("limited_crafting",1);
        // In the existing Java take path a fresh match rechecks the gate.
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(owner.inventory().menuSlot(1),stack("oak_log",1));
        eq(stats.value("minecraft:crafted",PLANKS),8);

        // A shaped recipe follows the same first-match check.
        grid(owner,stack("oak_planks",1),null,stack("oak_planks",1));
        eq(owner.inventory().menuSlot(0),null);
        book.grant(List.of(STICK));owner.ingress().broadcast(ignored->{});
        eq(owner.inventory().menuSlot(0),stack("stick",4));
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(stats.value("minecraft:crafted",STICK),4);
        // The actual stock black-bundle transmute is computed but non-special.
        grid(owner,stack("bundle",1),stack("black_dye",1));
        eq(owner.inventory().menuSlot(0),null);
        book.grant(List.of(BUNDLE));owner.ingress().broadcast(ignored->{});
        eq(owner.inventory().menuSlot(0),stack("black_bundle",1));
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(owner.inventory().menuSlot(1),null);eq(owner.inventory().menuSlot(2),null);
        eq(stats.value("minecraft:crafted",BUNDLE),1);
        // Firework production is special and bypasses an unknown book key.
        eq(book.knows(ROCKET),false);
        grid(owner,stack("paper",1),stack("gunpowder",1));
        eq(owner.inventory().menuSlot(0),stack("firework_rocket",3));
        click(owner,0,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(stats.value("minecraft:crafted",ROCKET),3);

        // Table uses the same live rule / actual book, not an independent permissive predicate.
        var tableBook=book();
        var table=owner(catalog,rules,tableBook);
        var tableStats=new PlayerStatistics(false);table.bindStatistics(tableStats);
        table.inventory().setMenuSlot(36,stack("oak_log",2));
        eq(table.openTable(()->true,ignored->{}),true);
        click(table,1,37,PlayContainerPackets.Input.PICKUP);
        click(table,1,1,PlayContainerPackets.Input.PICKUP);
        click(table,1,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(tableStats.value("minecraft:crafted",PLANKS),0);
        tableBook.grant(List.of(PLANKS));
        table.broadcastCommandInventory(ignored->{});
        click(table,1,0,PlayContainerPackets.Input.QUICK_MOVE);
        eq(tableStats.value("minecraft:crafted",PLANKS),8);
        eq(table.inventory().menuSlot(44),stack("oak_planks",8));
        System.out.println("live limited crafting: first match lock, grant/revoke/toggle, 2x2 and 3x3 real menu clicks, non-special transmute and special firework");
    }
}

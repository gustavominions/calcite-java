package calcite.runtime;

import calcite.game.MobEffects;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemEffectsData;
import calcite.wire.StockItemTuning;
import calcite.world.StockItemData;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/** Native player_totem of an existing ordinary stock damage owner, not a new
 * item-use action or general death_protection component executor. */
final class StockTotemOwner {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int ITEM=StockItemData.id("minecraft:totem_of_undying");
    private static final StockItemEffectsData.Protection DEFAULT=(StockItemEffectsData.Protection)
            ITEMS.effective(new Stack(ITEM,1,List.of()),Component.DEATH_PROTECTION);
    private final StockPlayInventoryOwner inventory;
    private final BooleanSupplier active;
    private final Supplier<RandomGenerator> random;
    private final Consumer<Stack> criterion;
    private final Runnable vibration,event;
    StockTotemOwner(StockPlayInventoryOwner inventory,BooleanSupplier active,Supplier<RandomGenerator> random,
                    Consumer<Stack> criterion,Runnable vibration,Runnable event){
        this.inventory=Objects.requireNonNull(inventory);this.active=Objects.requireNonNull(active);
        this.random=Objects.requireNonNull(random);this.criterion=Objects.requireNonNull(criterion);
        this.vibration=Objects.requireNonNull(vibration);this.event=Objects.requireNonNull(event);
    }
    private static boolean stock(Stack stack){
        return stack!=null&&stack.item()==ITEM&&stack.count()==1&&
                DEFAULT.equals(ITEMS.effective(stack,Component.DEATH_PROTECTION));
    }
    boolean recover(StockPlayVitals vitals){
        if(!active.getAsBoolean()||vitals.health()>0)return false;
        // First hand independently read from the actual current held inventory.
        int slot=36+inventory.selected();var stack=inventory.inventory().menuSlot(slot);
        if(!stock(stack)){slot=45;stack=inventory.inventory().menuSlot(slot);}
        if(!stock(stack))return false;
        inventory.inventory().setMenuSlot(slot,null);
        inventory.countUsed(stack.item());
        criterion.accept(stack);
        if(ITEMS.effective(stack,Component.USE_EFFECTS) instanceof StockItemTuning.UseEffects use&&use.vibrations())
            vibration.run();
        vitals.status().setHealth(1F,20F);
        var state=vitals.effects();var effects=state.chain();
        // Clear then apply the single authentic authored group in stock order,
        // with the player's random drawn even for probability 1.
        for(var effect:DEFAULT.effects()){
            switch(effect){
                case StockItemEffectsData.Clear ignored -> {
                    effects.removeAll(state);
                    vitals.flushEffects();
                }
                case StockItemEffectsData.Apply apply -> {
                    if(random.get().nextFloat()<apply.probability())for(var each:apply.effects()){
                        var stages=each.stages();
                        effects.add(new MobEffects.Active(each.kind(),stages.getFirst(),stages.subList(1,stages.size())),null,state);
                        vitals.flushEffects();
                    }
                }
                default -> throw new IllegalStateException("unexpected pinned stock totem effect");
            }
        }
        event.run();
        return true;
    }
}

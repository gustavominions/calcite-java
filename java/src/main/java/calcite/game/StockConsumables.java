package calcite.game;

import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.FoodValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemContents;
import calcite.wire.StockItemEffectsData;
import calcite.wire.StockItemUseData;

/** Resolves item-use components from the stack already held by the player. */
public final class StockConsumables {
    private StockConsumables() {}

    public static PlayerItemUse.Consumable use(Stack stack) {
        var items = ScalarItemStacks.builtin();
        if (!(items.effective(stack, Component.CONSUMABLE) instanceof StockItemEffectsData.Consumable c))
            return null;
        var food = items.effective(stack, Component.FOOD);
        var sound = c.sound() == null ? null : new ConsumeEffects.Sound(c.sound(), c.fixedRange(), c.inlineSound());
        return new PlayerItemUse.Consumable(c.seconds(), c.animation() == StockItemEffectsData.Animation.DRINK,
                c.particles(), sound, food instanceof FoodValue f ? f : null,
                c.effects().stream().map(StockConsumables::effect).toList(), cooldown(stack));
    }

    private static ConsumeEffects.Effect effect(StockItemEffectsData.Effect e) {
        return switch (e) {
            case StockItemEffectsData.Apply apply -> new ConsumeEffects.Apply(
                    apply.effects().stream().map(entry -> {
                        var stages = entry.stages();
                        return new MobEffects.Active(entry.kind(), stages.getFirst(), stages.subList(1, stages.size()));
                    }).toList(), apply.probability());
            case StockItemEffectsData.Remove remove -> new ConsumeEffects.Remove(remove.effects());
            case StockItemEffectsData.Clear ignored -> ConsumeEffects.ClearAll.INSTANCE;
            case StockItemEffectsData.Teleport teleport -> new ConsumeEffects.Teleport(
                    teleport.diameter(), teleport.directionalParticles());
            case StockItemEffectsData.Sound sound -> new ConsumeEffects.Sound(sound.id(), sound.fixedRange(), sound.inlineSound());
        };
    }

    public static PlayerItemUse.Cooldown cooldown(Stack stack) {
        var effective = ScalarItemStacks.builtin().effective(stack, Component.USE_COOLDOWN);
        return effective instanceof StockItemUseData.Cooldown c
                ? new PlayerItemUse.Cooldown(c.group(), c.seconds()) : null;
    }

    public static Stack remainder(Stack stack) {
        var items = ScalarItemStacks.builtin();
        if (!(items.effective(stack, Component.USE_REMAINDER) instanceof StockItemContents.Template t))
            return null;
        Stack made = t.stack();
        if (made.item() >= items.itemCount() || items.item(made.item()).key().equals("minecraft:air")) return null;
        try {
            return items.scalarLimitError(made) == null ? made : null;
        } catch (ProtocolException invalid) {
            return null;
        }
    }
}

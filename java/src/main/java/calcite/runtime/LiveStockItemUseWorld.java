package calcite.runtime;

import calcite.game.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ProtocolException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/** Ordinary food use on the admitted player's inventory and vitals. */
final class LiveStockItemUseWorld extends StockItemUseWorld {
    private static final String STEW = "minecraft:suspicious_stew";
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final RandomGenerator random = RandomGenerator.getDefault();
    private final Consumer<byte[]> output;
    private final java.util.function.Predicate<Stack> allowConsumption;
    private final Runnable inventoryRepair;
    private final int entity;
    private StockCursorReturn.Plan remainderPlan;

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory, StockPlayVitals vitals, int entity, Consumer<byte[]> output) {
        this(inventory,vitals,entity,output,null,null);
    }

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory,StockPlayVitals vitals,int entity,Consumer<byte[]> output,
            java.util.function.Predicate<Stack> allowConsumption,Runnable inventoryRepair) {
        super(inventory.inventory(), inventory::selected);
        this.inventory = inventory; this.vitals = vitals; this.entity = entity; this.output = output;
        this.allowConsumption=allowConsumption;this.inventoryRepair=inventoryRepair;
        vitals.bindEffects(entity, output, inventory::equipment);
    }
    @Override public PlayerItemUse.Consumable consumable(Stack stack) {
        var use = super.consumable(stack);
        String id=itemId(stack);
        boolean potion=id.equals("minecraft:potion");
        if (use == null || use.food() == null && !id.equals("minecraft:milk_bucket") && !potion
                || !LiveConsumableEffects.supports(use.effects())) return null;
        if (id.equals(STEW) && stewEffects(stack) == null) return null;
        if(potion){
            var contents=ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.POTION_CONTENTS);
            if(!(contents instanceof ScalarItemStacks.PotionValue value)
                    ||calcite.wire.StockPotionContents.effects(value).stream()
                    .anyMatch(e->!LiveConsumableEffects.supported(e.kind())))return null;
        }
        return use;
    }
    @Override public void used(Stack stack) { inventory.countUsed(stack.item()); }

    private static ScalarItemStacks.StewEffects stewEffects(Stack stack) {
        var component = ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.SUSPICIOUS_STEW_EFFECTS);
        if (component == null) return ScalarItemStacks.StewEffects.EMPTY;
        if (!(component instanceof ScalarItemStacks.StewEffects stew)) return null;
        if (stew.effects().isEmpty()) return stew;
        if (!stew.pinnedRecipe() || stew.effects().stream().anyMatch(e -> !LiveConsumableEffects.supported(e.kind())))
            return null;
        return stew;
    }

    @Override public void otherConsumeListeners(Stack stack) {
        String id = itemId(stack);
        if (id.equals(STEW)) {
            var stew = stewEffects(stack);
            if (stew == null) throw new IllegalStateException("unsupported stew consumed");
            for (var entry : stew.effects())
                effects().add(new MobEffects.Active(entry.kind(),entry.duration(),0),null,effectState());
            return;
        }
        if(!id.equals("minecraft:potion"))return;
        var contents=ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.POTION_CONTENTS);
        if(!(contents instanceof ScalarItemStacks.PotionValue potion))throw new IllegalStateException("missing potion contents");
        var scale = ScalarItemStacks.builtin().effective(stack, ScalarItemStacks.Component.POTION_DURATION_SCALE);
        float factor = scale instanceof ScalarItemStacks.DurationScale durationScale ? durationScale.factor() : 1.0F;
        for (var entry : calcite.wire.StockPotionContents.effects(potion)) {
            var details = scaledPotionDuration(entry.current(), factor);
            var effect = new MobEffects.Active(entry.kind(), details, java.util.List.of());
            if (entry.kind().instantaneous()) instantEffect(effect, stack);
            else effects().add(effect, null, effectState());
        }
    }

    private static MobEffects.Details scaledPotionDuration(MobEffects.Details details, float factor) {
        if (details.infinite() || details.duration() == 0) return details;
        int ticks = Math.max(1, (int) Math.floor((float) details.duration() * factor));
        return new MobEffects.Details(ticks, details.amplifier(), details.ambient(), details.visible(), details.showIcon());
    }
    public PlayerStatus status() { return vitals.status(); }
    public PlayerEffects<Stack> effects() { return vitals.effects().chain(); }
    public ItemCooldowns cooldowns() { return inventory.cooldowns(); }
    public RandomGenerator random() { return random; }
    public boolean spectator() { return false; }
    public boolean invulnerable() { return false; }
    public boolean infiniteMaterials() { return false; }
    public PlayerEffects.State effectState() { return vitals.effects(); }
    @Override public void instantEffect(MobEffects.Active effect, Stack source) { vitals.effects().instant(effect); }
    @Override public void setHeld(Hand hand, Stack stack) {
        super.setHeld(hand, stack);
        vitals.flushEffects();
    }
    @Override public void playSound(ConsumeEffects.Sound sound) {
        try { LiveConsumableEffects.sound(entity, sound.name(), sound.range(), output); }
        catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
    }
    @Override public void cooldownStarted(String group,int ticks) { sendCooldown(group,ticks); }
    @Override public void cooldownEnded(String group) { sendCooldown(group,0); }
    private void sendCooldown(String group,int ticks) {
        try { output.accept(PlayItemUsePackets.writeCooldown(group,ticks)); }
        catch(ProtocolException failure){throw new UncheckedIOException(failure);}
    }

    @Override public boolean allowConsume(Hand hand, Stack stack) {
        remainderPlan = null;
        if(allowConsumption!=null&&(!allowConsumption.test(stack)||!sameStack(held(hand),stack)))return false;
        Stack rest = remainder(stack);
        if (rest == null || stack.count() == 1) return true;
        try {
            remainderPlan = StockCursorReturn.plan(inventory.inventory(), inventory.selected(), rest).orElse(null);
            return remainderPlan != null;
        } catch (ProtocolException unsupported) { return false; }
    }
    @Override public void resyncInventory() {
        if(inventoryRepair!=null)inventoryRepair.run();
    }
    @Override public void giveOrDrop(Stack rest) {
        if (remainderPlan == null || !remainderPlan.apply(inventory.inventory(), inventory.selected(), rest))
            throw new IllegalStateException("food remainder inventory changed during consumption");
        remainderPlan = null;
    }
    @Override public void emit(PlayerItemUse.Consumable use, int particles) {
        if (use.sound() == null) return;
        var sound = use.sound();
        var packet = new PlaySoundPackets.FromEntity(new PlaySoundPackets.Direct(sound.name(), Optional.ofNullable(sound.range())),
                PlaySoundPackets.Source.PLAYERS, entity, 1, 1, random.nextLong());
        try { output.accept(packet.encode()); }
        catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
    }
}

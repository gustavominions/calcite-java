package calcite.runtime;

import calcite.game.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ProtocolException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/** Ordinary food use on the admitted player's inventory and vitals. */
final class LiveStockItemUseWorld extends StockItemUseWorld {
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final ItemCooldowns cooldowns = new ItemCooldowns();
    private final PlayerEffects<Stack> effects = new PlayerEffects<>();
    private final RandomGenerator random = RandomGenerator.getDefault();
    private final Consumer<byte[]> soundOutput;
    private final int entity;
    private StockCursorReturn.Plan remainderPlan;

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory, StockPlayVitals vitals, int entity, Consumer<byte[]> soundOutput) {
        super(inventory.inventory(), inventory::selected);
        this.inventory = inventory; this.vitals = vitals; this.entity = entity; this.soundOutput = soundOutput;
    }
    @Override public PlayerItemUse.Consumable consumable(Stack stack) {
        var use = super.consumable(stack);
        if (use == null || use.food() == null || !use.effects().isEmpty()
                || itemId(stack).equals("minecraft:suspicious_stew")) return null;
        return use;
    }
    public PlayerStatus status() { return vitals.status(); }
    public PlayerEffects<Stack> effects() { return effects; }
    public ItemCooldowns cooldowns() { return cooldowns; }
    public RandomGenerator random() { return random; }
    public boolean spectator() { return false; }
    public boolean invulnerable() { return false; }
    public boolean infiniteMaterials() { return false; }
    public PlayerEffects.State effectState() { throw new IllegalStateException("food has no effect listeners"); }

    @Override public boolean allowConsume(Hand hand, Stack stack) {
        remainderPlan = null;
        Stack rest = remainder(stack);
        if (rest == null || stack.count() == 1) return true;
        try {
            remainderPlan = StockCursorReturn.plan(inventory.inventory(), inventory.selected(), rest).orElse(null);
            return remainderPlan != null;
        } catch (ProtocolException unsupported) { return false; }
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
        try { soundOutput.accept(packet.encode()); }
        catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
    }
}

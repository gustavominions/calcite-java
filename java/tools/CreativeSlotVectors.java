package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Prediction;
import net.minecraft.util.TickThrottler;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Direct official 26.4.1 creative slot codec and listener, hermetic with no network/game world. */
public final class CreativeSlotVectors {
    private static final Field COUNT = field(TickThrottler.class, "count");

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return true; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var codec = GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access), context).codec();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 encoded bytes and isolated ServerGamePacketListenerImpl observations");
            out.println("# case<TAB>creative<TAB>vanilla-features<TAB>slot<TAB>stone-count<TAB>initial-drop-budget<TAB>body<TAB>state");
            List<Case> cases = List.of(
                new Case("authorized-inventory", true, true, 20, 6, 0),
                new Case("authorized-held", true, true, 36, 64, 0),
                new Case("authorized-offhand", true, true, 45, 5, 0),
                new Case("clear-offhand", true, true, 45, 0, 0),
                new Case("deny-noncreative", false, true, 20, 6, 0),
                new Case("deny-feature-off", true, false, 20, 6, 0),
                new Case("clear-empty-feature-set", true, false, 20, 0, 0),
                new Case("deny-result", true, true, 0, 6, 0),
                new Case("above-menu", true, true, 46, 6, 0),
                new Case("highest-positive-slot", true, true, 32767, 6, 0),
                new Case("item-stack-limit", true, true, 20, 65, 0),
                new Case("drop", true, true, -1, 7, 0),
                new Case("empty-drop-costs-budget", true, true, -1, 0, 0),
                new Case("lowest-negative-slot-drops", true, true, -32768, 1, 0),
                new Case("under-threshold", true, true, -1, 3, 1479),
                new Case("at-threshold", true, true, -1, 3, 1480),
                new Case("survival-does-not-spend", false, true, -1, 6, 0),
                new Case("feature-off-does-not-spend", true, false, -1, 6, 0),
                new Case("over-item-max-does-not-spend", true, true, -1, 65, 0)
            );
            for (Case c : cases) {
                var fixture = setup(c.creative, c.features, c.budget);
                var packet = new ServerboundSetCreativeModeSlotPacket(c.slot, stack(c.count));
                var buffer = Unpooled.buffer();
                String hex;
                try {
                    codec.encode(buffer, packet);
                    hex = ByteBufUtil.hexDump(buffer);
                    var decoded = (ServerboundSetCreativeModeSlotPacket) codec.decode(buffer);
                    if (buffer.isReadable()) throw new AssertionError("unread official bytes");
                    fixture.listener.handleSetCreativeModeSlot(decoded);
                } finally {
                    buffer.release();
                }
                var trace = fixture.player.trace;
                String after = show(fixture.menu.getSlot(20).getItem()) + ":" + show(fixture.menu.getSlot(36).getItem())
                        + ":" + show(fixture.menu.getSlot(45).getItem()) + ":" + COUNT.getInt(fixture.throttle)
                        + ":" + String.join(",", trace);
                out.printf("%s\t%s\t%s\t%d\t%d\t%d\t%s\t%s%n", c.name, c.creative, c.features,
                        c.slot, c.count, c.budget, hex, after);
            }
        }
    }

    private record Case(String name, boolean creative, boolean features, int slot, int count, int budget) {}
    private record Fixture(FixturePlayer player, RecordingMenu menu, ServerGamePacketListenerImpl listener, TickThrottler throttle) {}

    private static Fixture setup(boolean creative, boolean enabledFeatures, int budget) throws Exception {
        var server = alloc(DedicatedServer.class);
        field(MinecraftServer.class, "packetProcessor").set(server, new PacketProcessor(Thread.currentThread()));
        var level = alloc(FixtureLevel.class);
        level.server = server;
        level.features = enabledFeatures ? FeatureFlags.DEFAULT_FLAGS : FeatureFlagSet.of();
        var player = alloc(FixturePlayer.class);
        player.world = level;
        player.creative = creative;
        player.inv = new Inventory(player, new EntityEquipment());
        player.trace = new ArrayList<>();
        var menu = new RecordingMenu(player);
        field(Player.class, "inventoryMenu").set(player, menu);
        for (int n : new int[]{20, 36, 45}) menu.getSlot(n).set(stack(3));
        var listener = alloc(ServerGamePacketListenerImpl.class);
        listener.player = player;
        var throttle = new TickThrottler(20, 1480);
        COUNT.setInt(throttle, budget);
        field(ServerGamePacketListenerImpl.class, "dropSpamThrottler").set(listener, throttle);
        return new Fixture(player, menu, listener, throttle);
    }

    private static ItemStack stack(int count) { return count == 0 ? ItemStack.EMPTY : new ItemStack(Items.STONE, count); }
    private static int show(ItemStack stack) { return stack.isEmpty() ? 0 : stack.getCount(); }

    private static Field field(Class<?> from, String field) {
        try {
            var f = from.getDeclaredField(field);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // As in the pinned SpawnProbe, allocate only the state used by this isolated native method.
    private static <T> T alloc(Class<T> type) throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var f = field(allocator, "theUnsafe");
        return type.cast(allocator.getMethod("allocateInstance", Class.class).invoke(f.get(null), type));
    }

    private static final class FixtureLevel extends ServerLevel {
        MinecraftServer server;
        FeatureFlagSet features;
        FixtureLevel() { super(null, null, null, null, null, null, null, false); }
        @Override public MinecraftServer getServer() { return server; }
        @Override public FeatureFlagSet enabledFeatures() { return features; }
    }

    private static final class FixturePlayer extends ServerPlayer {
        FixtureLevel world;
        boolean creative;
        Inventory inv;
        List<String> trace;
        FixturePlayer() { super(null, null, null, null); }
        @Override public FixtureLevel level() { return world; }
        @Override public boolean hasInfiniteMaterials() { return creative; }
        @Override public Inventory getInventory() { return inv; }
        @Override public String getPlainTextName() { return "CreativeSlot"; }
        @Override public void onEquipItem(EquipmentSlot slot, ItemStack before, ItemStack after) {
            trace.add("equip=" + slot.getName() + ":" + show(before) + ">" + show(after));
        }
        @Override public ItemEntity drop(ItemStack stack, boolean thrown, Prediction prediction) {
            if (!thrown || prediction != Prediction.PREDICTED) throw new AssertionError("unexpected drop context");
            if (!stack.isEmpty()) trace.add("drop=" + show(stack));
            return null;
        }
    }

    private static final class RecordingMenu extends InventoryMenu {
        final FixturePlayer who;
        RecordingMenu(FixturePlayer who) { super(who.inv, true, who); this.who = who; }
        @Override public void setRemoteSlot(int slot, ItemStack stack) {
            who.trace.add("predict=" + slot + ">" + show(stack));
            super.setRemoteSlot(slot, stack);
        }
        @Override public void broadcastChanges() {
            who.trace.add("broadcast");
            super.broadcastChanges();
        }
    }
}

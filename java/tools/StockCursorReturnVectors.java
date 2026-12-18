package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;

/** Official 26.4.1 ordinary Inventory.placeItemBackInInventory and emitted-position packet shapes. */
public final class StockCursorReturnVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = RegistriesProbe.access();
        var clientbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(registry)).codec();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# case\tordered physical slot/count changes\tactual official set_player_inventory body per change");
            for (String line : Files.readAllLines(Path.of(args[0]))) {
                if (line.startsWith("#") || line.isBlank()) continue;
                var values = line.split("\t", -1);
                var player = allocateFixture();
                var inv = player.inv;
                inv.setSelectedSlot(Integer.parseInt(values[1]));
                for (String slot : values[2].split(",")) {
                    var kv = slot.split("=");
                    inv.setItem(Integer.parseInt(kv[0]), stack(kv[1]));
                }
                var cursor = stack(values[3]);
                inv.placeItemBackInInventory(cursor, false, Prediction.PREDICTED);
                if (!cursor.isEmpty()) throw new AssertionError("fixture should fit completely without a dropped item");
                var observed = new ArrayList<String>();
                var frames = new ArrayList<String>();
                for (int slot : inv.destinations) {
                    var current = inv.getItem(slot);
                    observed.add(slot + "=" + current.getCount());
                    frames.add(emit(clientbound, inv.createInventoryUpdatePacket(slot)));
                }
                out.printf("%s\t%s\t%s%n", values[0], String.join(",", observed), String.join(",", frames));
            }
        }
    }

    private static ItemStack stack(String input) {
        int count = Integer.parseInt(input.substring(1));
        char type = input.charAt(0);
        var out = new ItemStack(type == 'd' ? Items.DIAMOND_SWORD : Items.PAPER, count);
        if (type == 'd') out.set(DataComponents.DAMAGE, 13);
        else {
            out.set(DataComponents.CUSTOM_NAME, Component.literal(type == 'x' ? "Other" : "Owner"));
            if (type == 'p') out.set(DataComponents.MAX_STACK_SIZE, 10);
        }
        return out;
    }

    private static <T> String emit(StreamCodec<ByteBuf, T> codec, T packet) {
        var raw = Unpooled.buffer();
        try {
            codec.encode(raw, packet);
            String hex = ByteBufUtil.hexDump(raw);
            codec.decode(raw);
            if (raw.isReadable()) throw new AssertionError("trailing native set_player_inventory bytes");
            return hex;
        } finally { raw.release(); }
    }

    private static FixturePlayer allocateFixture() throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var f = allocator.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var p = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(f.get(null), FixturePlayer.class);
        p.inv = new ObservedInventory(p);
        return p;
    }

    private static final class ObservedInventory extends Inventory {
        final List<Integer> destinations = new ArrayList<>();
        ObservedInventory(Player player) { super(player, new EntityEquipment()); }
        @Override public int getSlotWithRemainingSpace(ItemStack stack) {
            int slot = super.getSlotWithRemainingSpace(stack);
            if (slot >= 0) destinations.add(slot);
            return slot;
        }
        @Override public int getFreeSlot() {
            int slot = super.getFreeSlot();
            if (slot >= 0) destinations.add(slot);
            return slot;
        }
    }
    private static final class FixturePlayer extends Player {
        ObservedInventory inv;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("CursorFixture"); }
    }
}

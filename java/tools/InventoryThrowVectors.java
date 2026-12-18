package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;

/** Direct official 26.4.1 inventory slot throw and outside cursor drop observations. */
public final class InventoryThrowVectors {
    private static final Component MARK = Component.literal("marker");

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var input = Files.newBufferedReader(Path.of(args[0]));
             var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            for (String line; (line = input.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] row = line.split("\t");
                var player = allocateFixture();
                var menu = new InventoryMenu(player.getInventory(), true, player);
                menu.getSlot(20).set(stack(row[4]));
                menu.getSlot(36).set(stack(row[5]));
                menu.getSlot(45).set(stack(row[6]));
                menu.setCarried(stack(row[7]));
                ContainerInput action = switch (row[1]) {
                    case "T" -> ContainerInput.THROW;
                    case "P" -> ContainerInput.PICKUP;
                    case "M" -> ContainerInput.QUICK_MOVE;
                    default -> throw new AssertionError(row[1]);
                };
                menu.clicked(Integer.parseInt(row[2]), Integer.parseInt(row[3]), action, player);
                out.println(row[0] + "\t" + String.join(":", show(menu.getCarried()), show(menu.getSlot(20).getItem()),
                        show(menu.getSlot(36).getItem()), show(menu.getSlot(45).getItem()), String.join(",", player.effects)));
            }
        }
    }

    private static ItemStack stack(String text) {
        boolean named = text.endsWith("n");
        int n = Integer.parseInt(named ? text.substring(0, text.length() - 1) : text);
        if (n == 0) return ItemStack.EMPTY;
        var stack = new ItemStack(n < 0 ? Items.DIRT : Items.STONE, Math.abs(n));
        if (named) stack.set(DataComponents.CUSTOM_NAME, MARK);
        return stack;
    }

    private static String show(ItemStack stack) {
        if (stack.isEmpty()) return "0";
        return (stack.is(Items.DIRT) ? "-" : "") + stack.getCount()
                + (MARK.equals(stack.get(DataComponents.CUSTOM_NAME)) ? "n" : "");
    }

    // As in the pinned SpawnProbe, fill only the state the isolated official menu needs.
    private static FixturePlayer allocateFixture() throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var player = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixturePlayer.class);
        player.inv = new Inventory(player, new EntityEquipment());
        player.effects = new ArrayList<>();
        return player;
    }

    private static final class FixturePlayer extends Player {
        Inventory inv;
        List<String> effects;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("InventoryThrow"); }
        @Override public void onEquipItem(EquipmentSlot slot, ItemStack before, ItemStack after) {
            if (slot != EquipmentSlot.OFFHAND) throw new AssertionError("unexpected equipment slot");
            effects.add("offhand=" + show(before) + ">" + show(after));
        }
        @Override public ItemEntity drop(ItemStack dropped, boolean thrown, Prediction prediction) {
            if (!thrown || prediction != Prediction.PREDICTED) throw new AssertionError("unexpected drop context");
            if (!dropped.isEmpty()) effects.add("drop=" + show(dropped));
            return null;
        }
    }
}

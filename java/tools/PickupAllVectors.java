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
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;

/** Direct official 26.4.1 InventoryMenu.clicked PICKUP_ALL oracle. */
public final class PickupAllVectors {
    private static final int[] OBSERVE = {0, 9, 20, 21, 22, 23, 24, 30, 36, 37, 38, 44, 45};
    private static final Component MARK = Component.literal("marker");

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 InventoryMenu.clicked double-click collection, player inventory");
            out.println("# case<TAB>initial slots<TAB>carried<TAB>target<TAB>button<TAB>carried:observed slots:offhand changes");
            run(out, "empty-cursor", "20:2,21:3", "0", 25, 0);
            run(out, "clicked-occupied", "20:2,21:3", "1", 20, 0);
            run(out, "clicked-different", "20:-2,21:3", "1", 20, 0);
            run(out, "forward-partial", "20:20,21:13,22:6", "35", 25, 0);
            run(out, "reverse-partial", "20:20,21:13,22:6", "35", 25, 1);
            run(out, "low-stack-before-full", "30:10,37:64", "1", 31, 0);
            run(out, "reverse-low-before-full", "44:64,20:10,9:11", "29", 25, 1);
            run(out, "full-forward", "20:64,21:64", "1", 25, 0);
            run(out, "full-reverse", "20:64,21:64", "1", 25, 1);
            run(out, "different-item", "20:-10,21:7,22:-13", "1", 25, 0);
            run(out, "different-components", "20:11,21:9n,22:8,23:13n", "3n", 25, 0);
            run(out, "patchless-only", "20:11,21:9n,22:8", "3", 25, 0);
            run(out, "result-excluded", "0:8,20:2", "1", 25, 0);
            run(out, "clicked-result-occupied", "0:8,20:2", "1", 0, 0);
            run(out, "offhand-exhausted", "20:2,45:9", "1", 25, 0);
            run(out, "offhand-partial", "45:20", "61", 25, 1);
            run(out, "offhand-mismatch", "20:6,45:9n", "1", 25, 0);
            run(out, "cursor-full", "20:5,21:64", "64", 25, 0);
            run(out, "outside-ignored", "20:5,21:64", "4", -999, 0);
            run(out, "button-other-than-zero-reverses", "20:8,21:7,22:4", "56", 25, 7);
            run(out, "oversized-donor-excluded", "20:70,21:2", "1", 25, 0);
            run(out, "sixteen-limit", "20:16s,21:4s,45:3s", "9s", 25, 0);
        }
    }

    private static void run(PrintWriter out, String name, String initial, String cursor, int slot, int button)
            throws Exception {
        var player = allocateFixture();
        var menu = new InventoryMenu(player.getInventory(), true, player);
        for (String stack : initial.split(",")) {
            var pair = stack.split(":");
            menu.getSlot(Integer.parseInt(pair[0])).set(stack(pair[1]));
        }
        menu.setCarried(stack(cursor));
        menu.clicked(slot, button, ContainerInput.PICKUP_ALL, player);
        List<String> after = new ArrayList<>();
        after.add(show(menu.getCarried()));
        for (int n : OBSERVE) after.add(show(menu.getSlot(n).getItem()));
        after.add(String.join(",", player.equips));
        out.printf("%s\t%s\t%s\t%d\t%d\t%s%n", name, initial, cursor, slot, button, String.join(":", after));
    }

    private static ItemStack stack(String text) {
        boolean named = text.endsWith("n"), snow = text.endsWith("s");
        int count = Integer.parseInt(named || snow ? text.substring(0, text.length() - 1) : text);
        if (count == 0) return ItemStack.EMPTY;
        var stack = new ItemStack(snow ? Items.SNOWBALL : count > 0 ? Items.STONE : Items.DIRT, Math.abs(count));
        if (named) stack.set(DataComponents.CUSTOM_NAME, MARK);
        return stack;
    }

    private static String show(ItemStack stack) {
        if (stack.isEmpty()) return "0";
        if (stack.is(Items.SNOWBALL)) return stack.getCount() + "s";
        if (stack.is(Items.DIRT)) return "-" + stack.getCount();
        if (!stack.is(Items.STONE)) throw new AssertionError("unexpected item");
        return stack.getCount() + (MARK.equals(stack.get(DataComponents.CUSTOM_NAME)) ? "n" : "");
    }

    // Match the pinned SpawnProbe's hermetic allocation strategy without starting a game world.
    private static FixturePlayer allocateFixture() throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var made = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixturePlayer.class);
        made.inv = new Inventory(made, new EntityEquipment());
        made.equips = new ArrayList<>();
        return made;
    }

    private static final class FixturePlayer extends Player {
        Inventory inv;
        List<String> equips;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("PickupAll"); }
        @Override public void onEquipItem(EquipmentSlot slot, ItemStack old, ItemStack updated) {
            if (slot != EquipmentSlot.OFFHAND) throw new AssertionError("unexpected equipment slot");
            equips.add(show(old) + ">" + show(updated));
        }
    }
}

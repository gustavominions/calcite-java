package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.ReportedException;
import net.minecraft.SharedConstants;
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

/** Official 26.4.1 InventoryMenu clicked SWAP oracle over normal inventory slots. */
public final class HotbarSwapVectors {
    private static final int[] OBSERVE = {20, 21, 22, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45};

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 InventoryMenu.clicked: normal player-inventory SWAP");
            out.println("# case<TAB>initial slot:item signs<TAB>carried<TAB>target<TAB>button<TAB>result:carried:observed slots:offhand changes");
            run(out, "to-hotbar", "20:-4", 0, 20, 0);
            run(out, "from-hotbar", "36:7", 0, 20, 0);
            run(out, "both-full-carry", "20:-4,36:7", 3, 20, 0);
            run(out, "both-empty", "", 0, 20, 0);
            run(out, "hotbar-to-hotbar", "36:7,41:-8", 0, 41, 0);
            run(out, "last-hotbar", "44:12,22:-3", 0, 22, 8);
            run(out, "same-slot-full", "39:15", 2, 39, 3);
            run(out, "same-slot-empty", "", 0, 39, 3);
            run(out, "take-to-offhand", "20:-4", 0, 20, 40);
            run(out, "from-offhand", "45:10", 0, 20, 40);
            run(out, "swap-offhand-onto-occupied", "45:10,20:-2", 4, 20, 40);
            run(out, "target-offhand", "45:-2,36:10", 4, 45, 0);
            run(out, "target-offhand-to-empty-source", "45:9", 0, 45, 0);
            run(out, "target-offhand-from-full-source", "36:8", 0, 45, 0);
            run(out, "partial-to-empty", "36:71", 0, 20, 0);
            run(out, "bad-button-negative", "20:2,36:5", 1, 20, -1);
            run(out, "bad-button-nine", "20:2,36:5", 1, 20, 9);
            run(out, "bad-button-forty-one", "20:2,45:5", 1, 20, 41);
            run(out, "negative-target", "36:5", 0, -1, 0);
            run(out, "outside-target", "45:5", 0, -999, 40);
        }
    }

    private static void run(PrintWriter out, String name, String initial, int cursor, int target, int button) throws Exception {
        var player = allocateFixture();
        var menu = new InventoryMenu(player.getInventory(), true, player);
        if (!initial.isEmpty()) {
            for (String entry : initial.split(",")) {
                var pair = entry.split(":");
                menu.getSlot(Integer.parseInt(pair[0])).set(stack(Integer.parseInt(pair[1])));
            }
        }
        menu.setCarried(stack(cursor));
        String outcome = "ok";
        try {
            menu.clicked(target, button, ContainerInput.SWAP, player);
        } catch (ReportedException e) {
            if (target >= 0) throw e;
            outcome = "x";
        }
        List<String> after = new ArrayList<>();
        after.add(outcome);
        after.add(Integer.toString(show(menu.getCarried())));
        for (int n : OBSERVE) after.add(Integer.toString(show(menu.getSlot(n).getItem())));
        after.add(String.join(",", player.equips));
        out.printf("%s\t%s\t%d\t%d\t%d\t%s%n", name, initial, cursor, target, button, String.join(":", after));
    }

    private static ItemStack stack(int signed) {
        return signed == 0 ? ItemStack.EMPTY : new ItemStack(signed > 0 ? Items.STONE : Items.DIRT, Math.abs(signed));
    }

    private static int show(ItemStack stack) {
        return stack.isEmpty() ? 0 : stack.is(Items.STONE) ? stack.getCount() : -stack.getCount();
    }

    // The pinned native oracle uses this same allocation technique for isolated server objects.
    private static FixturePlayer allocateFixture() throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var f = allocator.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var player = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(f.get(null), FixturePlayer.class);
        player.inv = new Inventory(player, new EntityEquipment());
        player.equips = new ArrayList<>();
        return player;
    }

    private static final class FixturePlayer extends Player {
        Inventory inv;
        List<String> equips;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("HotbarSwap"); }
        @Override public void onEquipItem(EquipmentSlot slot, ItemStack old, ItemStack updated) {
            if (slot != EquipmentSlot.OFFHAND) throw new AssertionError("unexpected equipment slot");
            equips.add(show(old) + ">" + show(updated));
        }
    }
}

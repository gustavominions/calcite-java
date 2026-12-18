package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;

/** Official 26.4.1 InventoryMenu.clicked QUICK_MOVE on stock ordinary slots. */
public final class ShiftTransferVectors {
    private static final Component MARK = Component.literal("marker");

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 InventoryMenu.quickMoveStack via clicked");
            out.println("# case<TAB>initial slots<TAB>cursor<TAB>source<TAB>button<TAB>cursor and all 46 slots and equipment callbacks");
            run(out, "main-to-hotbar", "20:5", "0", 20, 0);
            run(out, "hotbar-to-main", "37:-5", "0", 37, 0);
            run(out, "offhand-to-main", "45:4", "0", 45, 0);
            run(out, "merge-before-empty", "20:5,39:58", "0", 20, 0);
            run(out, "repeat-first-empty", "36:150", "0", 36, 0);
            run(out, "partial-only-merges", "20:6,36:62,37:-64,38:-64,39:-64,40:63,41:-64,42:-64,43:-64,44:-64", "0", 20, 0);
            run(out, "no-space", "20:6,36:64,37:-64,38:-64,39:-64,40:64,41:-64,42:-64,43:-64,44:-64", "0", 20, 0);
            run(out, "preserve-cursor", "37:5", "3n", 37, 1);
            run(out, "different-patch-cannot-merge", "20:4,36:57n,38:61", "0", 20, 0);
            run(out, "matching-patch", "20:11n,36:62,39:56n", "0", 20, 0);
            run(out, "sixteen-max-per-stack", "36:23s,10:14s,11:15s", "0", 36, 0);
            run(out, "damaged-stack-does-not-merge", "20:8z,36:12z", "0", 20, 0);
            run(out, "helmet-auto-equips", "20:1h", "0", 20, 0);
            run(out, "occupied-helmet-falls-back", "5:1h,20:1h", "0", 20, 0);
            run(out, "shield-auto-equips", "36:1q", "0", 36, 0);
            run(out, "occupied-offhand-falls-back", "36:1q,45:1q", "0", 36, 0);
            run(out, "helmet-from-offhand", "45:1h", "0", 45, 0);
            run(out, "secondary-button", "37:8", "0", 37, 1);
            run(out, "unknown-button", "37:8", "0", 37, 2);
            run(out, "negative-source", "37:8", "0", -1, 0);
            run(out, "empty-source", "37:8", "0", 38, 0);
            run(out, "no-main-fallback", "20:6,36:-1,37:-1,38:-1,39:-1,40:-1,41:-1,42:-1,43:-1,44:-1", "0", 20, 0);
            run(out, "offhand-merge-late", "45:6,42:57", "0", 45, 0);
            run(out, "recompute-after-auto-equip", "20:3h", "0", 20, 0);
        }
    }

    private static void run(PrintWriter out, String label, String initial, String cursor, int source, int button)
            throws Exception {
        var player = allocateFixture();
        var menu = new InventoryMenu(player.getInventory(), true, player);
        for (String stack : initial.split(",")) {
            var pair = stack.split(":");
            menu.getSlot(Integer.parseInt(pair[0])).set(stack(pair[1]));
        }
        menu.setCarried(stack(cursor));
        menu.clicked(source, button, ContainerInput.QUICK_MOVE, player);
        List<String> result = new ArrayList<>();
        result.add(show(menu.getCarried()));
        for (int n = 0; n < 46; n++) result.add(show(menu.getSlot(n).getItem()));
        result.add(String.join(",", player.equip));
        out.printf("%s\t%s\t%s\t%d\t%d\t%s%n", label, initial, cursor, source, button, String.join(":", result));
    }

    private static ItemStack stack(String value) {
        char part = value.charAt(value.length() - 1);
        boolean variant = Character.isLetter(part);
        int n = Integer.parseInt(variant ? value.substring(0, value.length() - 1) : value);
        if (n == 0) return ItemStack.EMPTY;
        var item = switch (part) {
            case 's' -> Items.SNOWBALL;
            case 'h' -> Items.IRON_HELMET;
            case 'q' -> Items.SHIELD;
            default -> n > 0 ? Items.STONE : Items.DIRT;
        };
        ItemStack stack = new ItemStack(item, Math.abs(n));
        if (part == 'n') stack.set(DataComponents.CUSTOM_NAME, MARK);
        if (part == 'z') {
            stack.set(DataComponents.MAX_DAMAGE, 10);
            stack.set(DataComponents.DAMAGE, 1);
        }
        return stack;
    }

    private static String show(ItemStack stack) {
        if (stack.isEmpty()) return "0";
        int n = stack.getCount();
        if (stack.is(Items.DIRT)) return "-" + n;
        if (stack.is(Items.SNOWBALL)) return n + "s";
        if (stack.is(Items.IRON_HELMET)) return n + "h";
        if (stack.is(Items.SHIELD)) return n + "q";
        if (stack.isDamaged()) return n + "z";
        if (MARK.equals(stack.get(DataComponents.CUSTOM_NAME))) return n + "n";
        return Integer.toString(n);
    }

    // Match the pinned SpawnProbe's hermetic allocation strategy without starting a world.
    private static FixturePlayer allocateFixture() throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var player = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixturePlayer.class);
        player.inv = new Inventory(player, new EntityEquipment());
        player.equip = new ArrayList<>();
        return player;
    }

    private static final class FixturePlayer extends Player {
        Inventory inv;
        List<String> equip;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public boolean canUseSlot(EquipmentSlot slot) { return true; }
        @SuppressWarnings("deprecation")
        @Override public Holder<EntityType<?>> typeHolder() { return EntityTypes.PLAYER.builtInRegistryHolder(); }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("ShiftTransfer"); }
        @Override public void onEquipItem(EquipmentSlot type, ItemStack before, ItemStack after) {
            equip.add(type.getName() + "=" + show(before) + ">" + show(after));
        }
    }
}

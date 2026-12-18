package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.ReportedException;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;

/** Golden inventory states produced by the pinned official InventoryMenu.clicked implementation. */
public final class QuickCraftVectors {
    private static final Field STATUS = field("quickcraftStatus");
    private static final Field TYPE = field("quickcraftType");
    private static final Field SLOTS = field("quickcraftSlots");

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 InventoryMenu.clicked, ordinary slots 36..39");
            out.println("# case<TAB>creative<TAB>carried<TAB>starting 4 slots<TAB>actions<TAB>state after each action");
            run(out, "even", false, 10, "0,0,0,0", "q:0:-999,q:1:36,q:1:37,q:1:38,q:2:-999");
            run(out, "one-apiece", false, 4, "0,0,0,0", "q:4:-999,q:5:36,q:5:37,q:5:38,q:6:-999");
            run(out, "creative-fill", true, 7, "0,3,0,0", "q:8:-999,q:9:36,q:9:37,q:10:-999");
            run(out, "creative-denied", false, 7, "0,0,0,0", "q:8:-999,q:9:36,q:9:37,q:10:-999");
            run(out, "capped", false, 10, "63,0,61,0", "q:0:-999,q:1:36,q:1:37,q:1:38,q:2:-999");
            run(out, "different", false, 9, "-2,0,1,0", "q:0:-999,q:1:36,q:1:37,q:1:38,q:2:-999");
            run(out, "duplicates", false, 7, "0,0,0,0", "q:0:-999,q:1:36,q:1:36,q:1:37,q:1:37,q:2:-999");
            run(out, "single-left", false, 7, "0,4,0,0", "q:0:-999,q:1:37,q:2:-999");
            run(out, "single-right", false, 7, "0,4,0,0", "q:4:-999,q:5:37,q:6:-999");
            run(out, "single-creative", true, 7, "0,4,0,0", "q:8:-999,q:9:37,q:10:-999");
            run(out, "capacity-by-cursor", false, 2, "0,0,0,0", "q:4:-999,q:5:36,q:5:37,q:5:38,q:6:-999");
            run(out, "ordinary-interrupt", false, 7, "0,0,0,0", "q:0:-999,q:1:36,p:0:37,q:2:-999,p:1:38");
            run(out, "out-of-order", false, 7, "0,0,0,0", "q:1:36,q:2:-999,q:0:-999,q:1:36,q:0:-999,q:2:-999");
            run(out, "full-slot-still-selected", false, 8, "64,0,0,0", "q:0:-999,q:1:36,q:1:37,q:2:-999");
            run(out, "slot-changed-before-end", false, 9, "0,0,0,0", "q:0:-999,q:1:36,q:1:37,q:1:38,s:37:-1,q:2:-999");
            run(out, "cursor-changed-before-end", false, 9, "0,0,0,0", "q:0:-999,q:1:36,q:1:37,q:1:38,c:2,q:2:-999");
            run(out, "empty-cursor", false, 0, "0,0,0,0", "q:0:-999,q:1:36,q:2:-999");
            run(out, "negative-middle", false, 7, "0,0,0,0", "q:0:-999,q:1:-999,q:1:36,q:2:-999");
            run(out, "type-three-denied", true, 7, "0,0,0,0", "q:12:-999,q:13:36,q:14:-999");
        }
    }

    private static void run(PrintWriter out, String key, boolean creative, int cursor,
                            String starting, String actions) throws Exception {
        var player = allocateFixture(creative);
        var menu = new InventoryMenu(player.getInventory(), true, player);
        var initials = starting.split(",");
        for (int i = 0; i < initials.length; i++) menu.getSlot(36 + i).set(stack(Integer.parseInt(initials[i])));
        menu.setCarried(stack(cursor));
        var states = new java.util.ArrayList<String>();
        for (String action : actions.split(",")) {
            var a = action.split(":");
            boolean threw = false;
            switch (a[0]) {
                case "s" -> menu.getSlot(Integer.parseInt(a[1])).set(stack(Integer.parseInt(a[2])));
                case "c" -> menu.setCarried(stack(Integer.parseInt(a[1])));
                default -> {
                    try {
                        menu.clicked(Integer.parseInt(a[2]), Integer.parseInt(a[1]),
                                a[0].equals("q") ? ContainerInput.QUICK_CRAFT : ContainerInput.PICKUP, player);
                    } catch (ReportedException expected) {
                        if (!key.equals("negative-middle")) throw expected;
                        threw = true;
                    }
                }
            }
            var values = new java.util.ArrayList<String>();
            values.add(threw ? "x" : "ok");
            values.add(Integer.toString(show(menu.getCarried())));
            for (int n = 36; n <= 39; n++) values.add(Integer.toString(show(menu.getSlot(n).getItem())));
            values.add(Integer.toString(STATUS.getInt(menu)));
            values.add(Integer.toString(TYPE.getInt(menu)));
            values.add(Integer.toString(((java.util.Set<?>) SLOTS.get(menu)).size()));
            states.add(String.join(":", values));
        }
        out.printf("%s\t%s\t%d\t%s\t%s\t%s%n", key, creative, cursor, starting, actions, String.join(",", states));
    }

    private static ItemStack stack(int signed) {
        return signed == 0 ? ItemStack.EMPTY : new ItemStack(signed > 0 ? Items.STONE : Items.DIRT, Math.abs(signed));
    }

    private static int show(ItemStack stack) {
        return stack.isEmpty() ? 0 : stack.is(Items.STONE) ? stack.getCount() : -stack.getCount();
    }

    private static Field field(String name) {
        try {
            Field f = AbstractContainerMenu.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // As with the pinned SpawnProbe/TicketsProbe, construct only the fields needed by the oracle.
    // The fixture avoids starting a world; it still runs the official menu and ordinary slot methods.
    private static FixturePlayer allocateFixture(boolean creative) throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var made = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixturePlayer.class);
        made.inv = new Inventory(made, new EntityEquipment());
        made.creative = creative;
        made.features = (FixtureLevel) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixtureLevel.class);
        return made;
    }


    private static final class FixtureLevel extends ServerLevel {
        FixtureLevel() { super(null, null, null, null, null, null, null, false); }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
    }

    private static final class FixturePlayer extends Player {
        Inventory inv;
        FixtureLevel features;
        boolean creative;
        FixturePlayer() { super(null, null); }
        @Override public FixtureLevel level() { return features; }
        @Override public Inventory getInventory() { return inv; }
        @Override public boolean hasInfiniteMaterials() { return creative; }
        @Override public GameType gameMode() { return creative ? GameType.CREATIVE : GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("QuickCraft"); }
    }
}

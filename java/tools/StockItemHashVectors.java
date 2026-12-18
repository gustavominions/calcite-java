package calcite.rig.vanilla;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.HashOps;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.TreeSet;

/** Local official data component hashes as sent in a container prediction. Starts no server. */
public final class StockItemHashVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistriesProbe.access();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            write(out);
        }
    }

    private static void write(PrintWriter out) {
        var sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
        sword.set(DataComponents.MAX_DAMAGE, 200);
        sword.remove(DataComponents.MAX_STACK_SIZE);
        sword.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        sword.set(DataComponents.WAXED, Unit.INSTANCE);
        sword.set(DataComponents.DAMAGE, 199);
        sword.set(DataComponents.REPAIR_COST, 10);
        emit(out, "mixed", sword);
        var stack = new ItemStack(Items.STONE, 99);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.MAX_STACK_SIZE, 99);
        stack.remove(DataComponents.DAMAGE);
        emit(out, "stack", stack);
        emit(out, "plain", new ItemStack(Items.DIAMOND_SWORD));
    }

    private static void emit(PrintWriter out, String name, ItemStack stack) {
        var ops = RegistriesProbe.access().createSerializationContext(HashOps.CRC32C_INSTANCE);
        var patch = stack.getComponentsPatch().split();
        var ids = BuiltInRegistries.DATA_COMPONENT_TYPE;
        var added = new TreeMap<Integer, Integer>();
        var removed = new TreeSet<Integer>();
        for (var component : patch.added()) {
            added.put(ids.getId(component.type()), component.encodeValue(ops).getOrThrow().asInt());
        }
        for (var type : patch.removed()) removed.add(ids.getId(type));
        out.printf("%s\t%d\t%d\t%s\t%s%n", name, BuiltInRegistries.ITEM.getId(stack.getItem()),
                stack.getCount(), added, removed);
    }
}

package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.HashOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** Outputs exact single-enchantment stock projection fixtures using the local official registration. */
public final class StockEnchantmentVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var registry = access.lookupOrThrow(Registries.ENCHANTMENT);
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        var items = BuiltInRegistries.ITEM;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.printf("R\t26.4.1\t%d\t%d\t%d%n", items.size(), components.size(), registry.size());
            for (var type : List.of(DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS)) {
                out.printf("C\t%d\t%s%n", components.getId(type), components.getKey(type));
            }
            for (int i = 0; i < registry.size(); i++) {
                var value = registry.byId(i);
                if (value == null || registry.getId(value) != i) throw new AssertionError("registry is not dense");
                out.printf("E\t%d\t%s%n", i, registry.getKey(value));
            }
            for (int i = 0; i < items.size(); i++) {
                @SuppressWarnings("deprecation")
                var prototype = items.byId(i).builtInRegistryHolder().components();
                var a = prototype.get(DataComponents.ENCHANTMENTS);
                var b = prototype.get(DataComponents.STORED_ENCHANTMENTS);
                if ((a != null && !a.isEmpty()) || (b != null && !b.isEmpty())) {
                    throw new AssertionError("stock preset enchantment is outside this projection");
                }
                if (a == null || b != null) out.printf("I\t%d\t%s\t%s%n", i, a != null, b != null);
            }
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# name\twire\tnbt\tadded hashes\tremoved component IDs");
            var sharpness = registry.get(Identifier.withDefaultNamespace("sharpness")).orElseThrow();
            var mending = registry.get(Identifier.withDefaultNamespace("mending")).orElseThrow();
            var sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.set(DataComponents.DAMAGE, 30);
            sword.set(DataComponents.ENCHANTMENTS, enchant(sharpness, 2));
            emit(out, access, "damaged-sharpness", sword);
            var book = new ItemStack(Items.ENCHANTED_BOOK);
            book.set(DataComponents.STORED_ENCHANTMENTS, enchant(mending, 1));
            emit(out, access, "stored-mending", book);
            var max = new ItemStack(Items.DIAMOND_SWORD);
            max.set(DataComponents.ENCHANTMENTS, enchant(sharpness, 255));
            emit(out, access, "maximum-level", max);
            var removed = new ItemStack(Items.DIAMOND_SWORD);
            removed.remove(DataComponents.ENCHANTMENTS);
            emit(out, access, "remove-default", removed);
            var elided = new ItemStack(Items.DIAMOND_SWORD);
            elided.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            emit(out, access, "elide-default", elided);
            var emptyExtra = new ItemStack(Items.STONE);
            emptyExtra.set(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            emit(out, access, "stored-explicit-empty", emptyExtra);
        }
    }

    private static ItemEnchantments enchant(Holder<Enchantment> value, int level) {
        var out = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        out.set(value, level);
        return out.toImmutable();
    }

    private static void emit(PrintWriter out, RegistryAccess.Frozen access, String name, ItemStack stack) throws Exception {
        var raw = Unpooled.buffer();
        String wire;
        try {
            var buf = new RegistryFriendlyByteBuf(raw, access);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            wire = ByteBufUtil.hexDump(buf);
            if (!ItemStack.matches(stack, ItemStack.OPTIONAL_STREAM_CODEC.decode(buf)) || buf.isReadable()) {
                throw new AssertionError("official stock enchantment stack did not round-trip");
            }
        } finally {
            raw.release();
        }
        var tag = ItemStack.CODEC.encodeStart(access.createSerializationContext(NbtOps.INSTANCE), stack).getOrThrow();
        var bytes = new java.io.ByteArrayOutputStream();
        try (var data = new java.io.DataOutputStream(bytes)) { NbtIo.writeAnyTag(tag, data); }
        var ops = access.createSerializationContext(HashOps.CRC32C_INSTANCE);
        var patch = stack.getComponentsPatch().split();
        var added = new TreeMap<Integer, Integer>();
        var removed = new TreeSet<Integer>();
        for (var entry : patch.added()) {
            added.put(BuiltInRegistries.DATA_COMPONENT_TYPE.getId(entry.type()), entry.encodeValue(ops).getOrThrow().asInt());
        }
        for (var type : patch.removed()) removed.add(BuiltInRegistries.DATA_COMPONENT_TYPE.getId(type));
        out.printf("%s\t%s\t%s\t%s\t%s%n", name, wire, java.util.HexFormat.of().formatHex(bytes.toByteArray()), added, removed);
    }
}

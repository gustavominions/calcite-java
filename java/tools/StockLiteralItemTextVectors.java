package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.HashOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.network.chat.Component;

/** Native 26.4.1 literal item label/lore projection; no inventory mechanics or server start. */
public final class StockLiteralItemTextVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var items = BuiltInRegistries.ITEM;
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.printf("R\t26.4.1\t%d\t%d%n", items.size(), components.size());
            for (var component : List.of(DataComponents.CUSTOM_NAME, DataComponents.LORE)) {
                out.printf("C\t%d\t%s%n", components.getId(component), components.getKey(component));
            }
            for (int i = 0; i < items.size(); i++) {
                @SuppressWarnings("deprecation")
                var defaults = items.byId(i).builtInRegistryHolder().components();
                if (defaults.has(DataComponents.CUSTOM_NAME)) throw new AssertionError("unexpected stock custom label prototype");
                var lore = defaults.get(DataComponents.LORE);
                if (lore == null) out.printf("N\t%d%n", i);
                else if (!lore.lines().isEmpty()) throw new AssertionError("unexpected stock nonempty lore prototype");
            }
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# name\twire\tnbt\tadded hashes\tremoved component IDs");
            var simple = new ItemStack(Items.PAPER);
            simple.set(DataComponents.CUSTOM_NAME, Component.literal("Hi"));
            emit(out, access, "label", simple);
            var empty = new ItemStack(Items.PAPER);
            empty.set(DataComponents.CUSTOM_NAME, Component.literal(""));
            emit(out, access, "empty-label", empty);
            var lore = new ItemStack(Items.PAPER);
            lore.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("first"), Component.literal("segundo"))));
            emit(out, access, "two-lines", lore);
            var together = new ItemStack(Items.PAPER);
            together.set(DataComponents.CUSTOM_NAME, Component.literal("Café"));
            together.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("linha 1"), Component.literal(""))));
            emit(out, access, "label-and-lore", together);
            var removed = new ItemStack(Items.PAPER);
            removed.remove(DataComponents.LORE);
            emit(out, access, "remove-lore-default", removed);
            var elided = new ItemStack(Items.PAPER);
            elided.set(DataComponents.LORE, ItemLore.EMPTY);
            emit(out, access, "elide-lore-default", elided);
        }
    }

    private static void emit(PrintWriter out, RegistryAccess.Frozen access, String name, ItemStack stack) throws Exception {
        var raw = Unpooled.buffer();
        String wire;
        try {
            var buf = new RegistryFriendlyByteBuf(raw, access);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            wire = ByteBufUtil.hexDump(buf);
            if (!ItemStack.matches(stack, ItemStack.OPTIONAL_STREAM_CODEC.decode(buf)) || buf.isReadable()) {
                throw new AssertionError("official literal item text did not round trip");
            }
        } finally {
            raw.release();
        }
        var tag = ItemStack.CODEC.encodeStart(access.createSerializationContext(NbtOps.INSTANCE), stack).getOrThrow();
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(tag, data); }
        var ops = access.createSerializationContext(HashOps.CRC32C_INSTANCE);
        var patch = stack.getComponentsPatch().split();
        var added = new TreeMap<Integer, Integer>();
        var removed = new TreeSet<Integer>();
        for (var entry : patch.added()) {
            added.put(BuiltInRegistries.DATA_COMPONENT_TYPE.getId(entry.type()), entry.encodeValue(ops).getOrThrow().asInt());
        }
        for (var type : patch.removed()) removed.add(BuiltInRegistries.DATA_COMPONENT_TYPE.getId(type));
        out.printf("%s\t%s\t%s\t%s\t%s%n", name, wire, HexFormat.of().formatHex(bytes.toByteArray()), added, removed);
    }
}

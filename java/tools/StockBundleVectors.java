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
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;

/** Native 26.4.1 bundle item projection; no inventory mechanics or server start. */
public final class StockBundleVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var items = BuiltInRegistries.ITEM;
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.printf("R\t26.4.1\t%d\t%d%n", items.size(), components.size());
            out.printf("C\t%d\t%s%n", components.getId(DataComponents.BUNDLE_CONTENTS), components.getKey(DataComponents.BUNDLE_CONTENTS));
            for (int i = 0; i < items.size(); i++) {
                @SuppressWarnings("deprecation")
                var defaults = items.byId(i).builtInRegistryHolder().components();
                var contents = defaults.get(DataComponents.BUNDLE_CONTENTS);
                if (contents != null) {
                    if (!contents.isEmpty()) throw new AssertionError("unsupported stock nonempty bundle prototype");
                    out.printf("I\t%d\t%s%n", i, items.getKey(items.byId(i)));
                }
            }
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# name\twire\tnbt\tadded hashes\tremoved component IDs");
            emit(out, access, "ordinary-full", bundle(new ItemStack(Items.STONE, 32), new ItemStack(Items.ENDER_PEARL, 8)));
            emit(out, access, "ordinary-overweight", bundle(new ItemStack(Items.STONE, 64), new ItemStack(Items.ENDER_PEARL, 16)));
            emit(out, access, "nested", bundle(bundle(new ItemStack(Items.STONE, 4)), new ItemStack(Items.STONE, 1)));
            var sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.set(DataComponents.DAMAGE, 30);
            emit(out, access, "template-patched", bundle(sword, new ItemStack(Items.ENDER_PEARL)));
            var removed = new ItemStack(Items.BUNDLE);
            removed.remove(DataComponents.BUNDLE_CONTENTS);
            emit(out, access, "remove-default", removed);
            emit(out, access, "elide-default", bundle());
            var explicit = new ItemStack(Items.STONE);
            explicit.set(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
            emit(out, access, "explicit-empty", explicit);
        }
    }

    private static ItemStack bundle(ItemStack... contents) {
        var result = new ItemStack(Items.BUNDLE);
        result.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(java.util.Arrays.stream(contents)
                .map(ItemStackTemplate::fromNonEmptyStack).toList()));
        return result;
    }

    private static void emit(PrintWriter out, RegistryAccess.Frozen access, String name, ItemStack stack) throws Exception {
        var raw = Unpooled.buffer();
        String wire;
        try {
            var buf = new RegistryFriendlyByteBuf(raw, access);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            wire = ByteBufUtil.hexDump(buf);
            if (!ItemStack.matches(stack, ItemStack.OPTIONAL_STREAM_CODEC.decode(buf)) || buf.isReadable()) {
                throw new AssertionError("official bundle projection did not round trip");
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

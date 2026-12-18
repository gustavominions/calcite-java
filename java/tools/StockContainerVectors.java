package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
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
import net.minecraft.world.item.component.ItemContainerContents;

/** Native 26.4.1 sparse container item projection; no inventory mechanics or server start. */
public final class StockContainerVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var items = BuiltInRegistries.ITEM;
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.printf("R\t26.4.1\t%d\t%d%n", items.size(), components.size());
            out.printf("C\t%d\t%s%n", components.getId(DataComponents.CONTAINER), components.getKey(DataComponents.CONTAINER));
            for (int i = 0; i < items.size(); i++) {
                @SuppressWarnings("deprecation")
                var defaults = items.byId(i).builtInRegistryHolder().components();
                var contents = defaults.get(DataComponents.CONTAINER);
                if (contents != null) {
                    if (contents.size() != 0) throw new AssertionError("unsupported stock nonempty container prototype");
                    out.printf("I\t%d\t%s%n", i, items.getKey(items.byId(i)));
                }
            }
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# name\twire\tnbt\tadded hashes\tremoved component IDs");
            emit(out, access, "ordinary-container", container(new ItemStack(Items.STONE, 64)));
            emit(out, access, "sparse", container(ItemStack.EMPTY, new ItemStack(Items.ENDER_PEARL, 4), ItemStack.EMPTY,
                    new ItemStack(Items.DIAMOND_SWORD, 2)));
            var sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.set(DataComponents.DAMAGE, 30);
            emit(out, access, "template-patched", container(sword));
            emit(out, access, "nested", container(ItemStack.EMPTY, container(new ItemStack(Items.STONE, 7))));
            var removed = new ItemStack(Items.SHULKER_BOX);
            removed.remove(DataComponents.CONTAINER);
            emit(out, access, "remove-default", removed);
            emit(out, access, "elide-default", container());
            var explicit = new ItemStack(Items.STONE);
            explicit.set(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
            emit(out, access, "explicit-empty", explicit);
            var trailing = new ItemStack(Items.SHULKER_BOX);
            trailing.set(DataComponents.CONTAINER, withTrailingSlots(access));
            emit(out, access, "trailing-empty-slots", trailing);
        }
    }

    private static ItemStack container(ItemStack... contents) {
        var result = new ItemStack(Items.SHULKER_BOX);
        result.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return result;
    }

    // A valid stock stream shape keeps two trailing empty slots after the only occupied slot.
    private static ItemContainerContents withTrailingSlots(RegistryAccess.Frozen access) {
        var raw = Unpooled.buffer();
        try {
            var buf = new RegistryFriendlyByteBuf(raw, access);
            buf.writeVarInt(3);
            buf.writeBoolean(true);
            ItemStackTemplate.STREAM_CODEC.encode(buf, ItemStackTemplate.fromNonEmptyStack(new ItemStack(Items.STONE)));
            buf.writeBoolean(false);
            buf.writeBoolean(false);
            var result = ItemContainerContents.STREAM_CODEC.decode(buf);
            if (buf.isReadable() || result.size() != 3) throw new AssertionError("trailing holes not retained");
            return result;
        } finally {
            raw.release();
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
                throw new AssertionError("official stock container projection did not round trip");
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

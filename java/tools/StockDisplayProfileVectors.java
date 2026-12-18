package calcite.rig.vanilla;

import com.mojang.authlib.GameProfile;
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
import java.util.UUID;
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
import net.minecraft.world.item.component.ResolvableProfile;

/** Native 26.4.1 synthetic display profile projection; no inventory mechanics or server start. */
public final class StockDisplayProfileVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var items = BuiltInRegistries.ITEM;
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.printf("R\t26.4.1\t%d\t%d%n", items.size(), components.size());
            out.printf("C\t%d\t%s%n", components.getId(DataComponents.PROFILE), components.getKey(DataComponents.PROFILE));
            for (int i = 0; i < items.size(); i++) {
                @SuppressWarnings("deprecation")
                var defaults = items.byId(i).builtInRegistryHolder().components();
                if (defaults.has(DataComponents.PROFILE)) throw new AssertionError("unexpected default stock display profile");
            }
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# name\twire\tnbt\tadded hashes\tremoved component IDs");
            UUID id = new UUID(0x0000000100000002L, 0x0000000300000004L);
            emit(out, access, "name-only", profile(ResolvableProfile.createUnresolved("Fixture")));
            emit(out, access, "id-only", profile(ResolvableProfile.createUnresolved(id)));
            emit(out, access, "full", profile(ResolvableProfile.createResolved(new GameProfile(id, "Fixture"))));
            emit(out, access, "partial-both", profile(partialBoth("Fixture", id)));
            emit(out, access, "sixteen-units", profile(ResolvableProfile.createUnresolved("1234567890abcdef")));
        }
    }

    private static ItemStack profile(ResolvableProfile value) {
        var stack = new ItemStack(Items.PLAYER_HEAD);
        stack.set(DataComponents.PROFILE, value);
        return stack;
    }

    // A local synthetic dynamic display record, with two fields but no properties or skin URLs.
    private static ResolvableProfile partialBoth(String name, UUID id) {
        var raw = Unpooled.buffer();
        try {
            var wire = new net.minecraft.network.FriendlyByteBuf(raw);
            wire.writeBoolean(false);
            wire.writeBoolean(true);
            wire.writeUtf(name, 16);
            wire.writeBoolean(true);
            wire.writeUUID(id);
            wire.writeVarInt(0);
            for (int i = 0; i < 4; i++) wire.writeBoolean(false);
            var result = ResolvableProfile.STREAM_CODEC.decode(raw);
            if (raw.isReadable()) throw new AssertionError("unexpected trailing profile data");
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
                throw new AssertionError("official synthetic display profile did not round trip");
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

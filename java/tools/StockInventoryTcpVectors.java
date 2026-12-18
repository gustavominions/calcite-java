package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.HashedPatchMap;
import net.minecraft.network.HashedStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.HashOps;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;

/** Local 26.4.1 menu behavior + packet and prediction bytes, independent of the Java port. */
public final class StockInventoryTcpVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var reg = RegistriesProbe.access();
        var decorator = RegistryFriendlyByteBuf.decorator(reg);
        var cb = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var sb = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, context).codec();
        var hasher = reg.createSerializationContext(HashOps.CRC32C_INSTANCE);
        HashedPatchMap.HashGenerator hashes = c -> c.encodeValue(hasher).getOrThrow().asInt();
        var normal = allocateFixture();
        var menu = new InventoryMenu(normal.getInventory(), true, normal);
        var name = label(5, "Hi");
        var sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.DAMAGE, 30);
        var sharpness = reg.lookupOrThrow(Registries.ENCHANTMENT).get(Identifier.withDefaultNamespace("sharpness")).orElseThrow();
        var enchants = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        enchants.set(sharpness, 2);
        sword.set(DataComponents.ENCHANTMENTS, enchants.toImmutable());
        menu.getSlot(41).set(name);
        menu.getSlot(42).set(sword);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Packet bodies from official 26.4.1 and actual vanilla survival InventoryMenu clicks");
            reload(normal, reg, saved(out, "saved-join", normal, reg));
            emit(out, "join", cb, content(menu, 1));
            menu.clicked(41, 1, ContainerInput.PICKUP, normal);
            require(menu.getSlot(41).getItem().getCount() == 2 && menu.getCarried().getCount() == 3);
            emit(out, "correct", sb, click(1, 41, 1, HashedStack.create(menu.getSlot(41).getItem(), hashes),
                    HashedStack.create(menu.getCarried(), hashes)));
            emit(out, "invalid-slot", sb, click(1, 46, 0, HashedStack.EMPTY, HashedStack.create(menu.getCarried(), hashes)));
            emit(out, "wrong", sb, click(1, 43, 1, HashedStack.create(label(64, "Fabricated"), hashes),
                    HashedStack.create(label(63, "Fabricated"), hashes)));
            menu.clicked(43, 1, ContainerInput.PICKUP, normal);
            require(menu.getSlot(43).getItem().getCount() == 1 && menu.getCarried().getCount() == 2);
            emit(out, "repair-slot", cb, new ClientboundContainerSetSlotPacket(0, 2, 43, menu.getSlot(43).getItem()));
            emit(out, "repair-cursor", cb, new ClientboundSetCursorItemPacket(menu.getCarried()));
            emit(out, "stale", sb, click(1, 44, 0, HashedStack.create(sword, hashes), HashedStack.create(sword, hashes)));
            menu.clicked(44, 0, ContainerInput.PICKUP, normal);
            require(menu.getSlot(44).getItem().getCount() == 2 && menu.getCarried().isEmpty());
            emit(out, "stale-full", cb, content(menu, 3));
            reload(normal, reg, saved(out, "saved-exit", normal, reg));
            emit(out, "reconnect", cb, content(menu, 1));
        }
    }

    private static ItemStack label(int count, String name) {
        var stack = new ItemStack(Items.PAPER, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Inventory fixture"))));
        return stack;
    }

    private static ServerboundContainerClickPacket click(int state, int slot, int button, HashedStack changed, HashedStack cursor) {
        var predicted = new Int2ObjectOpenHashMap<HashedStack>();
        predicted.put(slot, changed);
        return new ServerboundContainerClickPacket(0, state, (short) slot, (byte) button, ContainerInput.PICKUP, predicted, cursor);
    }

    private static ClientboundContainerSetContentPacket content(InventoryMenu menu, int state) {
        return new ClientboundContainerSetContentPacket(0, state, menu.getItems(), menu.getCarried());
    }
    private static void require(boolean ok) { if (!ok) throw new AssertionError("unexpected vanilla survival slot behavior"); }

    private static CompoundTag saved(PrintWriter out, String name, FixturePlayer p, RegistryAccess access) throws Exception {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, access);
        p.inventory.save(output.list("Inventory", ItemStackWithSlot.CODEC));
        var bytes = new ByteArrayOutputStream();
        CompoundTag tag = output.buildResult();
        try (var data = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(tag, data); }
        out.printf("%s\t%s%n", name, HexFormat.of().formatHex(bytes.toByteArray()));
        return tag;
    }

    private static void reload(FixturePlayer player, RegistryAccess reg, CompoundTag saved) {
        var input = TagValueInput.create(ProblemReporter.DISCARDING, reg, saved);
        player.inventory.load(input.listOrEmpty("Inventory", ItemStackWithSlot.CODEC));
    }

    private static <T> void emit(PrintWriter out, String name, StreamCodec<ByteBuf, T> codec, T packet) {
        var raw = Unpooled.buffer();
        try {
            codec.encode(raw, packet);
            out.printf("%s\t%s%n", name, ByteBufUtil.hexDump(raw));
            codec.decode(raw);
            require(!raw.isReadable());
        } finally { raw.release(); }
    }

    private static FixturePlayer allocateFixture() throws Exception {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var make = allocator.getMethod("allocateInstance", Class.class);
        var p = (FixturePlayer) make.invoke(field.get(null), FixturePlayer.class);
        p.world = (FixtureLevel) make.invoke(field.get(null), FixtureLevel.class);
        p.inventory = new Inventory(p, new EntityEquipment());
        return p;
    }

    private static final class FixtureLevel extends ServerLevel {
        FixtureLevel() { super(null, null, null, null, null, null, null, false); }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
    }

    private static final class FixturePlayer extends Player {
        FixtureLevel world;
        Inventory inventory;
        @Override public FixtureLevel level() { return world; }
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return inventory; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("InventoryTest"); }
    }
}

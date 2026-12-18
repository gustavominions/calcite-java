package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.HashedPatchMap;
import net.minecraft.network.HashedStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.HashOps;
import net.minecraft.util.Prediction;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerSynchronizer;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.RemoteSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** Native 26.4.1 alive-player ordinary click, actual InventoryMenu.removed and ordinary broadcast. */
public final class StockCursorCloseTcpVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        byte[] seed = startingInventory(Path.of(args[0]));
        CompoundTag starting;
        try (var in = new DataInputStream(new ByteArrayInputStream(seed))) {
            starting = (CompoundTag) NbtIo.readAnyTag(in, NbtAccounter.create(8192));
        }
        var decorator = RegistryFriendlyByteBuf.decorator(access);
        var inbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        }).codec();
        var outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        var dynamic = access.createSerializationContext(HashOps.CRC32C_INSTANCE);
        HashedPatchMap.HashGenerator hash = field -> field.encodeValue(dynamic).getOrThrow().asInt();
        var player = allocateFixture();
        var input = TagValueInput.create(ProblemReporter.DISCARDING, access, starting);
        player.inv.load(input.listOrEmpty("Inventory", ItemStackWithSlot.CODEC));
        player.inv.setSelectedSlot(5);
        var menu = new InventoryMenu(player.inv, true, player);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# official living survival close effect, subsequent vanilla menu sync, and saved Inventory");
            player.inv.returnPacket = packet -> emit(out, "placed", outbound, packet);
            menu.setSynchronizer(new ContainerSynchronizer() {
                @Override public void sendInitialData(AbstractContainerMenu m, List<ItemStack> s, ItemStack cursor, int[] data) {
                    emit(out, "join", outbound, new ClientboundContainerSetContentPacket(0, m.incrementStateId(), s, cursor));
                }
                @Override public void sendSlotChange(AbstractContainerMenu m, int slot, ItemStack stack) {
                    emit(out, "slot", outbound, new ClientboundContainerSetSlotPacket(0, m.incrementStateId(), slot, stack));
                }
                @Override public void sendCarriedChange(AbstractContainerMenu m, ItemStack stack) {
                    emit(out, "cursor", outbound, new ClientboundSetCursorItemPacket(stack));
                }
                @Override public void sendDataChange(AbstractContainerMenu m, int id, int value) {
                    throw new AssertionError("ordinary stock menu has no changed data slot here");
                }
                @Override public RemoteSlot createSlot() { return new RemoteSlot.Synchronized(hash); }
            });
            menu.clicked(44, 0, ContainerInput.PICKUP, player);
            if (menu.getCarried().getCount() != 2 || !menu.getSlot(44).getItem().isEmpty()) throw new AssertionError("stock cursor setup");
            var changed = new Int2ObjectOpenHashMap<HashedStack>();
            changed.put(44, HashedStack.EMPTY);
            var cursor = HashedStack.create(menu.getCarried(), hash);
            emit(out, "pickup", inbound, new ServerboundContainerClickPacket(0, menu.getStateId(), (short) 44, (byte) 0,
                    ContainerInput.PICKUP, changed, cursor));
            menu.setRemoteSlotUnsafe(44, HashedStack.EMPTY);
            menu.setRemoteCarried(cursor);
            menu.broadcastChanges();
            emit(out, "close", inbound, new ServerboundContainerClosePacket(0));
            menu.removed(player);
            if (!menu.getCarried().isEmpty() || player.inv.getItem(5).getCount() != 4 || player.inv.destinations.size() != 1) {
                throw new AssertionError("actual vanilla close did not put the cursor back into selected slot");
            }
            menu.broadcastChanges();
            var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, access);
            player.inv.save(saved.list("Inventory", ItemStackWithSlot.CODEC));
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(saved.buildResult(), output); }
            out.printf("saved\t%s%n", HexFormat.of().formatHex(bytes.toByteArray()));
        }
    }

    private static byte[] startingInventory(Path path) throws Exception {
        for (String line : Files.readAllLines(path)) {
            String[] fields = line.split("\t", -1);
            if (fields.length == 2 && fields[0].equals("saved-exit")) return HexFormat.of().parseHex(fields[1]);
        }
        throw new AssertionError("missing prior native saved Inventory vector");
    }

    private static <T> void emit(PrintWriter out, String name, StreamCodec<ByteBuf, T> codec, T packet) {
        var raw = Unpooled.buffer();
        try {
            codec.encode(raw, packet);
            out.printf("%s\t%s%n", name, ByteBufUtil.hexDump(raw));
            codec.decode(raw);
            if (raw.isReadable()) throw new AssertionError("native close fixture packet not exhausted");
        } finally { raw.release(); }
    }

    private static FixturePlayer allocateFixture() throws Exception {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var make = allocator.getMethod("allocateInstance", Class.class);
        var p = (FixturePlayer) make.invoke(field.get(null), FixturePlayer.class);
        p.world = (FixtureLevel) make.invoke(field.get(null), FixtureLevel.class);
        p.inv = new ReturnsInventory(p);
        return p;
    }

    private static final class ReturnsInventory extends Inventory {
        final List<Integer> destinations = new ArrayList<>();
        java.util.function.Consumer<net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket> returnPacket;
        ReturnsInventory(ServerPlayer p) { super(p, new EntityEquipment()); }
        @Override public int getSlotWithRemainingSpace(ItemStack stack) {
            int slot = super.getSlotWithRemainingSpace(stack);
            if (slot >= 0) destinations.add(slot);
            return slot;
        }
        @Override public void placeItemBackInInventory(ItemStack cursor, Prediction prediction) {
            int first = destinations.size();
            super.placeItemBackInInventory(cursor, false, prediction);
            if (!cursor.isEmpty()) throw new AssertionError("bounded fixture would have dropped items");
            for (int i = first; i < destinations.size(); i++) returnPacket.accept(createInventoryUpdatePacket(destinations.get(i)));
        }
    }

    private static final class FixtureLevel extends ServerLevel {
        FixtureLevel() { super(null, null, null, null, null, null, null, false); }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
    }

    private static final class FixturePlayer extends ServerPlayer {
        FixtureLevel world;
        ReturnsInventory inv;
        FixturePlayer() { super(null, null, null, null); }
        @Override public FixtureLevel level() { return world; }
        @Override public Inventory getInventory() { return inv; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public boolean hasInfiniteMaterials() { return false; }
        @Override public boolean hasDisconnected() { return false; }
        @Override public ItemEntity drop(ItemStack dropped, boolean thrown, Prediction prediction) {
            throw new AssertionError("drops are excluded from the local close fixture");
        }
    }
}

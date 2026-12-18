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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.HashOps;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerSynchronizer;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.RemoteSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** Official 26.4.1 saved ordinary items, QUICK_MOVE and prediction synchronization, offline. */
public final class StockShiftTransferTcpVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = RegistriesProbe.access();
        var decorator = RegistryFriendlyByteBuf.decorator(registry);
        var inbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        }).codec();
        var outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        var dynamic = registry.createSerializationContext(HashOps.CRC32C_INSTANCE);
        HashedPatchMap.HashGenerator hash = field -> field.encodeValue(dynamic).getOrThrow().asInt();

        var player = allocate();
        var menu = new InventoryMenu(player.inventory, true, player);
        menu.getSlot(9).set(paper(62, "Stock"));
        menu.getSlot(10).set(paper(20, "Other"));
        menu.getSlot(41).set(paper(5, "Stock"));
        menu.getSlot(44).set(paper(63, "Stock"));
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 native saved stock InventoryMenu QUICK_MOVE transcript");
            restore(player, registry, save(out, "saved-before", registry, player));
            var observations = new ArrayList<String>();
            var prefix = new String[] {"join"};
            menu.setSynchronizer(new ContainerSynchronizer() {
                @Override public void sendInitialData(AbstractContainerMenu m, List<ItemStack> s, ItemStack cursor, int[] data) {
                    observations.add(prefix[0]);
                    emit(out, prefix[0], outbound, new ClientboundContainerSetContentPacket(0, m.incrementStateId(), s, cursor));
                }
                @Override public void sendSlotChange(AbstractContainerMenu m, int slot, ItemStack stack) {
                    String label = prefix[0] + "-slot-" + slot;
                    observations.add(label);
                    emit(out, label, outbound, new ClientboundContainerSetSlotPacket(0, m.incrementStateId(), slot, stack));
                }
                @Override public void sendCarriedChange(AbstractContainerMenu m, ItemStack stack) {
                    String label = prefix[0] + "-cursor";
                    observations.add(label);
                    emit(out, label, outbound, new ClientboundSetCursorItemPacket(stack));
                }
                @Override public void sendDataChange(AbstractContainerMenu m, int id, int value) {
                    throw new AssertionError("ordinary stock transfer has no data slot updates");
                }
                @Override public RemoteSlot createSlot() { return new RemoteSlot.Synchronized(hash); }
            });

            var honest = new Int2ObjectOpenHashMap<HashedStack>();
            honest.put(9, stablePrediction(paper(64, "Stock"), hash));
            honest.put(11, stablePrediction(paper(3, "Stock"), hash));
            honest.put(41, HashedStack.EMPTY);
            var first = transfer(1, 41, 0, honest, HashedStack.EMPTY);
            emit(out, "hotbar-to-main", inbound, first);
            prefix[0] = "honest";
            play(menu, player, first);
            check(menu, 9, 64, "Stock"); check(menu, 10, 20, "Other");
            check(menu, 11, 3, "Stock"); check(menu, 41, 0, ""); check(menu, 44, 63, "Stock");
            require(observations.equals(List.of("join")), "honest predictions should not produce reconciliation");

            var different = new Int2ObjectOpenHashMap<HashedStack>();
            different.put(36, stablePrediction(paper(27, "Different"), hash));
            var second = transfer(1, 11, 1, different, HashedStack.EMPTY);
            emit(out, "main-to-hotbar", inbound, second);
            prefix[0] = "repair";
            play(menu, player, second);
            check(menu, 11, 0, ""); check(menu, 36, 2, "Stock"); check(menu, 44, 64, "Stock");
            require(observations.equals(List.of("join", "repair-slot-11", "repair-slot-36", "repair-slot-44")),
                    "native slot reconciliation in menu order");

            var stale = transfer(1, 9, 0, different, stablePrediction(paper(1, "Other"), hash));
            emit(out, "stale-transfer", inbound, stale);
            prefix[0] = "stale-full";
            play(menu, player, stale);
            check(menu, 9, 0, ""); check(menu, 10, 20, "Other");
            check(menu, 36, 64, "Stock"); check(menu, 37, 2, "Stock"); check(menu, 44, 64, "Stock");
            require(menu.getCarried().isEmpty() && menu.getSlot(45).getItem().isEmpty(), "transfer cannot write cursor or equipment");
            require(observations.equals(List.of("join", "repair-slot-11", "repair-slot-36", "repair-slot-44", "stale-full")),
                    "stale input executes the move, then emits full authoritative repair");
            restore(player, registry, save(out, "saved-after", registry, player));
            emit(out, "reconnect", outbound, new ClientboundContainerSetContentPacket(0, 1, menu.getItems(), menu.getCarried()));
        }
    }

    /** Preserve native hashes; order their semantically unordered map only for reproducible fixture input. */
    private static HashedStack stablePrediction(ItemStack stack, HashedPatchMap.HashGenerator hash) {
        var actual = (HashedStack.ActualItem) HashedStack.create(stack, hash);
        require(actual.components().removedComponents().isEmpty(), "synthetic inputs only add components");
        var added = new LinkedHashMap<DataComponentType<?>, Integer>();
        actual.components().addedComponents().entrySet().stream()
                .sorted(Comparator.comparingInt(entry -> BuiltInRegistries.DATA_COMPONENT_TYPE.getId(entry.getKey())))
                .forEach(entry -> added.put(entry.getKey(), entry.getValue()));
        return new HashedStack.ActualItem(actual.item(), actual.count(), new HashedPatchMap(added, Set.of()));
    }

    private static ServerboundContainerClickPacket transfer(int state, int slot, int button,
            Int2ObjectOpenHashMap<HashedStack> slots, HashedStack cursor) {
        return new ServerboundContainerClickPacket(0, state, (short) slot, (byte) button, ContainerInput.QUICK_MOVE, slots, cursor);
    }

    // The server dispatch order: performance details aside, native menu owns the click and reconciliation.
    private static void play(InventoryMenu m, Player p, ServerboundContainerClickPacket packet) {
        boolean stale = packet.stateId() != m.getStateId();
        m.suppressRemoteUpdates();
        m.clicked(packet.slotNum(), packet.buttonNum(), packet.containerInput(), p);
        packet.changedSlots().forEach(m::setRemoteSlotUnsafe);
        m.setRemoteCarried(packet.carriedItem());
        m.resumeRemoteUpdates();
        if (stale) m.broadcastFullState();
        else m.broadcastChanges();
    }

    private static ItemStack paper(int count, String name) {
        var item = new ItemStack(Items.PAPER, count);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        item.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Shift transfer fixture"))));
        return item;
    }

    private static void check(InventoryMenu m, int slot, int count, String label) {
        var result = m.getSlot(slot).getItem();
        require(count == 0 ? result.isEmpty() : result.is(Items.PAPER) && result.getCount() == count
                && result.get(DataComponents.CUSTOM_NAME).getString().equals(label), "native slot " + slot);
    }

    private static CompoundTag save(PrintWriter out, String name, RegistryAccess registry, FixturePlayer player) throws Exception {
        var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registry);
        player.inventory.save(saved.list("Inventory", ItemStackWithSlot.CODEC));
        var root = saved.buildResult();
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(root, data); }
        out.printf("%s\t%s%n", name, HexFormat.of().formatHex(bytes.toByteArray()));
        return root;
    }

    private static void restore(FixturePlayer player, RegistryAccess registry, CompoundTag saved) {
        var data = TagValueInput.create(ProblemReporter.DISCARDING, registry, saved);
        player.inventory.load(data.listOrEmpty("Inventory", ItemStackWithSlot.CODEC));
    }

    private static <T> void emit(PrintWriter out, String name, StreamCodec<ByteBuf, T> codec, T value) {
        var raw = Unpooled.buffer();
        try {
            codec.encode(raw, value);
            out.printf("%s\t%s%n", name, ByteBufUtil.hexDump(raw));
            codec.decode(raw);
            require(!raw.isReadable(), "official fixture packet must be exhausted");
        } finally { raw.release(); }
    }

    private static FixturePlayer allocate() throws ReflectiveOperationException {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var f = unsafe.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var make = unsafe.getMethod("allocateInstance", Class.class);
        var player = (FixturePlayer) make.invoke(f.get(null), FixturePlayer.class);
        player.world = (FixtureLevel) make.invoke(f.get(null), FixtureLevel.class);
        player.inventory = new Inventory(player, new EntityEquipment());
        player.inventory.setSelectedSlot(5);
        return player;
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }

    private static final class FixtureLevel extends ServerLevel {
        FixtureLevel() { super(null, null, null, null, null, null, null, false); }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
    }

    private static final class FixturePlayer extends Player {
        FixtureLevel world;
        Inventory inventory;
        FixturePlayer() { super(null, null); }
        @Override public FixtureLevel level() { return world; }
        @Override public Inventory getInventory() { return inventory; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("ShiftTransfer"); }
    }
}

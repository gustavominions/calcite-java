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
import net.minecraft.ReportedException;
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

/** Official 26.4.1 survival menu drag, action rejection, and ordinary synchronization. */
public final class StockQuickCraftTcpVectors {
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
        menu.getSlot(36).set(paper(63, "Stock"));
        menu.getSlot(37).set(paper(20, "Other"));
        menu.getSlot(41).set(paper(5, "Stock"));
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 native saved stock InventoryMenu QUICK_CRAFT transcript");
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

            var taken = new Int2ObjectOpenHashMap<HashedStack>();
            taken.put(41, HashedStack.EMPTY);
            var cursor = stablePrediction(paper(5, "Stock"), hash);
            var empty = new Int2ObjectOpenHashMap<HashedStack>();
            var bad = new Int2ObjectOpenHashMap<HashedStack>();
            bad.put(39, stablePrediction(paper(6, "Other"), hash));
            checkplay(out, inbound, "pickup", packet(1, 41, 0, ContainerInput.PICKUP, taken, cursor), menu, player, false);
            checkplay(out, inbound, "begin", packet(1, -999, 0, ContainerInput.QUICK_CRAFT, empty, cursor), menu, player, false);
            checkplay(out, inbound, "add-first", packet(1, 36, 1, ContainerInput.QUICK_CRAFT, empty, cursor), menu, player, false);

            // A validly framed input can still fail the native menu's slot access.
            checkplay(out, inbound, "rejected-add", packet(1, -1, 1, ContainerInput.QUICK_CRAFT, bad, HashedStack.EMPTY),
                    menu, player, true);
            check(menu, 36, 63, "Stock"); check(menu, 37, 20, "Other"); check(menu, 38, 0, ""); check(menu, 39, 0, "");
            require(menu.getCarried().getCount() == 5 && observations.equals(List.of("join")), "error does not move items or learn predictions");
            checkplay(out, inbound, "add-other", packet(1, 37, 1, ContainerInput.QUICK_CRAFT, empty, cursor), menu, player, false);
            checkplay(out, inbound, "add-empty", packet(1, 38, 1, ContainerInput.QUICK_CRAFT, empty, cursor), menu, player, false);
            checkplay(out, inbound, "duplicate-add", packet(1, 38, 1, ContainerInput.QUICK_CRAFT, empty, cursor), menu, player, false);
            require(observations.equals(List.of("join")), "rejected predictions did not contaminate the repaired selection");

            prefix[0] = "commit";
            var almost = new Int2ObjectOpenHashMap<HashedStack>();
            almost.put(36, stablePrediction(paper(63, "Stock"), hash));
            almost.put(38, stablePrediction(paper(1, "Stock"), hash));
            checkplay(out, inbound, "commit-move", packet(1, -999, 2, ContainerInput.QUICK_CRAFT, almost, cursor), menu, player, false);
            check(menu, 36, 64, "Stock"); check(menu, 37, 20, "Other"); check(menu, 38, 2, "Stock");
            require(menu.getCarried().getCount() == 2 && menu.getStateId() == 3, "native capped drag keeps the exact remainder");
            require(observations.equals(List.of("join", "commit-slot-36", "commit-slot-38", "commit-cursor")),
                    "commit repairs selected slots and then cursor");

            prefix[0] = "unsupported";
            var remainder = stablePrediction(paper(2, "Stock"), hash);
            checkplay(out, inbound, "unknown-begin", packet(3, -999, 12, ContainerInput.QUICK_CRAFT, empty, remainder), menu, player, false);
            checkplay(out, inbound, "unknown-add", packet(3, 39, 13, ContainerInput.QUICK_CRAFT, empty, remainder), menu, player, false);
            checkplay(out, inbound, "unknown-end", packet(3, -999, 14, ContainerInput.QUICK_CRAFT, empty, remainder), menu, player, false);
            check(menu, 39, 0, "");
            require(menu.getCarried().getCount() == 2 && observations.size() == 4, "unsupported mode has no authority");

            prefix[0] = "stale-full";
            checkplay(out, inbound, "stale-pickup", packet(1, 39, 0, ContainerInput.PICKUP, bad, remainder), menu, player, false);
            check(menu, 39, 2, "Stock");
            require(menu.getCarried().isEmpty() && menu.getSlot(45).getItem().isEmpty(), "ordinary drag did not write equipment");
            require(observations.equals(List.of("join", "commit-slot-36", "commit-slot-38", "commit-cursor", "stale-full")),
                    "stale cleanup operates on authoritative cursor then emits only full repair");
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

    private static ServerboundContainerClickPacket packet(int state, int slot, int button, ContainerInput action,
            Int2ObjectOpenHashMap<HashedStack> slots, HashedStack cursor) {
        return new ServerboundContainerClickPacket(0, state, (short) slot, (byte) button, action, slots, cursor);
    }

    private static <T> void checkplay(PrintWriter out, StreamCodec<ByteBuf, T> codec, String label, T value,
            InventoryMenu menu, Player player, boolean rejected) {
        emit(out, label, codec, value);
        play(menu, player, (ServerboundContainerClickPacket) value, rejected);
    }

    // Native click then HashOps prediction reconciliation, following the original server dispatch order.
    private static void play(InventoryMenu m, Player p, ServerboundContainerClickPacket packet, boolean rejected) {
        boolean stale = packet.stateId() != m.getStateId();
        m.suppressRemoteUpdates();
        try {
            m.clicked(packet.slotNum(), packet.buttonNum(), packet.containerInput(), p);
            require(!rejected, "bad slot did not raise native container action error");
        } catch (ReportedException e) {
            require(rejected && e.getCause() instanceof IndexOutOfBoundsException, "unanticipated official click error");
            return; // The original Calcite handler returns before installing predictions or resuming broadcasts.
        }
        packet.changedSlots().forEach(m::setRemoteSlotUnsafe);
        m.setRemoteCarried(packet.carriedItem());
        m.resumeRemoteUpdates();
        if (stale) m.broadcastFullState();
        else m.broadcastChanges();
    }

    private static ItemStack paper(int count, String name) {
        var item = new ItemStack(Items.PAPER, count);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        item.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Quick craft fixture"))));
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
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("QuickCraft"); }
    }
}

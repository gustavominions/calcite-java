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
import java.util.UUID;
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
import net.minecraft.util.Prediction;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.item.ItemEntity;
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

/** Official 26.4.1 native outside-menu ordinary player throw and stock reconciliation. */
public final class StockCursorDropTcpVectors {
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
        menu.getSlot(37).set(paper(7, "Other"));
        menu.getSlot(41).set(paper(5, "Stock"));
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official 26.4.1 predicted cursor throws and scoped owner refusal reconciliation");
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
            var empty = new Int2ObjectOpenHashMap<HashedStack>();
            var cursor5 = stablePrediction(paper(5,"Stock"), hash);
            var cursor4 = stablePrediction(paper(4,"Stock"), hash);
            var cursor7 = stablePrediction(paper(7,"Other"), hash);
            var slot37empty = new Int2ObjectOpenHashMap<HashedStack>();
            slot37empty.put(37, HashedStack.EMPTY);
            checkplay(out, inbound, "pickup", packet(1, 41, 0, ContainerInput.PICKUP, taken, cursor5), menu, player);
            checkplay(out, inbound, "throw-one", packet(1, -999, 1, ContainerInput.PICKUP, empty, cursor4), menu, player);
            require(menu.getCarried().getCount() == 4 && observations.equals(List.of("join")), "predicted one-item throw is silent");
            effect(out, "drop-one", registry, player, 1, 1);

            var predictedAll = packet(1, -999, 0, ContainerInput.PICKUP, empty, HashedStack.EMPTY);
            emit(out, "full-request", inbound, predictedAll);
            prefix[0] = "full";
            refuse(menu, predictedAll);
            require(menu.getCarried().getCount() == 4 && player.drops.size() == 1, "bounded refusal kept cursor");
            require(observations.equals(List.of("join", "full-cursor")), "full sink requires only cursor repair");

            prefix[0] = "stale-full";
            checkplay(out, inbound, "throw-all", packet(0, -999, 0, ContainerInput.PICKUP, empty, cursor5), menu, player);
            require(menu.getCarried().isEmpty() && menu.getStateId() == 2, "stale action still throws the remaining authoritative cursor");
            effect(out, "drop-all", registry, player, 2, 4);

            checkplay(out, inbound, "pickup-other", packet(2, 37, 0, ContainerInput.PICKUP, slot37empty, cursor7), menu, player);
            prefix[0] = "closed";
            var closed = packet(2, -999, 0, ContainerInput.PICKUP, empty, HashedStack.EMPTY);
            emit(out, "closed-request", inbound, closed);
            refuse(menu, closed);
            require(menu.getCarried().getCount() == 7 && player.drops.size() == 2, "closed sink keeps the unrelated seven");
            var putBack = new Int2ObjectOpenHashMap<HashedStack>();
            putBack.put(37, cursor7);
            checkplay(out, inbound, "put-back", packet(2, 37, 0, ContainerInput.PICKUP, putBack, HashedStack.EMPTY), menu, player);
            check(menu, 37, 7, "Other"); check(menu, 41, 0, "");
            require(menu.getCarried().isEmpty() && observations.equals(List.of("join", "full-cursor", "stale-full", "closed-cursor")),
                    "only the two admitted authoritative effects would leave the cursor");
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
            InventoryMenu menu, Player player) {
        emit(out, label, codec, value);
        var packet = (ServerboundContainerClickPacket) value;
        boolean stale = packet.stateId() != menu.getStateId();
        menu.suppressRemoteUpdates();
        menu.clicked(packet.slotNum(), packet.buttonNum(), packet.containerInput(), player);
        packet.changedSlots().forEach(menu::setRemoteSlotUnsafe);
        menu.setRemoteCarried(packet.carriedItem());
        menu.resumeRemoteUpdates();
        if (stale) menu.broadcastFullState();
        else menu.broadcastChanges();
    }

    // Only the Java port implements a bounded owner queue. Witness the standard menu repair
    // bytes if that known owner declines to act; do not claim native has this queue.
    private static void refuse(InventoryMenu menu, ServerboundContainerClickPacket packet) {
        require(packet.stateId() == menu.getStateId(), "refusal at current menu state");
        packet.changedSlots().forEach(menu::setRemoteSlotUnsafe);
        menu.setRemoteCarried(packet.carriedItem());
        menu.broadcastChanges();
    }

    private static void effect(PrintWriter out, String name, RegistryAccess registry, FixturePlayer player, int nth, int count)
            throws Exception {
        require(player.drops.size() == nth, "exact native throw count");
        ItemStack item = player.drops.get(nth - 1);
        require(item.getCount() == count && item.get(DataComponents.CUSTOM_NAME).getString().equals("Stock"),
                "native predicted throw kept the cursor component patch");
        CompoundTag tag = (CompoundTag) ItemStack.CODEC.encodeStart(registry.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE),
                item).getOrThrow();
        writeTag(out, name, tag);
    }

    private static ItemStack paper(int count, String name) {
        var item = new ItemStack(Items.PAPER, count);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        item.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Cursor drop fixture"))));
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
        writeTag(out, name, root);
        return root;
    }

    private static void writeTag(PrintWriter out, String name, CompoundTag tag) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(tag, data); }
        out.printf("%s\t%s%n", name, HexFormat.of().formatHex(bytes.toByteArray()));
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
        player.drops = new ArrayList<>();
        player.setUUID(new UUID(704, 1));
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
        List<ItemStack> drops;
        FixturePlayer() { super(null, null); }
        @Override public FixtureLevel level() { return world; }
        @Override public Inventory getInventory() { return inventory; }
        @Override public ItemEntity drop(ItemStack stack, boolean thrown, Prediction predicted) {
            require(thrown && predicted == Prediction.PREDICTED && getUUID().equals(new UUID(704, 1)),
                    "ordinary drop is predicted and owns the caller's throw");
            drops.add(stack.copy());
            return null; // Only the actual, authoritative menu callback; no world entity is spawned.
        }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("CursorDrop"); }
    }
}

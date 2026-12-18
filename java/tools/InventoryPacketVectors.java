package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.HashedPatchMap;
import net.minecraft.network.HashedStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Independent official-registry inventory wire vectors (Minecraft 26.4.1). */
public final class InventoryPacketVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var decorator = RegistryFriendlyByteBuf.decorator(RegistriesProbe.access());
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var inbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, context).codec();
        var outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        int stone = BuiltInRegistries.ITEM.getId(Items.STONE);
        int damage = BuiltInRegistries.DATA_COMPONENT_TYPE.getId(DataComponents.DAMAGE);
        int name = BuiltInRegistries.DATA_COMPONENT_TYPE.getId(DataComponents.CUSTOM_NAME);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Minecraft 26.4.1 official GameProtocols; fixture<TAB>unframed hex");
            out.println("# registry " + stone + " " + damage + " " + name + " " + BuiltInRegistries.ITEM.size()
                    + " " + BuiltInRegistries.DATA_COMPONENT_TYPE.size());
            for (var input : ContainerInput.values()) {
                int id = input.id();
                var changed = new Int2ObjectLinkedOpenHashMap<HashedStack>();
                if (id % 2 == 0) changed.put(39, HashedStack.EMPTY);
                if (id % 3 == 0) changed.put(40, new HashedStack.ActualItem(Items.STONE.builtInRegistryHolder(), id + 1,
                        new HashedPatchMap(Map.of(DataComponents.DAMAGE, 0xC0123456), Set.of(DataComponents.CUSTOM_NAME))));
                var carried = id % 2 == 0 ? new HashedStack.ActualItem(Items.STONE.builtInRegistryHolder(), 64,
                        new HashedPatchMap(Map.of(), Set.of())) : HashedStack.EMPTY;
                emit(out, "click:" + id, inbound, new ServerboundContainerClickPacket(id == 3 ? 42 : 0, 126 + id,
                        (short) (id == 4 ? -999 : 36 + id), (byte) (id - 2), input, changed, carried));
            }
            for (int container : new int[]{0, 1, 128}) emit(out, "close:" + container, inbound, new ServerboundContainerClosePacket(container));
            for (int n : new int[]{0, 32, 64}) {
                ItemStack stack = n == 0 ? ItemStack.EMPTY : new ItemStack(Items.STONE, n);
                emit(out, "slot:" + n, outbound, new ClientboundContainerSetSlotPacket(0, 32760 + n % 8, 36 + n % 9, stack));
                emit(out, "cursor:" + n, outbound, new ClientboundSetCursorItemPacket(stack));
            }
        }
    }

    private static <T> void emit(PrintWriter out, String label, StreamCodec<ByteBuf, T> codec, T packet) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            codec.encode(buffer, packet);
            out.println(label + "\t" + ByteBufUtil.hexDump(buffer));
        } finally {
            buffer.release();
        }
    }
}

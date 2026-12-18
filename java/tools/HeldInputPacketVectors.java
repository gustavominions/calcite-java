package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSwingAnimationPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.SwingAnimationType;
import net.minecraft.world.item.component.SwingAnimation;

/** Emit protocol 779 native held-input and swing packet bodies from the official server. */
public final class HeldInputPacketVectors {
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
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Minecraft 26.4.1 official GameProtocols: case<TAB>unframed body including packet ID");
            for (short slot : new short[]{0, 8, -1, Short.MIN_VALUE, Short.MAX_VALUE}) {
                emit(out, "carried:" + slot, inbound, new ServerboundSetCarriedItemPacket(slot));
            }
            for (int flags : new int[]{0, 1, 2, 4, 8, 16, 32, 64, 127, 37}) {
                emit(out, "input:" + flags, inbound, new ServerboundPlayerInputPacket(new Input(
                        (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 8) != 0,
                        (flags & 16) != 0, (flags & 32) != 0, (flags & 64) != 0)));
            }
            emit(out, "punch", inbound, ServerboundPunchPacket.INSTANCE);
            for (var hand : InteractionHand.values()) {
                int entity = hand == InteractionHand.MAIN_HAND ? 127 : 300;
                for (var type : SwingAnimationType.values()) {
                    int duration = type.getId() == 2 ? 130 : (type.getId() == 0 ? 1 : 6);
                    emit(out, "swing:" + entity + ":" + hand.ordinal() + ":" + type.getId() + ":" + duration,
                            outbound, new ClientboundSwingAnimationPacket(entity, hand, new SwingAnimation(type, duration)));
                }
            }
            for (int slot : new int[]{0, 8, 128}) emit(out, "held:" + slot, outbound, new ClientboundSetHeldSlotPacket(slot));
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

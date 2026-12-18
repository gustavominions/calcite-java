package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

/** Run with the pinned official 26.4.1 server and the repository's RegistriesProbe. */
public final class DiggingPacketVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var decorator = RegistryFriendlyByteBuf.decorator(RegistriesProbe.access());
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var serverbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, context).codec();
        var clientbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        BlockPos target = new BlockPos(-3, -60, 2);
        try (var lines = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            lines.println("# Minecraft 26.4.1 official GameProtocols: label<TAB>direction<TAB>packet-body hex");
            for (var action : ServerboundPlayerActionPacket.Action.values()) {
                int id = action.ordinal();
                emit(lines, action.name(), "S", serverbound,
                        new ServerboundPlayerActionPacket(action, target, Direction.from3DDataValue(id % 6), 125 + id));
            }
            for (int sequence : new int[] {0, 127, 128, Integer.MAX_VALUE}) {
                emit(lines, "ack-" + sequence, "C", clientbound, new ClientboundBlockChangedAckPacket(sequence));
            }
            for (int stage : new int[] {0, 7, -1}) {
                emit(lines, "destruction-" + stage, "C", clientbound, new ClientboundBlockDestructionPacket(250, target, stage));
            }
            emit(lines, "update-stone", "C", clientbound, new ClientboundBlockUpdatePacket(target, Blocks.STONE.defaultBlockState()));
            emit(lines, "update-air", "C", clientbound, new ClientboundBlockUpdatePacket(target, Blocks.AIR.defaultBlockState()));
            emit(lines, "destroy-progress", "C", clientbound, new ClientboundLevelEventPacket(2019, target, 2, false));
            emit(lines, "destroy-progress-sound", "C", clientbound, new ClientboundLevelEventPacket(2020, target, 5, false));
        }
    }

    private static <T> void emit(PrintWriter lines, String name, String dir, StreamCodec<ByteBuf, T> codec, T packet) {
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(buf, packet);
            lines.println(name + "\t" + dir + "\t" + ByteBufUtil.hexDump(buf));
        } finally {
            buf.release();
        }
    }
}

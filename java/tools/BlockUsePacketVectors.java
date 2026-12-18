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
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Packet vectors from official Minecraft 26.4.1, linked alongside the pinned RegistriesProbe. */
public final class BlockUsePacketVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var codec = GameProtocols.SERVERBOUND_TEMPLATE.bind(
                RegistryFriendlyByteBuf.decorator(RegistriesProbe.access()), context).codec();
        try (var lines = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            lines.println("# Minecraft 26.4.1 official GameProtocols: case<TAB>unframed use_item_on packet body in hex");
            for (var face : Direction.values()) {
                int id = face.get3DDataValue();
                BlockPos target = new BlockPos(30_000_000 - id, -64 + id, -30_000_000 + id);
                var cursor = new Vec3(target.getX() + 0.25, target.getY() + 0.375, target.getZ() + 0.625);
                for (var hand : InteractionHand.values()) {
                    var hit = new BlockHitResult(cursor, face, target, (id & 1) == 1, (id & 2) == 2);
                    emit(lines, id + "-" + hand.ordinal(), codec, new ServerboundUseItemOnPacket(hand, hit, 125 + id + hand.ordinal()));
                }
            }
        }
    }

    private static <T> void emit(PrintWriter lines, String label, StreamCodec<ByteBuf, T> codec, T packet) {
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(buf, packet);
            lines.println(label + "\t" + ByteBufUtil.hexDump(buf));
        } finally {
            buf.release();
        }
    }
}

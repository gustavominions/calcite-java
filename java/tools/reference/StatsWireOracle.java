package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket.Action;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.stats.Stat;

public final class StatsWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var client = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var server = GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access), context).codec();
        var hex = HexFormat.of();
        int stockIds = 0, requests = 0, nativeOrderWithoutAdjustment = 0, nativeOrderWithAdjustment = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            var cells = line.split(" ");
            if (cells[0].equals("id")) {
                if (cells[2].startsWith("test:")) continue; // original synthetic hidden-as-base item
                int id = Integer.parseInt(cells[3]);
                var found = registry(cells[1]).get(id).orElseThrow().key().identifier();
                check(found.equals(Identifier.parse(cells[2])), "stock " + line);
                stockIds++;
                continue;
            }
            byte[] bytes = hex.parseHex(cells[2]);
            var raw = Unpooled.wrappedBuffer(bytes);
            var written = Unpooled.buffer();
            try {
                if (cells[0].equals("r")) {
                    var command = (ServerboundClientCommandPacket) server.decode(raw);
                    var expected = switch (cells[1]) {
                        case "stats" -> Action.REQUEST_STATS;
                        case "respawn" -> Action.PERFORM_RESPAWN;
                        case "rules" -> Action.REQUEST_GAMERULE_VALUES;
                        default -> throw new AssertionError("invalid command label");
                    };
                    check(command.getAction() == expected, "official request " + cells[1]);
                    server.encode(written, command);
                    check(Arrays.equals(bytes, ByteBufUtil.getBytes(written)), "exact command " + cells[1]);
                    requests++;
                } else {
                    check(cells[0].equals("a"), "award expected");
                    var packet = (ClientboundAwardStatsPacket) client.decode(raw);
                    var entries = new Object2IntLinkedOpenHashMap<Stat<?>>();
                    var independent = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes), access);
                    try {
                        check(independent.readVarInt() == 4, "correct award opcode");
                        int count = independent.readVarInt();
                        for (int i = 0; i < count; i++) {
                            var key = Stat.STREAM_CODEC.decode(independent);
                            int value = independent.readVarInt();
                            check(!entries.containsKey(key), "unique stock stat");
                            entries.put(key, value);
                        }
                        check(!independent.isReadable(), "complete ordered scan");
                        check(packet.stats().equals(entries), "official stats and counts " + cells[1]);
                    } finally {
                        independent.release();
                    }
                    client.encode(written, packet);
                    if (Arrays.equals(bytes, ByteBufUtil.getBytes(written))) {
                        nativeOrderWithoutAdjustment++;
                    } else {
                        written.clear();
                        client.encode(written, new ClientboundAwardStatsPacket(entries));
                        check(Arrays.equals(bytes, ByteBufUtil.getBytes(written)),
                                "exact official encoder with pinned native order " + cells[1]);
                        nativeOrderWithAdjustment++;
                    }
                }
                check(!raw.isReadable(), "official full packet consumption");
            } finally {
                raw.release();
                written.release();
            }
        }
        check(stockIds == 57 && requests == 3 && nativeOrderWithoutAdjustment + nativeOrderWithAdjustment == 9,
                "official verification completeness");
        stdout.printf("Official 26.4.1 stats: %d stock registry keys (all nine stat types), %d requests, "
                        + "%d direct and %d pinned-order exact award-packet re-emissions.%n",
                stockIds, requests, nativeOrderWithoutAdjustment, nativeOrderWithAdjustment);
    }

    private static Registry<?> registry(String name) {
        return switch (name) {
            case "stat_type" -> BuiltInRegistries.STAT_TYPE;
            case "block" -> BuiltInRegistries.BLOCK;
            case "item" -> BuiltInRegistries.ITEM;
            case "entity_type" -> BuiltInRegistries.ENTITY_TYPE;
            case "custom_stat" -> BuiltInRegistries.CUSTOM_STAT;
            default -> throw new AssertionError("unexpected stock registry " + name);
        };
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}

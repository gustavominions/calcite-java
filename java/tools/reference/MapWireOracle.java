package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundMapItemDataPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** Verify Java-emitted pinned vectors with Mojang's unmodified decoder, encoder, and map application. */
public final class MapWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var clients = new HashMap<Integer, MapItemSavedData>();
        int[] ids = {300, 300, 300, 300, 16384, 16384, 16385};
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i = 0; i < ids.length; i++) {
                int n = in.readInt();
                check(n >= 6 && n < 20000, "frame bound");
                byte[] bytes = in.readNBytes(n);
                check(bytes.length == n, "complete frame");
                var wire = Unpooled.wrappedBuffer(bytes);
                var encoded = Unpooled.buffer();
                try {
                    var p = (ClientboundMapItemDataPacket)codec.decode(wire);
                    int id = p.mapId().id();
                    check(id == ids[i] && p.scale() == (i < 4 ? 0 : 2) && p.locked() == (i == 6), "id/scale/lock");
                    switch (i) {
                        case 0, 4, 6 -> {
                            var f = p.colorPatch().orElseThrow();
                            check(f.startX() == 0 && f.startY() == 0 && f.width() == 128 && f.height() == 128
                                    && f.mapColors().length == 16384, "full pixel bytes");
                        }
                        case 1 -> {
                            var f = p.colorPatch().orElseThrow();
                            check(f.startX() == 126 && f.startY() == 126 && f.width() == 2 && f.height() == 2
                                    && Arrays.equals(f.mapColors(), new byte[]{(byte)128, 0, 0, 64}), "edge pixel bytes");
                        }
                        case 3 -> {
                            var f = p.colorPatch().orElseThrow();
                            check(f.startX() == 127 && f.startY() == 0 && f.width() == 1 && f.height() == 1
                                    && Arrays.equals(f.mapColors(), new byte[]{(byte)254}), "single pixel byte");
                        }
                        case 2, 5 -> check(p.colorPatch().isEmpty(), "decoration-only change");
                        default -> throw new AssertionError("unexpected map fixture");
                    }
                    if (i == 1 || i == 3) check(p.decorations().isEmpty(), "absent decoration update");
                    if (i == 5) check(p.decorations().orElseThrow().isEmpty(), "present empty decoration update");
                    codec.encode(encoded, p);
                    check(!wire.isReadable() && Arrays.equals(bytes, ByteBufUtil.getBytes(encoded)),
                            "official exact bytes for native frame " + i);

                    var client = clients.computeIfAbsent(id,
                            ignored -> MapItemSavedData.createForClient(p.scale(), p.locked(), Level.OVERWORLD));
                    p.applyToMap(client);
                    var shown = new ArrayList<MapDecoration>();
                    client.getDecorations().forEach(shown::add);
                    if (i < 4) {
                        check(shown.size() == 2 && type(shown.getFirst()).equals("minecraft:banner_blue")
                                && type(shown.getLast()).equals(i < 2 ? "minecraft:player" : "minecraft:player_off_map"),
                                "named banner and player marker retained/replaced");
                        check(shown.getFirst().name().orElseThrow().getString().equals("Nørth 🧭"), "named marker");
                        check(shown.getLast().x() == (i < 2 ? -29 : -128) && shown.getLast().y() == 36,
                                "signed/clamped marker coordinates");
                    } else if (i == 5) {
                        check(shown.isEmpty(), "explicit marker clear applied");
                    } else {
                        check(shown.size() == 1 && type(shown.getFirst()).equals("minecraft:player"), "new map marker");
                    }
                } finally {
                    wire.release(); encoded.release();
                }
            }
            check(in.read() == -1, "no unexpected map fixtures");
        }
        var pixels = clients.get(300).colors;
        check(pixels[0] == 1 && pixels[127] == (byte)254 && pixels[12 + 126 * 128] == (byte)255
                && pixels[127 + 127 * 128] == 64 && pixels[126 + 126 * 128] == (byte)128
                && pixels[126 + 127 * 128] == 0, "edge patches and untouched pixels applied in correct locations");
        check(Arrays.equals(clients.get(16384).colors, new byte[16384])
                && Arrays.equals(clients.get(16385).colors, new byte[16384]), "independent zeroed map planes");
        stdout.println("Official 26.4.1 map packet: seven exact native bodies, seven stock applyToMap transitions over three map IDs.");
    }

    private static String type(MapDecoration d) { return d.type().unwrapKey().orElseThrow().identifier().toString(); }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}

package calcite.wire;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.ConfigurationPackets.readResourcePackOffer;
import static calcite.wire.ConfigurationPackets.readResourcePackPop;
import static calcite.wire.ConfigurationPackets.writeResourcePackOffer;
import static calcite.wire.ConfigurationPackets.writeResourcePackPop;
import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;

public final class ResourcePackRefreshTest {
    public static void main(String[] args) throws Exception {
        var id = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
        var url = "https://example.invalid/pack.zip";
        var optional = new ConfigurationPackets.ResourcePackOffer(id, url, "", false, Optional.empty());
        var required = new ConfigurationPackets.ResourcePackOffer(id, url, "0123456789abcdef0123456789abcdef01234567",
                true, Optional.of(new NbtCodec.StringTag("Pacote é😀")));

        // Unframed bodies from the pinned Calx ClientboundResourcePackPop / Push writers.
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(ResourcePackRefreshTest.class
                .getResourceAsStream("/wire/resource-pack-refresh-779.hex"), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        for (var state : List.of(CONFIGURATION, PLAY)) {
            int base = state == CONFIGURATION ? 0 : 4;
            var all = nativeBodies.get(base);
            var one = nativeBodies.get(base + 1);
            check(Arrays.equals(writeResourcePackPop(state, Optional.empty()), all)
                    && readResourcePackPop(state, all).isEmpty(), state + " pop all");
            check(Arrays.equals(writeResourcePackPop(state, Optional.of(id)), one)
                    && readResourcePackPop(state, one).equals(Optional.of(id)), state + " pop one");
            for (var offer : List.of(optional, required)) {
                var body = nativeBodies.get(base + (offer.required() ? 3 : 2));
                check(Arrays.equals(writeResourcePackOffer(state, offer), body)
                        && readResourcePackOffer(state, body).equals(offer), state + " offer " + offer.required());
            }
        }

        var empty = new LoginConfigurationSession.Configuration("calcite", List.of(), List.of(), List.of(), List.of());
        var clearing = empty.resourcePackRefreshInPlay();
        check(clearing.size() == 1 && Arrays.equals(clearing.getFirst(), nativeBodies.get(4)), "clear only");
        for (var offer : List.of(optional, required)) {
            var configured = new LoginConfigurationSession.Configuration("calcite", List.of(), List.of(), List.of(),
                    List.of(), List.of(), Optional.of(offer));
            var refreshing = configured.resourcePackRefreshInPlay();
            var nativeOffer = nativeBodies.get(offer.required() ? 7 : 6);
            var transport = new TcpFrameCodec(20);
            var out = new ByteArrayOutputStream();
            for (var packet : refreshing) transport.write(out, packet);
            var in = new ByteArrayInputStream(out.toByteArray());
            check(Arrays.equals(transport.read(in), nativeBodies.get(4)), "clear previous Play packs first");
            check(Arrays.equals(transport.read(in), nativeOffer), "then offer the current pack");
            check(transport.read(in) == null, "no unsolicited third packet");

            refreshing.getFirst()[0] = 0;
            refreshing.getLast()[0] = 0;
            var next = configured.resourcePackRefreshInPlay();
            check(Arrays.equals(next.getFirst(), nativeBodies.get(4)) && Arrays.equals(next.getLast(), nativeOffer),
                    "refresh packet bytes are caller-owned");
        }
        System.out.println("ResourcePackRefreshTest: eight native bodies and ordered Play refresh passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

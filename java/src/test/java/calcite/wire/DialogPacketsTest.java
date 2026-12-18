package calcite.wire;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;

public final class DialogPacketsTest {
    public static void main(String[] args) throws Exception {
        var title = new LinkedHashMap<String, NbtCodec.Tag>();
        title.put("color", new NbtCodec.StringTag("gold"));
        title.put("text", new NbtCodec.StringTag("Aviso 😀"));
        var notice = new LinkedHashMap<String, NbtCodec.Tag>();
        notice.put("can_close_with_escape", new NbtCodec.ByteTag((byte) 1));
        notice.put("type", new NbtCodec.StringTag("minecraft:notice"));
        notice.put("title", new NbtCodec.CompoundTag(title));
        List<DialogPackets.Packet> packets = List.of(
                new DialogPackets.Show(DialogPackets.Registered.atIndex(0)),
                new DialogPackets.Show(DialogPackets.Registered.atIndex(129)),
                new DialogPackets.Show(new DialogPackets.Inline(new NbtCodec.CompoundTag(notice))),
                DialogPackets.Clear.INSTANCE);

        // Emitted by ClientboundShowDialog / ClientboundClearDialog in the pinned Calx.
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(DialogPacketsTest.class
                .getResourceAsStream("/wire/dialogs-779.hex"), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == 8, "native fixture count");
        var transport = new TcpFrameCodec(20);
        for (var state : List.of(CONFIGURATION, PLAY)) {
            int base = state == CONFIGURATION ? 0 : 4;
            var output = new ByteArrayOutputStream();
            for (int i = 0; i < packets.size(); i++) {
                var packet = packets.get(i);
                var reference = nativeBodies.get(base + i);
                var written = DialogPackets.write(state, packet);
                check(Arrays.equals(written, reference), state + " exact body " + i);
                check(DialogPackets.read(state, reference).equals(packet), state + " read native body " + i);
                transport.write(output, written);
            }
            var input = new ByteArrayInputStream(output.toByteArray());
            for (var packet : packets) {
                check(DialogPackets.read(state, transport.read(input)).equals(packet), state + " framed dialog order");
            }
            check(transport.read(input) == null, state + " complete transcript");
        }
        System.out.println("DialogPacketsTest: eight exact native Config and Play dialog bodies, framed order passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

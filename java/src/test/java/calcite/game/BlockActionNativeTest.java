package calcite.game;

import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockActionPackets.Ack;
import calcite.wire.PlayBlockActionPackets.Destruction;
import calcite.wire.PlayBlockActionPackets.LevelEvent;
import calcite.wire.PlayBlockActionPackets.PlayerAction;
import calcite.wire.PlayBlockActionPackets.ServerPacket;
import calcite.wire.PlayBlockActionPackets.Update;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

public final class BlockActionNativeTest {
    public static void main(String[] args) throws IOException {
        long position = new BlockPos(-3, -60, 2).pack();
        int in = 0, out = 0;
        try (var content = BlockActionNativeTest.class.getResourceAsStream("/calcite/game/digging-native-26.4.1.tsv")) {
            if (content == null) throw new IOException("native digging packet vectors missing");
            var reader = new BufferedReader(new InputStreamReader(content, StandardCharsets.UTF_8));
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] cols = line.split("\t");
                if (cols.length != 3) throw new IOException("malformed fixture row: " + line);
                String name = cols[0];
                byte[] expected = HexFormat.of().parseHex(cols[2].strip());
                if (cols[1].equals("S")) {
                    var action = PlayerDigging.Action.valueOf(name);
                    var fromFields = new PlayerAction(action.ordinal(), position, action.ordinal() % 6, 125 + action.ordinal());
                    check(fromFields.equals(PlayBlockActionPackets.readAction(expected)), name + " decoded fields");
                    check(Arrays.equals(expected, PlayBlockActionPackets.writeAction(fromFields)), name + " native encoded bytes");
                    in++;
                } else if (cols[1].equals("C")) {
                    ServerPacket fromFields;
                    if (name.startsWith("ack-")) fromFields = new Ack(Integer.parseInt(name.substring(4)));
                    else if (name.startsWith("destruction-")) fromFields = new Destruction(250, position, Integer.parseInt(name.substring(12)) & 255);
                    else fromFields = switch (name) {
                        case "update-stone" -> new Update(position, 1);
                        case "update-air" -> new Update(position, 0);
                        case "destroy-progress" -> new LevelEvent(2019, position, 2, false);
                        case "destroy-progress-sound" -> new LevelEvent(2020, position, 5, false);
                        default -> throw new IOException("unexpected fixture packet " + name);
                    };
                    check(fromFields.equals(PlayBlockActionPackets.readResponse(expected)), name + " decoded fields");
                    check(Arrays.equals(expected, PlayBlockActionPackets.writeResponse(fromFields)), name + " native encoded bytes");
                    out++;
                } else throw new IOException("unexpected direction " + cols[1]);
            }
        }
        check(in == 10 && out == 11, "missing native vectors");
        System.out.printf("Vanilla block actions: %d serverbound and %d clientbound packet bodies match 26.4.1 byte-for-byte.%n", in, out);
    }

    private static void check(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}

package calcite.wire;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import calcite.wire.PlayEntityMetadata.Field;
import calcite.wire.PlayEntityMetadata.Flag;
import calcite.wire.PlayEntityMetadata.IntegerField;
import calcite.wire.PlayEntityMetadata.Update;

public final class PlayAnimalVariantMetadataTest {
    public static void main(String[] args) throws Exception {
        var updates = List.of(
                data(300, variant(20, 21, 10), variant(24, 22, 1)), // cat
                data(301, variant(18, 23, 2), variant(19, 24, 1)), // cow
                data(302, variant(23, 25, 8), variant(24, 26, 6)), // wolf
                data(303, variant(18, 27, 2)), // frog
                data(304, new Field(16, new Flag(true)), variant(19, 28, 2), variant(20, 29, 2)), // pig
                data(305, variant(18, 30, 2), variant(19, 31, 1)), // chicken
                data(306, variant(21, 32, 1)), // zombie nautilus
                data(302, variant(23, 25, 0))); // wolf appearance only, back to its initial ID

        // Pinned Calx animal EntityData constructors, pack_non_default and pack_dirty.
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(PlayAnimalVariantMetadataTest.class
                .getResourceAsStream("/wire/animal-variants-779.hex"), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == updates.size(), "native fixture count");
        var transport = new TcpFrameCodec(9);
        var output = new ByteArrayOutputStream();
        for (int i = 0; i < updates.size(); i++) {
            var update = updates.get(i);
            var body = nativeBodies.get(i);
            var written = PlayEntityMetadata.write(update);
            check(Arrays.equals(written, body), "exact animal metadata " + i);
            check(PlayEntityMetadata.read(body).equals(update), "decoded animal metadata " + i);
            transport.write(output, written);
        }
        var input = new ByteArrayInputStream(output.toByteArray());
        for (var update : updates) {
            check(PlayEntityMetadata.read(transport.read(input)).equals(update), "framed animal " + update.entity());
        }
        check(transport.read(input) == null, "complete framed transcript");
        System.out.println("Animal variants: eight exact native metadata packets, all twelve stock variant serializers");
    }

    private static Update data(int entity, Field... fields) {
        return new Update(entity, List.of(fields));
    }

    private static Field variant(int slot, int serializer, int registryId) {
        return new Field(slot, new IntegerField(serializer, registryId));
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

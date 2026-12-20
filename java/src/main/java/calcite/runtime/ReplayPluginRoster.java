package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Payload and comparison for the startup plugin roster in a Calx input log. */
public final class ReplayPluginRoster {
    public static final int TAG = 73;

    private ReplayPluginRoster() {}

    public record Plugin(String id, String version, String hash, String runtime, boolean trusted) {
        public Plugin {
            Objects.requireNonNull(id);
            Objects.requireNonNull(version);
            Objects.requireNonNull(hash);
            Objects.requireNonNull(runtime);
        }
    }

    public record Difference(Optional<Plugin> recorded, Optional<Plugin> loaded) {}

    public static byte[] encode(List<Plugin> roster) {
        var writer = new PacketWriter();
        var ids = new HashSet<String>();
        for (var plugin : roster) {
            if (plugin.id.isEmpty() || !ids.add(plugin.id))
                throw new IllegalArgumentException("empty or repeated plugin roster ID");
            text(writer, plugin.id);
            text(writer, plugin.version);
            text(writer, plugin.hash);
            text(writer, plugin.runtime);
            writer.bool(plugin.trusted);
        }
        return writer.toByteArray();
    }

    public static List<Plugin> decode(byte[] body) throws ProtocolException {
        var reader = new PacketReader(body);
        var roster = new ArrayList<Plugin>();
        var ids = new HashSet<String>();
        while (reader.remaining() > 0) {
            var id = text(reader);
            if (id.isEmpty() || !ids.add(id)) throw new ProtocolException("empty or repeated plugin roster ID");
            roster.add(new Plugin(id, text(reader), text(reader), text(reader), reader.bool()));
        }
        return List.copyOf(roster);
    }

    public static List<Difference> compare(List<Plugin> recorded, List<Plugin> loaded) {
        var ids = new HashSet<String>();
        var current = new HashMap<String, Plugin>();
        var differences = new ArrayList<Difference>();
        for (var plugin : loaded) current.put(plugin.id, plugin);
        for (var plugin : recorded) {
            ids.add(plugin.id);
            var actual = current.get(plugin.id);
            if (!plugin.equals(actual))
                differences.add(new Difference(Optional.of(plugin), Optional.ofNullable(actual)));
        }
        for (var plugin : loaded) if (!ids.contains(plugin.id))
            differences.add(new Difference(Optional.empty(), Optional.of(plugin)));
        return List.copyOf(differences);
    }

    private static String text(PacketReader reader) throws ProtocolException {
        var bytes = reader.byteArray(reader.remaining());
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException bad) {
            throw new ProtocolException("invalid plugin roster text");
        }
    }

    private static void text(PacketWriter writer, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        writer.varInt(bytes.length).raw(bytes);
    }
}

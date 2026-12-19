package calcite.plugin;

import calcite.data.JsonReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Explicit owner for the vanilla banned-players.json file. Writes require atomic replacement. */
public final class BannedPlayersFile implements AutoCloseable, CalciteV1ModerationHost.Publisher {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss Z", Locale.ROOT);
    private final Path path;
    private final Map<UUID, Map<String, Object>> rows = new LinkedHashMap<>();
    private final Map<UUID, CalciteV1Moderation.Ban> bans = new LinkedHashMap<>();
    private byte[] previous;
    private boolean closed, fenced;

    private BannedPlayersFile(Path path) throws IOException {
        this.path = path.toAbsolutePath().normalize();
        for (Path parent = this.path.getParent(); parent != null; parent = parent.getParent())
            if (Files.isSymbolicLink(parent)) throw new IOException("symbolic link in ban file path");
        previous = read();
        if (previous == null) return;
        try {
            Object parsed = JsonReader.parseDocument(new String(previous, StandardCharsets.UTF_8));
            if (!(parsed instanceof java.util.List<?> list)) throw new IllegalArgumentException("expected ban list");
            long revision = 0;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) throw new IllegalArgumentException("expected ban entry");
                var row = new LinkedHashMap<String, Object>();
                raw.forEach((key, value) -> row.put((String) key, value));
                UUID id = UUID.fromString(string(row, "uuid"));
                String name = string(row, "name"), source = string(row, "source");
                long created = date(string(row, "created"));
                String expiry = string(row, "expires");
                Long expires = expiry.equals("forever") ? null : date(expiry);
                Object reason = row.get("reason");
                if (reason != null && !(reason instanceof String)) throw new IllegalArgumentException("invalid ban reason");
                var ban = new CalciteV1Moderation.Ban(name, source, created, expires, (String) reason, ++revision);
                if (rows.putIfAbsent(id, row) != null) throw new IllegalArgumentException("duplicate ban UUID");
                bans.put(id, ban);
            }
        } catch (IllegalArgumentException invalid) { throw new IOException("invalid banned-players.json", invalid); }
    }

    public static BannedPlayersFile open(Path path) throws IOException { return new BannedPlayersFile(path); }
    public Map<UUID, CalciteV1Moderation.Ban> snapshot() { check(); return Map.copyOf(bans); }

    /** Publish only after the caller has revalidated the host's change. */
    @Override public void publish(UUID id, CalciteV1Moderation.Ban before, CalciteV1Moderation.Ban after) throws IOException {
        check();
        if (!java.util.Arrays.equals(previous, read())) throw new IOException("ban file changed outside its owner");
        if (before != null && !before.equals(bans.get(id))) throw new IOException("ban file revision differs");
        var updated = new LinkedHashMap<>(rows);
        if (after == null) updated.remove(id);
        else {
            var row = new LinkedHashMap<String, Object>();
            row.put("uuid", id.toString()); row.put("name", after.name());
            row.put("created", format(after.created())); row.put("source", after.source());
            row.put("expires", after.expires() == null ? "forever" : format(after.expires()));
            row.put("reason", after.reason());
            if (after.expires() != null) row.put("calcite:allow_login_on_expiry", true);
            updated.put(id, row);
        }
        var out = new StringBuilder("[");
        boolean comma = false;
        for (var row : updated.values()) {
            if (comma) out.append(',');
            comma = true; json(out, row);
        }
        byte[] bytes = out.append(']').toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("ban file exceeds size limit");
        Path temp = Files.createTempFile(path.getParent(), ".bans-", ".tmp");
        try {
            Files.write(temp, bytes);
            try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException uncertain) { fenced = true; throw uncertain; }
        } finally { Files.deleteIfExists(temp); }
        previous = bytes; rows.clear(); rows.putAll(updated);
        if (after == null) bans.remove(id); else bans.put(id, after);
    }

    private byte[] read() throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_BYTES)
            throw new IOException("invalid ban file");
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("ban file exceeds size limit");
            return bytes;
        }
    }

    private static String string(Map<String, Object> row, String key) {
        if (row.get(key) instanceof String text) return text;
        throw new IllegalArgumentException("missing ban field " + key);
    }
    private static long date(String text) {
        try { return OffsetDateTime.parse(text, DATE).toInstant().toEpochMilli(); }
        catch (DateTimeParseException e) { throw new IllegalArgumentException("invalid ban date", e); }
    }
    private static String format(long time) { return DATE.format(OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(time), ZoneOffset.UTC)); }

    private static void json(StringBuilder out, Object value) {
        if (value == null || value instanceof Boolean) { out.append(value); return; }
        if (value instanceof JsonReader.NumberToken number) { out.append(number.text()); return; }
        if (value instanceof String text) {
            out.append('"');
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '"' || c == '\\') out.append('\\').append(c);
                else if (c < 32 || Character.isSurrogate(c)) {
                    out.append("\\u");
                    for (int shift = 12; shift >= 0; shift -= 4) out.append("0123456789abcdef".charAt((c >> shift) & 15));
                } else out.append(c);
            }
            out.append('"'); return;
        }
        if (value instanceof Map<?, ?> map) {
            out.append('{'); boolean comma = false;
            for (var entry : map.entrySet()) {
                if (comma) out.append(','); comma = true;
                json(out, entry.getKey()); out.append(':'); json(out, entry.getValue());
            }
            out.append('}'); return;
        }
        if (value instanceof java.util.List<?> list) {
            out.append('['); boolean comma = false;
            for (var item : list) { if (comma) out.append(','); comma = true; json(out, item); }
            out.append(']'); return;
        }
        throw new IllegalArgumentException("unsupported ban JSON value");
    }

    private void check() { if (closed || fenced) throw new IllegalStateException("ban file owner unavailable"); }
    @Override public void close() { closed = true; }
}

package calcite.oracle;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Host-dependent edges of the detached filefix rig; fixture paths are never opened. */
final class FileFixPlatform {
    private static final Pattern DEVICE = Pattern.compile(
            "(?i:(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[1-9]|LPT[1-9]) *(?:\\..*)?)");

    private FileFixPlatform() {}

    static boolean windows() {
        return File.separatorChar == '\\';
    }

    static void requireSupported() throws IOException {
        if (!windows() && !"Linux".equalsIgnoreCase(System.getProperty("os.name")))
            throw new IllegalArgumentException("virtual filefix supports Linux and Windows only");
        // The modeled swap uses hard links and a same-volume atomic move. Never
        // assume those capabilities just because a Windows host normally uses NTFS.
        if (!windows()) return;
        Path dir = Files.createTempDirectory("calcite-filefix-");
        Path source = dir.resolve("source"), moved = dir.resolve("moved"), link = dir.resolve("link");
        try {
            Files.createFile(source);
            Files.move(source, moved, StandardCopyOption.ATOMIC_MOVE);
            Files.createLink(link, moved);
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(moved);
            Files.deleteIfExists(source);
            Files.delete(dir);
        }
    }

    static void checkWindowsInputs(Map<String, Object> input) {
        var names = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        if (input.get("dirs") instanceof List<?> dirs) {
            if (dirs.size() > 128) throw outside();
            for (Object path : dirs) addPath(names, path);
        }
        if (input.get("files") instanceof List<?> files) {
            if (files.size() > 128) throw outside();
            for (Object f : files) if (f instanceof Map<?, ?> file) addPath(names, file.get("path"));
        }
    }

    static void checkWindowsTree(Map<String, Object> output) {
        var names = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        if (output.get("tree") instanceof List<?> tree)
            for (Object r : tree) if (r instanceof Map<?, ?> row) addPath(names, row.get("path"));
    }

    private static void addPath(Map<String, String> names, Object raw) {
        if (!(raw instanceof String path) || path.length() > 512) throw outside();
        String prefix = "";
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.length() > 255 || part.endsWith(" ") || part.endsWith(".")
                    || !part.chars().allMatch(c -> c >= 32 && c < 127 && "<>:\"\\|?*~".indexOf(c) < 0)
                    || DEVICE.matcher(part).matches()) throw outside();
            prefix = prefix.isEmpty() ? part : prefix + "/" + part;
            String first = names.putIfAbsent(prefix, prefix);
            if (first != null && !first.equals(prefix)) throw outside();
        }
        // These are addressed directly by the rig as well as by directory walk.
        String lower = path.toLowerCase(Locale.ROOT);
        if ((lower.equals("level.dat") || lower.equals("level.dat_old") || lower.equals("session.lock")
                || lower.equals("filefix") || lower.startsWith("filefix/")) && !path.equals(lower)) throw outside();
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the portable Windows fixture namespace");
    }
}

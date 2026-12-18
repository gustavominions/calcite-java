package calcite.world;

// Generated structure rename from pinned Calcite storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Plans the 4773 generated template directory rename without touching stored content. */
public final class GeneratedStructureLayout {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_.-]{1,96}");

    private GeneratedStructureLayout() {}

    /** Returns renamed directories and stored template paths, with parent directories inferred. */
    public static Map<String, String> renames(int from, Set<String> explicitDirs, Set<String> templates) {
        var dirs = new HashSet<String>();
        for (String path : explicitDirs) {
            validate(path, false);
            dirs.add(path);
            parents(dirs, path);
        }
        for (String path : templates) {
            validate(path, true);
            parents(dirs, path);
        }
        for (String path : templates) if (dirs.contains(path)) throw outside();
        if (from >= 4773) return Map.of();

        var roots = new HashMap<String, String>();
        for (String path : dirs) {
            var parts = path.split("/");
            if (parts.length == 3 && parts[2].equals("structures")) {
                String renamed = "generated/" + parts[1] + "/structure";
                if (dirs.contains(renamed)) throw outside();
                roots.put(path, renamed);
            }
        }
        var out = new HashMap<String, String>();
        for (String path : dirs) move(out, roots, path);
        for (String path : templates) move(out, roots, path);
        return Map.copyOf(out);
    }

    private static void move(Map<String, String> out, Map<String, String> roots, String path) {
        for (var root : roots.entrySet()) {
            String name = root.getKey();
            if (path.equals(name) || path.startsWith(name + "/")) {
                out.put(path, root.getValue() + path.substring(name.length()));
                break;
            }
        }
    }

    private static void parents(Set<String> dirs, String path) {
        for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) dirs.add(path.substring(0, i));
    }

    private static void validate(String path, boolean file) {
        var parts = path.split("/", -1);
        if (parts.length > 10 || !parts[0].equals("generated")
                || file && (parts.length < 4 || !parts[parts.length - 1].endsWith(".nbt"))) throw outside();
        for (String part : parts)
            if (!NAME.matcher(part).matches() || part.equals(".") || part.equals("..")) throw outside();
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the successful generated structure directory rename");
    }
}

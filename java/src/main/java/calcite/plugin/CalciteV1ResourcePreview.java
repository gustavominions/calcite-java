package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Metadata-only preview. It does not open a path, archive entry, listing asset or runtime. */
public final class CalciteV1ResourcePreview {
    private static final int NAME_MAX = 200, PART_MAX = 100, MAX_METADATA_ENTRIES = 4096, MAX_MAIN_METADATA = 4096;
    private static final long DESCRIPTION_BYTES = 80_000, TRANSLATIONS_BYTES = 450_000;
    private CalciteV1ResourcePreview() {}

    public enum NameFault { EMPTY, LONG, EMPTY_PART, LONG_PART, CHARACTER, DOT, DEVICE }
    public enum MainFault { EMPTY, OPTION, NOT_RELATIVE, COMPONENT, SUFFIX }
    public enum ClashKind { CASE, FILE_AS_FOLDER, FOLDER_CASE }
    public record Clash(ClashKind kind, String name) {}

    /** An already supplied declaration, not a stat/read or a guarantee the file exists. */
    public record Header(String name, long declaredBytes) {
        public Header { Objects.requireNonNull(name); }
    }

    public record References(Optional<String> main, Optional<String> description, Optional<String> translations) {
        public References {
            Objects.requireNonNull(main);
            Objects.requireNonNull(description);
            Objects.requireNonNull(translations);
        }
    }

    public enum ResourceFault { INVALID_NAME, WRONG_LOCATION_OR_SUFFIX, MISSING_FROM_METADATA, DECLARED_SIZE }
    public record ResourceIssue(String name, ResourceFault fault) {}
    public record HeaderIssue(Header entry, Optional<NameFault> nameFault, boolean invalidDeclaredSize) {}
    public record Report(List<HeaderIssue> headers, boolean aggregateDeclaredSizeExceeded, Optional<Clash> clash,
                         Optional<MainFault> main, Optional<ResourceIssue> description, Optional<ResourceIssue> translations) {
        public Report { headers = List.copyOf(headers); }
    }

    public static Report inspect(List<Header> entries, References refs) {
        Objects.requireNonNull(refs);
        if (entries.size() > MAX_METADATA_ENTRIES) throw new IllegalArgumentException("too many metadata headers");
        entries = List.copyOf(entries);
        var issues = new ArrayList<HeaderIssue>();
        var seenNames = new ArrayList<String>();
        var byExactName = new HashMap<String, Header>();
        boolean allNamesValid = true;
        long total = 0;
        for (Header entry : entries) {
            var nameProblem = nameFault(entry.name());
            if (nameProblem.isPresent()) {
                allNamesValid = false;
            } else {
                seenNames.add(entry.name());
                byExactName.putIfAbsent(entry.name(), entry);
            }
            long ceiling = "plugin.toml".equals(entry.name()) ? LegacyBundle.MANIFEST_MAX : LegacyBundle.ENTRY_MAX;
            long bytes = entry.declaredBytes();
            boolean invalid = bytes < 0 || bytes > ceiling;
            if (bytes >= 0) total = bytes > LegacyBundle.BUNDLE_MAX - total ? LegacyBundle.BUNDLE_MAX + 1 : total + bytes;
            if (nameProblem.isPresent() || invalid) issues.add(new HeaderIssue(entry, nameProblem, invalid));
        }
        return new Report(issues, total > LegacyBundle.BUNDLE_MAX,
                allNamesValid ? clashOfValidated(seenNames) : Optional.empty(),
                refs.main().flatMap(CalciteV1ResourcePreview::mainFault),
                refs.description().flatMap(name -> resource(name, ".md", DESCRIPTION_BYTES, byExactName)),
                refs.translations().flatMap(name -> resource(name, ".json", TRANSLATIONS_BYTES, byExactName)));
    }

    /** Lexical source manifest validation only. This may accept inner backslashes or a dot segment. */
    public static Optional<MainFault> mainFault(String main) {
        if (main.length() > MAX_MAIN_METADATA || main.getBytes(StandardCharsets.UTF_8).length > MAX_MAIN_METADATA)
            throw new IllegalArgumentException("source main preview text bound");
        if (main.isEmpty()) return Optional.of(MainFault.EMPTY);
        if (main.startsWith("-")) return Optional.of(MainFault.OPTION);
        if (main.startsWith("/") || main.startsWith("\\") || main.indexOf(':') >= 0)
            return Optional.of(MainFault.NOT_RELATIVE);
        for (String component : main.replace('\\', '/').split("/", -1))
            if (component.isEmpty() || component.equals("..")) return Optional.of(MainFault.COMPONENT);
        return main.endsWith(".calx") ? Optional.empty() : Optional.of(MainFault.SUFFIX);
    }

    /** Bundle spelling rules are stricter and independent of manifest source main syntax. */
    public static Optional<NameFault> nameFault(String name) {
        if (name.isEmpty()) return Optional.of(NameFault.EMPTY);
        if (name.length() > NAME_MAX || name.getBytes(StandardCharsets.UTF_8).length > NAME_MAX)
            return Optional.of(NameFault.LONG);
        String path = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        for (String part : path.split("/", -1)) {
            if (part.isEmpty()) return Optional.of(NameFault.EMPTY_PART);
            if (part.getBytes(StandardCharsets.UTF_8).length > PART_MAX) return Optional.of(NameFault.LONG_PART);
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                        || c == '.' || c == '_' || c == '-';
                if (!plain) return Optional.of(NameFault.CHARACTER);
            }
            if (part.startsWith(".") || part.endsWith(".")) return Optional.of(NameFault.DOT);
            if (deviceName(part)) return Optional.of(NameFault.DEVICE);
        }
        return Optional.empty();
    }

    private static boolean deviceName(String checkedAsciiPart) {
        int dot = checkedAsciiPart.indexOf('.');
        String base = (dot < 0 ? checkedAsciiPart : checkedAsciiPart.substring(0, dot)).toLowerCase(Locale.ROOT);
        return switch (base) {
            case "con", "prn", "aux", "nul" -> true;
            default -> base.length() == 4 && (base.startsWith("com") || base.startsWith("lpt"))
                    && base.charAt(3) >= '0' && base.charAt(3) <= '9';
        };
    }

    /** Original checks in input order: explicit entries, implicit folders, deferred file-as-folder. */
    public static Optional<Clash> firstClash(List<String> names) {
        if (names.size() > MAX_METADATA_ENTRIES) throw new IllegalArgumentException("too many metadata names");
        names = List.copyOf(names);
        for (String name : names)
            if (nameFault(name).isPresent()) throw new IllegalArgumentException("clash preview requires validated names");
        return clashOfValidated(names);
    }

    private static Optional<Clash> clashOfValidated(List<String> names) {
        var explicit = new HashSet<String>();
        var folders = new HashMap<String, String>();
        for (String name : names) {
            if (!explicit.add(name.toLowerCase(Locale.ROOT))) return Optional.of(new Clash(ClashKind.CASE, name));
            for (int slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                String segment = name.substring(0, slash);
                String previous = folders.putIfAbsent(segment.toLowerCase(Locale.ROOT), segment);
                if (previous != null && !previous.equals(segment))
                    return Optional.of(new Clash(ClashKind.FOLDER_CASE, segment + "/"));
            }
        }
        for (String name : names)
            if (!name.endsWith("/") && folders.containsKey(name.toLowerCase(Locale.ROOT)))
                return Optional.of(new Clash(ClashKind.FILE_AS_FOLDER, name));
        return Optional.empty();
    }

    private static Optional<ResourceIssue> resource(String name, String suffix, long limit, Map<String, Header> entries) {
        if (nameFault(name).isPresent()) return Optional.of(new ResourceIssue(name, ResourceFault.INVALID_NAME));
        if (!name.startsWith("assets/") || !name.endsWith(suffix))
            return Optional.of(new ResourceIssue(name, ResourceFault.WRONG_LOCATION_OR_SUFFIX));
        var entry = entries.get(name);
        if (entry == null) return Optional.of(new ResourceIssue(name, ResourceFault.MISSING_FROM_METADATA));
        if (entry.declaredBytes() < 0 || entry.declaredBytes() > limit)
            return Optional.of(new ResourceIssue(name, ResourceFault.DECLARED_SIZE));
        return Optional.empty();
    }
}

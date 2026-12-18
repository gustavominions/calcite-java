package calcite.world;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The allowed_symlinks.txt policy. Matching is lexical: it does not resolve or follow a path. */
public final class SymlinkAllowList {
    private static final String PARSE_ERROR = "Failed to parse allowed_symlinks.txt, disallowing all symbolic links";
    private static final String COMPILE_ERROR = "Failed to compile file pattern list";
    private static final int POLICY_BYTE_LIMIT = 4 << 20;

    private final List<Rule> rules;
    private final Map<FileSystem, List<PathMatcher>> compiled = new IdentityHashMap<>();

    private record Rule(String type, String expression) {}
    public record Loaded(SymlinkAllowList list, List<String> errors) {}
    public record Match(boolean allowed, List<String> errors) {}

    private SymlinkAllowList(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    /** Null denotes a missing allowlist; absence and malformed input both deny matching. */
    public static Loaded load(byte[] utf8) {
        if (utf8 == null) return new Loaded(new SymlinkAllowList(List.of()), List.of());
        if (utf8.length > POLICY_BYTE_LIMIT) return rejected();
        try {
            return new Loaded(new SymlinkAllowList(parse(decode(utf8))), List.of());
        } catch (IOException | IllegalArgumentException e) {
            return rejected();
        }
    }

    private static String decode(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static Loaded rejected() {
        return new Loaded(new SymlinkAllowList(List.of()), List.of(PARSE_ERROR));
    }

    private static List<Rule> parse(String text) throws IOException {
        var rules = new ArrayList<Rule>();
        try (var in = new BufferedReader(new StringReader(text))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (!line.startsWith("[")) {
                    rules.add(new Rule("prefix", line));
                    continue;
                }
                int end = line.indexOf(']', 1);
                if (end < 0) throw new IllegalArgumentException("unterminated type");
                String type = line.substring(1, end);
                switch (type) {
                    case "prefix", "glob", "regex" -> rules.add(new Rule(type, line.substring(end + 1)));
                    default -> throw new IllegalArgumentException("unsupported type");
                }
            }
        }
        return rules;
    }

    /** Compile lazily. An invalid expression refuses the whole file, not just its own rule. */
    public synchronized Match matches(Path target) {
        Objects.requireNonNull(target, "target");
        FileSystem fs = target.getFileSystem();
        var matchers = compiled.get(fs);
        if (matchers == null) {
            var scratch = new ArrayList<PathMatcher>();
            try {
                for (Rule rule : rules) {
                    scratch.add(switch (rule.type()) {
                        case "prefix" -> path -> path.toString().startsWith(rule.expression());
                        case "glob", "regex" -> fs.getPathMatcher(rule.type() + ":" + rule.expression());
                        default -> throw new IllegalStateException("unknown parsed allowlist matcher");
                    });
                }
            } catch (IllegalArgumentException | UnsupportedOperationException e) {
                compiled.put(fs, List.of());
                return new Match(false, List.of(COMPILE_ERROR));
            }
            matchers = List.copyOf(scratch);
            compiled.put(fs, matchers);
        }
        for (PathMatcher candidate : matchers) {
            if (candidate.matches(target)) return new Match(true, List.of());
        }
        return new Match(false, List.of());
    }
}

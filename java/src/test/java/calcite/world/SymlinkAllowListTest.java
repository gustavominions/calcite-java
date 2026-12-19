package calcite.world;

import java.nio.charset.StandardCharsets;
import java.io.File;
import java.nio.file.Path;
import java.util.List;

public final class SymlinkAllowListTest {
    private SymlinkAllowListTest() {}

    public static void main(String[] args) {
        var absent = SymlinkAllowList.load(null);
        check(absent.errors().isEmpty());
        check(!absent.list().matches(Path.of("arbitrary-target")).allowed());

        var invalidUtf8 = SymlinkAllowList.load(new byte[]{(byte) 0xc3, 0x28});
        check(invalidUtf8.errors().equals(List.of(
            "Failed to parse allowed_symlinks.txt, disallowing all symbolic links")));
        check(!invalidUtf8.list().matches(Path.of("arbitrary-target")).allowed());

        var malformed = load("good-prefix\n[unknown]bad\n");
        check(!malformed.errors().isEmpty());
        check(!malformed.list().matches(Path.of("good-prefix")).allowed());

        // A malformed pattern invalidates the entire policy; a preceding valid match cannot override it.
        var badPattern = load("good-prefix\n[regex](\n");
        check(badPattern.errors().isEmpty());
        var first = badPattern.list().matches(Path.of("good-prefix"));
        check(!first.allowed() && first.errors().equals(List.of("Failed to compile file pattern list")));
        var second = badPattern.list().matches(Path.of("good-prefix"));
        check(!second.allowed() && second.errors().isEmpty());

        var valid = load("# comment\r\n\r\n[prefix]pre\r\n[regex]save-[0-9]+\n[glob]level-*.mca\r");
        check(valid.errors().isEmpty());
        for (String name : List.of("prefix-only", "save-132", "level-valid.mca")) {
            check(valid.list().matches(Path.of(name)).allowed());
        }
        for (String name : List.of("other-prefix", "save-a", "level-not-nbt")) {
            check(!valid.list().matches(Path.of(name)).allowed());
        }
        if (File.separatorChar == '\\') {
            // Windows filesystem matchers fold case for glob/regex, while prefixes remain literal.
            var prefix = load("[prefix]C:\\data");
            check(prefix.list().matches(Path.of("C:\\data\\x")).allowed());
            check(!prefix.list().matches(Path.of("C:\\DATA\\x")).allowed());
            var regex = load("[regex]C:\\\\data\\\\.*");
            check(regex.list().matches(Path.of("C:\\DATA\\x")).allowed());
            var glob = load("[glob]C:/data/**");
            check(glob.list().matches(Path.of("C:\\DATA\\x")).allowed());
        }
        System.out.println("Allowlist policy: exact lexical matching, malformed UTF-8 and invalid-rule fail-closed checks");
    }

    private static SymlinkAllowList.Loaded load(String config) {
        return SymlinkAllowList.load(config.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("allowlist policy mismatch");
    }
}

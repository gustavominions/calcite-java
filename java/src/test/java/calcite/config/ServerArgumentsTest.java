package calcite.config;

import java.util.Arrays;
import java.util.List;

public final class ServerArgumentsTest {
    public static void main(String[] args) {
        // Selected pinned original fixtures in src/test/options{,_split}.calx.
        verify("--nogui", "nogui ");
        verify("nogui", "[nogui] ");
        verify("--initSettings --safeMode", "initSettings safeMode ");
        verify("hello --initSettings", "initSettings [hello] ");
        verify("--initSettings -- --foo", "initSettings [--foo] ");
        verify("-", "[-] ");
        verify("--he", "help ");
        verify("--re", "recreateRegionFiles ");
        verify("-help", "help ");
        verify("--foo", "error joptsimple.UnrecognizedOptionException: foo is not a recognized option");
        verify("-x", "error joptsimple.UnrecognizedOptionException: x is not a recognized option");
        verify("--s", "error joptsimple.UnrecognizedOptionException: s is not a recognized option");
        verify("--world", "error joptsimple.OptionMissingRequiredArgumentException: Option world requires an argument");
        verify("--port=abc", "port port=abc ");
        verify("--world --demo", "world world=--demo ");
        verify("--world= w", "world world= [w] ");
        verify("--port= 25", "port port= [25] ");
        verify("--universe= .", "universe universe= [.] ");
        verify("-dw=", "demo world world== ");
        verify("--demo=yes", "demo ");
        verify("-di", "demo initSettings ");
        verify("-dwfoo", "demo world world=foo ");
        verify("-dw bar", "demo world world=bar ");
        verify("-dx", "error joptsimple.UnrecognizedOptionException: x is not a recognized option");
        verify("-ps", "error joptsimple.UnrecognizedOptionException: p is not a recognized option");

        assert ServerArguments.parse(words("--port +25")).port() == 25;
        assert ServerArguments.parse(words("")).port() == -1;
        assert ServerArguments.parse(words("nogui")).nogui();
        assert ServerArguments.parse(words("--universe=")).universe().isEmpty();
        assert ServerArguments.parse(words("")).universe().equals(".");
        portError("--port 1 --port 2", "MultipleArgumentsForOptionException:");
        portError("--port 1 --port abc", "Cannot parse argument 'abc'");
        portError("--port= 25", "Cannot parse argument ''");

        var split = ServerArguments.split(words("--replay r.log --safeMode -Dminecraft.api.env=staging --entity-controls --rng-ticks 3 --world w"));
        assert split.calcite().equals(words("--replay r.log -Dminecraft.api.env=staging --entity-controls --rng-ticks 3"));
        assert split.vanilla().equals(words("--safeMode --world w"));
        split = ServerArguments.split(words("--profile p.json -- --replay r.log"));
        assert split.calcite().equals(words("--profile p.json"));
        assert split.vanilla().equals(words("-- --replay r.log"));
        assert ServerArguments.split(words("-- -Dx=y")).calcite().isEmpty();
        String[] lines = ServerArguments.help().split("\n", -1);
        assert lines.length == 19;
        assert lines[7].equals("--initSettings         Initializes 'server.properties' and 'eula.txt', then");
    }

    private static List<String> words(String text) { return text.isEmpty() ? List.of() : Arrays.asList(text.split(" ")); }

    private static void portError(String text, String expect) {
        try { ServerArguments.parse(words(text)).port(); throw new AssertionError("accepted " + text); }
        catch (IllegalArgumentException invalid) { assert invalid.getMessage().contains(expect); }
    }

    private static void verify(String text, String expected) {
        String actual;
        try {
            var options = ServerArguments.parse(words(text));
            var shown = new StringBuilder();
            options.given().forEach(s -> shown.append(s).append(' '));
            options.arguments().forEach(v -> shown.append(v.name()).append('=').append(v.text()).append(' '));
            options.positional().forEach(s -> shown.append('[').append(s).append("] "));
            actual = shown.toString();
        } catch (IllegalArgumentException error) { actual = "error " + error.getMessage(); }
        assert actual.equals(expected) : actual + " != " + expected;
    }
}

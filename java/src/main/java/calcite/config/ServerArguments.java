package calcite.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The pinned Calcite argument split and vanilla-compatible parser; does not execute flags. */
public final class ServerArguments {
    private ServerArguments() {}
    private static final Set<String> ARGUMENT = Set.of("universe", "world", "port", "serverId", "pidFile");
    private static final Set<String> FLAGS = Set.of("nogui", "initSettings", "demo", "bonusChest",
            "forceUpgrade", "eraseCache", "recreateRegionFiles", "safeMode", "help", "jfrProfile");
    private static final Set<String> CALCITE_ARGUMENT = Set.of("--check-world", "--pack-plugin", "--replay",
            "--profile", "--tick-times", "--stage-times", "--rng-tape", "--rng-reseed", "--rng-ticks",
            "--entity-trace", "--handoff", "--holder", "--hold", "--program", "--hot-test", "--hot-test-once",
            "--gated", "--after-crash", "--crash-test", "--contain-test", "--gate-socket", "--gate-port");
    private static final Set<String> CALCITE_FLAGS = Set.of("--entity-controls", "--prewarm", "--dev",
            "--live-region-actors", "--deterministic-saves");
    private static final List<String> ALL = java.util.stream.Stream.concat(FLAGS.stream(), ARGUMENT.stream()).toList();

    public record Split(List<String> calcite, List<String> vanilla) {
        public Split { calcite = List.copyOf(calcite); vanilla = List.copyOf(vanilla); }
    }
    public record Value(String name, String text) {}
    public record Options(List<String> given, List<Value> arguments, List<String> positional) {
        public Options {
            given = List.copyOf(given);
            arguments = List.copyOf(arguments);
            positional = List.copyOf(positional);
        }

        public boolean has(String name) { return given.contains(name); }
        public boolean nogui() { return has("nogui") || positional.contains("nogui"); }

        public Optional<String> value(String name) {
            String only = null;
            for (Value arg : arguments) {
                if (!arg.name.equals(name)) continue;
                if (only != null) throw multiple(name);
                only = arg.text;
            }
            return Optional.ofNullable(only);
        }

        public String universe() { return value("universe").orElse("."); }

        public int port() {
            int port = -1, count = 0;
            for (Value arg : arguments) {
                if (!arg.name.equals("port")) continue;
                try {
                    port = Integer.parseInt(arg.text);
                } catch (NumberFormatException invalid) {
                    String cause = "java.lang.NumberFormatException: For input string: \"" + arg.text + "\"";
                    throw new IllegalArgumentException("joptsimple.OptionArgumentConversionException: Cannot parse argument '"
                            + arg.text + "' of option port\nCaused by: joptsimple.internal.ReflectionException: "
                            + cause + "\nCaused by: " + cause);
                }
                count++;
            }
            if (count > 1) throw multiple("port");
            return port;
        }
    }

    public static Split split(List<String> args) {
        var calcite = new ArrayList<String>();
        var vanilla = new ArrayList<String>();
        for (int i = 0; i < args.size(); i++) {
            String word = args.get(i);
            if (word.equals("--")) { vanilla.addAll(args.subList(i, args.size())); break; }
            if (CALCITE_ARGUMENT.contains(word)) {
                if (i + 1 >= args.size()) throw new IllegalArgumentException("Option " + word + " requires an argument");
                calcite.add(word);
                calcite.add(args.get(++i));
            } else if (CALCITE_FLAGS.contains(word) || (word.startsWith("-D") && word.length() > 2)) {
                calcite.add(word);
            } else vanilla.add(word);
        }
        return new Split(calcite, vanilla);
    }

    public static Options parse(List<String> args) {
        var given = new ArrayList<String>();
        var values = new ArrayList<Value>();
        var positional = new ArrayList<String>();
        for (int i = 0; i < args.size(); i++) {
            String word = args.get(i);
            if (word.equals("--")) { positional.addAll(args.subList(i + 1, args.size())); break; }
            if (word.equals("-") || !word.startsWith("-")) { positional.add(word); continue; }

            boolean longName = word.startsWith("--");
            String option = word.substring(longName ? 2 : 1);
            int equals = option.indexOf('=');
            String key = equals < 0 ? option : option.substring(0, equals);
            String name = named(key);
            if (name != null) {
                given.add(name);
                if (ARGUMENT.contains(name)) {
                    String value = equals >= 0 ? option.substring(equals + 1) : next(args, ++i, name);
                    values.add(new Value(name, value));
                }
            } else if (longName) {
                throw unrecognized(key);
            } else {
                int at = 0;
                // Record nothing past an argument-taker: its suffix belongs to the value.
                while (at < option.length()) {
                    int end = at + Character.charCount(option.codePointAt(at));
                    String letter = option.substring(at, end);
                    name = named(letter);
                    if (name == null) throw unrecognized(letter);
                    given.add(name);
                    if (ARGUMENT.contains(name)) {
                        values.add(new Value(name, end < option.length() ? option.substring(end) : next(args, ++i, name)));
                        break;
                    }
                    at = end;
                }
            }
        }
        return new Options(given, values, positional);
    }

    public static String help() {
        try (var in = ServerArguments.class.getResourceAsStream("original-server-help.txt")) {
            if (in == null) throw new IllegalStateException("missing original help fixture");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException io) { throw new UncheckedIOException(io); }
    }

    private static String named(String key) {
        if (ARGUMENT.contains(key) || FLAGS.contains(key)) return key;
        String only = null;
        for (String possible : ALL) if (possible.startsWith(key)) {
            if (only != null) return null;
            only = possible;
        }
        return only;
    }

    private static String next(List<String> args, int i, String name) {
        if (i == args.size()) throw new IllegalArgumentException(
                "joptsimple.OptionMissingRequiredArgumentException: Option " + name + " requires an argument");
        return args.get(i);
    }

    private static IllegalArgumentException unrecognized(String key) {
        return new IllegalArgumentException("joptsimple.UnrecognizedOptionException: " + key + " is not a recognized option");
    }

    private static IllegalArgumentException multiple(String name) {
        return new IllegalArgumentException("joptsimple.MultipleArgumentsForOptionException: Found multiple arguments for option "
                + name + ", but you asked for only one");
    }
}

package calcite.plugin;

import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1CommandBoundsTest {
    private static final CalciteV1Commands.Source CONSOLE = CalciteV1Commands.Source.console();
    private static final CommandTreePacket.Tree ROOT = new CommandTreePacket.Tree(List.of(
            new CommandTreePacket.Node(new CommandTreePacket.Root(), false, false, List.of(), OptionalInt.empty())), 0);

    private static byte[] spec(String parser, Map<String, Tag> bounds) throws Exception {
        var arg = new CompoundTag(Map.of("name", new StringTag("n"), "parser", new StringTag(parser),
                "props", new CompoundTag(bounds)));
        return NbtCodec.writeNetwork(new CompoundTag(Map.of("scope", new StringTag("global"),
                "path", new ListTag(8, List.of(new StringTag("test"))), "args", new ListTag(10, List.of(arg)))));
    }

    private static CalciteV1Commands register(String parser, Map<String, Tag> bounds, int expected) throws Exception {
        var commands = new CalciteV1Commands(new CalciteV1PermissionService(handle -> null, null));
        var load = new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, 1, 0), -1, -1);
        try (var loan = commands.begin(load, "fixture")) {
            int status = loan.register(spec(parser, bounds)).status();
            if (status != expected) throw new AssertionError(parser + " " + bounds + ": " + status);
            loan.finish(status == 0);
        }
        return commands;
    }

    private static void wire(CalciteV1Commands commands, String expected) throws Exception {
        var tree = commands.merge(ROOT, CONSOLE);
        var decoded = CommandTreePacket.read(CommandTreePacket.write(tree));
        var arg = decoded.nodes().stream().map(CommandTreePacket.Node::kind)
                .filter(CommandTreePacket.Argument.class::isInstance).map(CommandTreePacket.Argument.class::cast)
                .findFirst().orElseThrow();
        if (!HexFormat.of().formatHex(arg.properties()).equals(expected)) throw new AssertionError("command tree properties");
    }

    public static void main(String[] args) throws Exception {
        register("integer", Map.of("min", new DoubleTag(1.5)), -14);
        register("long", Map.of("min", new FloatTag(1f)), -14);
        register("integer", Map.of("min", new LongTag(3_000_000_000L)), -14);
        register("long", Map.of("min", new LongTag(9007199254740993L), "max", new LongTag(9007199254740992L)), -14);
        register("double", Map.of("min", new DoubleTag(Double.NaN)), -14);
        register("float", Map.of("max", new DoubleTag(1e40)), -14);
        wire(register("integer", Map.of("min", new LongTag(5), "max", new LongTag(10)), 0), "03000000050000000a");
        var exact = register("long", Map.of("min", new LongTag(9007199254740993L), "max", new LongTag(9007199254740995L)), 0);
        wire(exact, "0300200000000000010020000000000003");
        if (exact.resolve("test 9007199254740992", CONSOLE, Set.of()).isPresent()
                || exact.resolve("test 9007199254740993", CONSOLE, Set.of()).isEmpty()) throw new AssertionError("exact lower bound");
        var full = register("long", Map.of("min", new LongTag(Long.MIN_VALUE), "max", new LongTag(Long.MAX_VALUE)), 0);
        wire(full, "0380000000000000007fffffffffffffff");
        if (full.resolve("test 9223372036854775807", CONSOLE, Set.of()).isEmpty()) throw new AssertionError("long upper bound");
        System.out.println("CalciteV1CommandBoundsTest: ok");
    }
}

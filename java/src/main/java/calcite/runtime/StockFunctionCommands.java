package calcite.runtime;

import calcite.pack.ServerFunctions;
import calcite.world.CommandSnbtPrefix;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Execute pack functions through the same owner-thread command dispatcher as player commands. */
public final class StockFunctionCommands {
    @FunctionalInterface public interface Dispatcher {
        Optional<List<byte[]>> run(String command, int permission) throws IOException;
    }
    private int depth;
    private int remaining;

    public Optional<List<byte[]>> execute(String command, int permission, boolean feedback,
            Optional<ServerFunctions> catalog, Dispatcher dispatcher) throws IOException {
        if (!command.startsWith("function ") || permission < 2 || catalog.isEmpty()) return Optional.empty();
        String rest = command.substring(9).stripLeading();
        int space = rest.indexOf(' ');
        String name = space < 0 ? rest : rest.substring(0, space);
        String tail = space < 0 ? "" : rest.substring(space + 1).strip();
        Optional<CompoundTag> arguments = Optional.empty();
        if (!tail.isEmpty()) {
            var parsed = CommandSnbtPrefix.read(tail, 0);
            if (parsed.isEmpty() || parsed.get().translation() != null
                    || parsed.get().end() != tail.length() || !(parsed.get().value() instanceof CompoundTag compound))
                return Optional.empty();
            arguments = Optional.of(compound);
        }
        var resolved = catalog.orElseThrow().resolve(name);
        if (resolved.isEmpty()) return reply(feedback, true, name.startsWith("#")
                ? "arguments.function.tag.unknown" : "arguments.function.unknown", text(name.startsWith("#") ? name.substring(1) : name));
        var functions = resolved.orElseThrow();
        if (functions.isEmpty()) return reply(feedback, true, "commands.function.scheduled.no_functions", text(name));
        if (depth >= 64 || depth > 0 && remaining <= 0) return reply(false, true, "commands.function.error");
        if (depth == 0) remaining = 65_536;
        depth++;
        try {
            for (var function : functions) {
                List<String> lines;
                try { lines = function.instantiate(arguments); }
                catch (IllegalArgumentException invalid) {
                    return reply(feedback, true, "commands.function.error.missing_arguments", text(function.id()));
                }
                for (String line : lines) {
                    if (remaining-- <= 0) break;
                    if (line.equals("return") || line.startsWith("return ")) {
                        if (line.startsWith("return run ") && line.length() > 11)
                            dispatcher.run(line.substring(11), Math.min(permission, 2));
                        break;
                    }
                    // Function output is silent; mutations still use the normal command owners.
                    dispatcher.run(line, Math.min(permission, 2));
                }
            }
        } finally {
            depth--;
        }
        return functions.size() == 1
                ? reply(feedback, false, "commands.function.scheduled.single", text(functions.getFirst().id()))
                : reply(feedback, false, "commands.function.scheduled.multiple", number(functions.size()));
    }
}

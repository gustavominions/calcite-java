package calcite.pack;

import calcite.pack.PackResourceStacks.Id;
import calcite.registry.RegistryTags;
import calcite.runtime.StockFunctionCommands;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.SavedScheduledFunctions;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ServerFunctionsTest {
    public static void main(String[] args) throws Exception {
        var tag = new Id("test", "group");
        var tags = RegistryTags.merge(List.of(new RegistryTags.Fragment(tag, new RegistryTags.Declaration(List.of(
                new RegistryTags.Entry(new Id("test", "first"), false, true),
                new RegistryTags.Entry(new Id("test", "missing"), false, false),
                new RegistryTags.Entry(new Id("test", "macro"), false, true)), false))));
        var catalog = ServerFunctions.read(Map.of(
                "test:first", bytes("# comment\r\nsay hello \\\r\nworld\n"),
                "test:macro", bytes("$say $(who) $(n)\n"),
                "test:bad", bytes("/say invalid\n"),
                "test:loop", bytes("function test:loop\n")), tags);
        var group = catalog.resolve("#test:group").orElseThrow();
        assert group.size() == 2;
        assert group.getFirst().instantiate(Optional.empty()).equals(List.of("say hello world"));
        assert group.getLast().instantiate(Optional.of(new CompoundTag(Map.of(
                "who", new StringTag("Alex"), "n", new IntTag(3))))).equals(List.of("say Alex 3"));
        assert catalog.resolve("test:bad").isEmpty();
        try {
            group.getLast().instantiate(Optional.empty());
            throw new AssertionError("macro accepted missing arguments");
        } catch (IllegalArgumentException expected) {}
        var commands = new StockFunctionCommands();
        var seen = new ArrayList<String>();
        commands.execute("function test:first", 4, false, Optional.of(catalog), (line, level) -> {
            assert level == 2;
            seen.add(line);
            return Optional.of(List.of());
        }).orElseThrow();
        assert seen.equals(List.of("say hello world"));
        seen.clear();
        commands.execute("function test:macro with storage test:args nested", 2, false, Optional.of(catalog),
                (line, level) -> { seen.add(line); return Optional.of(List.of()); },
                (target, path) -> {
                    assert target.equals("storage test:args") && path.equals("nested");
                    return Optional.of(new CompoundTag(Map.of("who", new StringTag("Steve"), "n", new IntTag(7))));
                }).orElseThrow();
        assert seen.equals(List.of("say Steve 7"));
        var queue=SavedScheduledFunctions.load(Optional.empty());
        commands.schedule("schedule function test:first 2t",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        commands.schedule("schedule function test:first 3t append",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        var restored=SavedScheduledFunctions.load(Optional.of(queue.packed()));
        var due=new ArrayList<SavedScheduledFunctions.Callback>();
        restored.runDue(102,due::add);
        assert due.size()==1 && due.getFirst().id().equals("test:first");
        commands.schedule("schedule clear test:first",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        assert queue.ids().isEmpty();
        seen.clear();
        commands.scheduled(new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION_TAG,"test:group"),
                catalog,(line,level)->{seen.add(line);return Optional.of(List.of());});
        assert seen.equals(List.of("say hello world")); // a macro needs arguments
        assert commands.execute("function test:first", 1, false, Optional.of(catalog),
                (line, level) -> { throw new AssertionError(); }).isEmpty();
        class Recursion {
            int calls;
            Optional<List<byte[]>> run(String line, int level) throws java.io.IOException {
                calls++;
                return commands.execute(line, level, false, Optional.of(catalog), this::run);
            }
        }
        var recursive = new Recursion();
        recursive.run("function test:loop", 2);
        assert recursive.calls <= 65;
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}

package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class StockClockAliasSaveTest {
    private static final String OVERWORLD = "minecraft:overworld", END = "minecraft:the_end", DEEP = "fixture:deep";
    private static final StringTag MARKER = new StringTag("save fixture");

    public static void main(String[] args) throws Exception {
        var world = Files.createTempDirectory("calcite-stock-clock-alias");
        try {
            SavedWorldStartTest.setUp(world);
            var clocks = world.resolve("data/minecraft/world_clocks.dat");
            var border = world.resolve("dimensions/fixture/deep/data/minecraft/world_border.dat");
            var shared = compound(Map.of("overworld", state(6000, true), ":the_end", state(120, false)));
            var override = compound(Map.of(":overworld", state(2000, true), "the_end", state(40, true)));
            var borderState = compound(Map.of("center_x", new DoubleTag(40), "center_z", new DoubleTag(-12),
                    "damage_per_block", new DoubleTag(.2), "safe_zone", new DoubleTag(5),
                    "warning_blocks", new IntTag(8), "warning_time", new IntTag(300), "size", new DoubleTag(3000),
                    "lerp_time", new LongTag(0), "lerp_target", new DoubleTag(0),
                    "calcite:world_settings", compound(Map.of("clocks", override, "unrelated", MARKER))));
            write(clocks, shared);
            Files.createDirectories(border.getParent());
            write(border, borderState);

            try (var start = SavedWorldStart.open(world)) {
                var save = start.prepareStockClockSave();
                var bank = save.start().clocks();
                require(bank.global().clocks().getFirst().totalTicks() == 6000);
                require(bank.effective(DEEP).clocks().getLast().totalTicks() == 40);
                save.flush(12346, bank.tick(true, true), 20001);
            }
            try (var reopened = SavedWorldStart.open(world)) {
                var bank = reopened.stockClockStart().clocks();
                require(reopened.metadata().time() == 12346);
                require(bank.global().clocks().getFirst().totalTicks() == 6001);
                require(bank.global().clocks().getLast().totalTicks() == 120);
                require(bank.effective(DEEP).clocks().getFirst().totalTicks() == 2001);
                require(bank.effective(DEEP).clocks().getLast().totalTicks() == 41);
                require(reopened.border(DEEP).x() == 40 && reopened.border(DEEP).warningBlocks() == 8);
            }
            verifyBank(body(clocks), Set.of(OVERWORLD));
            var settings = (CompoundTag)body(border).children().get("calcite:world_settings");
            require(MARKER.equals(settings.children().get("unrelated")));
            verifyBank((CompoundTag)settings.children().get("clocks"), Set.of(OVERWORLD, END));

            var duplicate = new LinkedHashMap<>(shared.children());
            duplicate.put(OVERWORLD, state(6002, true));
            write(clocks, compound(duplicate));
            try (var unexpected = SavedWorldStart.open(world)) {
                throw new AssertionError("duplicate source clock accepted");
            } catch (IOException expected) {
                if (!expected.getMessage().contains("duplicate saved clock")) throw expected;
            }
        } finally {
            try (var files = Files.walk(world)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Stock clock aliases round-trip with the saved border and unknown fields");
    }

    private static CompoundTag state(long ticks, boolean running) {
        if (!running) return compound(Map.of("total_ticks", new LongTag(ticks), "paused", new ByteTag((byte)1)));
        return compound(Map.of("total_ticks", new LongTag(ticks), "extra", MARKER));
    }

    private static CompoundTag compound(Map<String,Tag> fields) { return new CompoundTag(fields); }

    private static void write(Path path, CompoundTag body) throws IOException {
        Files.write(path, NbtCodec.writeNamed(new Named("clock fixture", compound(Map.of(
                "DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION), "data", body, "envelope", MARKER)))));
    }

    private static CompoundTag body(Path path) throws IOException {
        var decoded = WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));
        var fields = ((CompoundTag)decoded.tag()).children();
        require(decoded.name().equals("clock fixture") && MARKER.equals(fields.get("envelope")));
        return (CompoundTag)fields.get("data");
    }

    private static void verifyBank(CompoundTag bank, Set<String> withExtras) {
        require(bank.children().keySet().equals(Set.of(OVERWORLD, END)));
        for (String name : withExtras)
            require(MARKER.equals(((CompoundTag)bank.children().get(name)).children().get("extra")));
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("stock clock round trip diverged");
    }
}

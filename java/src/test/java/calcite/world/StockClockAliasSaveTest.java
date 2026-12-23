package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.PlayJoinPackets;
import calcite.runtime.TicketedStockWorld;
import calcite.runtime.TicketedStockSimulation;
import calcite.plugin.CalciteV1;
import calcite.plugin.CalciteV1HostServices;
import calcite.plugin.CalciteV1WorldPlayerServices;
import calcite.plugin.CalciteV1WorldView;
import java.util.List;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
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
            var shared = compound(Map.of(
                    "overworld",compound(Map.of("total_ticks",new DoubleTag(6000.75),"extra",MARKER)),
                    ":the_end",compound(Map.of("total_ticks",new FloatTag(-120.75f),"paused",new DoubleTag(-.25)))));
            var override = compound(Map.of(":overworld", state(2000, true), "the_end", state(40, true)));
            var borderState = compound(Map.of("center_x", new DoubleTag(40), "center_z", new DoubleTag(-12),
                    "damage_per_block", new DoubleTag(.2), "safe_zone", new DoubleTag(5),
                    "warning_blocks", new IntTag(8), "warning_time", new IntTag(300), "size", new DoubleTag(3000),
                    "lerp_time", new LongTag(0), "lerp_target", new DoubleTag(0),
                    "calcite:world_settings", compound(Map.of("clocks", override, "unrelated", MARKER, "pvp", new DoubleTag(-.25), "spawning", new IntTag(0), "difficulty", new DoubleTag(1.9)))));
            write(clocks, shared);
            Files.createDirectories(border.getParent());
            write(border, borderState);

            try (var start = SavedWorldStart.open(world)) {
                require(start.clocks().getFirst().totalTicks() == 6000);
                require(start.clocks().getLast().totalTicks() == -120);
                require(start.clocks().getLast().rate() == 0f);
                var save = start.prepareStockClockSave();
                var bank = save.start().clocks();
                require(bank.global().clocks().getFirst().totalTicks() == 6000);
                require(bank.effective(DEEP).clocks().getLast().totalTicks() == 40);
                var stepped = bank.tick(true, true);
                require(start.liveBorder(DEEP).pvp(false) && !start.liveBorder(DEEP).spawning(true));
                start.liveBorder(DEEP).setPvp(false);
                start.liveBorder(DEEP).setSpawning(true);
                var normal=new calcite.wire.PlayJoinPackets.DifficultyChange(calcite.wire.PlayJoinPackets.Difficulty.NORMAL,false);
                require(start.liveBorder(DEEP).difficulty(normal).difficulty()==calcite.wire.PlayJoinPackets.Difficulty.EASY);
                start.liveBorder(DEEP).setDifficulty(calcite.wire.PlayJoinPackets.Difficulty.PEACEFUL,false,true);
                save.checkpoint(12346, stepped, 20001, null, null, start.borderSettings());
                var marker = FileTime.fromMillis(946684800000L);
                Files.setLastModifiedTime(clocks, marker);
                Files.setLastModifiedTime(border, marker);
                var globalOnly = new WorldClockBanks(stepped.global().withTime(OVERWORLD, 6100, false), stepped.overrides());
                save.checkpoint(12347, globalOnly, 20002, null);
                if (Files.getLastModifiedTime(clocks).equals(marker))
                    throw new AssertionError("new shared clock snapshot was not published");
                if (!Files.getLastModifiedTime(border).equals(marker))
                    throw new AssertionError("checkpoint rewrote the already saved local clock bank");

                Files.setLastModifiedTime(clocks, marker);
                byte[] priorClock=Files.readAllBytes(clocks);
                var redirtied = new WorldClockBanks(globalOnly.global().withTime(OVERWORLD, 6100, false), globalOnly.overrides());
                save.checkpoint(12347, redirtied, 20003, null);
                // D188 native replace_file skips the physical write when the
                // dirty SavedFiles payload compresses to the exact existing bytes.
                if (!Files.getLastModifiedTime(clocks).equals(marker)||!Arrays.equals(priorClock,Files.readAllBytes(clocks)))
                    throw new AssertionError("redirtied equal clock bank was rewritten");

                Files.setLastModifiedTime(clocks, marker);
                var levelBeforeClose = Files.readAllBytes(world.resolve("level.dat"));
                save.flush(12347, redirtied, 20004);
                if (!Files.getLastModifiedTime(clocks).equals(marker) || !Files.getLastModifiedTime(border).equals(marker))
                    throw new AssertionError("close rewrote an already saved clock bank");
                require(Arrays.equals(levelBeforeClose, Files.readAllBytes(world.resolve("level.dat_old"))));
                require(!Arrays.equals(levelBeforeClose, Files.readAllBytes(world.resolve("level.dat"))));
            }
            try (var reopened = SavedWorldStart.open(world)) {
                var bank = reopened.stockClockStart().clocks();
                require(reopened.metadata().time() == 12347);
                require(bank.global().clocks().getFirst().totalTicks() == 6100);
                require(bank.global().clocks().getLast().totalTicks() == -120);
                require(bank.global().clocks().getLast().paused());
                require(bank.effective(DEEP).clocks().getFirst().totalTicks() == 2001);
                require(bank.effective(DEEP).clocks().getLast().totalTicks() == 41);
                require(!reopened.liveBorder(DEEP).pvp(true) && reopened.liveBorder(DEEP).spawning(false));
                require(reopened.liveBorder(OVERWORLD).pvp(true) && !reopened.liveBorder(OVERWORLD).pvp(false));
                require(reopened.liveBorder(END).spawning(true) && !reopened.liveBorder(END).spawning(false));
                require(reopened.liveBorder(DEEP).settings().difficulty()==calcite.wire.PlayJoinPackets.Difficulty.PEACEFUL);
                require(!reopened.liveBorder(END).hasDifficulty() && reopened.liveBorder(DEEP).drainUpdates().isEmpty());
                stockDifficulty(world,reopened);
                require(reopened.border(DEEP).x() == 40 && reopened.border(DEEP).warningBlocks() == 8);
            }
            var global = body(clocks);
            verifyBank(global, Set.of(OVERWORLD));
            var end = ((CompoundTag)global.children().get(END)).children();
            require(new LongTag(-120).equals(end.get("total_ticks")) && new ByteTag((byte)1).equals(end.get("paused")));
            var settings = (CompoundTag)body(border).children().get("calcite:world_settings");
            require(MARKER.equals(settings.children().get("unrelated")));
            require(new ByteTag((byte)0).equals(settings.children().get("pvp")));
            require(new ByteTag((byte)1).equals(settings.children().get("spawning")));
            require(new IntTag(0).equals(settings.children().get("difficulty")));
            verifyBank((CompoundTag)settings.children().get("clocks"), Set.of(OVERWORLD, END));

            var duplicate = new LinkedHashMap<>(shared.children());
            duplicate.put(OVERWORLD, state(6002, true));
            refuse(world,clocks,compound(duplicate),"duplicate world clock");
            refuse(world,clocks,compound(Map.of("fixture:unknown",state(0,true))),"unsupported or duplicate");
            refuse(world,clocks,compound(Map.of(OVERWORLD,compound(Map.of("total_ticks",new DoubleTag(Double.NaN))))),
                    "invalid world clock total_ticks");
            refuse(world,clocks,compound(Map.of(OVERWORLD,compound(Map.of("total_ticks",new LongTag(0),"rate",new FloatTag(0))))),
                    "invalid world clock partial tick or rate");
        } finally {
            try (var files = Files.walk(world)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Stock clock aliases and numeric fields round-trip with the saved border and unknown fields");
    }

    static TicketedStockWorld.MultiDimension openRealms(Path root,SavedWorldStart save)throws Exception {
        var path=root.resolve("data/minecraft/world_gen_settings.dat");
        var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag();
        var settings=(CompoundTag)doc.children().get("data");
        var specs=List.of(OVERWORLD,DEEP).stream().map(d->new TicketedStockWorld.Spec(d,settings,SavedChunkTicks.stockOwner(),
                pos->{throw new AssertionError("a local rule must not request chunks");},owner->new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError();}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t){throw new AssertionError();}
                },2,2,d.equals(OVERWORLD),1,1,()->false,t->{})).toList();
        return new TicketedStockWorld.MultiDimension(save,specs);
    }

    private static void stockDifficulty(Path root,SavedWorldStart save)throws Exception {
        try(var stock=openRealms(root,save)){
            var deep=stock.difficulty(DEEP).orElseThrow();var home=stock.difficulty(OVERWORLD).orElseThrow();
            require(deep.difficulty()==PlayJoinPackets.Difficulty.PEACEFUL && home.difficulty()==PlayJoinPackets.Difficulty.HARD);
            stock.changeDifficulty(PlayJoinPackets.Difficulty.EASY);
            var updates=stock.drainDimensionDifficulties();
            require(updates.size()==2 && PlayJoinPackets.readDifficulty(updates.get(DEEP).getFirst()).equals(deep)
                    && PlayJoinPackets.readDifficulty(updates.get(OVERWORLD).getFirst()).equals(home));
            require(stock.drainDifficultyUpdate().isEmpty());
            long raw=CalciteV1.Handle.make(3,1,1).raw();
            var view=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(1,raw,DEEP)),Map.of(),null);
            var ctx=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,1),5,1);
            try(var changes=new CalciteV1WorldPlayerServices(stock,null).begin("settings",ctx,view,null,null)){
                require(changes.invoke(195,List.of(new CalciteV1HostServices.Argument("handle:world",raw,new byte[0]),
                        new CalciteV1HostServices.Argument("i32",1,new byte[0]))).status()==0);
                changes.finish(true);
            }
            var packets=stock.drainBorderUpdates();
            require(packets.keySet().equals(Set.of(DEEP)) && packets.get(DEEP).size()==1);
            require(PlayJoinPackets.readDifficulty(packets.get(DEEP).getFirst()).equals(home));
            require(home.locked() && stock.difficulty(DEEP).orElseThrow().equals(home));
        }
    }

    private static void refuse(Path world,Path clocks,CompoundTag data,String message) throws IOException {
        write(clocks,data);
        byte[] before = Files.readAllBytes(clocks);
        byte[] level = Files.readAllBytes(world.resolve("level.dat"));
        try (var unexpected = SavedWorldStart.open(world)) {
            throw new AssertionError("invalid source clock accepted");
        } catch (IOException expected) {
            if (!expected.getMessage().contains(message)) throw expected;
        }
        require(Arrays.equals(before,Files.readAllBytes(clocks)));
        require(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))));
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

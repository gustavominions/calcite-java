package calcite;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedScheduledFunctions;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

/** Run world-pack functions through the real online-server owner with no remote account. */
public final class OnlineFunctionLifecycleTest {
    public static void main(String[] args) throws Exception {
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null||assets.isBlank()) {
            System.out.println("Set CALCITE_TEST_PLAY_ASSETS to the complete local --play assets.");
            System.exit(77);
        }
        Path root=Files.createTempDirectory("calcite-live-functions-");
        Path world=root.resolve("world");
        Path official=Path.of(assets).toAbsolutePath();
        try {
            play(root,world,official,2,"create","--create-flat-seed","7");
            Path pack=world.resolve("datapacks/live_functions");
            put(pack,"pack.mcmeta","""
                    {"pack":{"description":"function lifecycle test","min_format":[129,0],"max_format":[129,0]}}
                    """);
            put(pack,"data/minecraft/tags/function/load.json","{\"values\":[\"test:init\"]}");
            put(pack,"data/minecraft/tags/function/tick.json","{\"values\":[\"test:active\"]}");
            put(pack,"data/test/function/init.mcfunction","""
                    data merge storage test:args {nested:{amount:7}}
                    function test:from_storage with storage test:args nested
                    data get storage nonexistent_namespace:probe
                    schedule function test:late 4t append
                    """);
            put(pack,"data/test/function/from_storage.mcfunction","$gamerule random_tick_speed $(amount)\n");
            put(pack,"data/test/function/active.mcfunction","data merge storage test:args {ticked:1b}\n");
            put(pack,"data/test/function/late.mcfunction","data modify storage test:args result set value \"due\"\n");

            play(root,world,official,2,"start");
            Path gameData=world.resolve("data/minecraft");
            Path storage=world.resolve("data/test/command_storage.dat");
            check(!Files.exists(world.resolve("data/nonexistent_namespace")),"/data get created an empty namespace");
            var snapshot=storage(storage);
            check(snapshot.children().get("ticked").equals(new ByteTag((byte)1)),"#tick did not run");
            check(compound(snapshot.children().get("nested")).children().get("amount").equals(new IntTag(7)),
                    "#load did not store the macro input");
            check(data(gameData.resolve("game_rules.dat")).children().get("minecraft:random_tick_speed").equals(new IntTag(7)),
                    "macro did not consume storage and persist the rule");
            check(!snapshot.children().containsKey("result"),"scheduled callback ran early");
            Path schedule=gameData.resolve("scheduled_events.dat");
            check(savedSchedule(schedule).ids().equals(java.util.Set.of("test:late")),"callback was not checkpointed");

            Files.delete(pack.resolve("data/minecraft/tags/function/load.json"));
            play(root,world,official,5,"restart");
            check(storage(storage).children().get("result").equals(new StringTag("due")),"stored callback did not run after restart");
            check(savedSchedule(schedule).ids().isEmpty(),"due callback remained in the saved queue");
        } finally {
            try(var paths=Files.walk(root)) {
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }

    private static void play(Path scratch,Path world,Path assets,int ticks,String phase,String... extra)throws Exception {
        String launcher=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                .map(path->Path.of(path).toAbsolutePath().toString()).collect(Collectors.joining(File.pathSeparator));
        var argv=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",launcher).toString(),
                "-Xmx640m","-cp",classpath,"calcite.ServerMain","--play","--world",world.toString(),
                "--assets",assets.toString(),"--host","127.0.0.1","--port","0","--players","2","--ticks",Integer.toString(ticks)));
        argv.addAll(List.of(extra));
        Path log=scratch.resolve(phase+".log");
        var child=new ProcessBuilder(argv).directory(scratch.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        if(!child.waitFor(120,TimeUnit.SECONDS)) {
            child.destroyForcibly().waitFor();
            throw new AssertionError("server timed out: "+Files.readString(log));
        }
        String result=Files.readString(log);
        check(child.exitValue()==0&&result.contains("Stopped after "+ticks+" ticks."),phase+": "+result);
        check(!result.contains("Unsupported game-loop function command:"),phase+": "+result);
    }

    private static void put(Path base,String name,String contents)throws Exception {
        Path file=base.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file,contents);
    }

    private static CompoundTag compound(Tag value) {
        if(value instanceof CompoundTag tag)return tag;
        throw new AssertionError("expected compound: "+value);
    }

    private static CompoundTag data(Path file)throws Exception {
        try(var stream=new GZIPInputStream(Files.newInputStream(file))) {
            var root=compound(NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag());
            return compound(root.children().get("data"));
        }
    }

    private static CompoundTag storage(Path path)throws Exception {
        return compound(compound(data(path).children().get("contents")).children().get("args"));
    }

    private static SavedScheduledFunctions savedSchedule(Path path)throws Exception {
        return SavedScheduledFunctions.load(Optional.of(data(path)));
    }

    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}

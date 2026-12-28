package calcite;

import calcite.world.StockWorldInitializer;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

public final class OnlineExactFunctionHoldTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path put(Path root,String key,String text)throws Exception{
        Path p=root.resolve(key);Files.createDirectories(p.getParent());Files.writeString(p,text);return p;
    }
    private static String sha(String s)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
    private static CompoundTag storage(Path file)throws Exception{
        try(var in=new GZIPInputStream(Files.newInputStream(file))){
            var top=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            return (CompoundTag)((CompoundTag)((CompoundTag)top.children().get("data")).children().get("contents")).children().get("holds");
        }
    }
    private static void play(Path tmp,Path world,Path assets,int n,boolean good,String... extra)throws Exception{
        var command=new ArrayList<String>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-ea","-XX:ActiveProcessorCount=2","-XX:-UsePerfData","-Xmx440m",
                "-cp",System.getProperty("java.class.path"),"calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port","0","--players","2","--ticks","4"));
        command.addAll(List.of(extra));var log=tmp.resolve("child-"+n+".log");
        var p=new ProcessBuilder(command).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            check(p.waitFor(90,TimeUnit.SECONDS),"child timed out");
            String report=Files.readString(log);
            check(good?p.exitValue()==0&&report.contains("Stopped after 4 ticks."):
                    p.exitValue()!=0&&report.contains("selected function source does not match the current catalog"),report);
        }finally{if(p.isAlive()){p.destroy();p.waitFor(40,TimeUnit.SECONDS);}}
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        var tmp=Files.createTempDirectory("online-function-hold");var world=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,7);
            var pack=world.resolve("datapacks/test");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"function hold\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/minecraft/tags/function/load.json","{\"values\":[\"test:keeper\",\"test:culprit\"]}");
            put(pack,"data/minecraft/tags/function/tick.json","{\"values\":[\"test:culprit\"]}");
            put(pack,"data/test/function/keeper.mcfunction","data merge storage test:holds {unrelated:1b}\nschedule function test:culprit 1t replace\n");
            String old="data merge storage test:holds {old:1b}\n";
            var source=put(pack,"data/test/function/culprit.mcfunction",old);
            var metadata=world.resolve("calcite-java-function-holds.tsv");
            var storage=world.resolve("data/test/command_storage.dat");
            play(tmp,world,assets,0,false,"--hold-failed-function","test:culprit="+"0".repeat(64));
            check(!Files.exists(metadata),"wrong source never creates hold");
            play(tmp,world,assets,1,true,"--hold-failed-function","test:culprit="+sha(old));
            var persisted=Files.readAllBytes(metadata);
            check(!storage(storage).children().containsKey("old"),"held load/tick/scheduled callback not executed");
            check(storage(storage).children().get("unrelated").equals(new ByteTag((byte)1)),"unrelated function not suppressed");
            check(Files.readString(source).equals(old),"source untouched");
            play(tmp,world,assets,2,true);
            check(!storage(storage).children().containsKey("old"),"same revision cold-held");
            Files.writeString(source,"data merge storage test:holds {replacement:1b}\n");
            play(tmp,world,assets,3,true);
            check(storage(storage).children().get("replacement").equals(new ByteTag((byte)1)),"new same-ID revision not falsely held");
            check(Arrays.equals(persisted,Files.readAllBytes(metadata)),"cold read never rewrites receipt");
            System.out.println("actual local function hold: wrong digest refused, exact hold survives real cold JVM restart, scheduled/load/tick withheld; replacement revision and sibling execute");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}

package calcite;

import calcite.test.StandaloneSkip;
import calcite.world.SavedWorldStart;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import java.io.File;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** CAL-3146 actual server entry: cold creation and reopening even when a cache cannot be made. */
public final class OnlineLocalBootServerTest {
    private static final long PINNED_BYTES=64_187_408L;
    private static final byte[] SENTINEL={3,1,4,1,5,9};
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("--server-boot")){child(Path.of(args[1]),Boolean.parseBoolean(args[2]));return;}
        String configured=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS (pinned recipe and world exports)");return;}
        Path assets=Path.of(configured).toAbsolutePath().normalize(),root=Files.createTempDirectory("local-server-boot");
        try{
            var blocked=root.resolve("cache");Files.write(blocked,SENTINEL);
            run(root,assets,true,"cold");
            var generation=root.resolve("world/data/minecraft/world_gen_settings.dat");
            byte[] original=Files.readAllBytes(generation);
            try(var save=SavedWorldStart.open(root.resolve("world"))){check(save.commandSeed()==42L,"new explicit flat seed lost");}
            run(root,assets,false,"reopen");
            check(Arrays.equals(original,Files.readAllBytes(generation)),"cold reopen changed world-generation settings");
            try(var save=SavedWorldStart.open(root.resolve("world"))){check(save.commandSeed()==42L,"existing flat seed lost");}
            check(Files.isRegularFile(blocked)&&Arrays.equals(SENTINEL,Files.readAllBytes(blocked)),"cache obstruction replaced");
            check(!Files.exists(root.resolve("cache/vanilla-26.4.1.data"))&&!Files.exists(root.resolve("boot.bin")),
                    "unexpected boot archive/cache serialization");
        }finally{try(var entries=Files.walk(root)){for(var entry:entries.sorted(Comparator.reverseOrder()).toList())Files.delete(entry);}}
        System.out.println("CAL-3146 actual standalone: new flat world and cold reopen each acquire the pinned 64,187,408-byte local bundle once with cache blocked, no boot-cache file or sentinel mutation");
    }
    private static void run(Path root,Path assets,boolean create,String label)throws Exception{
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                .split(Pattern.quote(File.pathSeparator))).map(x->Path.of(x).toAbsolutePath().normalize().toString()).toList());
        var log=root.resolve(label+".log");
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                "-XX:-UsePerfData","-Xmx650m","-XX:ActiveProcessorCount=2","-ea","-cp",classpath,
                OnlineLocalBootServerTest.class.getName(),"--server-boot",assets.toString(),Boolean.toString(create))
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            if(!process.waitFor(100,TimeUnit.SECONDS))throw new AssertionError(label+" timed out: "+Files.readString(log));
            String output=Files.readString(log);
            check(process.exitValue()==0&&output.contains("Online server listening")&&output.contains("Stopped after 5 ticks")
                    &&output.contains("one "+PINNED_BYTES+"-byte acquisition"),label+" failed: "+output);
            if(create)check(output.contains("Created world:"),"actual first-create path not executed");
            check(Files.isRegularFile(root.resolve("cache"))&&Arrays.equals(SENTINEL,Files.readAllBytes(root.resolve("cache"))),"cache obstruction changed");
        }finally{if(process.isAlive()){process.destroyForcibly();process.waitFor(10,TimeUnit.SECONDS);}}
        System.out.println(label+": actual five-tick server, one pinned bundle read");
    }
    private static void child(Path assets,boolean create)throws Exception{
        check(Files.isRegularFile(Path.of("cache")),"blocked cache absent");
        Path jar=assets.resolve("server-26.4.1.jar"),output=Path.of(create?"cold.jfr":"reopen.jfr");
        check(Files.size(jar)==PINNED_BYTES,"unexpected bundle size");
        var args=new ArrayList<>(List.of("--play","--world",Path.of("world").toAbsolutePath().toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port","0","--players","2","--ticks","5"));
        if(create)args.addAll(List.of("--create-flat-seed","42"));
        try(var recording=new Recording()){
            recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
            recording.setMaxSize(32L<<20);recording.start();
            int status=ServerMain.run(args.toArray(String[]::new));
            recording.stop();recording.dump(output);
            check(status==0,"actual server entry failed with status "+status);
        }
        Path absolute=jar.toAbsolutePath().normalize(),real=jar.toRealPath();long bytes=0,count=0;
        try(var events=new RecordingFile(output)){
            while(events.hasMoreEvents()){
                var e=events.readEvent();if(!e.getEventType().getName().equals("jdk.FileRead"))continue;
                String name=e.getString("path");if(name==null)continue;
                Path path=Path.of(name).toAbsolutePath().normalize();
                if(path.equals(absolute)||path.equals(real)){
                    long read=e.getLong("bytesRead");bytes+=read;if(read>0)count++;
                }
            }
        }
        check(bytes==PINNED_BYTES&&count>0,"actual standalone bundle reads "+bytes+" expected "+PINNED_BYTES);
        System.out.println("one "+bytes+"-byte acquisition from actual JFR read events ("+count+" nonzero reads)");
    }
}

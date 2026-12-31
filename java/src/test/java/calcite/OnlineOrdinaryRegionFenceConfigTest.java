package calcite;

import calcite.world.StockWorldInitializer;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The ordinary real online startup binds the scoped false-setting policy;
 * no client connection, authentication override, plugin, or replay. */
public final class OnlineOrdinaryRegionFenceConfigTest {
    private static final String NOTICE="sync-chunk-writes=false: journaled inline ordinary terrain (single or grouped), stationary stock item and canonical POI repair region passes use one final sync; other writes remain synchronous";
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(supplied==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(supplied).toAbsolutePath();
        Path tmp=Files.createTempDirectory("online-ordinary-region-sync");
        try{
            Path world=tmp.resolve("world"),rescue=tmp.resolve("rescue");
            StockWorldInitializer.createFlat(world,assets,42);
            Files.writeString(tmp.resolve("server.properties"),"sync-chunk-writes=false\nspawn-monsters=false\n");
            run(tmp,world,rescue,assets,"enabled",true,true);
            Files.writeString(tmp.resolve("server.properties"),"sync-chunk-writes=true\nspawn-monsters=false\n");
            run(tmp,world,rescue,assets,"default",true,false);
            Files.writeString(tmp.resolve("server.properties"),"sync-chunk-writes=false\nspawn-monsters=false\n");
            run(tmp,world,rescue,assets,"no-journal",false,false);
            System.out.println("OnlineOrdinaryRegionFenceConfigTest: actual loopback server startup selects false only with ordinary owned rescue journal, true/unjournaled default unchanged");
        }finally{try(var walk=Files.walk(tmp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static void run(Path root,Path world,Path rescue,Path assets,String phase,boolean journal,boolean selected)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        String classpath=Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                .map(s->Path.of(s).toAbsolutePath().toString()).collect(Collectors.joining(File.pathSeparator));
        var args=new ArrayList<>(List.of(java,"-Xmx600m","-XX:ActiveProcessorCount=2","-cp",classpath,
                "calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port","0","--players","2","--ticks","1"));
        if(journal)args.addAll(List.of("--rescue-journal",rescue.toString(),"--rescue-journal-max-mb","16"));
        Path log=root.resolve(phase+".log");
        var process=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if(!process.waitFor(120,TimeUnit.SECONDS)){process.destroyForcibly().waitFor();throw new AssertionError("actual startup timed out "+phase+": "+Files.readString(log));}
        String text=Files.readString(log);
        if(process.exitValue()!=0||!text.contains("Stopped after 1 ticks.")||text.contains(NOTICE)!=selected)
            throw new AssertionError("ordinary native setting startup differs "+phase+": "+text);
    }
}

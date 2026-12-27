package calcite;

import calcite.test.StandaloneSkip;
import calcite.world.SavedWorldStart;
import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** CAL-3119: exercise the real OnlineServer entry point before and after a
 * refused socket bind. Creation is explicit and the fixture owns a fresh
 * temporary world. No public listener or authentication bypass. */
public final class StockFirstStartBindTest {
    private static void check(boolean value,String detail){
        if(!value)throw new AssertionError(detail);
    }
    private record Result(int status,String log){}
    private static Result start(Path root,Path world,Path assets,int port,boolean create,String label)throws Exception{
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                .split(Pattern.quote(File.pathSeparator))).map(x->Path.of(x).toAbsolutePath().toString()).toList());
        var args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                "-XX:-UsePerfData","-Xmx650m","-XX:ActiveProcessorCount=2","-ea","-cp",classpath,
                "calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port",Integer.toString(port),"--players","2","--ticks","5"));
        if(create)args.addAll(List.of("--create-flat-seed","1234"));
        Path log=root.resolve(label+".log");
        var child=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if(!child.waitFor(100,TimeUnit.SECONDS))throw new AssertionError(label+" did not stop: "+Files.readString(log));
            return new Result(child.exitValue(),Files.readString(log));
        } finally {
            if(child.isAlive()){child.destroyForcibly();child.waitFor(10,TimeUnit.SECONDS);}
        }
    }
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(supplied==null){StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS (pinned recipe and world exports)");return;}
        Path assets=Path.of(supplied).toAbsolutePath();
        var root=Files.createTempDirectory("stock-first-start-bind");
        Path world=root.resolve("world"),settings=world.resolve("data/minecraft/world_gen_settings.dat"),level=world.resolve("level.dat");
        try(var occupied=new ServerSocket()){
            occupied.setReuseAddress(false);
            occupied.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            int port=occupied.getLocalPort();
            Result first=start(root,world,assets,port,true,"first");
            check(first.status()!=0&&first.log().contains("BindException")&&!first.log().contains("Online server listening"),first.log());
            check(Files.isRegularFile(settings)&&Files.isRegularFile(level),"refused first bind lost world data");
            byte[] original=Files.readAllBytes(settings);
            try(var opened=SavedWorldStart.open(world)){check(opened.commandSeed()==1234L,"wrong first seed");}
            Result retry=start(root,world,assets,0,false,"retry");
            check(retry.status()==0&&retry.log().contains("Online server listening")&&retry.log().contains("Stopped after 5 ticks"),retry.log());
            check(Arrays.equals(original,Files.readAllBytes(settings)),"retry changed generation bytes");
            try(var opened=SavedWorldStart.open(world)){check(opened.commandSeed()==1234L,"wrong saved seed");}
            Result occupiedAgain=start(root,world,assets,port,false,"occupied-again");
            check(occupiedAgain.status()!=0&&occupiedAgain.log().contains("BindException"),occupiedAgain.log());
            check(Arrays.equals(original,Files.readAllBytes(settings)),"later failed bind changed generation bytes");
        } finally {
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
        System.out.println("CAL-3119 actual online entry: occupied first bind retains seed1234/settings, clean five-tick reopen and occupied retry preserve identical generation bytes");
    }
}

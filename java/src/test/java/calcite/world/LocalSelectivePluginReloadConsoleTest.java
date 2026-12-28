package calcite.world;

import calcite.wire.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual supervised production console chooses only a configured leaf on the
 * empty verified-roster gate. No guest or new remote command path. */
public final class LocalSelectivePluginReloadConsoleTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void until(Process p,Path log,String text,long n)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(p.isAlive()&&System.nanoTime()<limit){if(Files.exists(log)&&Files.readAllLines(log).stream().filter(s->s.contains(text)).count()>=n)return;Thread.sleep(25);}
        throw new AssertionError("missing "+text+": "+Files.readString(log));
    }
    private static void send(OutputStream console,String text)throws IOException{console.write((text+"\n").getBytes(StandardCharsets.US_ASCII));console.flush();}
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        Path temp=Files.createTempDirectory("local-selective-reload"),world=temp.resolve("world"),log=temp.resolve("server.log");Process owner=null;
        try{
            StockWorldInitializer.createFlat(world,assets,41);
            Path anchor=StockRegistryRefreshTcpTest.companionJar(temp,"anchor"),leaf=StockRegistryRefreshTcpTest.pluginJar(temp,true),zeta=StockRegistryRefreshTcpTest.companionJar(temp,"zeta");
            int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            String jvm=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(p->Path.of(p).toAbsolutePath().normalize().toString()).toList());
            owner=new ProcessBuilder(jvm,"-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-cp",cp,"calcite.ServerMain","--play-supervised",
                    "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),
                    "--trusted-plugin","anchor="+anchor,"--trusted-plugin","fixture="+leaf,"--trusted-plugin","zeta="+zeta)
                    .directory(temp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try(var console=owner.getOutputStream()){
                until(owner,log,"Online server listening on",1);
                until(owner,log,"companion load anchor",1);until(owner,log,"companion load zeta",1);
                send(console,"reload-plugin");until(owner,log,"requires an explicitly configured plugin ID",1);
                send(console,"reload-plugin foreign");until(owner,log,"requires an explicitly configured plugin ID",2);
                send(console,"reload-plugin anchor");until(owner,log,"enabled leaf with unchanged active dependencies",1);
                send(console,"reload-plugin fixture");until(owner,log,"Local plugin reloaded: fixture",1);
                String live=Files.readString(log);check(live.contains("unload 1")&&live.contains("load 2")&&!live.contains("companion unload ")
                        &&live.lines().filter(s->s.contains("companion load ")).count()==2,"unrelated console lifecycle changed: "+live);
                send(console,"stop");check(owner.waitFor(60,TimeUnit.SECONDS)&&owner.exitValue()==0,"holder stop failed: "+Files.readString(log));
                try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>0,"world not durably saved");}
                System.out.println("actual local console: missing/foreign/dependent target refused, configured existing leaf reloaded on empty stock gate, unrelated two lifetimes stayed active, clean cold save");
            }
        }finally{
            if(owner!=null&&owner.isAlive()){owner.destroy();owner.waitFor(45,TimeUnit.SECONDS);}
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

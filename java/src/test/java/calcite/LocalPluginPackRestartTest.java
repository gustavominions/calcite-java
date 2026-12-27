package calcite;

import calcite.wire.LocalPluginPack;
import calcite.world.*;
import calcite.test.StandaloneSkip;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real ServerMain/OnlineServer and existing local holder process successors, all on loopback. */
public final class LocalPluginPackRestartTest {
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void eq(Object actual,Object expected){check(Objects.equals(actual,expected),actual+" != "+expected);}
    private static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));}
    private record Response(String headers,byte[] body){}
    private static Response http(int port,String method,String path)throws IOException {
        try(var socket=new Socket()){
            socket.connect(new InetSocketAddress("127.0.0.1",port),1500);socket.setSoTimeout(5000);
            socket.getOutputStream().write((method+" "+path+" HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] raw=socket.getInputStream().readNBytes(1_048_576);int at=-1;
            for(int i=0;i+3<raw.length;i++)if(raw[i]==13&&raw[i+1]==10&&raw[i+2]==13&&raw[i+3]==10){at=i;break;}
            if(at<0)throw new IOException("missing local pack response");
            return new Response(new String(raw,0,at,StandardCharsets.US_ASCII),Arrays.copyOfRange(raw,at+4,raw.length));
        }
    }
    private static void verify(int port,String hash,byte[] expected)throws IOException {
        var get=http(port,"GET","/"+hash+".zip");
        check(get.headers.startsWith("HTTP/1.1 200"),get.headers);
        check(Arrays.equals(get.body,expected),"wrong immutable pack bytes");
        var head=http(port,"HEAD","/"+hash+".zip");check(head.headers.startsWith("HTTP/1.1 200"),head.headers);eq(head.body.length,0);
        check(head.headers.toLowerCase(Locale.ROOT).contains("content-length: "+expected.length),head.headers);
        check(http(port,"GET","/"+"0".repeat(40)+".zip").headers.startsWith("HTTP/1.1 404"),"unowned hash was published");
    }
    private static int localPort()throws IOException{
        try(var socket=new ServerSocket(0,2,InetAddress.getByName("127.0.0.1"))){return socket.getLocalPort();}
    }
    /** All subprocess classpath elements remain absolute when isolating cwd properties. */
    private static List<String> launch(Path world,Path assets,Path pack,String hash,int port,String mode){
        var command=new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString());
        command.addAll(List.of("-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-cp",
                String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
                        .map(p->Path.of(p).toAbsolutePath().normalize().toString()).toList()),ServerMain.class.getName(),mode,
                "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),
                "--players","2","--ticks","1000","--local-plugin-pack",pack.toString(),"--local-plugin-pack-sha1",hash));
        return command;
    }
    private static String lines(Path file)throws IOException{return Files.exists(file)?Files.readString(file):"";}
    private static long awaitReady(Process parent,Path log,int generations,int port,String hash,byte[] bytes)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
        while(System.nanoTime()<deadline){
            if(!parent.isAlive())throw new AssertionError("holder stopped before ready: "+lines(log));
            if(lines(log).lines().filter(s->s.contains("Online server listening on")).count()>=generations){
                var children=parent.toHandle().children().filter(ProcessHandle::isAlive).toList();
                if(children.size()==1)try{verify(port,hash,bytes);return children.getFirst().pid();}catch(IOException notReady){}
            }
            Thread.sleep(40);
        }
        throw new AssertionError("holder did not serve pack: "+lines(log));
    }
    private static void send(OutputStream out,String command)throws IOException{
        out.write((command+"\n").getBytes(StandardCharsets.US_ASCII));out.flush();
    }
    private static void exercise(Path cwd,Path world,Path assets,Path pack,String hash,byte[] bytes,boolean mutate)throws Exception {
        int port=localPort();Path log=cwd.resolve(mutate?"mutated.log":"restart.log");
        var parent=new ProcessBuilder(launch(world,assets,pack,hash,port,"--play-supervised"))
                .directory(cwd.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try(var input=parent.getOutputStream()){
            long first=awaitReady(parent,log,1,port,hash,bytes);
            if(mutate) {
                // Local test artifact only; unchanged identity is mandatory in the successor.
                Path different=pack.resolveSibling("replacement.zip");
                try(var zip=new java.util.zip.ZipOutputStream(Files.newOutputStream(different,StandardOpenOption.CREATE_NEW))){
                    zip.putNextEntry(new java.util.zip.ZipEntry("pack.mcmeta"));zip.write("{}".getBytes(StandardCharsets.UTF_8));zip.closeEntry();
                    zip.putNextEntry(new java.util.zip.ZipEntry("assets/fixture/changed"));zip.write(7);zip.closeEntry();
                }
                check(!sha(Files.readAllBytes(different)).equals(hash),"fixture replacement hash collided");
                Files.move(different,pack,StandardCopyOption.REPLACE_EXISTING);
                send(input,"restart");
                check(parent.waitFor(45,TimeUnit.SECONDS),"changed-pack successor hung");
                check(parent.exitValue()!=0&&lines(log).contains("local plugin pack SHA-1 differs from pinned identity"),
                        "changed valid pack not refused: "+lines(log));
                eq(lines(log).lines().filter(s->s.contains("Online server listening on")).count(),1L);
            } else {
                var mtime=Files.getLastModifiedTime(pack);send(input,"restart");
                long second=awaitReady(parent,log,2,port,hash,bytes);
                check(first!=second&&!ProcessHandle.of(first).map(ProcessHandle::isAlive).orElse(false),"old child survived");
                send(input,"stop");check(parent.waitFor(45,TimeUnit.SECONDS),"successor hung");eq(parent.exitValue(),0);
                check(!ProcessHandle.of(second).map(ProcessHandle::isAlive).orElse(false),"second child survived");
                eq(Files.getLastModifiedTime(pack),mtime);check(Arrays.equals(Files.readAllBytes(pack),bytes),"pack modified by holder");
            }
            check(!ProcessHandle.of(first).map(ProcessHandle::isAlive).orElse(false),"first child survived");
            try(var reopened=SavedWorldStart.open(world)){check(reopened.metadata().time()>=0,"saved-world reopen");}
        }finally{
            if(parent.isAlive()){parent.destroy();check(parent.waitFor(45,TimeUnit.SECONDS),"fixture holder still alive");}
        }
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(configured).toAbsolutePath(),temp=Files.createTempDirectory("local-pack-restart");
        try{
            Path folder=Files.createDirectory(temp.resolve("folder"));Files.writeString(folder.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"local\"}}");
            Files.createDirectories(folder.resolve("assets/fixture"));Files.write(folder.resolve("assets/fixture/bytes.bin"),new byte[]{1,3,7});
            Path pack=LocalResourcePackBuilder.build(folder,temp.resolve("pack.zip")).archive();
            byte[] bytes=Files.readAllBytes(pack);String hash=sha(bytes);
            eq(LocalPluginPack.ID,UUID.fromString("6eaa18f6-0f93-30a9-bb5a-f3979f07952b"));
            Path world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            exercise(temp,world,assets,pack,hash,bytes,false);
            exercise(temp,world,assets,pack,hash,bytes,true);
            Files.write(pack,bytes,StandardOpenOption.TRUNCATE_EXISTING);
            Files.writeString(temp.resolve("server.properties"),"resource-pack=http://127.0.0.1/another.zip\n");
            int port=localPort();
            Path log=temp.resolve("conflict.log");
            var conflict=new ProcessBuilder(launch(world,assets,pack,hash,port,"--play"))
                    .directory(temp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            check(conflict.waitFor(30,TimeUnit.SECONDS)&&conflict.exitValue()!=0,"configured vanilla URL conflict accepted");
            check(lines(log).contains("local plugin pack conflicts with configured resource-pack")&&!lines(log).contains("Online server listening"),lines(log));
            System.out.println("production local pack: two real clean holder generation PIDs same native SHA-1 URL exact GET/HEAD/404; changed artifact successor refused, vanilla URL conflict refused before bind, physical pack unchanged and locked world reopened");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

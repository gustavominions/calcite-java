package calcite;

import calcite.wire.MinecraftProtocol;
import calcite.world.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;

/** Fully packaged, fixture-stamped project JARs only. Nothing is downloaded,
 * installed or replaced. The same holder switches only to the pinned copy. */
public final class LocalPinnedReleaseRestartTest {
    private static final String COMMIT="0123456789abcdef0123456789abcdef01234567",BASE="2026-12-25T18:00:00Z";
    private static final String NIGHTLY="nightly-2026-12-25",RELEASE="v1.0.0";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String sha(Path file)throws Exception{
        var d=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(file)){byte[] b=new byte[65536];for(int n;(n=in.read(b))>=0;)if(n>0)d.update(b,0,n);}return HexFormat.of().formatHex(d.digest());
    }
    private static void jar(Path path,String tag)throws Exception{
        var manifest=new Manifest();manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION,"1.0");manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS,"calcite.ServerMain");
        Set<String> written=new HashSet<>(List.of("META-INF/MANIFEST.MF","META-INF/calcite-build.txt"));
        try(var out=new JarOutputStream(Files.newOutputStream(path,StandardOpenOption.CREATE_NEW),manifest)){
            out.putNextEntry(new JarEntry("META-INF/calcite-build.txt"));out.write((tag+"\n"+BASE+"\n"+COMMIT+"\n").getBytes(StandardCharsets.US_ASCII));out.closeEntry();
            for(String cp:System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))){
                Path root=Path.of(cp).toAbsolutePath();
                if(!Files.isDirectory(root)||(!Files.exists(root.resolve("calcite/ServerMain.class"))&&!Files.exists(root.resolve("calcite/wire/MinecraftProtocol.class"))
                        &&!Files.exists(root.resolve("calcite/world/terrain-density-26.4.1.json.gz"))))continue;
                try(var paths=Files.walk(root)){for(var file:paths.filter(Files::isRegularFile).sorted().toList()){
                    String name=root.relativize(file).toString().replace(File.separatorChar,'/');
                    if(!written.add(name))continue;out.putNextEntry(new JarEntry(name));Files.copy(file,out);out.closeEntry();
                }}
            }
        }
        check(written.contains("calcite/ServerMain.class")&&written.contains("calcite/world/terrain-density-26.4.1.json.gz"),"actual project package incomplete");
    }
    private static void await(Process owner,Path log,String text,long n)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(owner.isAlive()&&System.nanoTime()<until){if(Files.exists(log)&&Files.readAllLines(log).stream().filter(s->s.contains(text)).count()>=n)return;Thread.sleep(25);}
        throw new AssertionError("missing "+text+": "+Files.readString(log));
    }
    private static void send(OutputStream console,String command)throws IOException{console.write((command+"\n").getBytes(StandardCharsets.US_ASCII));console.flush();}
    private static long child(Process p){return p.children().filter(ProcessHandle::isAlive).findFirst().orElseThrow().pid();}
    private static void stamp(Path world,String expected)throws IOException{
        check(Files.readString(world.resolve("data/calcite/last_build.txt")).equals(expected+"\n"+BASE+"\n"),"wrong actual running package stamp");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        Path tmp=Files.createTempDirectory("local-pinned-release"),world=tmp.resolve("world"),log=tmp.resolve("holder.log");Process holder=null;
        try{
            StockWorldInitializer.createFlat(world,assets,669);
            Path old=tmp.resolve("current.jar"),candidate=tmp.resolve("candidate.jar"),manifest=tmp.resolve("releases.json");
            jar(old,NIGHTLY);jar(candidate,RELEASE);String oldHash=sha(old),pinned=sha(candidate);
            Files.writeString(manifest,"{\"lines\":[],\"latest_version\":\"26.4.1\",\"releases\":[{\"version\":\"1.0.0\",\"minecraft\":\"26.4.1\",\"tag\":\""+RELEASE+"\",\"base\":\""+BASE+"\",\"commit\":\""+COMMIT+"\",\"protocol\":"+MinecraftProtocol.PROTOCOL_VERSION+"}]}");
            Files.writeString(tmp.resolve("calcite.properties"),"update-channel=nightly\n");
            int port;try(var s=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}
            String jvm=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            var launch=List.of(jvm,"-ea","-Xmx380m","-XX:ActiveProcessorCount=2","-jar",old.toString(),"--play-supervised",
                    "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),
                    "--local-release-manifest",manifest.toString(),"--local-release-jar",candidate.toString(),"--local-release-sha256",pinned);
            // Wrong independent pin refuses before any child/world acquisition.
            var badLaunch=new ArrayList<>(launch);badLaunch.set(badLaunch.size()-1,"0".repeat(64));
            Path badLog=tmp.resolve("bad.log");var wrong=new ProcessBuilder(badLaunch).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(badLog.toFile()).start();
            try{
                check(wrong.waitFor(30,TimeUnit.SECONDS)&&wrong.exitValue()==1,"wrong pin accepted");
                check(!Files.readString(badLog).contains("Online server listening on")&&!Files.exists(world.resolve("data/calcite/last_build.txt")),"wrong pin opened a world");
            }finally{if(wrong.isAlive()){wrong.destroy();wrong.waitFor(40,TimeUnit.SECONDS);}}
            // Stop wins even if a valid local update was already queued.
            Files.writeString(tmp.resolve("calcite.properties"),"update-channel=release\n");
            Path stoppedLog=tmp.resolve("stop-pending.log");var stopPending=new ProcessBuilder(launch).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(stoppedLog.toFile()).start();
            try{
                await(stopPending,stoppedLog,"Online server listening on",1);
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
                while(!Files.exists(world.resolve("data/calcite/last_build.txt"))&&System.nanoTime()<limit)Thread.sleep(25);
                stamp(world,NIGHTLY);
                var console=stopPending.getOutputStream();console.write("update local\nstop\n".getBytes(StandardCharsets.US_ASCII));console.flush();
                check(stopPending.waitFor(60,TimeUnit.SECONDS)&&stopPending.exitValue()==0,"stop did not beat queued update: "+Files.readString(stoppedLog));
                check(Files.readAllLines(stoppedLog).stream().filter(line->line.contains("Online server listening on")).count()==1,"stop launched a successor");
                stamp(world,NIGHTLY);
            }finally{if(stopPending.isAlive()){stopPending.destroy();stopPending.waitFor(45,TimeUnit.SECONDS);}}
            Files.writeString(tmp.resolve("calcite.properties"),"update-channel=nightly\n");
            holder=new ProcessBuilder(launch).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try(var console=holder.getOutputStream()){
                await(holder,log,"Online server listening on",1);long oldPid=child(holder),parentPid=holder.pid();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);while(!Files.exists(world.resolve("data/calcite/last_build.txt"))&&System.nanoTime()<deadline)Thread.sleep(50);
                stamp(world,NIGHTLY);
                send(console,"update check");await(holder,log,"status=no_build",1);
                send(console,"update local");await(holder,log,"Pinned local successor refused by current channel",1);
                check(child(holder)==oldPid,"wrong-channel request stopped holder");
                send(console,"update channel release");await(holder,log,"Local release channel saved: release",1);
                send(console,"update check");await(holder,log,"eligible=true",1);
                // The holder owns the frozen exact authorized bytes, so later
                // changes to the external source cannot change what executes.
                Files.write(candidate,new byte[]{1,2,3},StandardOpenOption.TRUNCATE_EXISTING);
                send(console,"update local");await(holder,log,"Online server listening on",2);long second=child(holder);
                check(second!=oldPid&&!ProcessHandle.of(oldPid).map(ProcessHandle::isAlive).orElse(false),"old world owner still running");
                deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
                while(!Files.readString(world.resolve("data/calcite/last_build.txt")).startsWith(RELEASE+"\n")&&System.nanoTime()<deadline)Thread.sleep(50);
                stamp(world,RELEASE);check(holder.pid()==parentPid,"parent PID changed");
                send(console,"update local");await(holder,log,"No explicitly pinned local project successor",1);
                send(console,"restart");await(holder,log,"Online server listening on",3);long third=child(holder);
                check(third!=second&&!ProcessHandle.of(second).map(ProcessHandle::isAlive).orElse(false),"next ordinary restart did not retire prior child");
                stamp(world,RELEASE);
                send(console,"stop");check(holder.waitFor(60,TimeUnit.SECONDS)&&holder.exitValue()==0,"clean stop failed "+Files.readString(log));
                check(!ProcessHandle.of(third).map(ProcessHandle::isAlive).orElse(false),"last process still running");
                check(sha(old).equals(oldHash)&&Arrays.equals(Files.readAllBytes(candidate),new byte[]{1,2,3}),"external source/current artifact touched");
                try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>0,"successor world not durably saved");}
                System.out.println("ok: wrong independent pin/no world, stop beats queued update, wrong channel no stop, same-commit nightly→release, explicit verified private local project successor after actual clean exit, same holder PID, one-shot and recurrent release restart, source/current artifacts unchanged, final cold save");
            }
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(45,TimeUnit.SECONDS);}
            try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

package calcite.world;

import calcite.ServerMain;
import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;

public final class ReleaseChannelLocalOwnerTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void nativeText(){
        String[][] rows={{"","update-channel=release\n"},{"a=1","a=1\nupdate-channel=release\n"},{"a=1\r\n","a=1\r\nupdate-channel=release\r\n"},
            {"# update-channel=auto\nupdate-channel=auto\nb=2\n","# update-channel=auto\nupdate-channel=release\nb=2\n"},{"update-channel = nightly\r\nb=2","update-channel=release\r\nb=2"},
            {"update-channel=auto\nupdate-channel:nightly\n","update-channel=auto\nupdate-channel=release\n"},{"update-channels=x\n","update-channels=x\nupdate-channel=release\n"},
            {"motd=a\\\nupdate-channel=auto\n","motd=a\\\nupdate-channel=auto\nupdate-channel=release\n"},{"a=C:\\x\\\n","a=C:\\x\\\n\nupdate-channel=release\n"},
            {"a=C:\\x\\","a=C:\\x\\\n\nupdate-channel=release\n"},{"a=C:\\x\\\r\n","a=C:\\x\\\r\n\r\nupdate-channel=release\r\n"},
            {"a=1\\\\\n","a=1\\\\\nupdate-channel=release\n"},{"a=1\\\\\\\nupdate-channel=auto\n","a=1\\\\\\\nupdate-channel=auto\nupdate-channel=release\n"},
            {"# a\\\nupdate-channel=auto\n","# a\\\nupdate-channel=release\n"}};
        for(var row:rows)check(row[1].equals(ReleaseChannelOwner.withSetting(row[0],"release")),"native property row "+row[0]);
    }
    private static void physical(Path root)throws Exception{
        Path fresh=root.resolve("fresh.properties");ReleaseChannelOwner.save(fresh,"release");check(Files.readString(fresh).equals("update-channel=release\n"),"new exact property");
        Files.setLastModifiedTime(fresh,FileTime.fromMillis(946684800000L));var mark=Files.getLastModifiedTime(fresh);ReleaseChannelOwner.save(fresh,"release");check(Files.getLastModifiedTime(fresh).equals(mark),"unchanged setting rewritten");
        Path invalid=root.resolve("invalid.properties");byte[] broken={(byte)0xff,0};Files.write(invalid,broken);
        try{ReleaseChannelOwner.save(invalid,"nightly");throw new AssertionError("non UTF-8 changed");}catch(IOException expected){}
        check(Arrays.equals(Files.readAllBytes(invalid),broken),"invalid original changed");
        Path link=root.resolve("link.properties");try{Files.createSymbolicLink(link,fresh);try{ReleaseChannelOwner.save(link,"nightly");throw new AssertionError("symlink edited");}catch(IOException expected){}}
        catch(UnsupportedOperationException|FileSystemException unavailable){}
        check(Files.readString(fresh).equals("update-channel=release\n"),"symlink target changed");
    }
    private static void await(Process process,Path log,java.util.function.Predicate<String> ready)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);while(process.isAlive()&&System.nanoTime()<end){if(Files.exists(log)&&ready.test(Files.readString(log)))return;Thread.sleep(25);}
        throw new AssertionError("holder failed to report: "+Files.readString(log));
    }
    private static void send(Process p,String command)throws IOException{p.getOutputStream().write((command+"\n").getBytes(StandardCharsets.US_ASCII));p.getOutputStream().flush();}
    private static void console(Path root,Path assets)throws Exception{
        Path settings=root.resolve("calcite.properties"),world=root.resolve("world"),log=root.resolve("holder.log");
        String before="# preserve\r\nupdate-channel=auto\r\nupdate-channel:nightly\r\na=1\r\n",after=ReleaseChannelOwner.withSetting(before,"release");Files.writeString(settings,before);
        StockWorldInitializer.createFlat(world,assets,91);
        int port;try(var socket=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=socket.getLocalPort();}
        var command=new ArrayList<String>();command.add(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString());command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(p->Path.of(p).toAbsolutePath().toString()).toList());
        Collections.addAll(command,"-cp",cp,"calcite.ServerMain","--play-supervised","--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port));
        var p=new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            await(p,log,text->text.lines().filter(x->x.contains("Online server listening on")).count()==1);long first=p.children().findFirst().orElseThrow().pid();
            send(p,"update channel stable");send(p,"update channel nightly now");send(p,"update channel");
            await(p,log,text->text.contains("Local release channel: nightly (setting=nightly)"));check(Files.readString(settings).equals(before),"query/invalid command changed settings");
            send(p,"update channel release");await(p,log,text->text.contains("Local release channel saved: release."));check(Files.readString(settings).equals(after),"native last line not persisted exactly");
            send(p,"restart");await(p,log,text->text.lines().filter(x->x.contains("Online server listening on")).count()==2);
            check(p.children().findFirst().orElseThrow().pid()!=first,"successor process missing");send(p,"update channel");await(p,log,text->text.contains("Local release channel: release (setting=release)"));
            send(p,"stop");check(p.waitFor(25,TimeUnit.SECONDS)&&p.exitValue()==0,"clean local holder stop");check(Files.readString(settings).equals(after),"restart mutated settings");
            try(var reopened=SavedWorldStart.open(world)){check(reopened.metadata().time()>0,"cold save");}
        }finally{if(p.isAlive()){p.destroy();p.waitFor(30,TimeUnit.SECONDS);}}
    }
    private static void artifact(Path root)throws Exception{
        String commit="a".repeat(40),tag="v1.0.1";Path jar=root.resolve("candidate.jar"),manifest=root.resolve("releases.json"),sums=root.resolve("SHA256SUMS");
        var jarManifest=new Manifest();jarManifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION,"1.0");jarManifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS,"calcite.ServerMain");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),jarManifest)){
            out.putNextEntry(new JarEntry("META-INF/calcite-build.txt"));out.write((tag+"\n2026-12-20T00:00:00Z\n"+commit+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
            out.putNextEntry(new JarEntry("calcite/ServerMain.class"));try(var in=ServerMain.class.getResourceAsStream("ServerMain.class")){in.transferTo(out);}out.closeEntry();
        }
        byte[] original=Files.readAllBytes(jar);String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
        Files.writeString(manifest,"{\"latest_version\":\""+MinecraftProtocol.VERSION_NAME+"\",\"lines\":[],\"releases\":[{\"tag\":\""+tag+"\",\"minecraft\":\""+MinecraftProtocol.VERSION_NAME+"\",\"commit\":\""+commit+"\",\"protocol\":"+MinecraftProtocol.PROTOCOL_VERSION+",\"base\":\"2026-12-20T00:00:00Z\"}]}");
        Files.writeString(sums,"0".repeat(64)+"  another.jar\n"+sha.toUpperCase(Locale.ROOT)+" *candidate.jar\n");
        String[] argv={"--release-plan",manifest.toString(),"--settings",root.resolve("calcite.properties").toString(),"--artifact",jar.toString(),"--sha256sums",sums.toString()};
        var capture=new ByteArrayOutputStream();var old=System.out;
        try{System.setOut(new PrintStream(capture,true,StandardCharsets.UTF_8));check(ServerMain.run(argv)==0,"actual local artifact plan");}finally{System.setOut(old);}
        var json=(Map<?,?>)JsonReader.parseTree(capture.toString(StandardCharsets.UTF_8));var proof=(Map<?,?>)json.get("artifact");
        check(proof.get("sha256").equals(sha)&&Boolean.FALSE.equals(proof.get("installed"))&&Boolean.FALSE.equals(proof.get("signature_verified")),"bounded local artifact evidence");
        Files.writeString(sums,"0".repeat(64)+" *candidate.jar\n");check(ServerMain.run(argv)==1,"false checksum accepted");check(Arrays.equals(original,Files.readAllBytes(jar)),"local verification mutated jar");
    }
    public static void main(String[] args)throws Exception{
        nativeText();var root=Files.createTempDirectory("local-release-owner");
        try{physical(root);console(root,Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath());artifact(root);System.out.println("ok: 14 native property rows, trusted local console channel survives real holder restart, local stamped SHA-256 artifact verified without executing or installing");}
        finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}

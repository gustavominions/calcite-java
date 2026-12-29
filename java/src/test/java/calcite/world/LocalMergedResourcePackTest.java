package calcite.world;

import calcite.ServerMain;
import calcite.wire.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

public final class LocalMergedResourcePackTest {
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    static void put(Path root,String name,byte[] data)throws IOException{
        var path=root.resolve(name);Files.createDirectories(path.getParent());Files.write(path,data);
    }
    static void put(Path root,String name,String data)throws IOException{put(root,name,data.getBytes(StandardCharsets.US_ASCII));}
    static final String model="assets/demo/items/front.json",lang="assets/demo/lang/en_us.json";
    static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    static LocalMergedResourcePack.Input owner(String name,Path root){return new LocalMergedResourcePack.Input(name,root);}
    static void refuse(List<LocalMergedResourcePack.Input> inputs,Path target,String reason)throws Exception{
        try{LocalMergedResourcePack.build(inputs,target);throw new AssertionError("accepted "+target);}
        catch(IOException invalid){check(invalid.getMessage().contains(reason),invalid.toString());}
        check(Files.notExists(target),"invalid output left behind");
    }
    static void sparse(Path path,long size)throws IOException{
        Files.createDirectories(path.getParent());try(var channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            channel.position(size-1);channel.write(ByteBuffer.wrap(new byte[]{0}));
        }
    }
    record Reply(int status,byte[] bytes){}
    static Reply get(int port,String hash)throws IOException{
        try(var socket=new Socket()){
            socket.connect(new InetSocketAddress("127.0.0.1",port),1000);socket.setSoTimeout(5000);
            socket.getOutputStream().write(("GET /"+hash+".zip HTTP/1.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();byte[] data=socket.getInputStream().readNBytes(1<<20);
            for(int i=0;i+3<data.length;i++)if(data[i]==13&&data[i+1]==10&&data[i+2]==13&&data[i+3]==10)
                return new Reply(Integer.parseInt(new String(data,9,3,StandardCharsets.US_ASCII)),Arrays.copyOfRange(data,i+4,data.length));
            throw new IOException("missing HTTP response");
        }
    }
    static void send(Process parent,String command)throws IOException{
        parent.getOutputStream().write((command+"\n").getBytes(StandardCharsets.US_ASCII));parent.getOutputStream().flush();
    }
    static void served(int port,String hash,byte[] expected)throws IOException{
        var response=get(port,hash);eq(response.status,200);check(Arrays.equals(response.bytes,expected),"exact served native ZIP bytes");
    }
    /** Actual production holder and pinned replacement worker; no plugin code runs. */
    static void live(Path temp,LocalResourcePackBuilder.Built base,LocalResourcePackBuilder.Built next,Path mutatedSource)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(supplied==null){System.out.println("skip: production worker requires pinned stock assets");return;}
        Path assets=Path.of(supplied).toAbsolutePath(),world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,31);
        int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
        String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
                .map(x->Path.of(x).toAbsolutePath().toString()).toList());
        var cache=Files.createDirectory(temp.resolve("private-temp"));
        byte[] old=Files.readAllBytes(base.archive()),expected=Files.readAllBytes(next.archive());
        var command=List.of(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),
                "-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-Djava.io.tmpdir="+cache,"-cp",cp,"calcite.ServerMain","--play-supervised",
                "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),
                "--local-plugin-pack",base.archive().toString(),"--local-plugin-pack-sha1",base.sha1(),
                "--next-local-plugin-pack",next.archive().toString(),"--next-local-plugin-pack-sha1",next.sha1());
        Path log=temp.resolve("worker.log");var parent=new ProcessBuilder(command).directory(temp.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);boolean ready=false;
            while(parent.isAlive()&&System.nanoTime()<deadline){
                try{if(get(port,base.sha1()).status==200){ready=true;break;}}catch(IOException starting){}
                Thread.sleep(30);
            }
            check(ready,"initial local pack not ready: "+Files.readString(log));served(port,base.sha1(),old);eq(get(port,next.sha1()).status,404);
            // Source is only the already-built asset-only tree; the worker must not walk it again.
            Files.writeString(mutatedSource,"changed source");
            send(parent,"refresh-registry");deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            while(parent.isAlive()&&System.nanoTime()<deadline&&!Files.readString(log).contains("Local pack refresh applied."))Thread.sleep(30);
            check(Files.readString(log).contains("Local pack refresh applied."),"worker did not commit: "+Files.readString(log));
            served(port,next.sha1(),expected);eq(get(port,base.sha1()).status,404);
            Files.write(next.archive(),new byte[]{42},StandardOpenOption.TRUNCATE_EXISTING);
            served(port,next.sha1(),expected);
            send(parent,"restart");deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);ready=false;
            while(parent.isAlive()&&System.nanoTime()<deadline){
                if(Files.readString(log).lines().filter(line->line.contains("Online server listening on")).count()==2){
                    try{ready=get(port,next.sha1()).status==200;if(ready)break;}catch(IOException warming){}
                }
                Thread.sleep(30);
            }
            check(ready,"cold successor lost merged ZIP: "+Files.readString(log));served(port,next.sha1(),expected);eq(get(port,base.sha1()).status,404);
            send(parent,"stop");check(parent.waitFor(35,TimeUnit.SECONDS)&&parent.exitValue()==0,Files.readString(log));
            try(var paths=Files.list(cache)){check(paths.noneMatch(path->path.getFileName().toString().startsWith("calcite-pack-")),"worker cache not retired");}
            try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>0,"ordinary world save");}
            System.out.println("green: actual local holder pinned worker publication + cold successor; caller artifact and selected source mutations do not change merged served ZIP");
        }finally{if(parent.isAlive()){parent.destroy();check(parent.waitFor(50,TimeUnit.SECONDS),"holder did not exit");}}
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("merged-assets");
        try{
            Path a=Files.createDirectory(temp.resolve("a")),b=Files.createDirectory(temp.resolve("b")),c=Files.createDirectory(temp.resolve("c"));
            put(a,model,"old-model");put(a,lang,"first");put(a,"assets/demo/textures/a.bin",new byte[]{1,2,3});put(a,"assets/about.md","not for clients");
            put(b,model,"{}");put(b,lang,"second");put(b,"assets/demo/textures/z.bin",new byte[]{0,(byte)255,7,9});put(c,lang,"third");
            put(a,"data/demo/never-read.txt","unrelated tree");
            var inputs=List.of(owner("one",a),owner("two",b),owner("three",c));
            var merged=LocalMergedResourcePack.build(inputs,temp.resolve("merged.zip")).orElseThrow();
            byte[] bytes=Files.readAllBytes(merged.archive().archive());
            if(args.length>0)check(Arrays.equals(bytes,Files.readAllBytes(Path.of(args[0]))),"byte mismatch against native resource_assets.merge");
            // Pinned original Calx fixture verifies the complete stored ZIP, not only its entries.
            eq(sha(bytes),"da4c3dc9c8fac8476a8d663d81c9f03cf03c674a03dd1a10b7686c3ab3a8c544");
            eq(merged.conflicts(),List.of(new LocalMergedResourcePack.Conflict(model,"two","one"),
                    new LocalMergedResourcePack.Conflict(lang,"two","one"),new LocalMergedResourcePack.Conflict(lang,"three","two")));
            eq(merged.modelOwners(),Map.of(model,"two"));
            try(var zip=new ZipFile(merged.archive().archive().toFile())){
                eq(zip.stream().map(java.util.zip.ZipEntry::getName).toList(),List.of("pack.mcmeta",model,lang,"assets/demo/textures/a.bin","assets/demo/textures/z.bin"));
                check(zip.stream().allMatch(entry->entry.getMethod()==0),"not stored");eq(new String(zip.getInputStream(zip.getEntry(lang)).readAllBytes(),StandardCharsets.US_ASCII),"third");
            }
            Path renamed=temp.resolve("renamed.zip");
            eq(ServerMain.run(new String[]{"--pack-resource-assets",renamed.toString(),"first="+a,"middle="+b,"last="+c}),0);
            check(Arrays.equals(bytes,Files.readAllBytes(renamed)),"renaming selected plugin labels changed bytes");
            var reverse=LocalMergedResourcePack.build(inputs.reversed(),temp.resolve("reverse.zip")).orElseThrow();
            check(!reverse.archive().sha1().equals(merged.archive().sha1()),"winner order ignored");
            eq(reverse.modelOwners(),Map.of(model,"one"));
            Path empty=Files.createDirectory(temp.resolve("empty"));put(empty,"assets/about.md","not for clients");
            check(LocalMergedResourcePack.build(List.of(owner("empty",empty)),temp.resolve("empty.zip")).isEmpty(),"empty pack published");
            Path bad=Files.createDirectory(temp.resolve("bad"));put(bad,"plugin.toml","id = \"bad\"");put(bad,model,"not for clients");
            refuse(List.of(owner("bad",bad)),temp.resolve("manifest.zip"),"asset-only");
            Files.delete(bad.resolve("plugin.toml"));put(bad,"assets/Demo/items/front.json","unsafe case");
            refuse(List.of(owner("one",a),owner("bad",bad)),temp.resolve("case.zip"),"case clash");
            Path extra=Files.createDirectory(temp.resolve("extra"));put(extra,"assets/demo/items","file");
            refuse(List.of(owner("one",a),owner("extra",extra)),temp.resolve("file-dir.zip"),"file/folder clash");
            if(Files.getFileStore(temp).supportsFileAttributeView("posix")){
                Path linked=Files.createDirectory(temp.resolve("linked"));Files.createDirectories(linked.resolve("assets/demo"));
                Files.createSymbolicLink(linked.resolve("assets/demo/link"),a.resolve(model));
                refuse(List.of(owner("linked",linked)),temp.resolve("link.zip"),"not a real file");
            }
            Path count=Files.createDirectory(temp.resolve("count")),leaf=Files.createDirectories(count.resolve("assets/demo"));
            for(int i=0;i<16384;i++)Files.createFile(leaf.resolve("f%05d".formatted(i)));
            var full=LocalMergedResourcePack.build(List.of(owner("count",count)),temp.resolve("count.zip")).orElseThrow();
            eq(full.archive().files(),16385);Files.createFile(leaf.resolve("overflow"));
            refuse(List.of(owner("count",count)),temp.resolve("count-over.zip"),"16384 files");
            Path large=Files.createDirectory(temp.resolve("large"));
            sparse(large.resolve("assets/demo/a.bin"),134217729L);refuse(List.of(owner("large",large)),temp.resolve("over-entry.zip"),"exceeds");
            Files.delete(large.resolve("assets/demo/a.bin"));
            sparse(large.resolve("assets/demo/a.bin"),131072000L);sparse(large.resolve("assets/demo/b.bin"),131072000L);
            refuse(List.of(owner("large",large)),temp.resolve("zip-over.zip"),"ZIP exceeds");
            try(var paths=Files.list(temp)){check(paths.noneMatch(path->path.getFileName().toString().startsWith(".calcite-assets-")),"abandoned partial ZIP");}
            live(temp,reverse.archive(),merged.archive(),c.resolve(lang));
            System.out.println("green: byte-exact native merge; ordered conflict/model witnesses, native max 16384/+1, stored client ceiling, fail-closed local staging, deterministic atomic archive");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

package calcite;

import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.management.ManagementFactory;

/** Actual pinned worker receipts and real supervised empty-roster publication. */
public final class LocalPluginPackWorkerTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Reply(int code,String header,byte[] data){}
    private static Reply get(int port,String hash)throws IOException{
        try(var s=new Socket()){s.connect(new InetSocketAddress("127.0.0.1",port),1000);s.setSoTimeout(5000);
            s.getOutputStream().write(("GET /"+hash+".zip HTTP/1.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));s.getOutputStream().flush();byte[] bytes=s.getInputStream().readNBytes(1<<20);
            for(int i=0;i+3<bytes.length;i++)if(bytes[i]==13&&bytes[i+1]==10&&bytes[i+2]==13&&bytes[i+3]==10){String head=new String(bytes,0,i,StandardCharsets.US_ASCII);return new Reply(Integer.parseInt(head.substring(9,12)),head,Arrays.copyOfRange(bytes,i+4,bytes.length));}
            throw new IOException("no pack response");}
    }
    private static LocalResourcePackBuilder.Built artifact(Path dir,String name)throws Exception{
        var folder=Files.createDirectory(dir.resolve(name));Files.writeString(folder.resolve("pack.mcmeta"),"{\"description\":\""+name+"\"}");return LocalResourcePackBuilder.build(folder,dir.resolve(name+".zip"));
    }
    private static void stagedRefusal(Path root)throws Exception{
        var a=artifact(root,"control-old");var b=artifact(root,"control-staged");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),5000,5000,2);
                var pack=LocalPluginPack.open(a.archive(),a.sha1(),listener.boundAddress())){
            pack.bind(listener);var receipt=pack.prepareReplacementAsync(b.archive(),b.sha1()).get(5,TimeUnit.SECONDS);
            check(!pack.retainCommitted(b.sha1(),root.resolve("uncommitted.zip"))&&!Files.exists(root.resolve("uncommitted.zip")),"staging leaked bytes into a cold successor");
            Files.setLastModifiedTime(b.archive(),java.nio.file.attribute.FileTime.fromMillis(Files.getLastModifiedTime(b.archive()).toMillis()+2000));
            try{receipt.commit();throw new AssertionError("changed staged original accepted");}
            catch(IOException expected){check(expected.getMessage().contains("changed"),expected.toString());}
            check(pack.currentOffer().orElseThrow().hash().equals(a.sha1()),"stale worker retired old offer");
            var folder=root.resolve("control-staged");
            try{pack.prepareReplacementAsync(folder,a.sha1(),LocalPluginPack.Source.FOLDER).get(5,TimeUnit.SECONDS);throw new AssertionError("wrong folder digest accepted");}
            catch(ExecutionException expected){check(expected.getCause().getMessage().contains("SHA-1"),expected.toString());}
            check(pack.currentOffer().orElseThrow().hash().equals(a.sha1()),"failed folder build retired old offer");
            var built=pack.prepareReplacementAsync(folder,b.sha1(),LocalPluginPack.Source.FOLDER).get(5,TimeUnit.SECONDS);
            Files.writeString(folder.resolve("pack.mcmeta"),"changed after worker made the exact private ZIP");
            check(built.commit()&&pack.currentOffer().orElseThrow().hash().equals(b.sha1()),"folder worker receipt depends on original mutable source");
            check(pack.prepareRemovalAsync().get(5,TimeUnit.SECONDS).commit(),"generated worker left pending lease");
        }
    }
    public static void main(String[] args)throws Exception{
        boolean remove=Arrays.asList(args).contains("--remove");
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        var tmp=Files.createTempDirectory("local-pack-worker");Process holder=null;
        try{
            stagedRefusal(tmp);
            var old=artifact(tmp,"live-old");var next=artifact(tmp,"live-new");byte[] oldBytes=Files.readAllBytes(old.archive()),nextBytes=Files.readAllBytes(next.archive());
            Path entries=tmp.resolve("live-new.nbt");Files.write(entries,NbtCodec.writeNetwork(new NbtCodec.CompoundTag(Map.of("pack.mcmeta",new NbtCodec.ByteArrayTag(Files.readAllBytes(tmp.resolve("live-new/pack.mcmeta")))))));
            var world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,31);var cache=Files.createDirectory(tmp.resolve("private-temp"));
            int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            var command=new ArrayList<String>();command.add(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString());
            command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());command.add("-Djava.io.tmpdir="+cache);
            String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(x->Path.of(x).toAbsolutePath().toString()).toList());
            Collections.addAll(command,"-cp",cp,"calcite.ServerMain","--play-supervised","--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),
                    "--local-plugin-pack",old.archive().toString(),"--local-plugin-pack-sha1",old.sha1());
            if(remove)command.add("--remove-local-plugin-pack");
            else Collections.addAll(command,"--next-local-plugin-pack-entries",entries.toString(),"--next-local-plugin-pack-sha1",next.sha1());
            Path log=tmp.resolve("server.log");holder=new ProcessBuilder(command).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);boolean before=false;
            while(holder.isAlive()&&System.nanoTime()<deadline){try{var got=get(port,old.sha1());if(got.code==200){check(Arrays.equals(got.data,oldBytes),"wrong initial immutable copy");before=true;break;}}catch(IOException startup){}Thread.sleep(25);}
            check(before,"initial pack not served "+Files.readString(log));check(get(port,next.sha1()).code==404,"worker candidate visible before owner cut");
            holder.getOutputStream().write("refresh-registry\n".getBytes(StandardCharsets.US_ASCII));holder.getOutputStream().flush();
            // Leave no pending HTTP probes during the exact empty-roster cut.
            deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while(holder.isAlive()&&System.nanoTime()<deadline&&!Files.readString(log).contains("Local pack refresh applied."))Thread.sleep(25);
            check(Files.readString(log).contains("Local pack refresh applied."),"asynchronous empty-roster publication never committed "+Files.readString(log));
            var published=get(port,next.sha1());check(remove?published.code==404:published.code==200&&Arrays.equals(published.data,nextBytes),"wrong published copy");
            check(get(port,old.sha1()).code==404,"old copy still publicly reachable");
            // The native worker owns a complete local copy, not the caller's mutable source.
            Files.write(entries,new byte[]{9,8,7},StandardOpenOption.APPEND);
            var got=get(port,next.sha1());check(remove?got.code==404:got.code==200&&Arrays.equals(got.data,nextBytes)&&got.header.contains("plugin-assets.zip"),"active pack depends on changed original source");
            Files.write(old.archive(),new byte[]{42},StandardOpenOption.TRUNCATE_EXISTING);
            for(int generation=2;generation<=3;generation++){
                long previous=holder.children().filter(ProcessHandle::isAlive).findFirst().orElseThrow().pid();
                holder.getOutputStream().write("restart\n".getBytes(StandardCharsets.US_ASCII));holder.getOutputStream().flush();
                deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);boolean ready=false;
                while(holder.isAlive()&&System.nanoTime()<deadline){
                    if(Files.readString(log).lines().filter(line->line.contains("Online server listening on")).count()>=generation
                            &&!ProcessHandle.of(previous).map(ProcessHandle::isAlive).orElse(false)){
                        var kids=holder.children().filter(ProcessHandle::isAlive).toList();
                        if(kids.size()==1&&kids.getFirst().pid()!=previous){
                            try{var after=get(port,next.sha1());ready=(remove?after.code==404:after.code==200&&Arrays.equals(after.data,nextBytes))
                                    &&get(port,old.sha1()).code==404;if(ready)break;}catch(IOException starting){}
                        }
                    }
                    Thread.sleep(30);
                }
                check(ready,"clean successor lost committed "+(remove?"removal":"replacement")+" at generation "+generation+": "+Files.readString(log));
                holder.getOutputStream().write("refresh-registry\n".getBytes(StandardCharsets.US_ASCII));holder.getOutputStream().flush();
                deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(holder.isAlive()&&System.nanoTime()<deadline&&Files.readString(log).lines().filter(line->line.contains("Local stock registry refresh is unavailable")).count()<generation-1)Thread.sleep(25);
                check(Files.readString(log).lines().filter(line->line.contains("Local stock registry refresh is unavailable")).count()==generation-1,
                        "consumed asset input or a broader registry command was re-enabled");
            }
            holder.getOutputStream().write("stop\n".getBytes(StandardCharsets.US_ASCII));holder.getOutputStream().flush();
            check(holder.waitFor(25,TimeUnit.SECONDS)&&holder.exitValue()==0,"worker owner did not stop cleanly "+Files.readString(log));
            try(var files=Files.list(cache)){check(files.noneMatch(p->p.getFileName().toString().startsWith("calcite-pack-owner-")||p.getFileName().toString().startsWith("calcite-pack-build-")||p.getFileName().toString().startsWith("calcite-pack-carry-")||p.getFileName().toString().startsWith("calcite-local-holder-")),"private worker copy survived owner shutdown");}
            try(var reopened=SavedWorldStart.open(world)){check(reopened.metadata().time()>0,"ordinary cold world save");}
            System.out.println("ok: real local pinned ZIP/folder/entries worker, stale original/wrong digest refused, supervised entries empty-roster commit, source mutation cannot change copy, two clean cold restarts with exact active/retired HTTP bytes after source mutation, and private cache cleaned");
        }finally{if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(40,TimeUnit.SECONDS);}try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

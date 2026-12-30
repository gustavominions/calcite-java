package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Native replace_file writable/no-op/anew on real fixed local host files. */
public final class PluginRecordReplaceTest {
    public static final class Writer implements CalcitePlugin{
        public void onLoad(PluginContext c){
            c.subscribe("write",PluginContext.Priority.NORMAL,x->x.write(PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"small"),x.currentEvent().fields().get("value")));
            c.subscribe("big",PluginContext.Priority.NORMAL,x->{
                byte[] body=new byte[1_048_576];Arrays.fill(body,x.currentEvent().fields().get("value")[0]);
                for(int i=0;i<8;i++)x.write(PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"big"+i),body);
            });
        }
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static BasicFileAttributes attrs(Path p)throws IOException{return Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
    private static Object attrsDirectory(Path p)throws IOException{return attrs(p).fileKey();}
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){return Objects.equals(a.fileKey(),b.fileKey())&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime());}
    private static byte[] small(int phase)throws IOException{
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){
            out.writeInt(0x434a5031);out.writeInt(1);out.writeByte(0);out.writeUTF("");out.writeUTF("small");out.writeInt(1);out.writeByte(phase);
        }return bytes.toByteArray();
    }
    private static Path jar(Path root)throws IOException{
        var target=root.resolve("replace.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id","replace");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Capabilities","events,persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            String key=Writer.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(key));
            try(var in=Writer.class.getClassLoader().getResourceAsStream(key)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((Writer.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return target;
    }
    private static PluginHost host(Path data,Path artifact)throws IOException{
        var host=new PluginHost(data,Set.of("replace"),s->{},Duration.ofSeconds(5),10,Duration.ofSeconds(60));
        check(host.loadTrusted(artifact).enabled(),"trusted actual owner");return host;
    }
    private static void edit(PluginHost host,String event,int phase){
        host.dispatch(new PluginEvent(event,PluginEvent.Scope.GLOBAL,false,Map.of("value",new byte[]{(byte)phase}),Set.of()));
    }
    private static int[] trace(Path capture,Path folder,PluginHost host)throws IOException{
        try(var jfr=new Recording()){
            jfr.enable("jdk.FileWrite").withThreshold(Duration.ZERO);jfr.enable("jdk.FileForce").withThreshold(Duration.ZERO);
            jfr.start();host.flush();jfr.stop();jfr.dump(capture);
        }
        int writes=0,forces=0;
        try(var events=new RecordingFile(capture)){
            while(events.hasMoreEvents()){
                var e=events.readEvent();String path=e.getString("path");
                if(path==null||!path.startsWith(folder.toString()))continue;
                if(e.getEventType().getName().equals("jdk.FileWrite"))writes++;else forces++;
            }
        }
        return new int[]{writes,forces};
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("plugin-native-replace");
        if(!Files.getFileStore(root).supportsFileAttributeView("posix")||attrsDirectory(root)==null){
            Files.delete(root);System.out.println("PluginRecordReplaceTest requires POSIX physical file identity");System.exit(77);return;
        }
        Path permissionProbe=Files.createFile(root.resolve("permission-probe"));
        boolean denies=false;
        try{
            Files.setPosixFilePermissions(permissionProbe,Set.of(PosixFilePermission.OWNER_READ));
            try(var ignored=java.nio.channels.FileChannel.open(permissionProbe,StandardOpenOption.WRITE)){}
            catch(AccessDeniedException denied){denies=true;}
        }finally{Files.delete(permissionProbe);}
        if(!denies){Files.delete(root);System.out.println("PluginRecordReplaceTest requires actual owner read-only refusal");System.exit(77);return;}
        try{
            var artifact=jar(root);var data=root.resolve("data");var folder=data.resolve("replace");var file=folder.resolve("records-v1.bin");
            try(var host=host(data,artifact)){
                edit(host,"write",7);host.flush();
                check(Arrays.equals(small(7),Files.readAllBytes(file)),"initial exact physical image");
                var before=attrs(file);
                edit(host,"write",7);int[] skip=trace(root.resolve("no-op.jfr"),folder,host);
                if(args.length==1&&args[0].equals("trace-only")){
                    System.out.println("actual equal-body write/force "+Arrays.toString(skip)+", same source "+same(before,attrs(file)));return;
                }
                check(skip[0]==0&&skip[1]==0&&same(before,attrs(file)),"native exact no-op touched disk or inode "+Arrays.toString(skip));
                var permissions=Files.getPosixFilePermissions(file);
                Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                try{
                    edit(host,"write",7);
                    try{host.flush();throw new AssertionError("identical read-only file accepted");}
                    catch(AccessDeniedException expected){}
                    check(Arrays.equals(small(7),Files.readAllBytes(file))&&same(before,attrs(file)),"refused identical file changed");
                }finally{Files.setPosixFilePermissions(file,permissions);}
                // Native anew: a previous write refusal makes the exact same
                // bytes a real fresh staged/forced replacement.
                int[] again=trace(root.resolve("again.jfr"),folder,host);
                check(again[0]>=1&&again[1]>=2&&!Objects.equals(before.fileKey(),attrs(file).fileKey()),"failed identical save skipped instead of reissued "+Arrays.toString(again));
                check(Arrays.equals(small(7),Files.readAllBytes(file)),"reissue changed body");
                before=attrs(file);
                Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                try{
                    edit(host,"write",8);
                    try{host.flush();throw new AssertionError("changed read-only file accepted");}
                    catch(AccessDeniedException expected){}
                    check(Arrays.equals(small(7),Files.readAllBytes(file))&&same(before,attrs(file)),"refused changed file overwritten");
                }finally{Files.setPosixFilePermissions(file,permissions);}
                host.flush();check(Arrays.equals(small(8),Files.readAllBytes(file)),"healthy changed retry");

                // Same bytes at a substituted physical name are not this
                // owner's previous file. Keep both originals, then restore
                // exactly the held inode before accepting the next attempt.
                Path kept=folder.resolve("retained");Files.move(file,kept);Files.copy(kept,file);
                var foreign=attrs(file);edit(host,"write",8);
                try{host.flush();throw new AssertionError("same-byte foreign inode accepted");}
                catch(IOException expected){check(expected.getMessage().contains("image changed"),expected.toString());}
                check(same(foreign,attrs(file))&&Arrays.equals(small(8),Files.readAllBytes(kept)),"foreign or held source touched");
                Files.delete(file);Files.move(kept,file);host.flush();

                // Actual OS refusal after success of the atomic move: a
                // watcher sees the new physical inode while the full 8 MiB
                // body is validated, removes directory read permission (not
                // search or write), so the real directory force cannot open.
                edit(host,"big",1);host.flush();var old=attrs(file);
                var dirPermissions=Files.getPosixFilePermissions(folder);
                var armed=new CountDownLatch(1);var observed=new CompletableFuture<Void>();
                Thread watching=Thread.ofPlatform().start(()->{
                    armed.countDown();
                    long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                    try{
                        while(System.nanoTime()-stop<0){
                            if(!Objects.equals(old.fileKey(),attrs(file).fileKey())){
                                Files.setPosixFilePermissions(folder,Set.of(PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
                                observed.complete(null);return;
                            }
                            Thread.onSpinWait();
                        }
                        throw new IOException("new physical inode not observed");
                    }catch(Throwable failure){observed.completeExceptionally(failure);}
                });
                check(armed.await(5,TimeUnit.SECONDS),"physical watcher");
                edit(host,"big",2);
                try{
                    try{host.flush();throw new AssertionError("postmove directory force unexpectedly acknowledged");}
                    catch(AccessDeniedException expected){observed.get(5,TimeUnit.SECONDS);}
                }finally{watching.join();Files.setPosixFilePermissions(folder,dirPermissions);}
                var uncertain=attrs(file);check(!Objects.equals(old.fileKey(),uncertain.fileKey()),"actual new physical name absent");
                byte[] uncertainBytes=Files.readAllBytes(file);
                host.flush();check(!Objects.equals(uncertain.fileKey(),attrs(file).fileKey())&&Arrays.equals(uncertainBytes,Files.readAllBytes(file)),"postmove lost receipt did not reissue exact body");
                var durable=attrs(file);
                edit(host,"big",2);host.flush();check(same(durable,attrs(file)),"healthy identical large save touched inode");
                var reopened=new PluginDataStore(folder,true);
                for(int i=0;i<8;i++){
                    byte[] body=reopened.get(PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"big"+i)).orElseThrow();
                    check(body.length==1_048_576&&body[0]==2&&body[body.length-1]==2,"exact cold 1 MiB row");
                }
                check(reopened.get(PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"small")).orElseThrow()[0]==8,"cold small companion");
                System.out.println("PluginRecordReplaceTest: identical 0 writes/0 forces; actual read-only identical/changed refusal; anew "+Arrays.toString(again)+" write/force; same-byte foreign inode refusal; actual postmove AccessDenied and exact 8 MiB reissue; nine cold rows");
            }
            try(var host=host(data,artifact)){
                var before=attrs(file);edit(host,"write",8);host.flush();check(same(before,attrs(file)),"cold same save replaced physical file");
            }
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

package calcite.plugin;

import fixture.reloadpreflight.PreflightRecordsPlugin;
import fixture.reloadpreflight.InitializationProbePlugin;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.jar.*;

public final class TrustedPluginReloadPreflightTest {
    private static void check(boolean q,String why){if(!q)throw new AssertionError(why);}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static final Class<?> GOOD=PreflightRecordsPlugin.class, PROBE=InitializationProbePlugin.class;
    private static Path jar(Path path,List<Class<?>> types,String providers)throws IOException{
        var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Java-SPI","1");
        a.putValue("Calcite-Plugin-Id","records");a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Capabilities","events,persistence");
        var tmp=Files.createTempFile(path.getParent(),"candidate",".jar");
        try(var out=new JarOutputStream(Files.newOutputStream(tmp),manifest)){
            for(var type:types){
                String entry=type.getName().replace('.','/')+".class";
                out.putNextEntry(new JarEntry(entry));
                try(var in=Objects.requireNonNull(type.getResourceAsStream("/"+entry))){in.transferTo(out);}
                out.closeEntry();
            }
            if(providers!=null){
                out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
                out.write(providers.getBytes(StandardCharsets.UTF_8));out.closeEntry();
            }
        }
        Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        return path;
    }
    private static void good(Path path)throws IOException{jar(path,List.of(GOOD),GOOD.getName()+"\n");}
    private static PluginHost host(Path data,Consumer<String> log)throws IOException{
        return new PluginHost(data,Set.of("records"),log,Duration.ofSeconds(5),3,Duration.ofMinutes(1));
    }
    private static List<String> logRows(List<String> log){
        String prefix="plugin records: ";
        return log.stream().filter(s->s.startsWith(prefix)).map(s->s.substring(prefix.length())).toList();
    }
    private static List<String> cycleRows(List<String> log){
        return logRows(log).stream().filter(s->s.matches("(load|unload) .*")).toList();
    }
    private static void cold(Path data,int count)throws Exception{
        var file=data.resolve("records/records-v1.bin");
        try(var in=new DataInputStream(Files.newInputStream(file))){
            eq(in.readInt(),0x434a5031);eq(in.readInt(),1);eq(in.readUnsignedByte(),0);
            eq(in.readUTF(),"");eq(in.readUTF(),"count");eq(in.readInt(),10);
            check(Arrays.equals(in.readNBytes(10),PreflightRecordsPlugin.bytes(count)),"wrong physical saved bytes");
            eq(in.read(),-1);
        }
    }
    private static void refuse(PluginHost host,List<String> log,Path file,byte[] raw,Object key,Path marker)throws Exception{
        var old=host.localOwner("records");var before=List.copyOf(logRows(log));
        var result=host.reloadTrustedLocal("records");
        check(!result.changed()&&result.replacement().isEmpty()&&result.failure().isPresent()&&old.getAsBoolean(),"malformed candidate retired old owner "+result);
        eq(logRows(log),before);
        check(!Files.exists(marker),"refused provider initialized or constructed");
        check(Arrays.equals(raw,Files.readAllBytes(file))&&Objects.equals(key,Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class).fileKey()),"refusal mutated saved image");
        host.dispatch(new PluginEvent("preflight-proof",PluginEvent.Scope.GLOBAL,false,Map.of(),Set.of()));
        eq(logRows(log).getLast(),"proof");
    }
    private static void retiredBoundary(Path root,Path marker,boolean substitute)throws Exception{
        Files.createDirectory(root);Path path=root.resolve("records.jar"),data=root.resolve("data");
        good(path);var changed=new AtomicBoolean();var noEarlyInitialization=new AtomicBoolean();
        Path staged=root.resolve("staged.jar");jar(staged,List.of(PROBE),PROBE.getName()+"\n");
        var log=new ArrayList<String>();
        try(var host=host(data,line->{
            log.add(line);
            if(line.startsWith("plugin records: unload ")&&!changed.get()){
                noEarlyInitialization.set(!Files.exists(marker));
                if(substitute)try{Files.move(staged,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
                catch(IOException fail){throw new UncheckedIOException(fail);}
                changed.set(true);
            }
        })){
            host.loadTrusted(path);
            jar(path,List.of(PROBE),PROBE.getName()+"\n");
            if(substitute){
                // Replace with byte-for-byte identical candidate on a fresh inode
                // at the real old unload callback, not a timer or simulated race.
                Files.copy(path,staged,StandardCopyOption.REPLACE_EXISTING);
            }
            var old=host.localOwner("records");var result=host.reloadTrustedLocal("records");
            check(changed.get()&&noEarlyInitialization.get(),"initialization happened before retirement");
            check(result.changed()&&result.failure().isPresent()&&result.replacement().isEmpty()&&!old.getAsBoolean(),"post-retirement failure claimed rollback");
            if(substitute){
                check(!Files.exists(marker)&&result.failure().get().contains("JAR changed after preflight"),"foreign candidate ran");
            }else{
                eq(Files.readString(marker),"init\nctor\nload\n");Files.delete(marker);
            }
        }
        cold(data,11);
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("plugin-reload-preflight"),marker=root.resolve("marker"),path=root.resolve("records.jar"),data=root.resolve("data");
        System.setProperty("calcite.reload.fixture.marker",marker.toString());
        var log=new ArrayList<String>();var trace=new ArrayList<String>();
        try{
            good(path);
            try(var host=host(data,log::add)){
                host.loadTrusted(path);host.flush();trace.addAll(cycleRows(log));
                var file=data.resolve("records/records-v1.bin");var raw=Files.readAllBytes(file);
                var key=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class).fileKey();
                jar(path,List.of(GOOD),null);refuse(host,log,file,raw,key,marker);
                jar(path,List.of(GOOD),"fixture.reloadpreflight.Missing\n");refuse(host,log,file,raw,key,marker);
                jar(path,List.of(GOOD),"java.lang.String\n");refuse(host,log,file,raw,key,marker);
                jar(path,List.of(GOOD,PROBE),GOOD.getName()+"\n"+PROBE.getName()+"\n");refuse(host,log,file,raw,key,marker);
                host.advanceTick(1);check(logRows(log).contains("task"),"old task retired after refusal");
                trace.add("refused active");
                good(path);var old=host.localOwner("records");var result=host.reloadTrustedLocal("records");
                check(result.changed()&&result.replacement().orElseThrow().enabled()&&result.failure().isEmpty()&&!old.getAsBoolean(),"valid replacement failed");
            }
            trace.addAll(cycleRows(log).subList(1,cycleRows(log).size()));cold(data,22);
            log.clear();try(var host=host(data,log::add)){host.loadTrusted(path);}
            trace.addAll(cycleRows(log));cold(data,33);
            if(args.length>0)for(var row:trace)System.out.println(row);
            else try(var in=Objects.requireNonNull(getClassResource())){
                eq(trace,new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());
            }
            retiredBoundary(root.resolve("activation"),marker,false);
            retiredBoundary(root.resolve("substitution"),marker,true);
            System.out.println("exact native pre-retirement refusal and cold data; four malformed providers, active listener/task, initialization and foreign artifact boundaries");
        }finally{
            System.clearProperty("calcite.reload.fixture.marker");
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    private static InputStream getClassResource(){return TrustedPluginReloadPreflightTest.class.getResourceAsStream("/calcite/plugin/trusted-plugin-reload-preflight-native.tsv");}
}

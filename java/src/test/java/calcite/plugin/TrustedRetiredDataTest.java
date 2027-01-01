package calcite.plugin;

import fixture.retireddata.RetiredDataPlugin;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;

public final class TrustedRetiredDataTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    @FunctionalInterface interface Check {void run()throws Exception;}
    private static void refuses(Check action,String why)throws Exception{
        try{action.run();throw new AssertionError(why);}
        catch(IOException expected){}
    }
    private static Path jar(Path path,String id)throws IOException{
        var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Java-SPI","1");
        a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Capabilities","events,persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(path),manifest)){
            String entry=RetiredDataPlugin.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(entry));
            try(var in=Objects.requireNonNull(RetiredDataPlugin.class.getResourceAsStream("/"+entry))){in.transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((RetiredDataPlugin.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return path;
    }
    private static PluginHost host(Path root,List<String> log)throws IOException{
        return new PluginHost(root,Set.of("alpha","beta","gamma"),log::add,Duration.ofSeconds(10),3,Duration.ofMinutes(1));
    }
    private static Path file(Path root,String id){return root.resolve(id+"/records-v1.bin");}
    private static int saved(Path root,String id)throws Exception{
        try(var in=new DataInputStream(Files.newInputStream(file(root,id)))){
            eq(in.readInt(),0x434a5031);eq(in.readInt(),1);eq(in.readUnsignedByte(),0);
            eq(in.readUTF(),"");eq(in.readUTF(),"count");eq(in.readInt(),10);
            byte[] bytes=in.readNBytes(10);check(bytes.length==10,"short physical record");
            eq(in.read(),-1);return bytes[8]&255;
        }
    }
    private static Object key(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey();}
    private record Blocked(Path live,Path aside,byte[] raw,Object key){}
    private static Blocked block(Path live)throws Exception{
        byte[] raw=Files.readAllBytes(live);Object key=key(live);
        Path aside=live.resolveSibling("exact-prior.bin");Files.move(live,aside,StandardCopyOption.ATOMIC_MOVE);
        Files.createDirectory(live);
        eq(key(aside),key);return new Blocked(live,aside,raw,key);
    }
    private static void restore(Blocked b)throws Exception{
        Files.delete(b.live);Files.move(b.aside,b.live,StandardCopyOption.ATOMIC_MOVE);
        eq(key(b.live),b.key);check(Arrays.equals(Files.readAllBytes(b.live),b.raw),"exact prior bytes not restored");
    }
    private static List<String> pluginLog(List<String> log,String id){
        String prefix="plugin "+id+": ";
        return log.stream().filter(l->l.startsWith(prefix)).map(l->l.substring(prefix.length())).toList();
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("retired-plugin-data"),data=root.resolve("data");
        var log=new ArrayList<String>();var trace=new ArrayList<String>();
        try{
            Path alpha=jar(root.resolve("alpha.jar"),"alpha"),beta=jar(root.resolve("beta.jar"),"beta"),gamma=jar(root.resolve("gamma.jar"),"gamma");
            try(var host=host(data,log)){
                host.loadTrusted(alpha);host.loadTrusted(beta);host.loadTrusted(gamma);host.flush();
                trace.add("initial "+saved(data,"alpha")+" "+saved(data,"beta")+" "+saved(data,"gamma"));
                var blocked=block(file(data,"alpha"));var deletion=block(file(data,"gamma"));var old=host.localOwner("alpha");
                refuses(()->host.unload("alpha",false),"unload incorrectly succeeded while data refused");
                check(!old.getAsBoolean(),"retired incarnation remained live");
                refuses(()->host.unload("gamma",false),"last-record deletion incorrectly succeeded");
                eq(pluginLog(log,"alpha"),List.of("load 0 0","unload 11"));
                host.dispatch(new PluginEvent("record-change",PluginEvent.Scope.GLOBAL,false,Map.of(),Set.of()));
                eq(pluginLog(log,"alpha"),List.of("load 0 0","unload 11"));
                refuses(host::flush,"host discarded earlier dirty owner");
                trace.add("refused beta "+saved(data,"beta"));
                check(Files.isDirectory(blocked.live)&&Arrays.equals(Files.readAllBytes(blocked.aside),blocked.raw),"failed cut modified prior");
                check(Files.isDirectory(deletion.live)&&Arrays.equals(Files.readAllBytes(deletion.aside),deletion.raw),"failed tombstone changed prior");
                refuses(()->host.loadTrusted(alpha),"competing load while exact data pending");
                refuses(()->host.loadTrusted(gamma),"competing load while deletion pending");
                eq(pluginLog(log,"alpha"),List.of("load 0 0","unload 11"));
                // Same bytes on a foreign inode cannot be accepted as the pending owner's prior source.
                Files.delete(blocked.live);Files.copy(blocked.aside,blocked.live);
                Files.delete(deletion.live);Files.copy(deletion.aside,deletion.live);
                check(!Objects.equals(key(blocked.live),blocked.key)&&!Objects.equals(key(deletion.live),deletion.key),"fixture reused inode");
                refuses(host::flush,"accepted same-byte foreign source");
                refuses(()->host.loadTrusted(alpha),"load over same-byte foreign source");
                refuses(()->host.loadTrusted(gamma),"delete over same-byte foreign source");
                check(Arrays.equals(Files.readAllBytes(blocked.live),blocked.raw),"foreign source overwritten");
                check(Arrays.equals(Files.readAllBytes(deletion.live),deletion.raw),"foreign source deleted");
                restore(blocked);restore(deletion);
                host.flush();
                check(Files.notExists(deletion.live)&&Files.notExists(deletion.live.resolveSibling("records-v1.bin.delete"))&&Files.notExists(deletion.live.resolveSibling("records-v1.bin.gone")),"exact last-record tombstone did not retire");
                trace.add("recovered "+saved(data,"alpha")+" "+saved(data,"beta")+" 0");
                host.loadTrusted(alpha);
                eq(pluginLog(log,"alpha").getLast(),"load 22 0");
            }
            eq(saved(data,"alpha"),22);eq(saved(data,"beta"),32);check(Files.notExists(file(data,"gamma")),"last-record removal resurrected");
            try(var host=host(data,log)){host.loadTrusted(alpha);host.loadTrusted(beta);}
            eq(pluginLog(log,"alpha").stream().filter(l->l.startsWith("load ")).toList(),List.of("load 0 0","load 22 0","load 22 0"));
            eq(saved(data,"alpha"),22);eq(saved(data,"beta"),32);check(Files.notExists(file(data,"gamma")),"last-record removal resurrected");
            if(args.length>0)trace.forEach(System.out::println);
            else try(var in=Objects.requireNonNull(TrustedRetiredDataTest.class.getResourceAsStream("/calcite/plugin/trusted-retired-data-native.tsv"))){
                eq(trace,new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());
            }
            // Without an ordinary flush, the old exact data still must drain before a new instance.
            var direct=root.resolve("direct");log.clear();
            try(var host=host(direct,log)){
                host.loadTrusted(alpha);host.flush();var blocked=block(file(direct,"alpha"));
                refuses(()->host.unload("alpha",false),"expected refused retirement");
                restore(blocked);host.loadTrusted(alpha);
                eq(pluginLog(log,"alpha"),List.of("load 0 0","unload 11","load 22 0"));
            }
            eq(saved(direct,"alpha"),22);
            // A terminal retry of an earlier refusal is meaningful, but no
            // successful close can be reported where it is still pending.
            var terminal=root.resolve("terminal");log.clear();var stopped=host(terminal,log);
            stopped.loadTrusted(alpha);stopped.flush();var blocked=block(file(terminal,"alpha"));
            refuses(()->stopped.unload("alpha",false),"expected refused retirement");
            refuses(stopped::close,"terminal pending owner reported success");
            refuses(stopped::close,"repeated close hid terminal failure");
            eq(pluginLog(log,"alpha"),List.of("load 0 0","unload 11"));
            check(Arrays.equals(Files.readAllBytes(blocked.aside),blocked.raw),"terminal changed prior image");
            System.out.println("exact native failed-save/retry/cold rows, healthy sibling, no stale session/callback, foreign-source and terminal refusal");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

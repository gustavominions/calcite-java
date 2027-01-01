package calcite.plugin;

import fixture.sessionreload.RecordsPlugin;
import fixture.sessionreload.FailingRecordsPlugin;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;

/** Real isolated local JVM plugin replacement, not a detached record-copy test. */
public final class TrustedPluginReloadSessionTest {
    private static final PluginDataKey SESSION=PluginDataKey.global(PluginDataKey.Lifetime.SESSION,"count");
    private static final PluginDataKey SAVED=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"count");
    private static final UUID PLAYER=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static Path jar(Path path,String id,Class<?> type,String caps)throws IOException{
        var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Java-SPI","1");
        a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Capabilities",caps);
        try(var out=new JarOutputStream(Files.newOutputStream(path),manifest)){
            String entry=type.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(entry));
            try(var in=Objects.requireNonNull(type.getResourceAsStream("/"+entry))){in.transferTo(out);}
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((type.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return path;
    }
    private static PluginHost host(Path root,List<String> log)throws IOException{
        return new PluginHost(root,Set.of("records","peer"),log::add,Duration.ofSeconds(5),3,Duration.ofMinutes(1));
    }
    private static List<String> lines(List<String> log,String id,String pattern){
        String prefix="plugin "+id+": ";
        return log.stream().filter(s->s.startsWith(prefix)).map(s->s.substring(prefix.length()))
                .filter(s->s.matches(pattern)).toList();
    }
    private static void cold(Path root,String id,int value)throws Exception{
        var dir=root.resolve(id);
        var data=new PluginDataStore(dir,true);
        check(data.get(SESSION).isEmpty(),"session state reached disk");
        check(Arrays.equals(data.get(SAVED).orElseThrow(),RecordsPlugin.bytes(value)),"saved value differs");
        // Exact Java-owned physical image: only one saved record, no transient record.
        try(var in=new DataInputStream(Files.newInputStream(dir.resolve("records-v1.bin")))){
            eq(in.readInt(),0x434a5031);eq(in.readInt(),1);eq(in.readUnsignedByte(),0);
            eq(in.readUTF(),"");eq(in.readUTF(),"count");eq(in.readInt(),10);
            check(Arrays.equals(in.readNBytes(10),RecordsPlugin.bytes(value)),"physical NBT bytes differ");
            eq(in.read(),-1);
        }
    }
    private static void reload(PluginHost host)throws Exception{
        var old=host.localOwner("records");var result=host.reloadTrustedLocal("records");
        check(result.changed()&&result.failure().isEmpty()&&result.replacement().orElseThrow().enabled(),"reload refused "+result);
        check(!old.getAsBoolean()&&host.localOwner("records").getAsBoolean(),"stale incarnation");
    }
    private static void substitution(Path root)throws Exception{
        Files.createDirectory(root);var owner=PluginDataStore.DirectoryOwner.capture(root);
        var dir=root.resolve("records");var previous=new PluginDataStore(dir,false,owner);
        previous.apply(Map.of(SESSION,Optional.of(RecordsPlugin.bytes(7)),SAVED,Optional.of(RecordsPlugin.bytes(8))));
        previous.flush();
        var file=dir.resolve("records-v1.bin");var raw=Files.readAllBytes(file);
        var replacement=Files.createTempFile(dir,"foreign",".bin");Files.write(replacement,raw);
        Files.move(replacement,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        var fresh=new PluginDataStore(dir,true,owner);
        try{fresh.carryReloadSessions(previous);throw new AssertionError("accepted same-byte foreign inode");}
        catch(IOException expected){}
        check(fresh.get(SESSION).isEmpty()&&Arrays.equals(raw,Files.readAllBytes(file)),"foreign source modified");
    }
    public static void main(String[] args)throws Exception{
        Path tmp=Files.createTempDirectory("local-plugin-reload-session"), path=tmp.resolve("records.jar"), peer=tmp.resolve("peer.jar");
        var log=new ArrayList<String>();var store=tmp.resolve("data");
        try{
            jar(path,"records",RecordsPlugin.class,"persistence");jar(peer,"peer",RecordsPlugin.class,"persistence");
            try(var host=host(store,log)){
                host.loadTrusted(path);host.loadTrusted(peer);
                reload(host);
                // A permission/capability change must refuse before retirement.
                jar(path,"records",RecordsPlugin.class,"events");
                var prior=host.localOwner("records");var refused=host.reloadTrustedLocal("records");
                check(!refused.changed()&&refused.failure().isPresent()&&prior.getAsBoolean(),"admission widened");
                jar(path,"records",RecordsPlugin.class,"persistence");
                host.forgetPlayerSession(PLAYER);host.forgetChunkSession("minecraft:overworld",-33,64);
                reload(host);
                eq(lines(log,"records","owners .*"),List.of("owners 0 0 0","owners 1 1 1","owners 0 2 0"));
                eq(lines(log,"peer","(?:load|unload) .*"),List.of("load 0 0"));
            }
            cold(store,"records",33);cold(store,"peer",11);
            try(var host=host(store,log)){host.loadTrusted(path);}
            cold(store,"records",44);
            List<String> measured=lines(log,"records","(?:load|unload) .*");
            if(args.length>0)for(String row:measured)System.out.println(row);
            else try(var in=Objects.requireNonNull(TrustedPluginReloadSessionTest.class.getResourceAsStream("/calcite/plugin/trusted-plugin-reload-session-native.tsv"))){
                eq(measured,new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());
            }
            eq(lines(log,"records","owners .*").getLast(),"owners 0 0 0");
            // Ordinary unload/reload of a freshly stopped ID must not inherit the retired session.
            log.clear();var separate=tmp.resolve("separate");
            try(var host=host(separate,log)){
                host.loadTrusted(path);host.unload("records",false);host.loadTrusted(path);
                eq(lines(log,"records","load .*"),List.of("load 0 0","load 0 11"));
                jar(path,"records",FailingRecordsPlugin.class,"persistence");
                var old=host.localOwner("records");var failed=host.reloadTrustedLocal("records");
                check(failed.changed()&&failed.failure().isPresent()&&failed.replacement().isEmpty()&&!old.getAsBoolean(),"failed activation boundary changed");
                jar(path,"records",RecordsPlugin.class,"persistence");
                host.loadTrusted(path);
                eq(lines(log,"records","load .*"),List.of("load 0 0","load 0 11","load 0 22"));
            }
            cold(separate,"records",33);
            substitution(tmp.resolve("substitution"));
            System.out.println("exact native reload lifecycle, 4 physical image checks, separate plugin, expired owners, failed and foreign-source controls");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

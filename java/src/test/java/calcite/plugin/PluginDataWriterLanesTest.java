package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Real independent native-shaped saver lanes, never a guest or provider path. */
public final class PluginDataWriterLanesTest {
    private static final int COUNT=10,BYTES=262144;
    private static final PluginDataKey KEY=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"body");
    public static final class Writer implements CalcitePlugin{
        public void onLoad(PluginContext c){
            c.subscribe("write",PluginContext.Priority.NORMAL,x->{
                byte[] what=x.currentEvent().fields().get("phase");
                String only=new String(x.currentEvent().fields().get("only"),StandardCharsets.UTF_8);
                if(!only.isEmpty()&&!only.equals(x.pluginId()))return;
                var key=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"body");
                if(what[0]==0){x.remove(key);return;}
                byte[] bytes=new byte[262144];Arrays.fill(bytes,(byte)(what[0]+Integer.parseInt(x.pluginId().substring(1))));
                x.write(key,bytes);
            });
            c.subscribe("read",PluginContext.Priority.NORMAL,x->{
                var key=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"body");
                x.log(x.read(key).map(b->b.length+":"+b[0]).orElse("absent"));
            });
        }
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String id(int i){return "p"+i;}
    private static Path file(Path root,int i){return root.resolve(id(i)).resolve("records-v1.bin");}
    private static Path jar(Path root,String id)throws IOException{
        var target=root.resolve(id+".jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id",id);attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Capabilities","events,persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            String key=Writer.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(key));
            try(var in=Writer.class.getClassLoader().getResourceAsStream(key)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((Writer.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return target;
    }
    private static void change(PluginHost host,int phase,String only){
        host.dispatch(new PluginEvent("write",PluginEvent.Scope.GLOBAL,false,
                Map.of("phase",new byte[]{(byte)phase},"only",only.getBytes(StandardCharsets.UTF_8)),Set.of()));
    }
    private static byte[] raw(int i,int phase)throws IOException{
        var sink=new ByteArrayOutputStream();try(var out=new DataOutputStream(sink)){
            out.writeInt(0x434a5031);out.writeInt(1);out.writeByte(0);out.writeUTF("");out.writeUTF("body");out.writeInt(BYTES);
            byte[] body=new byte[BYTES];Arrays.fill(body,(byte)(phase+i));out.write(body);
        }return sink.toByteArray();
    }
    private static void cold(Path root,int i,int phase)throws IOException{
        var actual=Files.readAllBytes(file(root,i));check(Arrays.equals(raw(i,phase),actual),"physical exact "+i+"/"+phase);
        var direct=new PluginDataStore(file(root,i).getParent(),true);
        check(direct.get(KEY).filter(b->b.length==BYTES&&b[0]==(byte)(phase+i)).isPresent(),"cold typed record "+i);
    }
    private static PluginHost host(Path world,List<Path> jars,List<String> log)throws IOException{
        Set<String> ids=new HashSet<>();for(int i=0;i<COUNT;i++)ids.add(id(i));
        var host=new PluginHost(world,ids,log::add,Duration.ofSeconds(5),5,Duration.ofSeconds(60));
        for(var jar:jars)check(host.loadTrusted(jar).enabled(),"trusted loaded owner");
        return host;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("plugin-writer-lanes");
        try{
            Path notCreated=root.resolve("wrong-constructor");
            try{new PluginDataStore(notCreated,false);throw new AssertionError("existing constructor accepted new store");}
            catch(IllegalArgumentException expected){}
            check(Files.notExists(notCreated),"existing constructor created a new directory");
            Path world=Files.createDirectory(root.resolve("data"));var jars=new ArrayList<Path>();
            for(int i=0;i<COUNT;i++)jars.add(jar(root,id(i)));
            var log=new ArrayList<String>();
            try(var host=host(world,jars,log)){
                if(args.length==1&&args[0].equals("bench")){
                    long[] elapsed=new long[15];
                    for(int round=0;round<20;round++){
                        change(host,10+round,"");
                        long began=System.nanoTime();host.flush();long took=System.nanoTime()-began;
                        if(round>=5)elapsed[round-5]=took;
                    }
                    for(int i=0;i<COUNT;i++)cold(world,i,29);
                    Arrays.sort(elapsed);
                    System.out.printf(Locale.ROOT,"median %.3f ms, p95 %.3f ms%n",elapsed[7]/1e6,elapsed[14]/1e6);
                    return;
                }
                change(host,10,"");var capture=root.resolve("writers.jfr");
                try(var jfr=new Recording()){
                    jfr.enable("jdk.FileWrite").withThreshold(Duration.ZERO);
                    jfr.enable("jdk.FileForce").withThreshold(Duration.ZERO);
                    jfr.start();host.flush();jfr.stop();jfr.dump(capture);
                }
                Set<String> lanes=new HashSet<>();int forces=0,files=0;
                try(var reader=new RecordingFile(capture)){
                    while(reader.hasMoreEvents()){
                        var event=reader.readEvent();String path=event.getString("path");
                        if(path==null||!path.startsWith(world.toString()))continue;
                        if(event.getEventType().getName().equals("jdk.FileForce"))forces++;
                        if(event.getEventType().getName().equals("jdk.FileWrite"))files++;
                        if(event.getThread()!=null&&event.getThread().getJavaName().startsWith("plugin-data-writer-"))
                            lanes.add(event.getThread().getJavaName());
                    }
                }
                check(lanes.size()==8&&forces>=COUNT&&files>=COUNT,"actual eight durable file lanes "+lanes+" "+forces+"/"+files);
                for(int i=0;i<COUNT;i++)cold(world,i,10);
                // Interrupted owner still receives all definitive receipts.
                change(host,20,"");Thread.currentThread().interrupt();host.flush();
                check(Thread.interrupted(),"owner interruption preserved");
                for(int i=0;i<COUNT;i++)cold(world,i,20);
                // Exact distinct directories and physical files, both bad
                // stores are actual in-flight independent lane failures.
                byte[] changed=raw(2,20);changed[changed.length-1]^=1;Files.write(file(world,2),changed);
                Path badIntent=file(world,6).resolveSibling("records-v1.bin.delete");
                byte[] bad={4,2,7};Files.write(badIntent,bad);
                change(host,25,"");
                try{host.flush();throw new AssertionError("damaged sources accepted");}
                catch(IOException expected){
                    check(expected.getMessage().contains("image changed"),expected.toString());
                    check(expected.getSuppressed().length==1&&expected.getSuppressed()[0].getMessage().contains("invalid plugin deletion intent"),expected.toString());
                }
                check(Arrays.equals(changed,Files.readAllBytes(file(world,2))),"changed live image retained");
                check(Arrays.equals(bad,Files.readAllBytes(badIntent))&&Arrays.equals(raw(6,20),Files.readAllBytes(file(world,6))),"invalid intent and exact source retained");
                for(int i=0;i<COUNT;i++)if(i!=2&&i!=6)cold(world,i,25);
                Files.write(file(world,2),raw(2,20));Files.delete(badIntent);host.flush();
                for(int i=0;i<COUNT;i++)cold(world,i,25);
                // The same directory name is now a foreign physical directory;
                // a different exact live file was modified in place. Healthy
                // independent suffixes still finish, errors in insertion order.
                Path retained=world.resolve("held");Files.move(world.resolve(id(2)),retained);
                Files.createDirectory(world.resolve(id(2)));
                byte[] foreign={1,7,2};Files.write(file(world,2),foreign);
                byte[] stale=raw(6,25);stale[stale.length-1]^=1;Files.write(file(world,6),stale);
                change(host,30,"");
                try{host.flush();throw new AssertionError("foreign owner accepted");}
                catch(IOException expected){
                    check(expected.getMessage().contains("directory owner changed: p2"),expected.toString());
                    check(expected.getSuppressed().length==1&&expected.getSuppressed()[0].getMessage().contains("image changed"),expected.toString());
                }
                check(Arrays.equals(foreign,Files.readAllBytes(file(world,2))),"foreign directory preserved");
                check(Arrays.equals(raw(2,25),Files.readAllBytes(retained.resolve("records-v1.bin"))),"retained exact source");
                check(Arrays.equals(stale,Files.readAllBytes(file(world,6))),"stale file preserved");
                for(int i=0;i<COUNT;i++)if(i!=2&&i!=6)cold(world,i,30);
                Files.delete(file(world,2));Files.delete(world.resolve(id(2)));Files.move(retained,world.resolve(id(2)));
                Files.write(file(world,6),raw(6,25));host.flush();
                for(int i=0;i<COUNT;i++)cold(world,i,30);
                // Empty native file receipt retires only that exact owner.
                change(host,0,id(3));change(host,40,id(7));host.flush();
                check(Files.notExists(file(world,3)),"empty file retired");
                cold(world,7,40);
                for(int i=0;i<COUNT;i++)if(i!=3&&i!=7)cold(world,i,30);
                System.out.println("PluginDataWriterLanesTest: "+COUNT+" real stores; "+lanes.size()+" physical writer lanes, "+forces+" force and "+files+" write JFR events; exact files, ordered 4 refusals, retained foreign source, durable deletion");
            }
            log.clear();
            try(var host=host(world,jars,log)){
                host.dispatch(new PluginEvent("read",PluginEvent.Scope.GLOBAL,false,Map.of(),Set.of()));
                for(int i=0;i<COUNT;i++){
                    final int at=i;String expected=i==3?"absent":BYTES+":"+((i==7?40:30)+i);
                    check(log.stream().anyMatch(s->s.equals("plugin "+id(at)+": "+expected)),"cold actual host "+i+" "+log);
                }
            }
            // An existing hard-link alias must not become two parallel
            // physical writers. Both original named owners still get their
            // legacy serial atomic replacements, without sharing a new inode.
            Path alias=Files.createDirectory(root.resolve("alias"));
            Files.createDirectory(file(alias,0).getParent());Files.createDirectory(file(alias,1).getParent());
            Files.write(file(alias,0),raw(0,5));
            Files.createLink(file(alias,1),file(alias,0));
            check(Files.isSameFile(file(alias,0),file(alias,1)),"fixture physical alias");
            try(var host=host(alias,jars,new ArrayList<>())){
                change(host,50,id(0));change(host,50,id(1));
                var capture=root.resolve("alias.jfr");
                try(var jfr=new Recording()){
                    jfr.enable("jdk.FileForce").withThreshold(Duration.ZERO);
                    jfr.start();host.flush();jfr.stop();jfr.dump(capture);
                }
                try(var events=new RecordingFile(capture)){
                    int forces=0;
                    while(events.hasMoreEvents()){
                        var event=events.readEvent();String path=event.getString("path");
                        if(path==null||!path.startsWith(alias.toString()))continue;
                        forces++;
                        check(event.getThread()!=null&&!event.getThread().getJavaName().startsWith("plugin-data-writer-"),"physical alias reached parallel lane");
                    }
                    check(forces>=2,"physical serial fallback forces");
                }
                check(!Files.isSameFile(file(alias,0),file(alias,1)),"legacy serial atomic replacement broke alias");
                cold(alias,0,50);cold(alias,1,50);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

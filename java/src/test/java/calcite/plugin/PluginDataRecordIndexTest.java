package calcite.plugin;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;

/** Actual trusted callback/storage owner over the full retained record limit. */
public final class PluginDataRecordIndexTest {
    private static final int ROWS=16380;
    private static final String WORLD="minecraft:overworld";
    private static final UUID PLAYER=UUID.fromString("d7592b30-ec4d-4eb6-98c2-a66d246af440");
    private static PluginDataKey saved(String name){return PluginDataKey.global(PluginDataKey.Lifetime.SAVED,name);}
    private static PluginDataKey session(String name){return PluginDataKey.global(PluginDataKey.Lifetime.SESSION,name);}
    private static byte[] value(int n){return ByteBuffer.allocate(4).putInt(n).array();}
    private static String name(int row){return String.format(Locale.ROOT,"r%05d",row);}
    public static final class Owner implements CalcitePlugin{
        private static PluginDataKey key(PluginDataKey.Lifetime life,String name){return PluginDataKey.global(life,name);}
        private static PluginDataKey player(){return PluginDataKey.player(UUID.fromString("d7592b30-ec4d-4eb6-98c2-a66d246af440"),PluginDataKey.Lifetime.SESSION,"player");}
        private static PluginDataKey world(){return PluginDataKey.world("minecraft:overworld",PluginDataKey.Lifetime.SESSION,"world");}
        private static PluginDataKey chunk(){return PluginDataKey.chunk("minecraft:overworld",-2,3,PluginDataKey.Lifetime.SESSION,"chunk");}
        private static int read(PluginContext c,PluginDataKey k){return c.read(k).map(b->ByteBuffer.wrap(b).getInt()).orElse(-999);}
        public void onLoad(PluginContext c){
            c.subscribe("edit",PluginContext.Priority.NORMAL,x->x.write(key(PluginDataKey.Lifetime.SAVED,"r00000"),x.currentEvent().fields().get("value")));
            c.subscribe("sessions",PluginContext.Priority.NORMAL,x->{
                // The same global name in different lifetimes is independent.
                x.write(key(PluginDataKey.Lifetime.SESSION,"r00000"),ByteBuffer.allocate(4).putInt(101).array());
                x.write(player(),ByteBuffer.allocate(4).putInt(102).array());
                x.write(world(),ByteBuffer.allocate(4).putInt(103).array());
                x.write(chunk(),ByteBuffer.allocate(4).putInt(104).array());
            });
            c.subscribe("refuse",PluginContext.Priority.NORMAL,x->{
                x.write(key(PluginDataKey.Lifetime.SAVED,"r00000"),new byte[]{0,0,0,99});
                x.write(key(PluginDataKey.Lifetime.SESSION,"overflow"),new byte[]{0,0,0,99});
            });
            c.subscribe("swap",PluginContext.Priority.NORMAL,x->{
                x.remove(key(PluginDataKey.Lifetime.SESSION,"r00000"));
                x.write(key(PluginDataKey.Lifetime.SESSION,"replacement"),new byte[]{0,0,0,42});
            });
            c.subscribe("fill",PluginContext.Priority.NORMAL,x->{
                x.write(key(PluginDataKey.Lifetime.SAVED,"r16380"),new byte[]{0,0,0,60});
                x.write(key(PluginDataKey.Lifetime.SAVED,"r16381"),new byte[]{0,0,0,61});
            });
            c.subscribe("probe",PluginContext.Priority.NORMAL,x->x.log(
                    read(x,key(PluginDataKey.Lifetime.SAVED,"r00000"))+" "+read(x,key(PluginDataKey.Lifetime.SESSION,"r00000"))+" "+
                    read(x,player())+" "+read(x,world())+" "+read(x,chunk())+" "+
                    read(x,key(PluginDataKey.Lifetime.SESSION,"replacement"))+" "+read(x,key(PluginDataKey.Lifetime.SESSION,"overflow"))+" "+
                    read(x,key(PluginDataKey.Lifetime.SAVED,"r16380"))+" "+read(x,key(PluginDataKey.Lifetime.SAVED,"r16381"))));
        }
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path jar(Path root)throws IOException{
        var target=root.resolve("records.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id","records");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Capabilities","events,persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            String key=Owner.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(key));
            try(var in=Owner.class.getClassLoader().getResourceAsStream(key)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((Owner.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return target;
    }
    private static byte[] image(String[] names,int first,boolean extra)throws IOException{
        var sink=new ByteArrayOutputStream();try(var out=new DataOutputStream(sink)){
            out.writeInt(0x434a5031);out.writeInt(ROWS+(extra?2:0));
            for(int i=0;i<ROWS+(extra?2:0);i++){
                out.writeByte(0);out.writeUTF("");out.writeUTF(names[i]);out.writeInt(4);
                out.writeInt(i==0?first:i>=ROWS?60+i-ROWS:i);
            }
        }return sink.toByteArray();
    }
    private static void event(PluginHost h,String event){h.dispatch(new PluginEvent(event,PluginEvent.Scope.GLOBAL,false,Map.of(),Set.of()));}
    private static void edit(PluginHost h,int n){h.dispatch(new PluginEvent("edit",PluginEvent.Scope.GLOBAL,false,Map.of("value",value(n)),Set.of()));}
    private static void probe(PluginHost h,List<String> logs,String wanted){
        event(h,"probe");check(logs.getLast().equals("plugin records: "+wanted),logs.getLast());
    }
    private static PluginHost open(Path root,Path jar,List<String> logs)throws IOException{
        var host=new PluginHost(root,Set.of("records"),logs::add,Duration.ofSeconds(5),100,Duration.ofSeconds(60));
        check(host.loadTrusted(jar).enabled(),"actual trusted SPI owner");return host;
    }
    private static void byteQuota(Path root)throws IOException{
        // The same exact internal transaction boundary used by both owner
        // services. Valid individual records, without spending 64 MiB on a
        // redundant disk image. Sum includes the pre-existing conservative
        // modified-UTF upper bound and eight-byte header.
        var store=new PluginDataStore(root.resolve("byte-quota"));var changes=new LinkedHashMap<PluginDataKey,Optional<byte[]>>();
        final int max=PluginDataStore.MAX_RECORD_BYTES;
        var keys=new ArrayList<PluginDataKey>();long overhead=0;
        for(int i=0;i<64;i++){var k=saved("b"+i);keys.add(k);overhead+=9+3L*k.name().length();}
        byte[] whole=new byte[max];whole[0]=15;int tail=(int)(max-overhead-8);
        for(int i=0;i<64;i++)changes.put(keys.get(i),Optional.of(i<63?whole:new byte[tail]));
        store.apply(changes);changes.clear();
        var last=keys.getLast();var first=keys.getFirst();
        try{store.apply(Map.of(last,Optional.of(new byte[tail+1]),first,Optional.of(new byte[max])));throw new AssertionError("byte quota accepted");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("quota"),expected.toString());}
        check(store.get(last).orElseThrow().length==tail&&store.get(first).orElseThrow()[0]==15,"whole quota transaction rolled back");
        var transientKey=session(first.name());
        store.apply(Map.of(first,Optional.empty(),transientKey,Optional.of(whole)));
        check(store.get(first).isEmpty()&&store.get(transientKey).orElseThrow()[0]==15,"combined lifetime byte accounting");
        store.forgetSessions();store.apply(Map.of(first,Optional.of(whole)));
        check(store.get(first).orElseThrow()[0]==15&&store.get(transientKey).isEmpty(),"session lifetime reclaimed byte quota");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("plugin-record-index");
        try{
            var names=new String[ROWS+2];for(int i=0;i<names.length;i++)names[i]=name(i);
            var data=Files.createDirectory(root.resolve("data"));var dir=Files.createDirectory(data.resolve("records"));
            Path physical=dir.resolve("records-v1.bin"),artifact=jar(root);byte[] initial=image(names,0,false);
            Files.write(physical,initial);var logs=new ArrayList<String>();
            try(var host=open(data,artifact,logs)){
                if(args.length==1&&args[0].equals("bench")){
                    int n=0;for(int i=0;i<256;i++)edit(host,++n);
                    var bean=java.lang.management.ManagementFactory.getThreadMXBean();
                    var allocation=bean instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
                    long caller=Thread.currentThread().threadId();
                    long[] ticks=new long[5],cpu=new long[5],bytes=new long[5];for(int k=0;k<ticks.length;k++){
                        long prior=allocation==null?0:allocation.getThreadAllocatedBytes(caller);
                        long cpuStart=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
                        for(int i=0;i<512;i++)edit(host,++n);
                        ticks[k]=System.nanoTime()-start;cpu[k]=bean.getCurrentThreadCpuTime()-cpuStart;
                        bytes[k]=(allocation==null?0:allocation.getThreadAllocatedBytes(caller))-prior;
                    }
                    host.flush();check(Arrays.equals(Files.readAllBytes(physical),image(names,n,false)),"bench exact physical file");
                    Arrays.sort(ticks);Arrays.sort(cpu);Arrays.sort(bytes);
                    System.out.printf(Locale.ROOT,"512 actual trusted callbacks wall median %.3f ms, CPU %.3f ms, allocated %d B, wall range %.3f..%.3f%n",ticks[2]/1e6,cpu[2]/1e6,bytes[2],ticks[0]/1e6,ticks[4]/1e6);
                    return;
                }
                edit(host,7);event(host,"sessions");probe(host,logs,"7 101 102 103 104 -999 -999 -999 -999");
                event(host,"refuse");check(logs.getLast().contains("plugin data quota exceeded"),logs.getLast());probe(host,logs,"7 101 102 103 104 -999 -999 -999 -999");
                event(host,"swap");probe(host,logs,"7 -999 102 103 104 42 -999 -999 -999");
                host.forgetWorldSession(WORLD);probe(host,logs,"7 -999 102 -999 -999 42 -999 -999 -999");
                event(host,"fill");probe(host,logs,"7 -999 102 -999 -999 42 -999 60 61");
                event(host,"refuse");check(logs.getLast().contains("plugin data quota exceeded"),logs.getLast());probe(host,logs,"7 -999 102 -999 -999 42 -999 60 61");
                host.forgetPlayerSession(PLAYER);probe(host,logs,"7 -999 -999 -999 -999 42 -999 60 61");
                check(Arrays.equals(initial,Files.readAllBytes(physical)),"committed callback changed disk prematurely");
                host.flush();check(Arrays.equals(image(names,7,true),Files.readAllBytes(physical)),"exact sorted full saved image");
            }
            logs.clear();try(var host=open(data,artifact,logs)){probe(host,logs,"7 -999 -999 -999 -999 -999 -999 60 61");}
            byteQuota(root);
            System.out.println("PluginDataRecordIndexTest: 16,384 combined retained rows, count and 64MiB conservative byte quota exact, mixed lifetime rollback/expiry, 16,382 saved rows byte-exact cold host");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

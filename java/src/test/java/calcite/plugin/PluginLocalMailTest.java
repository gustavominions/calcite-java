package calcite.plugin;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;

/** Real trusted ServiceLoader plugin mailbox with native set-clock cases. */
public final class PluginLocalMailTest {
    private static final String PREFIX="calcite.fixture.local-mail.";
    private static final String SOURCE="""
            package fixture;
            import calcite.plugin.*;
            import java.nio.*;
            import java.nio.charset.StandardCharsets;
            public final class MailFixture implements CalcitePlugin {
                private static final String P="calcite.fixture.local-mail.";
                private static final PluginDataKey LAST=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"last");
                public void onLoad(PluginContext c) {
                    try {
                        Class.forName("calcite.plugin.PluginHost",false,getClass().getClassLoader());
                        throw new AssertionError("host not a guest API");
                    } catch(ClassNotFoundException expected) {}
                    if(c.pluginId().equals("bare"))return;
                    c.subscribe("tick_start",PluginContext.Priority.NORMAL,x->{
                        if(x.pluginId().equals("mail")) {
                            x.log("tick "+x.tick());
                            System.setProperty(P+"advance",System.getProperty(P+"tick-cost","0"));
                        }
                    });
                    c.subscribe("calcite:local_plugin_message",PluginContext.Priority.NORMAL,x->{
                        var f=x.currentEvent().fields();
                        int channel=ByteBuffer.wrap(f.get("channel")).order(ByteOrder.LITTLE_ENDIAN).getInt();
                        byte[] payload=f.get("payload");
                        if(x.currentEvent().cancellable()||!x.currentEvent().mutableFields().isEmpty()||
                            x.scope()!=PluginEvent.Scope.GLOBAL||x.phase()!=PluginContext.Phase.EVENT)
                            throw new AssertionError("local mail context");
                        try{x.replaceField("payload",new byte[]{99});throw new AssertionError("mutable mail");}
                        catch(IllegalArgumentException expected){}
                        String old=x.read(LAST).map(b->new String(b,StandardCharsets.UTF_8)).orElse("-");
                        String value=Integer.toUnsignedString(channel);
                        x.log("mail "+value+" "+old+" "+(payload.length==0?-1:Byte.toUnsignedInt(payload[0])));
                        x.write(LAST,value.getBytes(StandardCharsets.UTF_8));
                        System.setProperty(P+"advance",System.getProperty(P+"mail-cost","0"));
                    });
                    if(c.pluginId().equals("multi"))c.subscribe("calcite:local_plugin_message",PluginContext.Priority.OBSERVE,x->{});
                    if(c.pluginId().equals("mail"))c.schedule(0,0,x->x.log("task "+x.tick()));
                }
            }
            """;
    private static final Set<String> IDS=Set.of("mail","spy","multi","bare");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static void costs(long tick,long mail){
        System.setProperty(PREFIX+"tick-cost",Long.toString(tick));
        System.setProperty(PREFIX+"mail-cost",Long.toString(mail));System.clearProperty(PREFIX+"advance");
    }
    private static final class FixtureClock implements java.util.function.LongSupplier {
        long now=1;
        public long getAsLong(){
            String step=System.getProperty(PREFIX+"advance","0");System.clearProperty(PREFIX+"advance");
            now=Math.addExact(now,Long.parseLong(step));return now;
        }
    }
    private static List<String> rows(List<String> log){
        return log.stream().filter(s->s.startsWith("plugin mail: mail ")).map(s->s.substring("plugin mail: mail ".length())).toList();
    }
    private static List<Long> channels(List<String> log){
        return rows(log).stream().map(s->Long.parseLong(s.split(" ")[0])).toList();
    }
    private static long faults(List<String> log){
        return log.stream().filter(s->s.startsWith("plugin mail EVENT failed:")&&s.contains("budget exceeded")).count();
    }
    private static void post(PluginHost host,int channel){check(host.postTrustedLocalMessage("mail",channel,new byte[]{7}),"local mail accepted");}
    private static PluginHost host(Path root,List<String> log,Map<String,Path> jars)throws Exception{
        var host=new PluginHost(root,IDS,log::add,Duration.ofMillis(10),5,Duration.ofSeconds(60),new FixtureClock());
        for(String id:List.of("mail","spy","multi","bare"))host.loadTrusted(jars.get(id));
        return host;
    }
    private static void spread(Path root,Map<String,Path> jars)throws Exception{
        var log=new ArrayList<String>();costs(0,130_000);
        try(var host=host(root,log,jars)){
            check(!host.postTrustedLocalMessage("unknown",0,new byte[0]),"unknown recipient refused");
            check(!host.postTrustedLocalMessage("bare",0,new byte[0]),"unregistered recipient refused");
            check(!host.postTrustedLocalMessage("multi",0,new byte[0]),"multiple recipient handlers refused");
            check(!host.postTrustedLocalMessage("mail",0,new byte[PluginEvent.MAX_EVENT_BYTES]),"oversized event refused");
            byte[] first={7};check(host.postTrustedLocalMessage("mail",0,first),"first local mail");first[0]=99;
            for(int i=1;i<300;i++)post(host,i);
            int prior=0;
            for(int tick=1;tick<=5;tick++){
                host.startTick(tick);int size=channels(log).size();
                eq(size-prior,tick<5?70:20,"native 130us tick "+tick);prior=size;
            }
            eq(channels(log),java.util.stream.LongStream.range(0,300).boxed().toList(),"oldest native mail in exact order");
            eq(rows(log).getFirst(),"0 - 7","payload immutable copy");eq(faults(log),0L,"defer produces no faults");
            check(log.indexOf("plugin mail: tick 1")<log.indexOf("plugin mail: mail 0 - 7")&&
                    log.indexOf("plugin mail: mail 69 68 7")<log.indexOf("plugin mail: task 1"),"global mail after tick_start before tasks");
            check(log.stream().noneMatch(s->s.startsWith("plugin spy: mail ")),"same registered event does not broadcast");
            costs(0,9_500_000);
            post(host,300);post(host,301);host.startTick(6);eq(channels(log).size(),301,"first near-full callback per tick");
            host.startTick(7);eq(channels(log).size(),302,"second near-full callback next tick");eq(faults(log),0L,"one near-full callback no fault");
            costs(0,10_500_000);post(host,302);host.startTick(8);eq(faults(log),1L,"one truly slow callback still faults");
            costs(0,0);post(host,-1);host.startTick(9);
            eq(rows(log).getLast(),"4294967295 301 7","unsigned channel, failed write rolled back");
            eq(host.localMailState(),new PluginHost.LocalMailState(0,0,0,0,0),"drained local owner");
            var foreign=new java.util.concurrent.atomic.AtomicBoolean();
            var thread=Thread.ofVirtual().start(()->foreign.set(host.postTrustedLocalMessage("mail",8,new byte[]{7})));
            thread.join();check(!foreign.get(),"foreign local mail writer refused");
            eq(host.localMailState(),new PluginHost.LocalMailState(0,0,0,0,0),"foreign queue unchanged");
            post(host,9);
            var foreignTick=new java.util.concurrent.atomic.AtomicBoolean();
            var wrong=Thread.ofVirtual().start(()->{try{host.startTick(10);}catch(IllegalStateException expected){foreignTick.set(true);}});
            wrong.join();check(foreignTick.get(),"outstanding local mail cannot move tick owner");
            eq(host.tick(),9L,"wrong owner did not consume tick");eq(host.localMailState().queued(),1,"wrong owner did not consume mail");
            host.startTick(10);eq(channels(log).getLast(),9L,"current owner drains once");
        }
    }
    private static void cutoff(Path root,Map<String,Path> jars)throws Exception{
        var log=new ArrayList<String>();costs(10_000_000,0);
        try(var host=host(root,log,jars)){
            for(int i=1;i<=3;i++)post(host,i);host.startTick(1);
            eq(channels(log),List.of(),"no remaining budget after actual tick_start");eq(host.localMailState().retained(),3,"all held");
            post(host,4);host.startTick(2);eq(channels(log),List.of(),"second exhausted tick");eq(host.localMailState().retained(),4,"new mail after old");
            costs(0,0);host.startTick(3);eq(channels(log),List.of(1L,2L,3L,4L),"old-first native order");
            host.startTick(4);eq(channels(log).size(),4,"exact once");eq(faults(log),0L,"no time skip fault");
        }
    }
    private static void behind(Path root,Map<String,Path> jars)throws Exception{
        var log=new ArrayList<String>();costs(0,9_500_000);
        try(var host=host(root,log,jars)){
            for(int i=0;i<514;i++)post(host,i);host.startTick(1);
            eq(channels(log),List.of(0L),"one initial, no prior backlog");eq(host.localMailState().retained(),513,"native half-count crossing");
            host.startTick(2);eq(channels(log),List.of(0L,1L,2L),"crowded behind disables 90% grace");
            eq(faults(log),1L,"remaining budget fault");eq(host.localMailState().retained(),511,"two oldest tried");
            host.startTick(3);eq(rows(log).getLast(),"3 1 7","faulted write not published; below half returns grace");
            eq(host.localMailState().retained(),510,"one next tick");eq(faults(log),1L,"no new fault");
            host.unload("mail",false);eq(host.localMailState().retained(),0,"unload drops old retained owner");
            host.loadTrusted(jars.get("mail"));costs(0,0);post(host,7);host.startTick(4);
            eq(channels(log).getLast(),7L,"new plugin generation receives only new mail");
        }
    }
    private static void limits(Path root,Map<String,Path> jars)throws Exception{
        var logs=new ArrayList<String>();costs(10_000_000,0);
        try(var host=host(root.resolve("count"),logs,jars)){
            for(int i=0;i<1026;i++)post(host,i);host.startTick(1);
            eq(host.localMailState(),new PluginHost.LocalMailState(0,0,1024,1024,2),"native oldest hold count and drops");
            eq(logs.stream().filter(s->s.contains("Messages are being dropped:")).count(),1L,"single overflow warning");
            costs(0,0);host.startTick(2);eq(channels(logs),java.util.stream.LongStream.range(0,1024).boxed().toList(),"original retained messages exact");
            for(int i=0;i<2048;i++)post(host,i);
            check(!host.postTrustedLocalMessage("mail",2048,new byte[]{7}),"separate local fresh cap");
            host.unload("mail",false);eq(host.localMailState(),new PluginHost.LocalMailState(0,0,0,0,2),"queued generation removed");
        }
        costs(10_000_000,0);logs.clear();
        try(var host=host(root.resolve("bytes"),logs,jars)){
            byte[] payload=new byte[PluginEvent.MAX_EVENT_BYTES-4];
            for(int i=0;i<9;i++)check(host.postTrustedLocalMessage("mail",i,payload),"bounded fresh large row");
            host.startTick(1);
            eq(host.localMailState(),new PluginHost.LocalMailState(0,0,8,8*payload.length,1),"native retained byte cap");
            eq(logs.stream().filter(s->s.contains("Messages are being dropped:")).count(),1L,"one byte-overflow warning");
            host.unload("mail",false);eq(host.localMailState().retainedBytes(),0,"unload releases retained bytes");
        }
        costs(0,9_500_000);logs.clear();
        try(var host=host(root.resolve("behind-bytes"),logs,jars)){
            byte[] data=new byte[PluginEvent.MAX_EVENT_BYTES-4];
            for(int i=0;i<6;i++)check(host.postTrustedLocalMessage("mail",i,data),"large row");
            host.startTick(1);eq(host.localMailState().retained(),5,"half byte crossing");
            host.startTick(2);eq(faults(logs),1L,"byte-crowded behind same fault");
            eq(host.localMailState().retained(),3,"two tried after byte backlog");
            host.startTick(3);eq(faults(logs),1L,"below half bytes resumes grace");eq(host.localMailState().retained(),2,"one next");
        }
    }
    private static void realClock(Path root,Map<String,Path> jars)throws Exception{
        costs(0,0);var log=new ArrayList<String>();
        try(var host=new PluginHost(root,IDS,log::add,Duration.ofSeconds(2),5,Duration.ofSeconds(60))){
            host.loadTrusted(jars.get("mail"));post(host,17);post(host,18);
            var cohort=new PluginCohortCallbacks(host,new calcite.runtime.PreparedCohortService.AfterTick(){
                public void beforeTick(long tick){eq(channels(log),List.of(17L,18L),"existing production cohort beforeTick reached mail first");}
                public boolean continuePlaying(long tick,List<calcite.runtime.PreparedCohortService.Player> players){return true;}
            });
            var result=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var tick=Thread.ofPlatform().start(()->{try{cohort.beforeTick(1);}catch(Throwable bad){result.set(bad);}});
            tick.join();if(result.get()!=null)throw new AssertionError("first tick startup owner transfer",result.get());
            check(!host.postTrustedLocalMessage("mail",19,new byte[]{7}),"old startup owner cannot post after handoff");
            eq(channels(log),List.of(17L,18L),"real default monotonic JVM owner callback");
            eq(faults(log),0L,"no actual fault");
        }
    }
    private static Map<String,Path> jars(Path root)throws Exception{
        Path source=Files.createDirectories(root.resolve("source/fixture")).resolve("MailFixture.java");
        Files.writeString(source,SOURCE);Path classes=Files.createDirectories(root.resolve("classes"));
        var compiler=ToolProvider.getSystemJavaCompiler();check(compiler!=null,"actual JDK fixture");
        eq(compiler.run(null,null,null,"-source","21","-target","21","-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),source.toString()),0,"compile real ServiceLoader fixture");
        var out=new HashMap<String,Path>();
        for(String id:IDS){
            var manifest=new Manifest();var a=manifest.getMainAttributes();
            a.put(Attributes.Name.MANIFEST_VERSION,"1.0");
            a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");a.putValue("Calcite-Java-SPI","1");
            a.putValue("Calcite-Capabilities",id.equals("bare")?"":"events,persistence");a.putValue("Calcite-Requires","");
            Path jar=root.resolve(id+".jar");out.put(id,jar);
            try(var zip=new JarOutputStream(Files.newOutputStream(jar),manifest)){
                zip.putNextEntry(new JarEntry("fixture/MailFixture.class"));Files.copy(classes.resolve("fixture/MailFixture.class"),zip);zip.closeEntry();
                zip.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
                zip.write("fixture.MailFixture\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            }
        }
        return out;
    }
    public static void main(String[] args)throws Exception{
        Path tmp=Files.createTempDirectory("stock-local-plugin-mail");
        try{
            var jars=jars(tmp);spread(tmp.resolve("spread"),jars);cutoff(tmp.resolve("cutoff"),jars);behind(tmp.resolve("behind"),jars);
            limits(tmp.resolve("limits"),jars);realClock(tmp.resolve("wall"),jars);
        }finally{
            for(String key:List.of("advance","tick-cost","mail-cost"))System.clearProperty(PREFIX+key);
            try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("actual trusted ServiceLoader local mail: native 300/70/70/70/70/20, cutoff FIFO, 9.5/10.5ms faults, half count/bytes, 1024/8MiB retention, immutable target/rollback/unload, real-wall callbacks passed");
    }
}

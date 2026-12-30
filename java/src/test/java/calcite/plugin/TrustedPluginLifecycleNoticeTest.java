package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;

/** Native loader lifecycle traces against actual isolated SPI JAR incarnations. */
public final class TrustedPluginLifecycleNoticeTest {
    private static final PluginDataKey TRACE=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"lifecycle");
    private static final String FIXTURE="""
            package fixture;
            import calcite.plugin.*;
            import java.nio.charset.StandardCharsets;
            import java.util.*;
            public final class Life implements CalcitePlugin {
                private static final PluginDataKey TRACE=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"lifecycle");
                private static byte[] bytes(String v){return v.getBytes(StandardCharsets.UTF_8);}
                private static String text(byte[] b){return new String(b,StandardCharsets.UTF_8);}
                public void onLoad(PluginContext c){
                    if(c.pluginId().equals("bad"))throw new IllegalStateException("planned failed activation");
                    for(var priority:List.of(PluginContext.Priority.EARLY,PluginContext.Priority.OBSERVE)){
                        c.subscribe("plugin_enabled",priority,x->observe(x,false,priority));
                        c.subscribe("plugin_disabled",priority,x->observe(x,true,priority));
                    }
                    c.subscribe("player_move_block",PluginContext.Priority.NORMAL,x->{
                        if(x.pluginId().equals("subject"))throw new IllegalStateException("planned fault");
                    });
                }
                private static void observe(PluginContext c,boolean disabled,PluginContext.Priority priority){
                    var event=c.currentEvent();var fields=event.fields();
                    String who=c.pluginId(),id=text(fields.get("plugin"));
                    if(!fields.keySet().equals(disabled?Set.of("plugin","reason"):Set.of("plugin"))
                            ||who.equals(id)||event.scope()!=PluginEvent.Scope.GLOBAL||event.cancellable()
                            ||event.cancelled()||!event.mutableFields().isEmpty()||c.phase()!=PluginContext.Phase.EVENT)
                        throw new AssertionError("non-native lifecycle receipt");
                    try{c.setCancelled(true);throw new AssertionError("cancelled lifecycle");}catch(IllegalStateException expected){}
                    try{c.replaceField("plugin",bytes("another"));throw new AssertionError("mutated lifecycle");}
                    catch(IllegalArgumentException|IllegalStateException expected){}
                    String reason=disabled?text(fields.get("reason")):"";
                    if(who.equals("trap")&&id.equals("subject")&&reason.equals("faults"))
                        throw new IllegalStateException("planned notice fault");
                    String line=who+" "+(priority==PluginContext.Priority.EARLY?"early":"observe")+" "+
                            (disabled?"-"+id+" "+reason:"+"+id);
                    c.log(line);c.write(TRACE,bytes(c.read(TRACE).map(Life::text).orElse("")+line+"\\n"));
                }
            }
            """;
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean valid,String error){if(!valid)throw new AssertionError(error);}
    private static Path fixture(Path dir)throws Exception{return fixture(dir,FIXTURE);}
    private static Path fixture(Path dir,String code)throws Exception{
        var source=dir.resolve("Life.java");Files.writeString(source,code);
        var classes=Files.createDirectory(dir.resolve("classes"));
        eq(ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),source.toString()),0);
        return classes;
    }
    private static Path jar(Path dir,Path classes,String id,String requires,String caps)throws Exception{
        var path=dir.resolve(id+".jar");var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Java-SPI","1");a.putValue("Calcite-Capabilities",caps);a.putValue("Calcite-Requires",requires);
        var staged=Files.createTempFile(dir,id,".stage");
        try(var out=new JarOutputStream(Files.newOutputStream(staged),manifest)){
            out.putNextEntry(new JarEntry("fixture/Life.class"));Files.copy(classes.resolve("fixture/Life.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.Life\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        Files.move(staged,path,StandardCopyOption.REPLACE_EXISTING);
        return path;
    }
    private static void cut(List<String> log,List<String> trace,String cut){
        for(var line:log){
            int sep=line.indexOf(": ");
            if(line.matches("plugin [a-z]+: [a-z]+ (early|observe) [+-].*"))trace.add(cut+"\t"+line.substring(sep+2));
            else if(line.matches("plugin [a-z]+ disabled: [0-9]+ recent faults"))
                trace.add(cut+"\ttrip "+line.substring(7,line.indexOf(" disabled:"))+" failed");
        }
        log.clear();
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(TrustedPluginLifecycleNoticeTest.class.getResourceAsStream("/calcite/plugin/trusted-plugin-lifecycle-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    private static void cold(Path store,List<String> trace,String plugin)throws Exception{
        String expected=String.join("\n",trace.stream().map(s->s.substring(s.indexOf('\t')+1))
                .filter(s->s.startsWith(plugin+" ")).toList())+"\n";
        var actual=new PluginDataStore(store.resolve(plugin),true).get(TRACE).orElseThrow();
        check(Arrays.equals(expected.getBytes(StandardCharsets.UTF_8),actual),"cold lifecycle record: "+plugin);
    }
    private static void explicitRetirement(Path dir,Path classes,String caps)throws Exception{
        var local=Files.createDirectory(dir.resolve("local"));
        var bad=fixture(Files.createDirectory(local.resolve("bad")),FIXTURE.replace("equals(\"bad\")","equals(\"peer\")"));
        var watch=jar(local,classes,"watch","",caps);var peer=jar(local,classes,"peer","watch",caps);
        var log=new ArrayList<String>();var trace=new ArrayList<String>();var store=local.resolve("data");
        try(var host=new PluginHost(store,Set.of("watch","peer"),log::add,Duration.ofSeconds(10),1,Duration.ofMinutes(1))){
            host.loadTrusted(watch);host.loadTrusted(peer);cut(log,trace,"load");eq(trace.size(),2);
            try{host.unload("watch",false);throw new AssertionError("dependent unload admitted");}
            catch(IllegalStateException expected){}
            cut(log,trace,"refused");eq(trace.size(),2);
            var old=host.localOwner("peer");jar(local,bad,"peer","watch",caps);
            var failed=host.reloadTrustedLocal("peer");
            check(failed.changed()&&failed.replacement().isEmpty()&&failed.failure().isPresent()&&!old.getAsBoolean(),"existing failed activation boundary");
            cut(log,trace,"retired");
            eq(trace.subList(2,4),List.of("retired\twatch early -peer unload","retired\twatch observe -peer unload"));
            host.loadTrusted(jar(local,classes,"peer","watch",caps));cut(log,trace,"load");
            eq(host.unload("peer",false),List.of("peer"));cut(log,trace,"unload");
            eq(trace.subList(6,8),List.of("unload\twatch early -peer unload","unload\twatch observe -peer unload"));
        }
        cut(log,trace,"shutdown");eq(trace.size(),8);cold(store,trace,"watch");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("trusted-life");
        try{
            var classes=fixture(dir);String caps="events,persistence";
            var watch=jar(dir,classes,"watch","",caps);var peer=jar(dir,classes,"peer","watch",caps);
            var trap=jar(dir,classes,"trap","peer",caps);var subject=jar(dir,classes,"subject","trap",caps);
            var untrusted=jar(dir,classes,"untrusted","",caps);var bad=jar(dir,classes,"bad","",caps);
            var log=new ArrayList<String>();var trace=new ArrayList<String>();var store=dir.resolve("data");
            var allowed=Set.of("watch","peer","trap","subject","bad");
            try(var host=new PluginHost(store,allowed,log::add,Duration.ofSeconds(10),1,Duration.ofMinutes(1))){
                var report=host.loadTrusted(List.of(subject,trap,peer,watch));
                eq(report.loaded().stream().map(PluginHost.PluginInfo::id).toList(),List.of("watch","peer","trap","subject"));
                eq(report.rejected(),Map.of());cut(log,trace,"startup");
                for(var denied:List.of(untrusted,bad))try{host.loadTrusted(denied);throw new AssertionError("invalid activation succeeded");}catch(java.io.IOException expected){}
                int before=trace.size();cut(log,trace,"refused");eq(trace.size(),before);
                var prior=host.localOwner("subject");
                // Refused capability change keeps exact old owner and no notices.
                jar(dir,classes,"subject","trap","events");var refused=host.reloadTrustedLocal("subject");
                check(!refused.changed()&&refused.failure().isPresent()&&prior.getAsBoolean(),"reload admission changed");
                cut(log,trace,"refused");eq(trace.size(),before);jar(dir,classes,"subject","trap",caps);
                var reloaded=host.reloadTrustedLocal("subject");
                check(reloaded.changed()&&reloaded.failure().isEmpty()&&reloaded.replacement().orElseThrow().enabled(),"reload failed");
                check(!prior.getAsBoolean()&&host.localOwner("subject").getAsBoolean(),"old/new incarnation not transitioned");
                cut(log,trace,"reload");
                host.advanceTick(1);
                host.dispatch(new PluginEvent("player_move_block",PluginEvent.Scope.REGION,true,Map.of(),Set.of()));
                check(host.plugins().stream().filter(p->p.id().equals("subject")).noneMatch(PluginHost.PluginInfo::enabled),"native subject not disabled");
                cut(log,trace,"fault");
                host.advanceTick(2);cut(log,trace,"next");
                check(host.plugins().stream().filter(p->p.id().equals("trap")).noneMatch(PluginHost.PluginInfo::enabled),"notice did not fault trap");
                host.advanceTick(3);cut(log,trace,"silent");
            }
            cut(log,trace,"shutdown");
            if(args.length>0){for(var line:trace)System.out.println(line);}
            else eq(trace,nativeTrace());
            for(var id:List.of("watch","peer","trap","subject")){
                if(trace.stream().anyMatch(s->s.contains("\t"+id+" ")))cold(store,trace,id);
            }
            explicitRetirement(dir,classes,caps);
            var notices=trace.stream().filter(s->!s.contains("\ttrip ")).count();
            System.out.println(notices+" exact native lifecycle priority receipts; fault queue and real replacement; explicit retirement/failure, cold physical listener records");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

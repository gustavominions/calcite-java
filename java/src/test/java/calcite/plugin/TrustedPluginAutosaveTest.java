package calcite.plugin;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.test.StandaloneSkip;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;

/** Actual stock countdown, plugin event, and physical saved record on the same world owner. */
public final class TrustedPluginAutosaveTest {
    private static final PluginDataKey SAVES=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"Saves");
    private static final String FIXTURE="""
            package fixture;
            import calcite.plugin.*;
            import java.util.*;
            public final class SaveProbe implements CalcitePlugin {
                private static final PluginDataKey SAVES=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"Saves");
                public void onLoad(PluginContext c){
                    c.subscribe("autosave",PluginContext.Priority.EARLY,x->{
                        verify(x);
                        byte[] prev=x.read(SAVES).orElse(new byte[0]);
                        int count=prev.length==0?1:(prev[8]&255)+1;
                        byte[] next={10,3,0,1,110,0,0,0,(byte)count,0};
                        x.write(SAVES,next);
                        if(!Arrays.equals(x.read(SAVES).orElseThrow(),next))throw new AssertionError("transaction");
                        x.log("early "+count+" "+x.tick());
                    });
                    c.subscribe("autosave",PluginContext.Priority.OBSERVE,x->{
                        verify(x);
                        byte[] current=x.read(SAVES).orElseThrow();
                        x.log("observe "+(current[8]&255)+" "+x.tick());
                    });
                }
                private static void verify(PluginContext c){
                    var event=c.currentEvent();
                    if(event.scope()!=PluginEvent.Scope.GLOBAL||event.cancellable()||event.cancelled()||
                            !event.fields().isEmpty()||!event.mutableFields().isEmpty()||c.phase()!=PluginContext.Phase.EVENT||c.tick()<=0||
                            c.readWorldState("minecraft:overworld").isEmpty())throw new AssertionError("native active context");
                    try{c.setCancelled(true);throw new AssertionError("cancelled autosave");}catch(IllegalStateException expected){}
                }
            }
            """;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static Path plugin(Path root)throws Exception{
        var source=root.resolve("SaveProbe.java");Files.writeString(source,FIXTURE);
        var classes=Files.createDirectory(root.resolve("classes"));
        eq(ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),source.toString()),0);
        var manifest=new Manifest();var a=manifest.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION,"1.0");a.putValue("Calcite-Plugin-Id","saveprobe");a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Java-SPI","1");a.putValue("Calcite-Capabilities","events,persistence");a.putValue("Calcite-Requires","");
        var jar=root.resolve("saveprobe.jar");try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/SaveProbe.class"));Files.copy(classes.resolve("fixture/SaveProbe.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.SaveProbe\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static List<String> nativeTrace()throws Exception{
        try(var in=Objects.requireNonNull(TrustedPluginAutosaveTest.class.getResourceAsStream("/calcite/plugin/trusted-plugin-autosave-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
    }
    private static byte[] disk(Path data)throws Exception{
        return new PluginDataStore(data.resolve("saveprobe"),true).get(SAVES).orElseThrow();
    }
    private static void diskRow(Path data,List<String> trace,String cut,int count)throws Exception{
        byte[] actual=disk(data),wanted={10,3,0,1,110,0,0,0,(byte)count,0};
        check(Arrays.equals(actual,wanted),"actual cold plugin record");
        trace.add(cut+"\tdisk "+HexFormat.of().formatHex(actual));
    }
    private static List<String> notices(List<String> log){
        return log.stream().filter(l->l.startsWith("plugin saveprobe: ")).map(l->l.substring("plugin saveprobe: ".length())).toList();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        var assets=Path.of(config);var temp=Files.createTempDirectory("trusted-stock-autosave");
        try{
            var world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var data=world.resolve("trusted-plugin-data");var log=new ArrayList<String>();var trace=new ArrayList<String>();
            var rate=new TickRate();var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var policy=new PreparedCohortService.Policy("stock-autosave",new UUID(80,1),32,true,rate,()->17L,2,500,Duration.ofSeconds(8));
            try(var host=new PluginHost(data,Set.of("saveprobe"),log::add,Duration.ofSeconds(10),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new java.net.InetSocketAddress("127.0.0.1",0),200,30000,2)){
                host.loadTrusted(plugin(temp));
                var actions=new PreparedCohortService.AfterTick(){
                    PreparedCohortService.TicketedWorld owner;int turns,cuts;long tick;
                    byte[] oldLevel;
                    public void worldOpened(PreparedCohortService.TicketedWorld actual)throws java.io.IOException{
                        owner=actual;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);
                        owner.bringAutosaveForward(2);
                    }
                    @Override public boolean continuePlaying(long current,List<PreparedCohortService.Player> players)throws java.io.IOException{
                        eq(players,List.of());tick=current;turns++;
                        try{
                            switch(turns){
                                case 1->{eq(cuts,0);eq(notices(log),List.of());owner.checkpointLocalWorld();
                                    check(!Files.exists(data.resolve("saveprobe/records-v1.bin")),"manual save fired autosave");}
                                case 2->{eq(cuts,0);oldLevel=Files.readAllBytes(world.resolve("level.dat"));}
                                case 3->{eq(cuts,1);eq(disk(data)[8],(byte)1);eq(notices(log).size(),2);}
                                case 4->{eq(cuts,1);owner.bringAutosaveForward(1);oldLevel=Files.readAllBytes(world.resolve("level.dat"));}
                                case 5->{eq(cuts,2);eq(disk(data)[8],(byte)2);eq(notices(log).size(),4);
                                    // A stopped turn must not run an otherwise-due autosave.
                                    owner.bringAutosaveForward(1);return false;}
                                default->throw new AssertionError("unexpected turn "+turns);
                            }
                            return true;
                        }catch(Exception e){throw new java.io.IOException(e);}
                    }
                    @Override public void stockAutosave()throws java.io.IOException{
                        try{
                            cuts++;
                            eq(host.tick(),tick);eq(turns,cuts==1?2:4);
                            var rows=notices(log);eq(rows.size(),cuts*2);
                            String cut=cuts==1?"first":"second";
                            eq(rows.get(cuts*2-2),"early "+cuts+" "+tick);eq(rows.get(cuts*2-1),"observe "+cuts+" "+tick);
                            trace.add(cut+"\tearly "+cuts);trace.add(cut+"\tobserve "+cuts);
                            diskRow(data,trace,cut,cuts);
                            // The callback and physical plugin record are settled
                            // before this actual world metadata cut publishes.
                            check(Arrays.equals(oldLevel,Files.readAllBytes(world.resolve("level.dat"))),"world target changed before autosave callback");
                        }catch(Exception e){throw new java.io.IOException(e);}
                    }
                };
                var callbacks=new PluginCohortCallbacks(host,actions);
                var result=PreparedCohortService.runWithTicketedWorld(listener,world,registry,(n,d,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("fixture has no admitted peer");},callbacks,factory,pub);
                eq(actions.turns,5);eq(actions.cuts,2);eq(result.exits(),List.of());eq(notices(log).size(),4);
                check(log.stream().noneMatch(l->l.contains(" failed:")),"observer fault: "+log);
            }
            diskRow(data,trace,"shutdown",2);
            try(var cold=SavedWorldStart.open(world)){check(cold.metadata().name().equals("world"),"cold world root");}
            if(args.length>0)for(var line:trace)System.out.println(line);else eq(trace,nativeTrace());
            System.out.println("2 native autosave cuts / 4 immutable callbacks, 3 exact cold plugin records, manual/timer/terminal cuts silent, actual world reopened");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

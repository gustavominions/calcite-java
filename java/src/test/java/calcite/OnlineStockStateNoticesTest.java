package calcite;

import calcite.runtime.*;
import calcite.plugin.*;
import calcite.wire.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.*;
import java.time.Duration;
import javax.tools.ToolProvider;

public final class OnlineStockStateNoticesTest {
    private static final String OVER="minecraft:overworld";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path plugin(Path tmp)throws Exception {
        var src=Files.createDirectories(tmp.resolve("src/fixture")).resolve("StateProbe.java");
        Files.writeString(src,"""
            package fixture;
            import java.nio.*;
            import java.nio.charset.StandardCharsets;
            import calcite.plugin.*;
            public final class StateProbe implements CalcitePlugin{
              public void onLoad(PluginContext c){
                c.subscribe("world_state_change",PluginContext.Priority.NORMAL,this::event);
                c.subscribe("game_rule_change",PluginContext.Priority.NORMAL,this::event);
              }
              private String text(byte[] b){return new String(b,StandardCharsets.UTF_8);}
              private long val(byte[] b){var w=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);return b.length==4?w.getInt():w.getLong();}
              private void event(PluginContext c){
                var e=c.currentEvent();if(e.cancellable()||e.scope()!=PluginEvent.Scope.GLOBAL)throw new AssertionError();
                var f=e.fields();boolean rule=e.name().equals("game_rule_change");
                c.log(rule?"rule "+text(f.get("rule"))+" "+val(f.get("cause"))+" "+text(f.get("before"))+" "+text(f.get("after")):
                  "world "+text(f.get("world"))+" "+val(f.get("what"))+" "+val(f.get("cause"))+" "+val(f.get("before"))+" "+val(f.get("after")));
              }
            }
            """);
        var classes=Files.createDirectories(tmp.resolve("classes"));var compiler=ToolProvider.getSystemJavaCompiler();
        check(compiler!=null&&compiler.run(null,null,null,"-source","21","-target","21","-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"compile trusted plugin");
        var manifest=new Manifest();var a=manifest.getMainAttributes();a.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        a.putValue("Calcite-Plugin-Id","state-probe");a.putValue("Calcite-Plugin-Version","1.0.0");
        a.putValue("Calcite-Java-SPI","1");a.putValue("Calcite-Capabilities","events");
        var path=tmp.resolve("state-probe.jar");
        try(var jar=new JarOutputStream(Files.newOutputStream(path),manifest)){
            jar.putNextEntry(new JarEntry("fixture/StateProbe.class"));Files.copy(classes.resolve("fixture/StateProbe.class"),jar);jar.closeEntry();
            jar.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));jar.write("fixture.StateProbe\n".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        return path;
    }
    private static List<String> rows(List<String> log){return log.stream().filter(s->s.startsWith("plugin state-probe: ")).map(s->s.substring(20)).toList();}
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("stock-state-notices");var root=tmp.resolve("world");var log=new ArrayList<String>();
        try{
            StockWorldInitializer.createFlat(root,assets,42L);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var runs=new java.util.concurrent.atomic.AtomicBoolean(false);
            var jar=plugin(tmp);
            try(var save=SavedWorldStart.open(root);var host=new PluginHost(tmp.resolve("data"),Set.of("state-probe"),log::add,Duration.ofSeconds(1),2,Duration.ofMinutes(1))){
                host.loadTrusted(jar);
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},runs::get,true,false,dim->501L);
                try(var world=factory.open(save)){
                    world.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);world.bindFunctionRunner(ignored->{});
                    var callbacks=new PluginCohortCallbacks(host,(tick,players)->true);
                    callbacks.worldOpened(world);callbacks.beforeTick(1);callbacks.continuePlaying(1,List.of());
                    check(rows(log).isEmpty(),"startup silent");
                    world.changeClock(OVER,false,12000);world.changeClock(OVER,false,13000);
                    world.setGameRule("pvp",0);world.setGameRule("pvp",1);
                    world.setGameRule("spawn_mobs",0);world.setGameRule("spawn_mobs",0);
                    world.changeDifficulty(PlayJoinPackets.Difficulty.HARD);
                    world.changeWeather(OVER,StockWeatherCommands.Kind.RAIN,OptionalInt.of(1200));
                    check(rows(log).isEmpty(),"before barrier silent");
                    callbacks.continuePlaying(1,List.of());
                    var batch=rows(log);
                    check(batch.stream().filter(s->s.contains(" "+OVER+" 0 0 ")).toList().equals(List.of("world "+OVER+" 0 0 0 13000")),"time coalesced "+batch);
                    check(batch.stream().noneMatch(s->s.contains("pvp")||s.contains(" 3 0 ")),"return-to-prior suppressed "+batch);
                    check(batch.contains("rule minecraft:spawn_mobs 0 true false"),"rule "+batch);
                    check(batch.contains("world "+OVER+" 4 0 1 0"),"spawn "+batch);
                    check(batch.contains("world "+OVER+" 2 0 2 3"),"difficulty "+batch);
                    check(batch.contains("world "+OVER+" 1 0 0 1"),"rain "+batch);
                    int previous=batch.size();
                    runs.set(true);callbacks.beforeTick(2);world.tick();callbacks.continuePlaying(2,List.of());
                    check(rows(log).size()==previous,"ordinary time passing produces no notice "+rows(log));
                    world.changeClock(OVER,false,13000);world.setGameRule("advance_time",0);
                    check(world.skipNight(OVER)==false,"sleep refused");
                    world.setGameRule("advance_time",1);world.skipNight(OVER);
                    callbacks.continuePlaying(2,List.of());
                    check(rows(log).stream().anyMatch(s->s.equals("world "+OVER+" 0 1 13001 24000")),"sleep retained latest cause "+rows(log));
                }
            }
            System.out.println("trusted SPI actual owner notice delivery, coalescing and silent ticking passed");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

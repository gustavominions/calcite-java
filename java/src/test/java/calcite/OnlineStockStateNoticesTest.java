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
                c.subscribe("tick_start",PluginContext.Priority.NORMAL,this::read);
              }
              private String text(byte[] b){return new String(b,StandardCharsets.UTF_8);}
              private long val(byte[] b){var w=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);return b.length==4?w.getInt():w.getLong();}
              private void read(PluginContext c){
                var s=c.readWorldState("minecraft:overworld").orElseThrow();
                var n=c.readWorldState("minecraft:the_nether").orElseThrow();
                if(n.time()!=0||n.dayLength()!=0||n.has(StockWorldState.HAS_CLOCK)||!n.has(StockWorldState.FIXED_TIME))throw new AssertionError("clockless Nether");
                if(s.dayLength()!=24000||s.day()!=Math.floorDiv(s.time(),24000)||!s.has(StockWorldState.HAS_CLOCK)
                      ||!s.has(StockWorldState.HAS_WEATHER)||s.has(StockWorldState.FIXED_TIME))throw new AssertionError("overworld flags");
                var flag=c.readWorldGameRule("minecraft:overworld","minecraft:pvp").orElseThrow();
                if(!flag.equals(Boolean.toString(s.has(StockWorldState.PVP)))||
                   !c.readWorldGameRule("minecraft:overworld","pvp").orElseThrow().equals(flag)||
                   c.readWorldGameRule("minecraft:overworld","almanac:pvp").isPresent()||
                   c.readWorldGameRule("minecraft:overworld","keepInventory").isPresent()||
                   c.readWorldState("fixture:absent").isPresent())throw new AssertionError("rule view");
                c.log("read "+s.time()+" "+s.day()+" "+s.moonPhase()+" "+s.difficulty()+" "+s.flags()+" "+flag);
              }
              private void event(PluginContext c){
                var e=c.currentEvent();if(e.cancellable()||e.scope()!=PluginEvent.Scope.GLOBAL)throw new AssertionError();
                var f=e.fields();boolean rule=e.name().equals("game_rule_change");
                if(!rule&&val(f.get("cause"))==3){
                  var now=c.readWorldState(text(f.get("world"))).orElseThrow();
                  long what=val(f.get("what")), after=val(f.get("after"));
                  long read=what==0?now.time():what==1?(now.flags()&3):what==2?now.difficulty():
                        what==3?(now.has(StockWorldState.PVP)?1:0):what==4?(now.has(StockWorldState.SPAWNING)?1:0):
                        (now.has(StockWorldState.TIME_RUNNING)?1:0);
                  if(read!=after)throw new AssertionError("committed plugin read "+read+" != "+after);
                }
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
    private static List<String> rows(List<String> log){return log.stream().filter(s->s.startsWith("plugin state-probe: ")).map(s->s.substring(20)).filter(s->!s.startsWith("read ")).toList();}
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
                    check(rows(log).stream().anyMatch(s->s.equals("world "+OVER+" 0 1 13001 24000")),"sleep retained latest cause "+log);
                    var settings=new CalciteV1WorldPlayerServices(world,null);
                    var handle=CalciteV1.Handle.make(3,0,1).raw();
                    var directory=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,handle,OVER)),Map.of(),null);
                    var invocation=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,1),5,1);
                    var beforePlugin=world.readStockWorldState(OVER).orElseThrow();
                    int at=rows(log).size();
                    for(boolean commit:List.of(false,true)){
                      try(var loan=settings.begin("state-probe",invocation,directory,null,null)){
                        for(int[] edit:new int[][]{{196,42000},{196,48000},{193,0},{194,1},{195,1}}){
                          var args2=List.of(new CalciteV1HostServices.Argument("handle:world",handle,new byte[0]),
                            new CalciteV1HostServices.Argument(edit[0]==193||edit[0]==194?"u32":"i32",edit[1],new byte[0]));
                          check(loan.invoke(edit[0],args2).status()==0,"existing plugin setter "+edit[0]);
                        }
                        check(world.readStockWorldState(OVER).orElseThrow().equals(beforePlugin),"uncommitted rows unchanged");
                        loan.finish(commit);
                      }
                      if(!commit){
                        check(world.readStockWorldState(OVER).orElseThrow().equals(beforePlugin),"rolled back state");
                        callbacks.continuePlaying(2,List.of());
                        check(rows(log).size()==at,"rolled-back guest mutation silent");
                      }
                    }
                    var afterPlugin=world.readStockWorldState(OVER).orElseThrow();
                    check(afterPlugin.time()==48000&&afterPlugin.day()==2&&afterPlugin.moonPhase()==2&&afterPlugin.difficulty()==1&&
                         !afterPlugin.has(StockWorldState.PVP)&&afterPlugin.has(StockWorldState.SPAWNING),"exact committed local row "+afterPlugin);
                    check(world.readStockWorldGameRule(OVER,"pvp").orElseThrow().equals("false")&&
                          world.readStockWorldGameRule("minecraft:the_nether","pvp").orElseThrow().equals("true"),
                          "effective per-world pvp differs from global");
                    callbacks.continuePlaying(2,List.of());
                    var got=rows(log).subList(at,rows(log).size());
                    check(got.equals(List.of("world "+OVER+" 0 3 24000 48000",
                      "world "+OVER+" 3 3 1 0","world "+OVER+" 4 3 0 1","world "+OVER+" 2 3 3 1")),"native plugin cause and order "+got);
                    callbacks.beforeTick(3);
                    check(log.stream().anyMatch(x->x.contains("read 48000 2 2 1")),"live trusted callback reads committed native current state");
                }
            }
            try(var reopened=SavedWorldStart.open(root)){
                var clocks=reopened.stockClockStart().clocks();
                long local=clocks.effective(OVER).clocks().stream().filter(c->c.name().equals(OVER)).findFirst().orElseThrow().totalTicks();
                long shared=clocks.global().clocks().stream().filter(c->c.name().equals(OVER)).findFirst().orElseThrow().totalTicks();
                var border=reopened.borderSettings().get(OVER);
                check(local==48000&&shared==24000&&Boolean.FALSE.equals(border.pvp())&&
                      Boolean.TRUE.equals(border.spawning())&&border.difficulty()==PlayJoinPackets.Difficulty.EASY,
                      "cold exact plugin world state "+local+" "+shared+" "+border);
            }
            System.out.println("trusted SPI actual owner read rows and native cause3 plugin mutation notices; rollback silent, coalesced, physical cold state exact");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

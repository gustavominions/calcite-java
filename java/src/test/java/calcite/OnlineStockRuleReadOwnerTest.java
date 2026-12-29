package calcite;

import calcite.plugin.*;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native world_row/rules_now through the actual ordinary stock world factory.
 * Source rule text fixture is src/world/game_rule_map.calx's 59 rows. */
public final class OnlineStockRuleReadOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static volatile long consumed;
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void bench(PreparedCohortService.TicketedWorld world){
        final int warm=15_000,rounds=150_000;
        var dims=List.of(OVER,NETHER,END);
        long sum=0;
        for(int n=0;n<warm;n++)sum+=world.readStockWorldGameRule(dims.get(n%3),"max_command_forks").orElseThrow().hashCode();
        var bean=java.lang.management.ManagementFactory.getThreadMXBean();
        var allocation=bean instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()
                &&a.isThreadAllocatedMemoryEnabled()?a:null;
        long thread=Thread.currentThread().threadId();
        long from=allocation==null?-1:allocation.getThreadAllocatedBytes(thread),now=System.nanoTime();
        for(int n=0;n<rounds;n++)sum+=world.readStockWorldGameRule(dims.get(n%3),"max_command_forks").orElseThrow().hashCode();
        long end=System.nanoTime(),to=allocation==null?-1:allocation.getThreadAllocatedBytes(thread);
        consumed=sum;
        System.out.printf(Locale.ROOT,"actual read owner %,d calls %.3f ms allocated %d checksum %d%n",
                rounds,(end-now)/1e6,from<0?-1:to-from,consumed);
    }
    private static Map<String,String> nativeRules()throws Exception{
        var rows=new LinkedHashMap<String,String>();
        try(var stream=Objects.requireNonNull(OnlineStockRuleReadOwnerTest.class.getResourceAsStream("stock-world-rule-text-source.tsv"))){
            for(String line:new String(stream.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var p=line.split("\t");rows.put(p[0],p[1]);
            }
        }
        eq(rows.size(),59);return rows;
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var temp=Files.createTempDirectory("stock-rule-read-owner");
        var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42L);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            boolean benchOnly=Arrays.asList(args).contains("--bench-only");
            PreparedCohortService.TicketedWorld retired=null;
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var world=factory.open(save)){
                    retired=world;
                    world.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);world.bindFunctionRunner(ignored->{});
                    if(benchOnly){bench(world);return;}
                    var firstForeign=new java.util.concurrent.atomic.AtomicBoolean();
                    var early=Thread.ofVirtual().start(()->{
                        try{world.readStockWorldGameRule(OVER,"max_command_forks");}
                        catch(IllegalStateException expectedFailure){firstForeign.set(true);}
                    });early.join();check(firstForeign.get(),"foreign first publication refused");
                    var all=nativeRules();var expected=new LinkedHashMap<>(all);expected.remove("max_minecart_speed");
                    var stock=world.stockGameRules();
                    var initial=stock.shownSnapshot();
                    eq(initial,expected);check(initial==stock.shownSnapshot(),"shared native rule text publication");
                    try{initial.put("pvp","false");throw new AssertionError("mutable rule projection");}
                    catch(UnsupportedOperationException ignored){}
                    for(String realm:List.of(OVER,NETHER,END)){
                        for(var e:all.entrySet()){
                            String value=e.getKey().equals("max_minecart_speed")?null:e.getValue();
                            for(String prefix:List.of("","minecraft:",":"))
                                eq(world.readStockWorldGameRule(realm,prefix+e.getKey()),Optional.ofNullable(value));
                        }
                        eq(world.readStockWorldGameRule(realm,"invalid:random_tick_speed"),Optional.empty());
                        eq(world.readStockWorldGameRule(realm,"minecraft:randomTickSpeed"),Optional.empty());
                    }
                    eq(world.readStockWorldState("test:absent"),Optional.empty());
                    eq(world.readStockWorldGameRule("test:absent","pvp"),Optional.empty());
                    var forbidden=new java.util.concurrent.atomic.AtomicBoolean();
                    var foreign=Thread.ofVirtual().start(()->{
                        try{world.readStockWorldGameRule(OVER,"max_command_forks");}
                        catch(IllegalStateException expectedFailure){forbidden.set(true);}
                    });foreign.join();check(forbidden.get(),"foreign current shared-rule read refused");
                    var n=world.readStockWorldState(NETHER).orElseThrow();var e=world.readStockWorldState(END).orElseThrow();
                    check(n.time()==0&&n.day()==0&&n.dayLength()==0&&!n.has(StockWorldState.HAS_CLOCK)&&n.has(StockWorldState.FIXED_TIME),"clockless fixed Nether");
                    check(e.dayLength()==0&&e.has(StockWorldState.HAS_CLOCK)&&e.has(StockWorldState.FIXED_TIME),"End own clock");
                    var before=world.readStockWorldState(OVER).orElseThrow();
                    eq(before.dayLength(),24000);eq(before.moonPhase(),0);
                    world.changeClock(OVER,false,48000);
                    world.changeClock(END,false,1234);
                    var time=world.readStockWorldState(OVER).orElseThrow();
                    eq(time.time(),48000L);eq(time.day(),2L);eq(time.moonPhase(),2);
                    eq(world.readStockWorldState(END).orElseThrow().time(),1234L);
                    world.changeWeather(OVER,StockWeatherCommands.Kind.RAIN,OptionalInt.of(1200));
                    var wet=world.readStockWorldState(OVER).orElseThrow();check(wet.has(StockWorldState.RAINING)&&wet.has(StockWorldState.HAS_WEATHER),"actual effective weather");eq(wet.moonPhase(),2);
                    check(world.setGameRule("max_command_forks",12345),"accepted shared numeric update");
                    var after=stock.shownSnapshot();
                    check(initial!=after&&after==stock.shownSnapshot(),"new current publication once");
                    eq(initial.get("max_command_forks"),"65536");eq(after.get("max_command_forks"),"12345");
                    for(String realm:List.of(OVER,NETHER,END))eq(world.readStockWorldGameRule(realm,"max_command_forks"),Optional.of("12345"));
                    check(!world.setGameRule("max_command_forks",12345)&&after==stock.shownSnapshot(),"same-value publication unchanged");
                    world.setGameRule("advance_time",0);
                    for(String realm:List.of(OVER,NETHER,END)){
                        eq(world.readStockWorldGameRule(realm,"advance_time"),Optional.of("false"));
                        check(!world.readStockWorldState(realm).orElseThrow().has(StockWorldState.TIME_RUNNING),"native global advance_time flag");
                    }
                    // Existing admitted trusted local setters only; local flags don't rewrite shared rule strings.
                    var services=new CalciteV1WorldPlayerServices(world,null);
                    var h=CalciteV1.Handle.make(3,0,1).raw();
                    var directory=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,h,OVER)),Map.of(),null);
                    var invocation=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,1),5,1);
                    try(var loan=services.begin("state-probe",invocation,directory,null,null)){
                        for(int id:new int[]{193,194})
                            eq(loan.invoke(id,List.of(new CalciteV1HostServices.Argument("handle:world",h,new byte[0]),
                                    new CalciteV1HostServices.Argument("u32",0,new byte[0]))).status(),0);
                        loan.finish(true);
                    }
                    for(String flag:List.of("pvp","spawn_mobs")){
                        eq(stock.shownSnapshot().get(flag),"true");
                        eq(world.readStockWorldGameRule(OVER,flag),Optional.of("false"));
                        eq(world.readStockWorldGameRule(NETHER,flag),Optional.of("true"));
                    }
                    bench(world);
                }
            }
            try{
                retired.readStockWorldGameRule(OVER,"max_command_forks");
                throw new AssertionError("retired world retained query authority");
            }catch(IllegalStateException expectedFailure){}
            try(var cold=SavedWorldStart.open(root)){
                var registry2=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var factory=new OnlineWorldFactory(assets,registry2,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var world=factory.open(cold)){
                    world.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);world.bindFunctionRunner(ignored->{});
                    eq(world.readStockWorldGameRule(OVER,"max_command_forks"),Optional.of("12345"));
                    eq(world.readStockWorldGameRule(OVER,"pvp"),Optional.of("false"));
                    eq(world.readStockWorldGameRule(NETHER,"pvp"),Optional.of("true"));
                    eq(world.readStockWorldState(OVER).orElseThrow().time(),48000L);
                    eq(world.readStockWorldState(END).orElseThrow().time(),1234L);
                }
            }
            var enabled=new StockGameRules(new calcite.wire.NbtCodec.CompoundTag(Map.of()),true);
            eq(enabled.shownSnapshot(),nativeRules()); // feature-specific 59th source text
            System.out.println("native rules_now: actual 3 ordinary worlds, 531 exact aliases, effective flags and clocks, immutable shared publications and cold state; 59th feature rule verified");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

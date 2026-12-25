package calcite;

import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;

public final class StockLevelRandomOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static final String EXPECTED="3825989d0649a37a2d8b5e094f9fb5e6cb738ecbabdab80292f3c0bbea079db9";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void yes(boolean yes,String text){if(!yes)throw new AssertionError(text);}

    public static void main(String[] args)throws Exception{
        String trace=trace();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(trace);return;}
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes(StandardCharsets.UTF_8)));
        eq(sha,EXPECTED);
        var stream=new StockLevelRandom(314159);
        var snapshot=stream.snapshot();
        try(var worker=Executors.newSingleThreadExecutor()){
            yes(worker.submit(()->{
                try{stream.nextInt();return false;}catch(IllegalStateException expected){return true;}
            }).get(),"foreign worker drew from level stream");
        }
        eq(stream.snapshot(),snapshot);
        System.out.println("Native level RNG seed+mixed draws: "+sha);
        var assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){
            calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");
            return;
        }
        owner(Path.of(assets));
    }

    private static String trace(){
        var out=new StringBuilder();
        for(long base:new long[]{1103,0,-1,-9223372036854775807L}){
            for(var name:List.of(OVER,NETHER,END,"custom:realm")){
                long seed=StockLevelRandom.dimensionSeed(base,name);
                var r=new StockLevelRandom(seed);
                out.append(base).append(':').append(name).append(':').append(seed).append(':')
                    .append(r.initialBlockRandom()).append('\n');
                for(int i=0;i<32;i++){
                    int a=r.nextInt(168001),b=r.nextInt(1073741825),c=r.nextInt(64),d=r.nextInt();
                    long e=r.nextLong();
                    int f=r.nextBoolean()?1:0;
                    String g=Integer.toUnsignedString(Float.floatToRawIntBits(r.nextFloat()));
                    String h=Long.toUnsignedString(Double.doubleToRawLongBits(r.nextDouble()));
                    String j=Long.toUnsignedString(Double.doubleToRawLongBits(r.nextGaussian()));
                    out.append(i).append(':').append(a).append(',').append(b).append(',').append(c).append(',').append(d)
                        .append(',').append(e).append(',').append(f).append(',').append(g).append(',').append(h)
                        .append(',').append(j).append(':').append(r.snapshot().seed()).append('\n');
                }
            }
        }
        long seed=StockLevelRandom.dimensionSeed(1103,OVER);
        var r=new StockLevelRandom(seed);
        var start=new SavedWorldStart.StockWeatherStart(new PreparedOverworldEnvironment.Weather(0,0,0,false,false,false),
                Map.of(),Set.of(OVER),true);
        var w=new StockWeatherCycle(start,Map.of(OVER,r));
        w.advance(OVER,true);
        var shared=w.snapshot().shared();
        out.append("weather:").append(shared.thunderTime()).append(',').append(shared.rainTime()).append(':')
                .append(r.snapshot().seed()).append('\n');
        return out.toString();
    }

    private static Object field(Object target,String name)throws Exception{
        var f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private static void owner(Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-level-random");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            // Native first weather tick starts with both timers zero, not default saved delays.
            StockWeatherPersistence.capture(root.resolve("data/minecraft/weather.dat"),Map.of()).checkpoint(
                    new SavedWorldWeather.Banks(new PreparedOverworldEnvironment.Weather(0,0,0,false,false,true),Map.of()),()->{});
            var requested=new ArrayList<String>();
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(dim,edit)->{},
                    ()->true,true,false,dim->{requested.add(dim);return StockLevelRandom.dimensionSeed(1103,dim);});
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                eq(new HashSet<>(requested),Set.of(OVER,NETHER,END));
                eq(requested.size(),3);
                var sources=new LinkedHashMap<String,StockLevelRandom>();
                for(String dim:requested){
                    var source=(StockLevelRandom)owner.commandLootRandom(dim).orElseThrow();
                    sources.put(dim,source);
                    long seed=StockLevelRandom.dimensionSeed(1103,dim);
                    // Actual simulation and fluid (block gameplay) owner use the
                    // precise same object exported by commandLootRandom.
                    var hooks=owner.liveHooks(dim).orElseThrow();
                    var method=hooks.world().getClass().getDeclaredMethod("simulation");
                    method.setAccessible(true);
                    var simulation=method.invoke(hooks.world());
                    yes(field(simulation,"levelRandom")==source,"simulation substituted the level random");
                    yes(field(field(hooks,"fluids"),"random")==source,"fluid owner substituted level random");
                    eq(field(simulation,"blockRandom"),(int)seed);
                    eq(source.snapshot().seed(),new WorldgenRandom.Legacy(seed).rawSeed());
                }
                owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("advance_weather",1);
                owner.stockGameRules().set("random_tick_speed",0);
                owner.settleBeforeGlobalPhase();
                owner.tick(); // actual first stock level tick: weather uses two level draws.
                var expected=new StockLevelRandom(StockLevelRandom.dimensionSeed(1103,OVER));
                eq(expected.nextInt(168001)+12000,48043);
                eq(expected.nextInt(168001)+12000,120668);
                eq(sources.get(OVER).snapshot(),expected.snapshot());
                // Distinct dimensions did not use Overworld's stream.
                for(String dim:List.of(NETHER,END))
                    eq(sources.get(dim).snapshot().seed(),new WorldgenRandom.Legacy(StockLevelRandom.dimensionSeed(1103,dim)).rawSeed());
                eq(owner.commandRandom(OVER,1073741825).orElseThrow(),expected.nextInt(1073741825));
                eq(owner.pluginSoundRandom(OVER).orElseThrow().getAsLong(),expected.nextLong());
                eq(owner.commandLootRandom(OVER).orElseThrow().nextFloat(),expected.nextFloat());
                eq(sources.get(OVER).snapshot(),expected.snapshot());
            }
            try(var reopened=SavedWorldStart.open(root)){
                var w=reopened.stockWeatherStart().shared();
                eq(w.thunderTime(),48043);eq(w.rainTime(),120668);
            }
            System.out.println("Actual stock factory: three independent native initial seeds; shared weather, simulation, fluid and command sources; exact first weather timers after physical save reopen");
        }finally{
            try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

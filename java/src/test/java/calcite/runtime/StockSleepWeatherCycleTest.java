package calcite.runtime;

import calcite.wire.PlayLevelInfoPackets;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.SavedWorldStart;
import calcite.world.WorldgenRandom;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Exact native reset and next normal weather turns, with independent seed and fade observations. */
public final class StockSleepWeatherCycleTest {
    private static final String OVER="minecraft:overworld",OTHER="minecraft:the_nether";
    private static void eq(Object a,Object b,String why){
        if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);
    }
    private static int bit(boolean b){return b?1:0;}
    private static long raw(float f){return Integer.toUnsignedLong(Float.floatToRawIntBits(f));}
    private static String packets(List<byte[]> ps)throws Exception {
        var out=new ArrayList<String>();
        for(byte[] body:ps){
            var packet=PlayLevelInfoPackets.readGameEvent(body);
            eq(HexFormat.of().formatHex(PlayLevelInfoPackets.writeGameEvent(packet)),HexFormat.of().formatHex(body),"wire body roundtrip");
            out.add(packet.event()+":"+raw(packet.value()));
        }
        return out.isEmpty()?"-":String.join(",",out);
    }
    private static String row(String label,int t,StockWeatherCycle owner,WorldgenRandom.Legacy r)throws Exception {
        var w=owner.snapshot().shared();
        var l=owner.levels(OVER).orElseThrow();
        var events=owner.drain();
        return String.join("|",label,""+t,""+w.clearTime(),""+w.rainTime(),""+w.thunderTime(),
                ""+bit(w.raining()),""+bit(w.thundering()),""+bit(w.dirty()),
                ""+raw(l.rain()),""+raw(l.oldRain()),""+raw(l.thunder()),""+raw(l.oldThunder()),""+r.rawSeed(),
                packets(events.getOrDefault(OVER,List.of())),packets(events.getOrDefault(OTHER,List.of())));
    }
    private static StockWeatherCycle owner(Weather w,Map<String,Weather> local,WorldgenRandom.Legacy r){
        return new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(w,local,Set.of(OVER),true),
            Map.of(OVER,r,OTHER,new WorldgenRandom.Legacy(43)));
    }
    private static Weather initial(boolean rain,boolean thunder){return new Weather(0,800,900,rain,thunder,false);}
    private static void run(List<String> rows,String label,Weather initial,boolean enabled,int fading)throws Exception{
        var r=new WorldgenRandom.Legacy(26041);
        var owner=owner(initial,Map.of(),r);
        if(fading>0){
            owner.changeWeather(OVER,StockWeatherCommands.Kind.CLEAR,OptionalInt.of(7));
            owner.advanceWeather(false);
            for(int i=0;i<fading;i++)owner.advance(OVER,true);
            owner.drain();
        }
        rows.add(row(label,-1,owner,r));
        var before=owner.levels(OVER).orElseThrow();
        var seed=r.rawSeed();
        eq(owner.resetSharedAfterSleep(OVER,enabled),enabled&&before.raining(),"native visible rain gate");
        eq(owner.levels(OVER).orElseThrow(),before,"no immediate fade");
        eq(r.rawSeed(),seed,"no immediate weather RNG draw");
        rows.add(row(label,0,owner,r));
        owner.advanceWeather(enabled);
        for(int i=1;i<=90;i++){
            owner.advance(OVER,true);
            rows.add(row(label,i,owner,r));
        }
    }
    public static void main(String[] args)throws Exception{
        var rows=new ArrayList<String>();
        run(rows,"storm",initial(true,true),true,0);
        run(rows,"rain",initial(true,false),true,0);
        run(rows,"disabled",initial(true,true),false,0);
        run(rows,"dry",initial(false,false),true,0);
        run(rows,"fading",initial(true,true),true,40);
        run(rows,"below",initial(true,true),true,81);
        try(var nativeRows=Objects.requireNonNull(StockSleepWeatherCycleTest.class.getResourceAsStream("/wire/stock-sleep-weather-779.tsv"))){
            var expected=new String(nativeRows.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            eq(rows.size(),expected.size(),"native row count");
            for(int i=0;i<rows.size();i++)eq(rows.get(i),expected.get(i),"native row "+i);
        }
        var storm=initial(true,true);
        var r=new WorldgenRandom.Legacy(42);
        var other=owner(storm,Map.of(),r);
        eq(other.resetSharedAfterSleep(OTHER,true),false,"non-Overworld refused");
        eq(other.snapshot().shared(),storm,"non-Overworld bank unchanged");
        var overridden=owner(storm,Map.of(OVER,storm),r);
        eq(overridden.resetSharedAfterSleep(OVER,true),false,"override refused");
        eq(overridden.snapshot().overrides(),Map.of(OVER,storm),"override unchanged");
        eq(overridden.snapshot().shared(),storm,"shared unchanged");
        System.out.println("stock sleep weather: "+rows.size()+" native rows; reset/fade/seed/wire order, threshold, clear timer and two-scope events exact; other realm/override refused");
    }
}

package calcite.runtime;

import calcite.world.PreparedOverworldEnvironment;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldWeather;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;

/** Owner-thread weather banks, level fades and native broadcast scopes. */
public final class StockWeatherCycle {
    private final Thread owner=Thread.currentThread();
    private Weather shared;
    private final Map<String,Weather> local;
    private final Map<String,RandomGenerator> randoms;
    private final Map<String,Levels> levels=new LinkedHashMap<>();
    private final Map<String,List<byte[]>> packets=new LinkedHashMap<>();
    private final SavedWorldStart.StockWeatherStart start;
    private boolean advanceWeather;
    @FunctionalInterface public interface Choice {
        Optional<Weather> choose(String dimension,Weather proposed);
    }
    private Choice choice;
    public void bindChoice(Choice choice){check();this.choice=choice;}
    private Optional<Weather> choose(String dimension,Weather old,Weather proposed,boolean timedClear){
        if(choice==null||old.raining()==proposed.raining()&&old.thundering()==proposed.thundering())return Optional.of(proposed);
        return choice.choose(dimension,proposed).map(w->timedClear&&(w.raining()||w.thundering())?
                new Weather(0,proposed.clearTime(),proposed.clearTime(),w.raining(),w.thundering(),true):w);
    }
    private static Weather parameters(StockWeatherCommands.Kind kind,int ticks){
        return switch(kind){
            case CLEAR->new Weather(ticks,0,0,false,false,true);
            case RAIN->new Weather(0,ticks,ticks,true,false,true);
            case THUNDER->new Weather(0,ticks,ticks,true,true,true);
        };
    }
    public boolean supports(String dimension){check();return start.weathered().contains(dimension);}
    public void pluginWeather(String dimension,StockWeatherCommands.Kind kind,int ticks){
        check();if(!supports(dimension)||ticks<=0)throw new IllegalArgumentException("unsupported local weather");
        choose(dimension,local.getOrDefault(dimension,shared),parameters(kind,ticks),kind==StockWeatherCommands.Kind.CLEAR)
                .ifPresent(w->local.put(dimension,w));
    }

    public StockWeatherCycle(SavedWorldStart.StockWeatherStart start,Map<String,RandomGenerator> randoms) {
        this.start=start;this.shared=start.shared();this.advanceWeather=start.advanceWeather();
        this.local=new LinkedHashMap<>(start.overrides());
        this.randoms=Map.copyOf(randoms);
        for(var dimension:randoms.keySet())levels.put(dimension,start.initialLevels(dimension));
    }

    public void advance(String dimension,boolean runs) {
        check();
        if(!runs||!start.weathered().contains(dimension))return;
        boolean override=local.containsKey(dimension);
        var old=override?local.get(dimension):shared;
        var random=randoms.get(dimension);
        var proposed=advanceWeather?PreparedOverworldEnvironment.advanceTimers(old,random::nextInt):old;
        var accepted=choose(dimension,old,proposed,false).orElseGet(()->new Weather(proposed.clearTime(),proposed.rainTime(),
                proposed.thunderTime(),old.raining(),old.thundering(),proposed.dirty()));
        var step=PreparedOverworldEnvironment.stepWeather(accepted,levels.get(dimension),false,random::nextInt);
        levels.put(dimension,step.levels());
        if(override)local.put(dimension,step.weather());
        else shared=step.weather();

        for(var change:PlayWeatherSync.updates(step.events(),override,!local.isEmpty())) {
            byte[] packet=change.packet();
            switch(change.audience()) {
                case LEVEL -> add(dimension,packet);
                case SHARED_WEATHER_LEVELS -> {
                    for(var target:levels.keySet())if(!local.containsKey(target))add(target,packet);
                }
                case ALL_LEVELS -> {
                    for(var target:levels.keySet())add(target,packet);
                }
            }
        }
    }

    /** The live advance_weather game rule gates timer advancement. */
    public void advanceWeather(boolean enabled){check();advanceWeather=enabled;}

    /** WeatherCommand always changes the shared bank, even from an override dimension. */
    public void changeWeather(String dimension,StockWeatherCommands.Kind kind,java.util.OptionalInt duration) {
        check();
        var random=randoms.get(dimension);
        if(random==null)throw new IllegalArgumentException("unknown weather source dimension");
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(duration);
        if(duration.isPresent()&&duration.getAsInt()<1)throw new IllegalArgumentException("invalid weather duration");
        int ticks=duration.isPresent()?duration.getAsInt():random.nextInt(kind.maximum-kind.minimum+1)+kind.minimum;
        var accepted=choose("minecraft:overworld",shared,parameters(kind,ticks),kind==StockWeatherCommands.Kind.CLEAR);
        if(accepted.isEmpty())throw new WeatherCancelled();
        shared=accepted.get();
    }

    /** Native sleep_through_night -> Weather.reset: only the actual level's
     * visible rain threshold after weather, not its bank's raining bit.
     * Leave fades, queued notices, clear timer and RNG alone until the next
     * ordinary weather turn. The production stock subset owns no overrides. */
    public static final class WeatherCancelled extends RuntimeException {}
    public StockWeatherCommands.Kind sharedKind(){
        check();return shared.thundering()?StockWeatherCommands.Kind.THUNDER:shared.raining()?StockWeatherCommands.Kind.RAIN:StockWeatherCommands.Kind.CLEAR;
    }
    public boolean resetSharedAfterSleep(String dimension,boolean enabled) {
        check();
        if(!enabled||!dimension.equals("minecraft:overworld")||choice==null&&!local.isEmpty()||!start.weathered().contains(dimension))return false;
        var visible=levels.get(dimension);
        if(visible==null||!visible.raining())return false;
        var old=local.getOrDefault(dimension,shared);
        var accepted=choose(dimension,old,new Weather(old.clearTime(),0,0,false,false,true),false);
        if(accepted.isEmpty())return false;
        if(local.containsKey(dimension))local.put(dimension,accepted.get());else shared=accepted.get();
        return true;
    }

    public SavedWorldWeather.Banks snapshot(){check();return new SavedWorldWeather.Banks(shared,local);}

    /** One current effective weather, not a copied snapshot of every bank. */
    public Optional<Weather> current(String dimension){
        check();return start.weathered().contains(dimension)?Optional.of(local.getOrDefault(dimension,shared)):Optional.empty();
    }

    public Optional<Levels> levels(String dimension){check();return Optional.ofNullable(levels.get(dimension));}

    public Map<String,List<byte[]>> drain() {
        check();
        var result=new LinkedHashMap<String,List<byte[]>>();
        packets.forEach((dimension,body)->result.put(dimension,List.copyOf(body)));
        packets.clear();
        return Map.copyOf(result);
    }

    private void add(String dimension,byte[] packet){
        packets.computeIfAbsent(dimension,key->new ArrayList<>()).add(packet);
    }

    private void check(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("weather requires the world owner thread");
    }
}

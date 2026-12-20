package calcite.runtime;

import calcite.world.PreparedOverworldEnvironment;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.SavedWorldStart;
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

    public StockWeatherCycle(SavedWorldStart.StockWeatherStart start,Map<String,RandomGenerator> randoms) {
        this.start=start;this.shared=start.shared();
        this.local=new LinkedHashMap<>(start.overrides());
        this.randoms=Map.copyOf(randoms);
        for(var dimension:randoms.keySet())levels.put(dimension,start.initialLevels(dimension));
    }

    public void advance(String dimension,boolean runs) {
        check();
        if(!runs||!start.weathered().contains(dimension))return;
        boolean override=local.containsKey(dimension);
        var step=PreparedOverworldEnvironment.stepWeather(override?local.get(dimension):shared,
                levels.get(dimension),start.advanceWeather(),randoms.get(dimension)::nextInt);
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

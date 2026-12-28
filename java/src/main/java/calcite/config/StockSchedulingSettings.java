package calcite.config;

import calcite.runtime.ThreadBudget;
import java.util.Locale;
import java.util.Objects;

/** Native D2607 configuration for the already implemented detached regional turns.
 * Stock world mutation and entity ticks still have their single authoritative owner. */
public record StockSchedulingSettings(boolean parallelRegions,int generatorWorkers,int playerLoads) {
    public static final int PARALLEL_REGIONS_CPUS=3, MAX_STOCK_WORKERS=64;
    public StockSchedulingSettings {
        if(playerLoads<1||playerLoads>1024)throw new IllegalArgumentException("stock player load count");
        if(generatorWorkers<1||generatorWorkers>MAX_STOCK_WORKERS)throw new IllegalArgumentException("stock worker count");
    }
    public static StockSchedulingSettings load(OrderedProperties properties,int cpus,boolean legacyActors){
        Objects.requireNonNull(properties);
        String setting=properties.get("parallel-regions");
        boolean parallel=switch(setting==null?"auto":setting.trim().toLowerCase(Locale.ROOT)){
            case "true","on"->true;
            case "","auto"->cpus>=PARALLEL_REGIONS_CPUS||legacyActors;
            default->false;
        };
        int requested=0;
        String raw=properties.get("chunk-workers");
        if(raw!=null)try{requested=Math.clamp(Integer.parseInt(raw.trim()),0,256);}catch(NumberFormatException ignored){}
        int actual=Math.min(MAX_STOCK_WORKERS,ThreadBudget.plan(cpus,requested).generators());
        int loads=256;
        raw=properties.get("player-chunk-loads");
        if(raw!=null)try{loads=Math.clamp(Integer.parseInt(raw.trim()),1,1024);}catch(NumberFormatException ignored){}
        return new StockSchedulingSettings(parallel,actual,loads);
    }
    public static StockSchedulingSettings here(OrderedProperties properties,boolean legacyActors){
        return load(properties,Runtime.getRuntime().availableProcessors(),legacyActors);
    }
}

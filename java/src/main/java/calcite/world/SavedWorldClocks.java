package calcite.world;

// Valid saved-clock state and tick from pinned Calcite world/clocks.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Detached state for the two vanilla clocks. It does not read files or run a level. */
public final class SavedWorldClocks {
    private static final List<String> NAMES=List.of("minecraft:overworld","minecraft:the_end");

    public record Clock(String name,long totalTicks,float partialTick,float rate,boolean paused) {}

    private final List<Clock> clocks;
    private final boolean dirty;

    private SavedWorldClocks(List<Clock> clocks,boolean dirty){
        this.clocks=List.copyOf(clocks);
        this.dirty=dirty;
    }

    /** Reads the decoded data compound. An absent file starts fresh and dirty. */
    public static SavedWorldClocks load(Optional<CompoundTag> data){
        Objects.requireNonNull(data);
        var byName=new HashMap<String,Clock>();
        if(data.isPresent())for(var entry:data.orElseThrow().children().entrySet()){
            String key=entry.getKey();
            String name=key.startsWith(":")?"minecraft"+key:key.indexOf(':')<0?"minecraft:"+key:key;
            if(!NAMES.contains(name)||byName.containsKey(name))
                throw new IllegalArgumentException("unsupported or duplicate world clock: "+key);
            if(!(entry.getValue() instanceof CompoundTag body))
                throw new IllegalArgumentException("world clock is not a compound: "+key);
            var fields=body.children();
            Number ticks=number(fields.get("total_ticks"),null,"total_ticks");
            float partial=number(fields.get("partial_tick"),0f,"partial_tick").floatValue();
            float rate=number(fields.get("rate"),1f,"rate").floatValue();
            boolean paused=clockBoolean(fields.get("paused"));
            if(!Float.isFinite(partial)||!Float.isFinite(rate)||rate<=0f)
                throw new IllegalArgumentException("invalid world clock partial tick or rate");
            // Native number_float normalizes both signed zero and a
            // negative double that rounds to zero as float.
            byName.put(name,new Clock(name,ticks.longValue(),partial==0f?0f:partial,rate,paused));
        }
        var ordered=new ArrayList<Clock>();
        for(String name:NAMES)ordered.add(byName.getOrDefault(name,new Clock(name,0,0f,1f,false)));
        return new SavedWorldClocks(ordered,data.isEmpty());
    }

    public List<Clock> clocks(){return clocks;}
    public boolean dirty(){return dirty;}

    /** Replace one clock's total, retaining its rate and pause state. */
    public SavedWorldClocks withTime(String name,long total,boolean resetPartial) {
        return edit(name,clock->new Clock(name,total,resetPartial?0:clock.partialTick(),clock.rate(),clock.paused()));
    }

    public SavedWorldClocks withPause(String name,boolean paused) {
        return edit(name,clock->new Clock(name,clock.totalTicks(),clock.partialTick(),clock.rate(),paused));
    }

    public SavedWorldClocks withRate(String name,float rate) {
        if(!Float.isFinite(rate)||rate<=0)throw new IllegalArgumentException("invalid clock rate");
        return edit(name,clock->new Clock(name,clock.totalTicks(),clock.partialTick(),rate,clock.paused()));
    }

    private SavedWorldClocks edit(String name,java.util.function.UnaryOperator<Clock> apply) {
        var next=new ArrayList<Clock>(clocks.size());boolean found=false;
        for(var clock:clocks){
            if(clock.name().equals(name)){
                found=true;
                next.add(apply.apply(clock));
            }else next.add(clock);
        }
        if(!found)throw new IllegalArgumentException("unknown world clock");
        return new SavedWorldClocks(next,true);
    }

    /** Applies the global clock step before world work, without changing this snapshot. */
    public SavedWorldClocks tick(boolean runsNormally,boolean advanceTime){
        if(!runsNormally||!advanceTime)return this;
        var next=new ArrayList<Clock>();
        for(var clock:clocks){
            if(clock.paused){next.add(clock);continue;}
            float partial=clock.partialTick+clock.rate;
            int whole=(int)Math.floor(partial);
            next.add(new Clock(clock.name,clock.totalTicks+whole,partial-whole,clock.rate,false));
        }
        return new SavedWorldClocks(next,true);
    }

    /** Encodes the saved data payload, omitting default state fields as the pinned codec does. */
    public CompoundTag pack(){
        var fields=new HashMap<String,Tag>();
        for(var clock:clocks){
            var state=new HashMap<String,Tag>();
            state.put("total_ticks",new LongTag(clock.totalTicks));
            if(clock.partialTick!=0f)
                state.put("partial_tick",new FloatTag(clock.partialTick));
            if(clock.rate!=1f)state.put("rate",new FloatTag(clock.rate));
            if(clock.paused)state.put("paused",new ByteTag((byte)1));
            fields.put(clock.name,new CompoundTag(state));
        }
        return new CompoundTag(fields);
    }

    /** Native NbtOps Codec.BOOL: every nonzero numeric tag, including
     * infinities and NaN. Do not apply finite float/rate validation here. */
    private static boolean clockBoolean(Tag value){
        if(value==null)return false;
        Number number=ChunkSidecarNbt.number(value);
        if(number==null)throw new IllegalArgumentException("missing or invalid world clock paused");
        return number.doubleValue()!=0.0;
    }

    private static Number number(Tag value,Number fallback,String field){
        if(value==null&&fallback!=null)return fallback;
        Number number=ChunkSidecarNbt.number(value);
        if(number==null||!Double.isFinite(number.doubleValue()))
            throw new IllegalArgumentException("missing or invalid world clock "+field);
        return number;
    }
}

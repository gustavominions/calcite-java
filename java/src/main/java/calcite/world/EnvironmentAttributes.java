package calcite.world;

// Port of pinned Calcite world.environment dimension attributes (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader.NumberToken;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** Pure dimension-level float, boolean and colour evaluator. No biome blending or live state. */
final class EnvironmentAttributes {
    enum Kind { FLOAT, BOOL, RGB, ARGB, PHASE }
    private enum Op { OVERRIDE, ADD, SUBTRACT, MULTIPLY, MINIMUM, MAXIMUM, ALPHA_BLEND, BLEND_TO_GRAY,
         AND, NAND, OR, NOR, XOR, XNOR }
    record Value(float number, float alpha, float r, float g, float b, boolean flag) {}
    private record Attr(Kind kind, Value initial, boolean bounded, float min, float max) {}
    private record Change(Op op, Value argument) {}
    private record Weather(Change rain, Change thunder) {}
    private record Frame(int tick, Value value) {}
    private record Segment(int fromTick,int toTick,Value from,Value to) {}

    private static final String V="minecraft:visual/",G="minecraft:gameplay/",A="minecraft:audio/";
    private static final Map<String,Attr> TYPES = types();

    record Track(Op op,Long period,EnvironmentEasing.Curve ease,List<Segment> segments) {
        Value sample(long ticks, Kind kind) {
            if (period != null) ticks = Math.floorMod(ticks,period);
            Segment seg = segments.getLast();
            for (Segment current : segments) {
                if (ticks < current.toTick) { seg = current; break; }
            }
            if (ticks <= seg.fromTick) return seg.from;
            if (ticks >= seg.toTick) return seg.to;
            float step = ease.at((float)(ticks-seg.fromTick)/(float)(seg.toTick-seg.fromTick));
            if (kind == Kind.RGB || kind == Kind.ARGB) return colorLerp(step,seg.from,seg.to);
            if (kind == Kind.BOOL||kind==Kind.PHASE) return step>=1.0f ? seg.to : seg.from;
            float mixed = lerp(step,seg.from.number,seg.to.number);
            return op == Op.ALPHA_BLEND ? blendValue(mixed,lerp(step,seg.from.alpha,seg.to.alpha)) : val(mixed);
        }
    }

    record Sampler(Attr attr, Change base, List<Track> tracks, Weather weather) {
        Kind kind() { return attr.kind; }
        Value at(long ticks,float rain,float thunder) {
            Kind kind = attr.kind;
            Value value = attr.initial;
            if (base != null) value=apply(kind,base.op,value,base.argument);
            for (Track track : tracks) value=apply(kind,track.op,value,track.sample(ticks,kind));
            if (weather != null) {
                float rainOnly = rain-thunder;
                if (weather.rain != null && rainOnly>0.0f)
                    value = stateLerp(kind,rainOnly,value,apply(kind,weather.rain.op,value,weather.rain.argument));
                if (weather.thunder != null && thunder>0.0f)
                    value = stateLerp(kind,thunder,value,apply(kind,weather.thunder.op,value,weather.thunder.argument));
            }
            if (kind == Kind.FLOAT && attr.bounded && !(value.number>=attr.min && value.number<=attr.max))
                value = val(value.number < attr.min ? attr.min : Math.min(value.number,attr.max));
            return value;
        }
    }

    private EnvironmentAttributes() {}

    static Sampler compile(String name,Map<?,?> attributes,List<Map<?,?>> timelines,boolean hasWeather,Predicate<String> validClock) {
        String key = EnvironmentAssets.qualified(name);
        Attr attr = TYPES.get(key);
        if (attr == null) throw new IllegalArgumentException("`" + name + "` is neither a float, a boolean nor a colour");
        Object constant = field(attributes,key);
        Change base = constant == null ? null : readChange(attr.kind,constant);
        var tracks = new ArrayList<Track>();
        for (var timeline : timelines) {
            if (!(timeline.get("tracks") instanceof Map<?,?> group))
                throw new IllegalArgumentException("timeline tracks must be a map");
            Object runtime = field(group,key);
            if (runtime == null) continue;
            if (!(timeline.get("clock") instanceof String clock) || !validClock.test(clock))
                throw new IllegalArgumentException("unknown timeline clock");
            if (!(runtime instanceof Map<?,?> row)) throw new IllegalArgumentException("timeline track must be a map");
            Object period = timeline.get("period_ticks");
            Long cycle = period == null ? null : (long)integer(period);
            if (cycle != null && cycle <= 0) throw new IllegalArgumentException("timeline period must be positive");
            tracks.add(track(attr.kind,row,cycle));
        }
        return new Sampler(attr,base,List.copyOf(tracks),hasWeather ? weather(key) : null);
    }

    private static Object field(Map<?,?> map,String key) {
        Object value=map.get(key);
        return value!=null || !key.startsWith("minecraft:") ? value : map.get(key.substring(10));
    }

    private static Track track(Kind kind,Map<?,?> row,Long period) {
        Op op = modifier(row.get("modifier"));
        var ease = EnvironmentEasing.parse(row.get("ease"));
        if (!(row.get("keyframes") instanceof List<?> list) || list.isEmpty() || list.size()>65_536)
            throw new IllegalArgumentException("timeline requires a bounded nonempty keyframe list");
        var frames = new ArrayList<Frame>(list.size());
        for (Object input : list) {
            if (!(input instanceof Map<?,?> m)) throw new IllegalArgumentException("keyframe must be a map");
            frames.add(new Frame(integer(m.get("ticks")), argument(kind,op,m.get("value"))));
        }
        var segments = new ArrayList<Segment>();
        var first = frames.getFirst();
        var last = frames.getLast();
        if (frames.size()==1) segments.add(new Segment(0,0,first.value,first.value));
        else {
            if (period!=null) segments.add(new Segment(last.tick-period.intValue(),first.tick,last.value,first.value));
            for (int i=1;i<frames.size();i++) {
                var a = frames.get(i-1);
                var b = frames.get(i);
                segments.add(new Segment(a.tick,b.tick,a.value,b.value));
            }
            if (period!=null) segments.add(new Segment(last.tick,first.tick+period.intValue(),last.value,first.value));
        }
        return new Track(op,period,ease,List.copyOf(segments));
    }

    private static Change readChange(Kind kind,Object value) {
        if (value instanceof Map<?,?> m && m.containsKey("modifier")) {
            Op op=modifier(m.get("modifier"));
            return new Change(op,argument(kind,op,m.get("argument")));
        }
        return new Change(Op.OVERRIDE,argument(kind,Op.OVERRIDE,value));
    }

    private static Op modifier(Object value) {
        if (value==null) return Op.OVERRIDE;
        if (!(value instanceof String name)) throw new IllegalArgumentException("invalid attribute modifier");
        return Op.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static Value argument(Kind kind,Op op,Object source) {
        if(kind==Kind.PHASE){
            int phase=source instanceof String name?List.of("full_moon","waning_gibbous","third_quarter","waning_crescent",
                    "new_moon","waxing_crescent","first_quarter","waxing_gibbous").indexOf(name):-1;
            return val(Math.max(0,phase));
        }
        if (kind==Kind.BOOL) {
            if (!(source instanceof Boolean flag)) throw new IllegalArgumentException("attribute value must be a boolean");
            return yes(flag);
        }
        if (kind==Kind.RGB || kind==Kind.ARGB) {
            if (op==Op.BLEND_TO_GRAY) {
                if (!(source instanceof Map<?,?> m)) throw new IllegalArgumentException("gray blend requires brightness and factor");
                return channels(number(m.get("brightness")),number(m.get("factor")),0.0f,0.0f);
            }
            boolean argb=op==Op.ALPHA_BLEND || (kind==Kind.ARGB && (op==Op.MULTIPLY || op==Op.OVERRIDE));
            if (source instanceof String hex) {
                if (!hex.matches(argb ? "#[a-fA-F0-9]{6}([a-fA-F0-9]{2})?" : "#[a-fA-F0-9]{6}"))
                    throw new IllegalArgumentException("invalid hexadecimal environment colour");
                int packed=(int)Long.parseLong(hex.substring(1),16);
                if (argb && hex.length()==7) packed|=0xff000000;
                return color(packed);
            }
            if (source instanceof List<?> list) {
                if (list.size()!=(argb?4:3)) throw new IllegalArgumentException("invalid vector environment colour");
                return channels(number(list.get(0)),number(list.get(1)),number(list.get(2)),argb?number(list.get(3)):0.0f);
            }
            return color(integer(source));
        }
        if (source instanceof Map<?,?> m) {
            return blendValue(number(m.get("value")),m.get("alpha")==null?1.0f:number(m.get("alpha")));
        }
        return val(number(source));
    }

    static float number(Object value) {
        if (value instanceof Number n) return n.floatValue();
        if (value instanceof NumberToken token) return Float.parseFloat(token.text());
        throw new IllegalArgumentException("expected numeric environment value");
    }

    private static int integer(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof NumberToken token) return new java.math.BigDecimal(token.text()).intValue();
        throw new IllegalArgumentException("expected integer environment value");
    }

    private static Value apply(Kind kind,Op op,Value v,Value a) {
        if(kind==Kind.PHASE)return a;
        if (kind==Kind.BOOL) {
            boolean x=v.flag,y=a.flag;
            return yes(switch (op) {
                case AND -> x&&y;
                case NAND -> !(x&&y);
                case OR -> x||y;
                case NOR -> !(x||y);
                case XOR -> x!=y;
                case XNOR -> x==y;
                default -> y;
            });
        }
        if (kind==Kind.FLOAT) {
            float x=v.number,y=a.number;
            return val(switch (op) {
                case ALPHA_BLEND -> lerp(a.alpha,x,y);
                case ADD -> x+y;
                case SUBTRACT -> x-y;
                case MULTIPLY -> x*y;
                case MINIMUM -> Math.min(x,y);
                case MAXIMUM -> Math.max(x,y);
                default -> y;
            });
        }
        boolean argb=kind==Kind.ARGB;
        return switch (op) {
            case ADD -> channels(Math.min(v.r+a.r,1.0f),Math.min(v.g+a.g,1.0f),Math.min(v.b+a.b,1.0f),v.number);
            case SUBTRACT -> channels(Math.max(v.r-a.r,0.0f),Math.max(v.g-a.g,0.0f),Math.max(v.b-a.b,0.0f),v.number);
            case MULTIPLY -> channels(v.r*a.r,v.g*a.g,v.b*a.b,argb?v.number*a.number:v.number);
            case ALPHA_BLEND -> {
                if (a.number==0.0f) yield v;
                if (argb) {
                    if (a.number==1.0f) yield a;
                    float alpha=a.number+v.number*(1.0f-a.number);
                    yield channels(blendChannel(alpha,a.number,v.r,a.r),blendChannel(alpha,a.number,v.g,a.g),
                            blendChannel(alpha,a.number,v.b,a.b),alpha);
                }
                yield channels(lerp(a.number,v.r,a.r),lerp(a.number,v.g,a.g),lerp(a.number,v.b,a.b),v.number);
            }
            case BLEND_TO_GRAY -> {
                float gray=v.r*0.3f+v.g*0.59f+v.b*0.11f;
                float scaled=Math.min(1.0f,Math.max(gray*a.r,0.0f));
                yield channels(lerp(a.g,v.r,scaled),lerp(a.g,v.g,scaled),lerp(a.g,v.b,scaled),argb?lerp(a.g,v.number,v.number):v.number);
            }
            default -> a;
        };
    }

    private static float blendChannel(float alpha,float sourceAlpha,float dest,float source) {
        return (source*sourceAlpha+dest*(alpha-sourceAlpha))/alpha;
    }
    private static Value colorLerp(float alpha,Value v,Value target) {
        return channels(lerp(alpha,v.r,target.r),lerp(alpha,v.g,target.g),lerp(alpha,v.b,target.b),lerp(alpha,v.number,target.number));
    }
    private static Value stateLerp(Kind kind,float alpha,Value v,Value target) {
        if (kind==Kind.FLOAT) return val(lerp(alpha,v.number,target.number));
        if (kind==Kind.BOOL||kind==Kind.PHASE) return alpha>=0.0f?target:v;
        return colorLerp(alpha,v,target);
    }
    private static float lerp(float alpha,float from,float to) { return from+alpha*(to-from); }

    private static Weather weather(String name) {
        return switch (name) {
            case V+"sky_color" -> new Weather(gray(0.6f,0.75f),gray(0.24f,0.94f));
            case V+"cloud_color" -> new Weather(gray(0.24f,0.5f),gray(0.095f,0.94f));
            case V+"fog_color", V+"sunrise_sunset_color" -> new Weather(
                    new Change(Op.MULTIPLY,color(packed(1.0f,0.5f,0.5f,0.6f))),
                    new Change(Op.MULTIPLY,color(packed(1.0f,0.25f,0.25f,0.3f))));
            case V+"sky_light_color" -> {
                int night=packed(1.0f,0.48f,0.48f,1.0f)&0x00ffffff;
                yield new Weather(new Change(Op.ALPHA_BLEND,color(quantize(0.3125f)<<24|night)),
                        new Change(Op.ALPHA_BLEND,color(quantize(0.52734375f)<<24|night)));
            }
            case G+"sky_light_level" -> new Weather(blend(4.0f,0.3125f),blend(4.0f,0.52734375f));
            case V+"sky_light_factor" -> new Weather(blend(0.24f,0.3125f),blend(0.24f,0.52734375f));
            case V+"star_brightness" -> new Weather(new Change(Op.OVERRIDE,val(0.0f)),new Change(Op.OVERRIDE,val(0.0f)));
            case G+"bees_stay_in_hive" -> new Weather(new Change(Op.OVERRIDE,yes(true)),new Change(Op.OVERRIDE,yes(true)));
            default -> null;
        };
    }

    private static Change gray(float brightness,float factor) {
        return new Change(Op.BLEND_TO_GRAY,channels(brightness,factor,0.0f,0.0f));
    }

    private static Change blend(float value,float alpha) { return new Change(Op.ALPHA_BLEND,blendValue(value,alpha)); }
    private static int packed(float a,float r,float g,float b) {
        return quantize(a)<<24|quantize(r)<<16|quantize(g)<<8|quantize(b);
    }
    private static int quantize(float v) { return (int)Math.floor(v*255.0f); }
    private static Value color(int c) { return channels(channel(c,16),channel(c,8),channel(c,0),channel(c,24)); }
    private static float channel(int c,int shift) { return (c >>> shift &255)/255.0f; }
    private static Value val(float v) { return new Value(v,1.0f,0.0f,0.0f,0.0f,false); }
    private static Value blendValue(float v,float alpha) { return new Value(v,alpha,0.0f,0.0f,0.0f,false); }
    private static Value yes(boolean flag) { return new Value(0.0f,0.0f,0.0f,0.0f,0.0f,flag); }
    private static Value channels(float r,float g,float b,float alpha) { return new Value(alpha,0.0f,r,g,b,false); }

    private static Map<String,Attr> types() {
        var out = new HashMap<String,Attr>();
        float inf=Float.POSITIVE_INFINITY;
        out.put(V+"moon_phase",new Attr(Kind.PHASE,val(0),false,0,0));
        scalar(out,V+"fog_start_distance",0.0f);
        bounded(out,V+"fog_end_distance",1024.0f,inf);
        bounded(out,V+"sky_fog_end_distance",512.0f,inf);
        bounded(out,V+"cloud_fog_end_distance",2048.0f,inf);
        scalar(out,V+"water_fog_start_distance",-8.0f);
        bounded(out,V+"water_fog_end_distance",96.0f,inf);
        scalar(out,V+"cloud_height",192.33f);
        scalar(out,V+"sun_angle",0.0f);
        scalar(out,V+"moon_angle",0.0f);
        scalar(out,V+"star_angle",0.0f);
        bounded(out,V+"star_brightness",0.0f,1.0f);
        bounded(out,V+"sky_light_factor",1.0f,1.0f);
        bounded(out,A+"music_volume",1.0f,1.0f);
        bounded(out,G+"sky_light_level",15.0f,15.0f);
        bounded(out,G+"turtle_egg_hatch_chance",0.002f,1.0f);
        bounded(out,G+"surface_slime_spawn_chance",0.0f,1.0f);
        bounded(out,G+"cat_waking_up_gift_chance",0.0f,1.0f);
        bounded(out,G+"creature_world_gen_spawn_probability",0.1f,0.9999999f);
        for (String key : List.of(V+"has_sky_occluder",A+"firefly_bush_sounds",G+"water_evaporates",G+"respawn_anchor_works",
                G+"nether_portal_spawns_piglin",G+"fast_lava",G+"increased_fire_burnout",G+"snow_golem_melts",G+"creaking_active",
                G+"bees_stay_in_hive",G+"monsters_burn")) out.put(key,new Attr(Kind.BOOL,yes(false),false,0.0f,0.0f));
        for (String key : List.of(G+"can_start_raid",G+"piglins_zombify",G+"can_pillager_patrol_spawn"))
            out.put(key,new Attr(Kind.BOOL,yes(true),false,0.0f,0.0f));
        rgb(out,V+"fog_color",0);
        rgb(out,V+"water_fog_color",-16448205);
        rgb(out,V+"sky_color",0);
        rgb(out,V+"block_light_tint",-10100);
        rgb(out,V+"sky_light_color",-1);
        rgb(out,V+"night_vision_color",-6710887);
        rgb(out,V+"ambient_light_color",0);
        out.put(V+"cloud_color",new Attr(Kind.ARGB,color(0),false,0.0f,0.0f));
        out.put(V+"sunrise_sunset_color",new Attr(Kind.ARGB,color(0),false,0.0f,0.0f));
        return Map.copyOf(out);
    }

    private static void scalar(Map<String,Attr> out,String name,float v) {
        out.put(name,new Attr(Kind.FLOAT,val(v),false,0.0f,0.0f));
    }
    private static void bounded(Map<String,Attr> out,String name,float v,float max) {
        out.put(name,new Attr(Kind.FLOAT,val(v),true,0.0f,max));
    }
    private static void rgb(Map<String,Attr> out,String name,int packed) {
        out.put(name,new Attr(Kind.RGB,color(packed),false,0.0f,0.0f));
    }
}

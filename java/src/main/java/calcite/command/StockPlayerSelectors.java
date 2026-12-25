package calcite.command;

import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService.Player;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Resolve validated player selectors against the current cohort. */
public final class StockPlayerSelectors {
    private StockPlayerSelectors() {}
    private static final class Grammar { static final CommandGrammar VALUE=CommandGrammar.load(); }
    private static final Set<String> SUPPORTED=Set.of("name","distance","level","x","y","z","dx","dy","dz",
            "x_rotation","y_rotation","limit","sort","gamemode","type");
    public static final class UnsupportedOption extends RuntimeException {
        public UnsupportedOption(String option){super("Unsupported selector option: "+option,null,false,false);}
    }
    private record Option(String key,String value,boolean inverted) {}
    private record Range(Double low,Double high) {
        static Range read(String text) {
            int split=text.indexOf("..");
            if(split<0){double v=Double.parseDouble(text);return new Range(v,v);}
            String a=text.substring(0,split),b=text.substring(split+2);
            return new Range(a.isEmpty()?null:Double.valueOf(a),b.isEmpty()?null:Double.valueOf(b));
        }
        boolean contains(double n){return (low==null||n>=low)&&(high==null||n<=high);}
        boolean rotation(double n) {
            double a=wrap(low==null?0:low),b=wrap(high==null?359:high),v=wrap(n);
            return a>b?v>=a||v<=b:v>=a&&v<=b;
        }
    }
    private static double wrap(double n) {
        double v=n%360;
        if(v>=180)v-=360;
        if(v< -180)v+=360;
        return v;
    }
    public static List<Player> select(String text,Player source,List<Player> players) {
        return select(text,source,players,source);
    }
    /** Resolve @s against the executing entity while distance uses the command position. */
    public static List<Player> select(String text,Player source,List<Player> players,Player executor) {
        if(!text.startsWith("@")) {
            String name=new CommandReader(text,0).quotedOrWord();
            UUID uuid=null;
            try{uuid=UUID.fromString(name);}catch(IllegalArgumentException ignored){}
            UUID id=uuid;
            return players.stream().filter(p->p.name().equalsIgnoreCase(name)||p.id().equals(id)).limit(1).toList();
        }
        char kind=text.charAt(1);
        var options=options(text);
        double x=coordinate(options,"x",source.motion().position().x());
        double y=coordinate(options,"y",source.motion().position().y());
        double z=coordinate(options,"z",source.motion().position().z());
        boolean local=options.stream().anyMatch(o->Set.of("x","y","z","dx","dy","dz","distance").contains(o.key));
        boolean volume=options.stream().anyMatch(o->Set.of("dx","dy","dz").contains(o.key));
        Aabb box=null;
        if(volume) {
            double dx=coordinate(options,"dx",0),dy=coordinate(options,"dy",0),dz=coordinate(options,"dz",0);
            box=new Aabb(x+Math.min(dx,0),y+Math.min(dy,0),z+Math.min(dz,0),
                    x+Math.max(dx,0)+1,y+Math.max(dy,0)+1,z+Math.max(dz,0)+1);
        }
        String order=kind=='p'||kind=='n'?"nearest":kind=='r'?"random":"arbitrary";
        int limit=kind=='a'||kind=='e'?Integer.MAX_VALUE:1;
        for(var option:options) {
            if(option.key.equals("sort"))order=option.value;
            if(option.key.equals("limit"))limit=Integer.parseInt(option.value);
        }
        var result=new ArrayList<Player>();
        List<Player> candidates=kind=='s'?List.of(executor):players;
        if(kind!='s'&&candidates.stream().allMatch(p->p.selectorJoined()>0&&p.selectorEntered()>0)){
            // The native player-only scan starts in join order or, for a
            // level-limited selector, entry order. Java's stable distance
            // sort then preserves this order on ties and arbitrary limits.
            var ordered=new ArrayList<>(candidates);
            ordered.sort(Comparator.comparingLong(local?Player::selectorEntered:Player::selectorJoined));
            candidates=ordered;
        }
        for(var p:candidates) {
            if(local&&!p.dimension().equals(source.dimension()))continue;
            if(box!=null&&!box.intersects(p.motion().box()))continue;
            var pos=p.motion().position();
            double dx=pos.x()-x,dy=pos.y()-y,dz=pos.z()-z,dist=dx*dx+dy*dy+dz*dz;
            boolean matches=true;
            for(var o:options) {
                boolean test=switch(o.key) {
                    case "name" -> p.name().equals(o.value);
                    case "gamemode" -> p.motion().profile().mode().name().toLowerCase(Locale.ROOT).equals(o.value);
                    case "type" -> o.value.equals("player")||o.value.equals("minecraft:player")||o.value.equals(":player");
                    case "level" -> Range.read(o.value).contains(p.level());
                    case "distance" -> {
                        var range=Range.read(o.value);
                        yield (range.low==null||dist>=range.low*range.low)&&(range.high==null||dist<=range.high*range.high);
                    }
                    case "x_rotation" -> Range.read(o.value).rotation(p.motion().facing().pitch());
                    case "y_rotation" -> Range.read(o.value).rotation(p.motion().facing().yaw());
                    default -> true;
                };
                if(o.inverted?test:!test){matches=false;break;}
            }
            if(matches)result.add(p);
        }
        final double ox=x,oy=y,oz=z;
        Comparator<Player> distance=Comparator.comparingDouble(p->{
            var v=p.motion().position();double a=v.x()-ox,b=v.y()-oy,c=v.z()-oz;return a*a+b*b+c*c;
        });
        switch(order) {
            case "nearest" -> result.sort(distance);
            case "furthest" -> result.sort(distance.reversed());
            case "random" -> Collections.shuffle(result,ThreadLocalRandom.current());
            default -> {}
        }
        return List.copyOf(result.subList(0,Math.min(limit,result.size())));
    }
    /** Validate a complete selector before resolving it in a command context. */
    public static void validate(String text) {
        var reader=new CommandReader(text,0);
        try {
            CommandSelectors.parse(reader,Grammar.VALUE.entities,true);
            if(reader.more())throw new IllegalArgumentException("Invalid selector");
        } catch(CommandReader.Syntax invalid) {throw new IllegalArgumentException("Invalid selector");}
    }
    private static double coordinate(List<Option> options,String key,double fallback) {
        for(var o:options)if(o.key.equals(key))return Double.parseDouble(o.value);
        return fallback;
    }
    private static List<Option> options(String text) {
        if(text.length()<=2)return List.of();
        var r=new CommandReader(text,3);
        var out=new ArrayList<Option>();
        while(r.more()&&r.peek()!=']') {
            spaces(r);
            if(r.peek()==']')break;
            String key=r.quotedOrWord();
            if(!SUPPORTED.contains(key))throw new UnsupportedOption(key);
            spaces(r);r.at++;spaces(r);
            boolean inverted=r.peek()=='!';
            if(inverted){r.at++;spaces(r);}
            String value;
            if(key.equals("name"))value=r.quotedOrWord();
            else {
                int start=r.at;
                while(r.more()&&r.peek()!=','&&r.peek()!=']'&&!Character.isWhitespace(r.peek()))r.at++;
                value=text.substring(start,r.at);
            }
            if(key.equals("type")&&value.startsWith("#"))throw new UnsupportedOption("type tag");
            out.add(new Option(key,value,inverted));
            spaces(r);
            if(r.peek()!=',')break;
            r.at++;spaces(r);
        }
        return out;
    }
    private static void spaces(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
}

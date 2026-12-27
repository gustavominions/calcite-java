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
    private record Option(String key,String value,boolean inverted,Range range) {
        static Option read(String key,String value,boolean inverted) {
            Range range=switch(key){
                case "level","distance" -> Range.read(value,false);
                case "x_rotation","y_rotation" -> Range.read(value,true);
                default -> null;
            };
            return new Option(key,value,inverted,range);
        }
    }
    private record Range(Double low,Double high) {
        private static double endpoint(String value,boolean floatRange) {
            return floatRange?(double)Float.parseFloat(value):Double.parseDouble(value);
        }
        static Range read(String text,boolean floatRange) {
            int split=text.indexOf("..");
            if(split<0){double v=endpoint(text,floatRange);return new Range(v,v);}
            String a=text.substring(0,split),b=text.substring(split+2);
            return new Range(a.isEmpty()?null:endpoint(a,floatRange),b.isEmpty()?null:endpoint(b,floatRange));
        }
        boolean contains(double n){return (low==null||n>=low)&&(high==null||n<=high);}
        boolean rotation(float n) {
            float a=wrap(low==null?0:low.floatValue()),b=wrap(high==null?359:high.floatValue()),v=wrap(n);
            return a>b?v>=a||v<=b:v>=a&&v<=b;
        }
    }
    private static float wrap(float n) {
        float v=n%360.0f;
        if(v>=180.0f)v-=360.0f;
        if(v< -180.0f)v+=360.0f;
        return v;
    }
    private static double squaredDistance(Player p,double x,double y,double z){
        var pos=p.motion().position();
        double dx=pos.x()-x,dy=pos.y()-y,dz=pos.z()-z;
        return dx*dx+dy*dy+dz*dz;
    }
    private record Distant(Player player,double squared) {}
    private static List<Player> distanceOrder(List<Distant> keyed,boolean furthest,int limit) {
        // Native by_distance keys each position once. Its insertion order is
        // stable on ties, with an unordered value acting as a barrier.
        boolean unordered=false;
        for(var row:keyed)if(Double.isNaN(row.squared)){unordered=true;break;}
        if(unordered){
            for(int i=1;i<keyed.size();i++){
                var next=keyed.get(i);int j=i;
                while(j>0&&(furthest?next.squared>keyed.get(j-1).squared:next.squared<keyed.get(j-1).squared)){
                    keyed.set(j,keyed.get(j-1));j--;
                }
                keyed.set(j,next);
            }
        }else{
            var comparator=Comparator.comparingDouble(Distant::squared);
            keyed.sort(furthest?comparator.reversed():comparator);
        }
        var result=new ArrayList<Player>(Math.min(limit,keyed.size()));
        for(int i=0;i<Math.min(limit,keyed.size());i++)result.add(keyed.get(i).player);
        return List.copyOf(result);
    }
    private static List<Player> orderedCandidates(List<Player> candidates,boolean local) {
        // All live snapshots have owner order stamps. Keep legacy detached
        // cohorts in caller order, and avoid copying a cohort already ordered.
        boolean ordered=true;long previous=0;
        for(var p:candidates){
            long stamp=local?p.selectorEntered():p.selectorJoined();
            if(stamp==0)return candidates;
            if(stamp<previous)ordered=false;
            previous=stamp;
        }
        if(ordered)return candidates;
        var result=new ArrayList<>(candidates);
        result.sort(Comparator.comparingLong(local?Player::selectorEntered:Player::selectorJoined));
        return result;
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
        boolean local=false,volume=false;Range distanceRange=null;
        for(var o:options)switch(o.key){
            case "dx","dy","dz" -> {volume=true;local=true;}
            case "x","y","z" -> local=true;
            case "distance" -> {distanceRange=o.range;local=true;}
            default -> {}
        }
        Aabb box=null;
        if(volume) {
            double dx=coordinate(options,"dx",0),dy=coordinate(options,"dy",0),dz=coordinate(options,"dz",0);
            box=new Aabb((dx<0?dx:0)+x,(dy<0?dy:0)+y,(dz<0?dz:0)+z,
                    ((dx<0?0:dx)+1)+x,((dy<0?0:dy)+1)+y,((dz<0?0:dz)+1)+z);
        }else if(distanceRange!=null&&distanceRange.high!=null){
            // Native Selector.area: the far distance also defines a box,
            // one additional block on each positive side.
            double far=distanceRange.high;
            box=new Aabb(-far+x,-far+y,-far+z,(far+1)+x,(far+1)+y,(far+1)+z);
        }
        String order=kind=='p'||kind=='n'?"nearest":kind=='r'?"random":"arbitrary";
        int limit=kind=='a'||kind=='e'?Integer.MAX_VALUE:1;
        for(var option:options) {
            if(option.key.equals("sort"))order=option.value;
            if(option.key.equals("limit"))limit=Integer.parseInt(option.value);
        }
        if(limit<0)throw new IllegalArgumentException("negative selector limit");
        if(limit==0)return List.of();
        boolean furthest=order.equals("furthest");
        boolean sortedDistance=order.equals("nearest")||furthest;
        boolean oneDistance=sortedDistance&&limit==1;
        boolean arbitrary=order.equals("arbitrary");
        var result=sortedDistance?null:new ArrayList<Player>();
        var keyed=sortedDistance&&!oneDistance?new ArrayList<Distant>():null;
        Player best=null;double bestDistance=0;boolean distanceBarrier=false;
        List<Player> candidates=kind=='s'?List.of(executor):orderedCandidates(players,local);
        for(var p:candidates) {
            if(local&&!p.dimension().equals(source.dimension()))continue;
            // Native @e/@n include Test.Alive before the option predicates.
            // A detached caller's unknown (NaN) health keeps its prior
            // compatibility; live snapshots always carry authoritative health.
            if((kind=='e'||kind=='n')&&(!p.motion().profile().body().alive()||p.health()<=0.0f))continue;
            boolean matches=true;
            for(var o:options) {
                boolean test=switch(o.key) {
                    case "name" -> p.name().equals(o.value);
                    case "gamemode" -> p.motion().profile().mode().name().toLowerCase(Locale.ROOT).equals(o.value);
                    case "type" -> o.value.equals("player")||o.value.equals("minecraft:player")||o.value.equals(":player");
                    case "level" -> o.range.contains(p.level());
                    case "x_rotation" -> o.range.rotation(p.motion().facing().pitch());
                    case "y_rotation" -> o.range.rotation(p.motion().facing().yaw());
                    default -> true;
                };
                if(o.inverted?test:!test){matches=false;break;}
            }
            if(!matches)continue;
            if(box!=null&&!box.intersects(p.motion().box()))continue;
            double dist=sortedDistance||distanceRange!=null?squaredDistance(p,x,y,z):0;
            if(distanceRange!=null){
                var range=distanceRange;
                if(range.low!=null&&range.low*range.low>dist||range.high!=null&&range.high*range.high<dist)continue;
            }
            if(oneDistance){
                // The first NaN blocks native insertion sort from moving
                // later rows to the front. Otherwise the stable extreme is
                // the winner, without allocating or sorting a candidate list.
                if(!distanceBarrier){
                    if(best==null||(furthest?dist>bestDistance:dist<bestDistance)){
                        best=p;bestDistance=dist;
                    }
                    if(Double.isNaN(dist))distanceBarrier=true;
                }
            }else if(sortedDistance)keyed.add(new Distant(p,dist));
            else{
                result.add(p);
                // Native players_found stops as soon as an arbitrary
                // selection has enough matches. No sort or tail predicates.
                if(arbitrary&&result.size()>=limit)return List.copyOf(result);
            }
        }
        if(oneDistance)return best==null?List.of():List.of(best);
        if(sortedDistance)return distanceOrder(keyed,furthest,limit);
        if(order.equals("random"))Collections.shuffle(result,ThreadLocalRandom.current());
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
            out.add(Option.read(key,value,inverted));
            spaces(r);
            if(r.peek()!=',')break;
            r.at++;spaces(r);
        }
        return out;
    }
    private static void spaces(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
}

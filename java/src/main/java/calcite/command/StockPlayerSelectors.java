package calcite.command;

import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService.Player;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.BitSet;
import java.util.Arrays;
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
    /** Bounded stable native distance prefix, keeping only the best remaining
     * rows. Insertion sort's NaN barriers partition the input into independent
     * finite/infinite runs; no row may cross an unordered key. The caller still
     * visits every candidate/filter for a distance-ordered selector. */
    private static final class DistancePrefix {
        private final int limit;
        private final boolean furthest;
        private final Player[] players;
        private final double[] distances;
        private final int[] ordinals;
        private final ArrayList<Player> prefix;
        private int size,ordinal;
        DistancePrefix(int limit,boolean furthest){
            this.limit=limit;this.furthest=furthest;
            players=new Player[limit];distances=new double[limit];ordinals=new int[limit];
            prefix=new ArrayList<>(limit);
        }
        private boolean worse(double a,int ai,double b,int bi){
            return a==b?ai>bi:furthest?a<b:a>b;
        }
        private boolean worse(int a,int b){
            return worse(distances[a],ordinals[a],distances[b],ordinals[b]);
        }
        private void set(int at,Player p,double d,int n){players[at]=p;distances[at]=d;ordinals[at]=n;}
        private void swap(int a,int b){
            var p=players[a];double d=distances[a];int n=ordinals[a];
            set(a,players[b],distances[b],ordinals[b]);set(b,p,d,n);
        }
        private void down(int end){
            int at=0;
            for(;;){
                int left=at*2+1;if(left>=end)return;
                int right=left+1,child=right<end&&worse(right,left)?right:left;
                if(!worse(child,at))return;
                swap(child,at);at=child;
            }
        }
        private void flush(){
            // Max-heap by the native stable ordering: sort the retained run
            // in place, best first, without allocating one key per input row.
            for(int end=size-1;end>0;end--){swap(0,end);down(end);}
            for(int i=0;i<size;i++){prefix.add(players[i]);players[i]=null;}
            size=0;
        }
        void offer(Player player,double squared){
            int n=ordinal++,room=limit-prefix.size();
            if(room==0)return;
            if(Double.isNaN(squared)){
                flush();
                if(prefix.size()<limit)prefix.add(player);
                return;
            }
            if(size<room){
                int at=size++;set(at,player,squared,n);
                while(at>0){
                    int parent=(at-1)>>>1;
                    if(!worse(at,parent))break;
                    swap(at,parent);at=parent;
                }
            }else if(worse(distances[0],ordinals[0],squared,n)){
                set(0,player,squared,n);down(size);
            }
        }
        List<Player> finish(){flush();return List.copyOf(prefix);}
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
    /** Owner-confined immutable cohort cut shared by one execute command's
     * redirected branches. The order stamps come from the existing admitted
     * roster, not a new entity or player lookup authority. */
    public static final class Cut {
        private final Thread owner=Thread.currentThread();
        private final List<Player> input;
        private List<Player> global;
        private Map<String,LocalCut> local;
        private final Map<String,List<Option>> parsed=new HashMap<>();
        public Cut(List<Player> players){input=List.copyOf(players);}
        private List<Option> optionsFor(String text){return parsed.computeIfAbsent(text,key->List.copyOf(options(key)));}
        private List<Player> candidates(boolean worldLimited,String dimension,Aabb area){
            if(!worldLimited){if(global==null)global=orderedCandidates(input,false);return global;}
            if(local==null){
                var groups=new HashMap<String,ArrayList<Player>>();
                // Sort the complete cohort first, including any legacy zero
                // stamps; filtering a dimension before that could reorder ties.
                for(var p:orderedCandidates(input,true))groups.computeIfAbsent(p.dimension(),ignored->new ArrayList<>()).add(p);
                local=new HashMap<>();groups.forEach((key,rows)->local.put(key,new LocalCut(List.copyOf(rows))));
            }
            var realm=local.get(dimension);
            return realm==null?List.of():realm.candidates(area);
        }
        /** Read-only owner filter, applied before arbitrary early exit or
         * stable distance selection. The already admitted roster remains unchanged. */
        public List<Player> selectWhere(String text,Player source,Player executor,java.util.function.Predicate<Player> filter){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("player selector cut owner");
            return StockPlayerSelectors.select(text,source,input,executor,this,java.util.Objects.requireNonNull(filter));
        }
        public List<Player> select(String text,Player source,Player executor){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("player selector cut owner");
            return StockPlayerSelectors.select(text,source,input,executor,this,null);
        }
    }

    /** Horizontal cells index the player's actual box, not feet or guessed
     * default dimensions. Final Y/AABB and distance/health tests stay in
     * the native ordered selector loop. */
    private static final class LocalCut {
        private final List<Player> rows;
        private Map<Long,IntRows> cells;
        private boolean built;
        private int narrowQueries;
        private final BitSet chosen=new BitSet();
        LocalCut(List<Player> rows){this.rows=rows;}
        private static final class IntRows {
            int[] values=new int[4];int size;
            void add(int value){if(size==values.length)values=Arrays.copyOf(values,size*2);values[size++]=value;}
        }
        private static boolean finite(double n){return Double.isFinite(n)&&Math.abs(n)<=40_000_000;}
        private static int cell(double coordinate){return (int)Math.floor(coordinate)>>4;}
        private static long key(int x,int z){return ((long)z<<32)|(x&0xffffffffL);}
        private record Bounds(int x0,int z0,int x1,int z1){
            long count(){return ((long)x1-x0+1)*((long)z1-z0+1);}
        }
        private static Bounds bounds(Aabb area){
            if(area==null||!finite(area.minX())||!finite(area.maxX())||!finite(area.minZ())||!finite(area.maxZ()))return null;
            return new Bounds(cell(area.minX()),cell(area.minZ()),cell(area.maxX()),cell(area.maxZ()));
        }
        private void build(){
            built=true;
            var index=new HashMap<Long,IntRows>();
            long memberships=0;
            for(int i=0;i<rows.size();i++){
                var b=bounds(rows.get(i).motion().box());
                if(b==null||b.count()>64||b.count()>65_536-memberships)return;
                memberships+=b.count();
                for(int x=b.x0;x<=b.x1;x++)for(int z=b.z0;z<=b.z1;z++)
                    index.computeIfAbsent(key(x,z),ignored->new IntRows()).add(i);
            }
            cells=index;
        }
        List<Player> candidates(Aabb area){
            if(rows.size()<32)return rows;
            var b=bounds(area);
            if(b==null||b.count()>Math.min(128,rows.size()))return rows;
            // A one-off narrow query stays an ordinary owner scan. Repeated
            // branch queries amortize the bounded spatial cut.
            if(!built&&++narrowQueries>=2)build();
            if(cells==null)return rows;
            chosen.clear();
            for(int x=b.x0;x<=b.x1;x++)for(int z=b.z0;z<=b.z1;z++){
                var group=cells.get(key(x,z));if(group==null)continue;
                for(int i=0;i<group.size;i++)chosen.set(group.values[i]);
            }
            int size=chosen.cardinality();
            if(size>rows.size()/2)return rows;
            var result=new ArrayList<Player>(size);
            for(int i=chosen.nextSetBit(0);i>=0;i=chosen.nextSetBit(i+1))result.add(rows.get(i));
            return result; // ascending native entry ordinal, including distance ties
        }
    }

    public static List<Player> select(String text,Player source,List<Player> players) {
        return select(text,source,players,source);
    }
    /** Resolve @s against the executing entity while distance uses the command position. */
    public static List<Player> select(String text,Player source,List<Player> players,Player executor) {
        return select(text,source,players,executor,null,null);
    }
    private static List<Player> select(String text,Player source,List<Player> players,Player executor,Cut cut,java.util.function.Predicate<Player> filter) {
        if(!text.startsWith("@")) {
            String name=new CommandReader(text,0).quotedOrWord();
            UUID uuid=null;
            try{uuid=UUID.fromString(name);}catch(IllegalArgumentException ignored){}
            UUID id=uuid;
            return players.stream().filter(p->p.name().equalsIgnoreCase(name)||p.id().equals(id)).filter(p->filter==null||filter.test(p)).limit(1).toList();
        }
        char kind=text.charAt(1);
        var options=cut==null?options(text):cut.optionsFor(text);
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
        List<Player> candidates=kind=='s'?List.of(executor):cut==null?orderedCandidates(players,local):cut.candidates(local,source.dimension(),box);
        // Preserve the full sort for broad requests/small cohorts. Only the
        // bounded native prefix carries a max-heap, of at most 64 rows.
        var prefix=sortedDistance&&!oneDistance&&limit<=64&&limit<candidates.size()/2?new DistancePrefix(limit,furthest):null;
        var result=sortedDistance?null:new ArrayList<Player>();
        var keyed=sortedDistance&&!oneDistance&&prefix==null?new ArrayList<Distant>():null;
        Player best=null;double bestDistance=0;boolean distanceBarrier=false;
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
            if(!matches||filter!=null&&!filter.test(p))continue;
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
            }else if(prefix!=null)prefix.offer(p,dist);
            else if(sortedDistance)keyed.add(new Distant(p,dist));
            else{
                result.add(p);
                // Native players_found stops as soon as an arbitrary
                // selection has enough matches. No sort or tail predicates.
                if(arbitrary&&result.size()>=limit)return List.copyOf(result);
            }
        }
        if(oneDistance)return best==null?List.of():List.of(best);
        if(prefix!=null)return prefix.finish();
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

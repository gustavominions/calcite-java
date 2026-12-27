package calcite.command;

import calcite.command.StockSuggestionOrder.Choice;
import calcite.command.StockSuggestionOrder.Suggestions;
import java.util.*;

/** Independent source-derived slow native model beyond the historical exact
 * #1790 fixture: full Choice identity, translated tooltip, widening and
 * nontransitive mixed ordering including intentional same hashes. */
public final class StockSuggestionAccumulatorTest {
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static String units(String s,int from,int to){
        var result=new StringBuilder();
        for(int i=from;i<to;i++){
            char c=s.charAt(i);
            if(Character.isHighSurrogate(c)&&i+1<to&&Character.isLowSurrogate(s.charAt(i+1)))result.append(c).append(s.charAt(++i));
            else result.append(Character.isSurrogate(c)?'?':c);
        }
        return result.toString();
    }
    private static int hash(Choice c){
        int tooltip=0;if(c.tooltipKey()!=null){
            int style=1;for(int i=0;i<10;i++)style*=31;
            int contents=c.tooltipKey().hashCode()*31*31+1;
            tooltip=((31+contents)*31+style)*31+1;
        }
        int h=31*((31+(31+c.start())*31+c.end())*31+c.text().hashCode())+tooltip;
        if(c.number()!=null)h=(31+h)*31+c.number();
        return h^(h>>>16);
    }
    private static List<Choice> once(List<Choice> rows){
        // The slow native fixture preserves first submission, bucket scan
        // and in-bucket submission order, independently of hash-table keys.
        var unique=new ArrayList<Choice>();for(var r:rows)if(!unique.contains(r))unique.add(r);
        int cap=16;while(unique.size()*4>cap*3)cap*=2;
        var buckets=new TreeMap<Integer,List<Choice>>();
        for(var r:unique)buckets.computeIfAbsent(hash(r)&(cap-1),ignored->new ArrayList<>()).add(r);
        return buckets.values().stream().flatMap(List::stream).toList();
    }
    private static int compare(Choice a,Choice b,Map<Choice,int[]> keys){
        if(a.number()!=null&&b.number()!=null)return Integer.compare(a.number(),b.number());
        int[] x=keys.get(a),y=keys.get(b);
        for(int i=0;i<Math.min(x.length,y.length);i++)if(x[i]!=y[i])return Integer.compare(x[i],y[i]);
        return Integer.compare(x.length,y.length);
    }
    public static Suggestions referenceCreate(String input,List<Choice> all){
        if(all.isEmpty())return new Suggestions(0,0,List.of());
        int start=all.stream().mapToInt(Choice::start).min().orElseThrow(),end=all.stream().mapToInt(Choice::end).max().orElseThrow();
        var wide=new ArrayList<Choice>();
        for(var c:all)wide.add(c.start()==start&&c.end()==end?c:new Choice(start,end,units(input,start,c.start())+c.text()+units(input,c.end(),end),null,c.tooltipKey()));
        // Native mixed comparator cannot be passed to a general ordering
        // sort. Slow insertion is valid for every homogeneous case too.
        var result=new ArrayList<Choice>();var unique=once(wide);var keys=new HashMap<Choice,int[]>();
        for(var n:unique)keys.put(n,n.text().toLowerCase(Locale.ROOT).codePoints().toArray());
        for(var n:unique){int at=result.size();while(at>0&&compare(n,result.get(at-1),keys)<0)at--;result.add(at,n);}
        return new Suggestions(start,end,result);
    }
    private static Suggestions referenceMerge(String input,List<Suggestions> parts){
        if(parts.isEmpty())return new Suggestions(0,0,List.of());if(parts.size()==1)return parts.getFirst();
        return referenceCreate(input,once(parts.stream().flatMap(p->p.choices().stream()).toList()));
    }
    public static void main(String[] args){
        String input="A😀BCD";int observations=0,choices=0;
        var texts=List.of("Foo","FOO","foo","15","2","10","É","é","İ","i","𐐀","𐐨","😀","\uE000","Aa","BB");
        var tips=Arrays.asList(null,"argument.entity.selector.allPlayers","argument.entity.selector.nearestPlayer","argument.entity.options.type.description");
        // Equal texts with unequal tooltip or integer class must not be
        // discarded, and widening strips only the integer discriminator.
        var explicit=List.of(new Choice(1,2,"x",null,tips.get(1)),new Choice(1,3,"x",null,tips.get(1)),
                new Choice(1,3,"x",null,tips.get(2)),new Choice(1,3,"x",null,tips.get(2)),
                new Choice(2,4,"10",10,tips.get(3)),new Choice(1,4,"10",null,tips.get(3)),new Choice(1,4,"10",10,tips.get(3)));
        var made=StockSuggestionOrder.create(input,explicit);eq(made,referenceCreate(input,explicit),"tooltip identity/range/surrogate split");
        if(made.choices().stream().noneMatch(c->c.text().contains("?")&&c.tooltipKey()!=null))throw new AssertionError("native split scalar");
        observations++;choices+=made.choices().size();
        var r=new Random(1790);
        for(int trial=0;trial<360;trial++){
            int n=new int[]{0,1,12,13,24,25,48,49,96,97,160,200}[trial%12];
            var rows=new ArrayList<Choice>();
            for(int i=0;i<n;i++){
                if(!rows.isEmpty()&&r.nextInt(5)==0){rows.add(rows.get(r.nextInt(rows.size())));continue;}
                int lo=trial%3==0?1:r.nextInt(input.length()+1),hi=trial%3==0?input.length():lo+r.nextInt(input.length()-lo+1);
                boolean integer=trial%3==1||trial%3==2&&r.nextBoolean();Integer number=integer?r.nextInt(200)-100:null;
                rows.add(new Choice(lo,hi,integer?Integer.toString(number):texts.get(r.nextInt(texts.size())),number,tips.get(r.nextInt(tips.size()))));
            }
            var want=referenceCreate(input,rows);var actual=StockSuggestionOrder.create(input,rows);eq(actual,want,"create "+trial);
            var parts=new ArrayList<Suggestions>();int a=rows.size()/3,b=rows.size()*2/3;
            for(var part:List.of(rows.subList(0,a),rows.subList(Math.max(0,a-2),b),rows.subList(Math.max(0,b-2),rows.size())))
                parts.add(StockSuggestionOrder.create(input,part));
            var merged=StockSuggestionOrder.merge(input,parts);eq(merged,referenceMerge(input,parts),"merge "+trial);
            var plain=rows.stream().map(Choice::text).toList();
            var plainRef=referenceCreate(input,plain.stream().map(v->Choice.text(1,input.length(),v)).toList());
            var expectedResponse=new calcite.wire.PlayCommandSuggestions.Response(17,plainRef.start(),plainRef.end()-plainRef.start(),plainRef.texts());
            eq(StockSuggestionOrder.response(new calcite.wire.PlayCommandSuggestions.Request(17,input),1,plain),expectedResponse,"homogeneous wire specialization "+trial);
            observations+=3;choices+=actual.choices().size()+merged.choices().size()+plainRef.choices().size();
        }
        // All 1024 strings have the same Java String hash. The explicit
        // native bucket model remains submission-ordered, not Java's tree
        // bin iteration order, even for these synthetic colliding inputs.
        var hashes=new ArrayList<Choice>();for(int i=0;i<1024;i++){
            var s=new StringBuilder();for(int b=0;b<10;b++)s.append((i&(1<<b))==0?"Aa":"BB");hashes.add(Choice.text(0,1,s.toString()));
        }
        Collections.shuffle(hashes,new Random(1281));var result=StockSuggestionOrder.create("a",hashes);
        eq(result,referenceCreate("a",hashes),"same hash bucket and stable keys");observations++;choices+=result.choices().size();
        System.out.println("native accumulator: "+observations+" independent source-derived create/merge cases, "+choices+" complete typed/tooltip/range choices; historical exact native #1790 fixture separate");
    }
}

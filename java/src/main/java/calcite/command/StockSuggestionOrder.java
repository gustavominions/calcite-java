package calcite.command;

// Port of MIT Calcite command/dispatcher.calx Suggestions.create/merge and
// suggestion_hash, CAL-1281 / #1790. Copyright (c) 2026 Aaen Studios.

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Exact native suggestion accumulator. Existing stock/guest producers
 * retain their authority/range/response limits. The only native tooltip
 * kind in this collector is a bare translated key, with no style/arguments. */
public final class StockSuggestionOrder {
    private StockSuggestionOrder() {}
    public static final int STOCK_LIMIT=1000;

    public record Choice(int start,int end,String text,Integer number,String tooltipKey) {
        public Choice {
            if(start<0||end<start)throw new IllegalArgumentException("invalid suggestion range");
            java.util.Objects.requireNonNull(text);
        }
        public Choice(int start,int end,String text,Integer number){this(start,end,text,number,null);}
        public static Choice text(int start,int end,String text) {return new Choice(start,end,text,null);}
        public static Choice integer(int start,int end,int value) {return new Choice(start,end,Integer.toString(value),value);}
    }
    public record Suggestions(int start,int end,List<Choice> choices) {
        public Suggestions {choices=List.copyOf(choices);}
        public List<String> texts(){return choices.stream().map(Choice::text).toList();}
    }
    private record Keyed(Choice choice,String lower,boolean bmpOnly){}
    private record TextKey(String text,String lower,int bucket,boolean bmpOnly){}

    public static Suggestions create(String input,List<Choice> all) {
        if(all.isEmpty())return new Suggestions(0,0,List.of());
        int start=all.getFirst().start(),end=all.getFirst().end();
        for(var choice:all){
            start=Math.min(start,choice.start());
            end=Math.max(end,choice.end());
        }
        if(end>input.length())throw new IllegalArgumentException("suggestion range exceeds input");
        // Widen before dedup as native expand does. Expanded integer rows
        // lose number metadata, but the same tooltip is retained.
        List<Choice> wide=all;
        for(var choice:all)if(choice.start()!=start||choice.end()!=end){
            wide=new ArrayList<>(all.size());
            for(var value:all){
                if(value.start()==start&&value.end()==end)wide.add(value);
                else wide.add(new Choice(start,end,unitSlice(input,start,value.start())
                        +value.text()+unitSlice(input,value.end(),end),null,value.tooltipKey()));
            }
            break;
        }
        var ordered=hashSetOrder(wide);
        // The native #1790 delta computes lower_root once per distinct
        // suggestion, then stable-sorts the common homogeneous case. This
        // removes case-fold allocation/computation from every comparison.
        var keys=new Keyed[ordered.size()];
        boolean integers=false,text=false;
        for(int i=0;i<keys.length;i++){
            var choice=ordered.get(i);String lower=choice.text().toLowerCase(Locale.ROOT);
            keys[i]=new Keyed(choice,lower,lower.codePointCount(0,lower.length())==lower.length());
            if(choice.number()==null)text=true;else integers=true;
        }
        // IntegerSuggestion's comparator is numeric only when both sides
        // are numbers. Mixed numbers/text have a nontransitive comparator;
        // native insertion order, not TimSort, is the required result.
        if(integers&&text){
            for(int i=1;i<keys.length;i++){
                Keyed value=keys[i];int p=i;
                while(p>0&&compare(value,keys[p-1])<0){keys[p]=keys[p-1];p--;}
                keys[p]=value;
            }
        }else Arrays.sort(keys,StockSuggestionOrder::compare); // stable on equal keys
        var result=new ArrayList<Choice>(keys.length);
        for(var key:keys)result.add(key.choice());
        return new Suggestions(start,end,result);
    }

    public static Suggestions merge(String input,List<Suggestions> parts) {
        if(parts.isEmpty())return new Suggestions(0,0,List.of());
        if(parts.size()==1)return parts.getFirst();
        var all=new ArrayList<Choice>();
        for(var part:parts)all.addAll(part.choices());
        // Native merge first takes children through their own intermediate
        // HashSet order, then create widens and deduplicates again.
        return create(input,hashSetOrder(all));
    }

    /** Serialize one globally merged stock reply; the native cap is applied after create/merge. */
    public static PlayCommandSuggestions.Response mergedResponse(PlayCommandSuggestions.Request request,List<Suggestions> parts){
        var result=merge(request.command(),parts);
        var texts=new ArrayList<String>();
        var tips=new java.util.HashMap<Integer,String>();
        for(var choice:result.choices()){
            if(texts.size()==STOCK_LIMIT)break;
            if(choice.tooltipKey()!=null)tips.put(texts.size(),choice.tooltipKey());
            texts.add(choice.text());
        }
        return new PlayCommandSuggestions.Response(request.id(),result.start(),result.end()-result.start(),texts,tips);
    }

    /** Recover an existing single-range provider's exact text/tooltip choices. */
    public static Suggestions part(PlayCommandSuggestions.Response response){
        if(response.suggestions().isEmpty())return new Suggestions(0,0,List.of());
        var choices=new ArrayList<Choice>();
        for(int i=0;i<response.suggestions().size();i++)
            choices.add(new Choice(response.start(),response.start()+response.length(),response.suggestions().get(i),null,response.tooltipKeys().get(i)));
        return new Suggestions(response.start(),response.start()+response.length(),choices);
    }

    public static Suggestions literal(String input,int start,String literal){
        String typed=input.substring(start);
        return create(input,!literal.equals(typed)&&literal.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))
                ?List.of(Choice.text(start,input.length(),literal)):List.of());
    }

    /** Native from_units keeps UTF-16 indices, but a surrogate left
     * alone at a slice boundary is the literal '?' rather than an
     * invalid Unicode scalar. Common valid/ASCII slices allocate no
     * additional normalization buffer. */
    public static String unitSlice(String input,int start,int end){
        String slice=input.substring(start,end);
        StringBuilder normalized=null;
        for(int i=0;i<slice.length();i++){
            char c=slice.charAt(i);
            if(Character.isHighSurrogate(c)&&i+1<slice.length()&&Character.isLowSurrogate(slice.charAt(i+1))){
                if(normalized!=null)normalized.append(c).append(slice.charAt(i+1));i++;continue;
            }
            if(Character.isSurrogate(c)){
                if(normalized==null)normalized=new StringBuilder(slice.length()).append(slice,0,i);
                normalized.append('?');
            }else if(normalized!=null)normalized.append(c);
        }
        return normalized==null?slice:normalized.toString();
    }

    private static int compare(Keyed a,Keyed b) {
        if(a.choice().number()!=null&&b.choice().number()!=null)return Integer.compare(a.choice().number(),b.choice().number());
        return compareLower(a.lower(),b.lower(),a.bmpOnly()&&b.bmpOnly());
    }
    private static int compareLower(String x,String y,boolean bmp){
        // Native strings compare Unicode scalars. For the common BMP/ASCII
        // pair scalar == UTF-16 order; use the JDK compact-string compare.
        if(bmp)return x.compareTo(y);
        int i=0,j=0;
        while(i<x.length()&&j<y.length()){
            int aa=x.codePointAt(i),bb=y.codePointAt(j);
            if(aa!=bb)return Integer.compare(aa,bb);
            i+=Character.charCount(aa);j+=Character.charCount(bb);
        }
        return Integer.compare(x.length()-i,y.length()-j);
    }

    private static List<Choice> hashSetOrder(List<Choice> all) {
        // Native's explicit HashSet model: first occurrence, default capacity,
        // load factor .75, bucket scan and submission order inside a bucket.
        // Equality is independent of its modeled Java tooltip/hash values.
        var once=new ArrayList<>(new LinkedHashSet<>(all));
        int size=hashCapacity(once.size());
        int[] cursor=new int[size+1],buckets=new int[once.size()];
        // Stable counting scatter is the exact native sort on (bucket,
        // submission index), without rehashing choices in every comparison.
        for(int i=0;i<once.size();i++){
            int bucket=spreadHash(once.get(i))&(size-1);
            buckets[i]=bucket;cursor[bucket+1]++;
        }
        for(int i=1;i<cursor.length;i++)cursor[i]+=cursor[i-1];
        var ordered=new Choice[once.size()];
        for(int i=0;i<ordered.length;i++)ordered[cursor[buckets[i]]++]=once.get(i);
        return Arrays.asList(ordered);
    }

    private static int hashCapacity(int count){
        int size=16;while((long)count*4>(long)size*3)size=Math.multiplyExact(size,2);return size;
    }
    private static int spreadHash(Choice c) {
        // Native Objects.hash(StringRange,text,tooltip); IntegerSuggestion
        // adds its number to that hash. Bare translatable tooltip equality
        // and hash are exactly dispatcher.calx::tooltip_hash.
        int range=(31+c.start())*31+c.end();
        int h=((31+range)*31+c.text().hashCode())*31+tooltipHash(c.tooltipKey());
        if(c.number()!=null)h=(31+h)*31+c.number();
        return h^(h>>>16);
    }
    private static final int EMPTY_STYLE_HASH=31*31*31*31*31*31*31*31*31*31;
    private static int tooltipHash(String key){
        if(key==null)return 0;
        int contents=key.hashCode()*31*31+1;
        return ((31+contents)*31+EMPTY_STYLE_HASH)*31+1;
    }

    /** A single existing stock or bounded guest text provider after its
     * own filtering. Cap after create, never before dedup/hash/tie order. */
    public static PlayCommandSuggestions.Response response(PlayCommandSuggestions.Request request,int start,List<String> texts) {
        if(texts.isEmpty())return new PlayCommandSuggestions.Response(request.id(),0,0,List.of());
        int end=request.command().length();
        if(start<0||start>end)throw new IllegalArgumentException("invalid suggestion range");
        // The real plain provider always has one range, no numeric or
        // tooltip metadata. No widening is required. Stable sort directly
        // by (folded text, native bucket) with submission order for tied
        // bucket matches, equivalent to hashSetOrder then homogeneous sort.
        // Avoid allocating a Choice, generic keyed row and intermediate
        // immutable suggestion list for every ordinary wire option.
        var once=new LinkedHashSet<>(texts);
        int mask=hashCapacity(once.size())-1,range=(31+start)*31+end;
        var keys=new TextKey[once.size()];int i=0;
        for(String value:once){
            int hash=((31+range)*31+value.hashCode())*31;
            String lower=value.toLowerCase(Locale.ROOT);
            keys[i++]=new TextKey(value,lower,(hash^(hash>>>16))&mask,lower.codePointCount(0,lower.length())==lower.length());
        }
        Arrays.sort(keys,(a,b)->{
            int folded=compareLower(a.lower(),b.lower(),a.bmpOnly()&&b.bmpOnly());
            return folded!=0?folded:Integer.compare(a.bucket(),b.bucket());
        });
        int count=Math.min(STOCK_LIMIT,keys.length);var result=new ArrayList<String>(count);
        for(i=0;i<count;i++)result.add(keys[i].text());
        return new PlayCommandSuggestions.Response(request.id(),start,end-start,result);
    }
}

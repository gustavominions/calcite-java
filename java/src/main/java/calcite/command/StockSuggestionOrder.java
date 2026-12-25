package calcite.command;

// Port of MIT Calcite command/dispatcher.calx Suggestions.create/merge and
// suggestion_hash, CAL-1281 / #1790. Copyright (c) 2026 Aaen Studios.

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Comparator;

/** Exact order of the stock, tooltip-free Brigadier suggestion domain.
 * The caller's source order matters for equal-hash-bucket ties. */
public final class StockSuggestionOrder {
    private StockSuggestionOrder() {}
    public static final int STOCK_LIMIT=1000;

    public record Choice(int start,int end,String text,Integer number) {
        public Choice {
            if(start<0||end<start)throw new IllegalArgumentException("invalid suggestion range");
            java.util.Objects.requireNonNull(text);
        }
        public static Choice text(int start,int end,String text) {return new Choice(start,end,text,null);}
        public static Choice integer(int start,int end,int value) {return new Choice(start,end,Integer.toString(value),value);}
    }
    public record Suggestions(int start,int end,List<Choice> choices) {
        public Suggestions {choices=List.copyOf(choices);}
        public List<String> texts(){return choices.stream().map(Choice::text).toList();}
    }

    public static Suggestions create(String input,List<Choice> all) {
        if(all.isEmpty())return new Suggestions(0,0,List.of());
        int start=all.getFirst().start(),end=all.getFirst().end();
        for(var choice:all){
            start=Math.min(start,choice.start());
            end=Math.max(end,choice.end());
        }
        if(end>input.length())throw new IllegalArgumentException("suggestion range exceeds input");
        var wide=new ArrayList<Choice>(all.size());
        for(var choice:all) {
            boolean same=choice.start()==start&&choice.end()==end;
            if(same)wide.add(choice);
            else wide.add(Choice.text(start,end,input.substring(start,choice.start())
                    +choice.text()+input.substring(choice.end(),end)));
        }
        var ordered=hashSetOrder(wide);
        boolean integers=ordered.stream().anyMatch(c->c.number()!=null);
        boolean text=ordered.stream().anyMatch(c->c.number()==null);
        // IntegerSuggestion's comparison is numeric only when both sides are
        // numbers. Mixed text/numbers have no transitive comparator, so preserve
        // native step-by-step insertion order instead of sorting with TimSort.
        if(integers&&text) {
            for(int i=1;i<ordered.size();i++) {
                int p=i;
                while(p>0&&compare(ordered.get(p),ordered.get(p-1))<0) {
                    var old=ordered.get(p-1);
                    ordered.set(p-1,ordered.get(p));
                    ordered.set(p,old);
                    p--;
                }
            }
        }else ordered.sort(StockSuggestionOrder::compare);
        return new Suggestions(start,end,ordered);
    }

    public static Suggestions merge(String input,List<Suggestions> parts) {
        if(parts.isEmpty())return new Suggestions(0,0,List.of());
        if(parts.size()==1)return parts.getFirst();
        var all=new ArrayList<Choice>();
        for(var part:parts)all.addAll(part.choices());
        return create(input,hashSetOrder(all));
    }

    private static int compare(Choice a,Choice b) {
        if(a.number()!=null&&b.number()!=null)return Integer.compare(a.number(),b.number());
        // Native strings compare Unicode scalar values after lower_root. Java
        // String.compareTo instead compares UTF-16 code units around surrogates.
        String x=a.text().toLowerCase(Locale.ROOT),y=b.text().toLowerCase(Locale.ROOT);
        int i=0,j=0;
        while(i<x.length()&&j<y.length()){
            int aa=x.codePointAt(i),bb=y.codePointAt(j);
            if(aa!=bb)return Integer.compare(aa,bb);
            i+=Character.charCount(aa);j+=Character.charCount(bb);
        }
        return Integer.compare(x.length()-i,y.length()-j);
    }

    private static ArrayList<Choice> hashSetOrder(List<Choice> all) {
        // Native's explicit HashSet model: first occurrence, default capacity,
        // load factor 0.75, bucket scan order, original order within a bucket.
        var once=new ArrayList<>(new LinkedHashSet<>(all));
        int size=16;
        while((long)once.size()*4>(long)size*3)size=Math.multiplyExact(size,2);
        int mask=size-1;
        once.sort(Comparator.comparingInt(c->spreadHash(c)&mask));
        return once;
    }

    private static int spreadHash(Choice c) {
        // Objects.hash(StringRange, text, tooltip), tooltip absent (0).
        int range=(31+c.start())*31+c.end();
        int h=((31+range)*31+c.text().hashCode())*31;
        if(c.number()!=null)h=(31+h)*31+c.number();
        return h^(h>>>16);
    }

    /** A single existing stock provider, after filtering in provider order.
     * Cap after create, never before hash ordering or case-insensitive ties. */
    public static PlayCommandSuggestions.Response response(PlayCommandSuggestions.Request request,int start,List<String> texts) {
        var choices=new ArrayList<Choice>(texts.size());
        for(String value:texts)choices.add(Choice.text(start,request.command().length(),value));
        var result=create(request.command(),choices);
        return new PlayCommandSuggestions.Response(request.id(),result.start(),result.end()-result.start(),
                result.texts().stream().limit(STOCK_LIMIT).toList());
    }
}

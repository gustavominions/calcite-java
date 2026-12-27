package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Native LentBoard score projection, exact immutable images and duplicates. */
public final class StockLentScoreIndexTest {
    private record Key(String holder,String objective){}
    private static final List<String> OBJECTIVES=List.of("a","b","c");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag row(String h,String o,Tag v){
        var fields=new LinkedHashMap<String,Tag>();fields.put("Name",new StringTag(h));fields.put("Objective",new StringTag(o));
        if(v!=null)fields.put("Score",v);return new CompoundTag(fields);
    }
    private static CompoundTag objective(String o){return new CompoundTag(Map.of("Name",new StringTag(o)));}
    private static CompoundTag image(List<Tag> records,List<String> objectives){
        return new CompoundTag(Map.of("Objectives",new ListTag(10,objectives.stream().map(o->(Tag)objective(o)).toList()),
                "PlayerScores",new ListTag(records.isEmpty()?0:10,records)));
    }
    private static int number(Tag v){
        if(v instanceof ByteTag n)return n.value();if(v instanceof ShortTag n)return n.value();if(v instanceof IntTag n)return n.value();
        if(v instanceof LongTag n)return (int)n.value();if(v instanceof FloatTag n)return (int)n.value();if(v instanceof DoubleTag n)return (int)n.value();
        return 0;
    }
    private static Map<Key,Integer> reference(List<Tag> rows,List<String> known){
        var values=new HashMap<Key,Integer>();
        for(Tag t:rows)if(t instanceof CompoundTag row&&row.children().get("Objective") instanceof StringTag o&&known.contains(o.value())){
            String h=row.children().get("Name") instanceof StringTag name?name.value():"";
            values.put(new Key(h,o.value()),number(row.children().get("Score")));
        }
        return values;
    }
    private static OptionalInt expected(Map<Key,Integer> ref,String h,String o){
        Integer v=ref.get(new Key(h,o));return v==null?OptionalInt.empty():OptionalInt.of(v);
    }
    private static void verify(StockLentScoreIndex index,Map<Key,Integer> ref,List<String> people){
        for(String h:people)for(String o:OBJECTIVES)eq(index.score(h,o),expected(ref,h,o));
    }
    private static class Dice {
        long s=42;
        int next(int n){s=s*6364136223846793005L+1442695040888963407L;return (int)((s>>>33)%n);}
    }
    private static Object[] parts(StockLentScoreIndex index)throws Exception{
        var f=StockLentScoreIndex.class.getDeclaredField("parts");f.setAccessible(true);return (Object[])f.get(index);
    }
    private static int shared(StockLentScoreIndex a,StockLentScoreIndex b)throws Exception{
        Object[] p=parts(a),q=parts(b);int n=0;for(int i=0;i<p.length;i++)if(p[i]==q[i])n++;return n;
    }
    public static void main(String[] args)throws Exception{
        var people=new ArrayList<String>();
        for(int i=0;i<40;i++)people.add(i%2==0?"#h"+i:new UUID(7,i).toString());
        people.add("0-0-0-0-9");people.add("00000000-0000-0000-0000-000000000009");
        people.add("");people.add("𝄞名前");
        var dice=new Dice();var rows=new ArrayList<Tag>();List<String> objectives=OBJECTIVES;
        var base=image(rows,objectives);var index=StockLentScoreIndex.build(base);
        CompoundTag older=null;StockLentScoreIndex prior=null;Map<Key,Integer> remembered=null;
        long comparisons=0;
        for(int step=0;step<6000;step++){
            String h=people.get(dice.next(people.size())),o=OBJECTIVES.get(dice.next(3));
            int op=dice.next(24);
            switch(op){
                case 0 -> rows.removeIf(t->new StringTag(h).equals(((CompoundTag)t).children().get("Name")));
                case 1 -> rows.removeIf(t->{var r=(CompoundTag)t;return new StringTag(h).equals(r.children().get("Name"))&&new StringTag(o).equals(r.children().get("Objective"));});
                case 2 -> {if(!rows.isEmpty())rows.remove(dice.next(rows.size()));}
                case 3 -> {if(!rows.isEmpty())Collections.swap(rows,dice.next(rows.size()),dice.next(rows.size()));}
                case 4 -> objectives=objectives.size()==3?List.of("a","b"):OBJECTIVES; // orphan visibility
                case 5 -> {if(older==null){older=base;prior=index;remembered=reference(rows,objectives);}}
                case 6 -> {if(prior!=null){verify(prior,remembered,people);comparisons+=people.size()*3;prior=null;older=null;}}
                default -> {
                    Tag value=switch(dice.next(8)){
                        case 0->null;case 1->new ByteTag((byte)dice.next(256));case 2->new ShortTag((short)dice.next(65536));
                        case 3->new LongTag((long)dice.next(100)+4294967296L);case 4->new FloatTag(-dice.next(100)-.75f);
                        case 5->new DoubleTag(Double.NaN);case 6->new StringTag("bad");default->new IntTag(dice.next(100));
                    };
                    var fresh=row(h,o,value);
                    if(op==7&&!rows.isEmpty())rows.set(dice.next(rows.size()),fresh);else rows.add(fresh);
                }
            }
            var next=image(rows,objectives);
            index=index.refresh(base,next);base=next;
            verify(index,reference(rows,objectives),people);comparisons+=people.size()*3;
        }
        // Large one-holder edit shares every other native partition.
        var many=new ArrayList<Tag>();for(int i=0;i<4096;i++)for(String o:OBJECTIVES)many.add(row("#holder"+i,o,new IntTag(i)));
        var first=image(many,OBJECTIVES);var a=StockLentScoreIndex.build(first);
        many.set(6144,row("#holder2048","a",new IntTag(-10)));
        var second=image(many,OBJECTIVES);var b=a.refresh(first,second);
        eq(shared(a,b),255);eq(a.score("#holder2048","a"),OptionalInt.of(2048));eq(b.score("#holder2048","a"),OptionalInt.of(-10));
        // A metadata-only replacement is the same score index.
        var fields=new LinkedHashMap<>(((CompoundTag)many.get(6144)).children());fields.put("display",new StringTag("new"));
        many.set(6144,new CompoundTag(fields));var third=image(many,OBJECTIVES);
        eq(b.refresh(second,third)==b,true);
        // A whole cut above MOST_CHANGED must still be exact; previous
        // partitions remain immutable, and a removed objective is invisible.
        for(int i=0;i<1200;i++)many.set(i*3,row("#holder"+i,"a",new IntTag(-i-1)));
        var whole=image(many,OBJECTIVES);var rebuilt=b.refresh(third,whole);
        var fourth=image(many,List.of("a","b"));var c=rebuilt.refresh(whole,fourth);
        for(int i=0;i<4096;i++){
            eq(c.score("#holder"+i,"c"),OptionalInt.empty());eq(b.score("#holder"+i,"c"),OptionalInt.of(i));
            var want=OptionalInt.of(i<1200?-i-1:i==2048?-10:i);
            eq(rebuilt.score("#holder"+i,"a"),want);eq(c.score("#holder"+i,"a"),want);
            comparisons+=4;
        }
        eq(c.score(null,"a"),OptionalInt.empty());eq(c.score("#holder1",null),OptionalInt.empty());
        // Old image publication out of order is just another exact
        // before/after cut (not a pretend native loan-generation stamp).
        var reverted=c.refresh(fourth,first);
        eq(reverted.score("#holder2048","a"),OptionalInt.of(2048));
        System.out.println(comparisons+" exact score observations across 6000 source-shaped immutable cuts; 255/256 shared parts, metadata reuse, duplicate/old-image/full rebuild");
    }
}

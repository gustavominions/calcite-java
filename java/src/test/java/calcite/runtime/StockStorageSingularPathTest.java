package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Native Search cardinality, one retained logical value, exact full match/depth behavior. */
public final class StockStorageSingularPathTest {
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static String missing(Runnable run){
        try{run.run();throw new AssertionError("missing path accepted");}
        catch(StockStoragePath.Failure f){return f.key+":"+f.path;}
    }
    private static void compare(Tag data,String path){
        var all=StockStoragePath.find(data,path);var one=StockStoragePath.single(data,path);
        eq(one.count(),all.size());eq(one.value(),all.size()==1?all.getFirst():null);
        if(all.isEmpty())eq(missing(()->StockStoragePath.singleRequired(data,path)),missing(()->StockStoragePath.findRequired(data,path)));
        else eq(StockStoragePath.singleRequired(data,path),one);
    }
    public static void main(String[] args){
        var parsed=(CompoundTag)StockStoragePathTest.tag("{bytes:[B;1b,-2b],ints:[I;1],longs:[L;7L,8L],none:[I;],"
                +"mixed:[\"a\",3s,{k:1,v:{n:9}},{k:2,v:{n:8}},{k:1,v:{n:7}}],"
                +"nested:[{row:[{n:10}]},{row:[]},{row:[{n:20},{n:30}]}],key:{x:1}}");
        var fields=new LinkedHashMap<>(parsed.children());
        var physical=new ArrayList<>(((ListTag)fields.get("mixed")).elements());
        var literal=new CompoundTag(Map.of("",new IntTag(7)));
        physical.add(new CompoundTag(Map.of("",literal))); // actual literal empty-key logical compound
        fields.put("mixed",new ListTag(10,physical));Tag data=new CompoundTag(fields);
        eq(StockStoragePath.single(data,"mixed[-1]").value(),literal);
        List<String> paths=List.of("bytes[]","bytes[-1]","bytes[99]","bytes[].missing","ints[]","ints[0]","ints[].missing",
                "longs[]","longs[1]","none[]","none[0]","mixed[]","mixed[0]","mixed[-1]","mixed[1]","mixed[{k:1}]","mixed[{k:1}].v",
                "mixed[{k:2}].v.n","mixed[{k:0}].v","mixed[{k:1}].absent","nested[].row[]","nested[0].row[].n","nested[].row[].n",
                "nested[].row[].missing","nested[1].row[]","nested[1].row[].n","{key:{x:1}}.key","{key:{x:2}}.key","key{x:1}.x","key{x:2}.x","absent");
        for(int i=0;i<200;i++)for(String path:paths)compare(data,path);
        var numbers=StockStoragePath.countQuery("ints[]");eq(numbers.singleNumericInt(data),OptionalInt.of(1));
        eq(StockStoragePath.countQuery("bytes[]").singleNumericInt(data),OptionalInt.empty());
        eq(StockStoragePath.countQuery("mixed[1]").singleNumericInt(data),OptionalInt.of(3));
        // More than two early matches must not skip the existing match budget.
        var needle=new IntTag(1);var children=new ArrayList<Tag>(1024);
        for(int i=0;i<1023;i++)children.add(new IntTag(0));children.add(needle);
        var row=new CompoundTag(Map.of("k",new ListTag(3,children),"v",needle));
        var expensive=new CompoundTag(Map.of("rows",new ListTag(10,Collections.nCopies(1024,row))));
        for(Runnable attempted:List.<Runnable>of(()->StockStoragePath.find(expensive,"rows[{k:[1]}].v"),
                ()->StockStoragePath.single(expensive,"rows[{k:[1]}].v"),
                ()->StockStoragePath.countQuery("rows[{k:[1]}].v").singleNumericInt(expensive))){
            try{attempted.run();throw new AssertionError("match budget skipped after early hits");}
            catch(IllegalArgumentException expected){check(expected.getMessage().contains("match work exceeds"),"unexpected refusal "+expected);}
        }
        System.out.println(paths.size()*200+" exact all/singular cardinalities and logical values, missing prefixes, full match-budget rejection after early hits");
    }
}

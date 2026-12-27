package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;
import static calcite.runtime.StockStoragePathTest.tag;

/** Native src/test/nbt_path.calx::printing fixtures and rich sibling shape. */
public final class StockNbtPrettyTest {
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    public static String shown(Tag t){
        if(t instanceof StringTag str)return str.value();
        if(!(t instanceof CompoundTag c))throw new AssertionError("component "+t);
        String text=((StringTag)c.children().get("text")).value();
        if(c.children().get("color") instanceof StringTag color)text=color.value()+"("+text+")";
        var out=new StringBuilder(text);
        if(c.children().get("extra") instanceof ListTag list)
            for(Tag e:StockStoragePath.elements(list))out.append(shown(e));
        return out.toString();
    }
    private static void check(String snbt,String expected){
        eq(shown(StockNbtPretty.render(tag(snbt))),expected);
    }
    public static void main(String[]args){
        check("{a:1b}","{aqua(a): gold(1)red(b)}");
        check("[1,2]","[gold(1), gold(2)]");
        check("[\"x\",3s]","[\"green(x)\", gold(3)red(s)]");
        check("[I;1,2]","[red(I); gold(1), gold(2)]");
        check("{\"a b\":1.5d}","{\"aqua(a b)\": gold(1.5)red(d)}");
        check("{s:'say \"hi\"'}","{aqua(s): 'green(say \"hi\")'}");
        check("{}","{}");
        check("[L;5L]","[red(L); gold(5)red(L)]");
        check("1.0E10f","gold(1.0E10)red(f)");
        var one=(CompoundTag)StockNbtPretty.render(tag("{a:1b}"));
        eq(((ListTag)one.children().get("extra")).elements().size(),8);
        var reversed=new LinkedHashMap<String,Tag>();reversed.put("z",new IntTag(2));reversed.put("a",new IntTag(1));
        eq(shown(StockNbtPretty.render(new CompoundTag(reversed))),"{aqua(a): gold(1), aqua(z): gold(2)}");
        int[] array=new int[129];for(int i=0;i<array.length;i++)array[i]=i;
        String longArray=shown(StockNbtPretty.render(new IntArrayTag(array)));
        if(!longArray.endsWith("gold(127),gray(<...>)]"))throw new AssertionError(longArray);
        Tag deep=new IntTag(1);
        for(int i=0;i<66;i++)deep=new CompoundTag(Map.of("a",deep));
        if(!shown(StockNbtPretty.render(deep)).contains("gray(<...>)"))throw new AssertionError("depth marker");
        try{
            StockNbtPretty.render(new ListTag(3,Collections.nCopies(22000,new IntTag(1))));
            throw new AssertionError("expanded component exceeded wire tag budget");
        }catch(IllegalArgumentException expected){}
        System.out.println("9 native rich text fixtures, exact empty-sibling count, hash order, depth/array markers and component budget");
    }
}

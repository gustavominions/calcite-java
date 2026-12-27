package calcite.runtime;

// Port of MIT Calcite nbt/pretty.calx. Copyright (c) 2026 Aaen Studios.

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.*;
import java.util.regex.Pattern;

/** Rich TextComponentTagVisitor output for the already-admitted stock data query. */
public final class StockNbtPretty {
    private static final int MAX_DEPTH=64,MAX_ARRAY=128;
    private static final Pattern SIMPLE=Pattern.compile("[A-Za-z0-9._+\\-]+");
    private StockNbtPretty(){}

    public static Tag render(Tag tag){
        var printer=new Printer();
        printer.visit(Objects.requireNonNull(tag),0);
        return component("",null,printer.pieces);
    }

    private static Tag component(String text,String color,List<Tag> extra){
        if(color==null&&extra.isEmpty())return new StringTag(text);
        var fields=new HashMap<String,Tag>();
        fields.put("text",new StringTag(text));
        if(!extra.isEmpty())fields.put("extra",componentList(extra));
        if(color!=null)fields.put("color",new StringTag(color));
        return new CompoundTag(fields);
    }

    private static ListTag componentList(List<Tag> values){
        if(values.isEmpty())return new ListTag(0,List.of());
        if(values.stream().allMatch(StringTag.class::isInstance))return new ListTag(8,values);
        var out=new ArrayList<Tag>(values.size());
        for(Tag value:values)out.add(value instanceof CompoundTag?value:new CompoundTag(Map.of("",value)));
        return new ListTag(10,out);
    }

    private static Tag key(String name){
        if(SIMPLE.matcher(name).matches())return component(name,"aqua",List.of());
        String quoted=CommandSnbtPrefix.print(new StringTag(name));
        String mark=quoted.substring(0,1);
        return component(mark,null,List.of(component(quoted.substring(1,quoted.length()-1),"aqua",List.of()),
                new StringTag(mark)));
    }

    private static boolean number(Tag tag){
        return tag instanceof ByteTag||tag instanceof ShortTag||tag instanceof IntTag||
                tag instanceof LongTag||tag instanceof FloatTag||tag instanceof DoubleTag;
    }

    private static final class Printer {
        final ArrayList<Tag> pieces=new ArrayList<>();
        int tags;
        long bytes;
        // Charge expanded components before appending, not just the compact
        // saved NBT. Preserve the existing network tag/UTF/byte budget.
        private void charge(Tag tag){
            tags++;
            switch(tag){
                case StringTag s -> bytes+=2L+utf(s.value());
                case CompoundTag c -> {
                    bytes++;
                    for(var row:c.children().entrySet()){
                        bytes+=3L+utf(row.getKey());
                        charge(row.getValue());
                    }
                }
                case ListTag l -> {
                    bytes+=5;
                    for(Tag value:l.elements())charge(value);
                }
                default -> throw new IllegalArgumentException("not a pretty component");
            }
            if(tags>NbtCodec.DEFAULT_LIMITS.tags()-128||bytes>NbtCodec.DEFAULT_LIMITS.bytes()-65_536L)
                throw new IllegalArgumentException("pretty data exceeds stock wire budget");
        }
        private static int utf(String text){
            int size=0;
            for(int i=0;i<text.length();i++){
                int c=text.charAt(i);
                size+=c>=1&&c<=127?1:c<=2047?2:3;
                if(size>65_535)throw new IllegalArgumentException("pretty data text exceeds UTF limit");
            }
            return size;
        }

        private void add(Tag piece){
            // Plain sibling may need an anonymous compound wrapper in a
            // mixed extra list. Conservatively charge that outer element.
            if(piece instanceof StringTag){tags++;bytes+=4;}
            charge(piece);pieces.add(piece);
        }
        private void plain(String text){add(new StringTag(text));}
        private void colored(String text,String color){add(component(text,color,List.of()));}
        private void digits(String value,String suffix){
            colored(value,"gold");if(!suffix.isEmpty())colored(suffix,"red");
        }

        void visit(Tag tag,int depth){
            switch(tag){
                case End ignored -> {}
                case ByteTag n -> digits(Byte.toString(n.value()),"b");
                case ShortTag n -> digits(Short.toString(n.value()),"s");
                case IntTag n -> digits(Integer.toString(n.value()),"");
                case LongTag n -> digits(Long.toString(n.value()),"L");
                case FloatTag n -> digits(Float.toString(n.value()+0.0f),"f");
                case DoubleTag n -> digits(Double.toString(n.value()+0.0),"d");
                case StringTag s -> {
                    String quoted=CommandSnbtPrefix.print(s),mark=quoted.substring(0,1);
                    plain(mark);colored(quoted.substring(1,quoted.length()-1),"green");plain(mark);
                }
                case ByteArrayTag a -> {byte[] v=a.value();array("B",v.length,i->Byte.toString(v[i]),"b");}
                case IntArrayTag a -> {int[] v=a.value();array("I",v.length,i->Integer.toString(v[i]),"");}
                case LongArrayTag a -> {long[] v=a.value();array("L",v.length,i->Long.toString(v[i]),"L");}
                case ListTag l -> list(StockStoragePath.elements(l),depth);
                case CompoundTag c -> compound(c,depth);
            }
        }

        private void array(String prefix,int length,java.util.function.IntFunction<String> get,String suffix){
            plain("[");colored(prefix,"red");plain(";");
            for(int i=0;i<length&&i<MAX_ARRAY;i++){
                plain(" ");digits(get.apply(i),suffix);
                if(i!=length-1)plain(",");
            }
            if(length>MAX_ARRAY)colored("<...>","gray");
            plain("]");
        }

        private void list(List<Tag> items,int depth){
            plain("[");
            if(!items.isEmpty()){
                if(depth>=MAX_DEPTH)colored("<...>","gray");
                else{
                    boolean spread=items.size()<8&&items.stream().anyMatch(t->!number(t));
                    for(int i=0;i<items.size();i++){
                        if(spread)plain("");
                        else if(i!=0){plain(",");plain(" ");}
                        visit(items.get(i),depth+1);
                        if(spread&&i!=items.size()-1){plain(",");plain(" ");}
                    }
                }
            }
            plain("]");
        }

        private void compound(CompoundTag source,int depth){
            plain("{");
            if(!source.children().isEmpty()){
                if(depth>=MAX_DEPTH)colored("<...>","gray");
                else{
                    // Native CompoundTag traversal is JavaHashMap, not
                    // alphabetical SNBT. Saved physical order is the
                    // insertion input to the ordinary Java hash table.
                    var fields=new HashMap<String,Tag>();
                    source.children().forEach(fields::put);
                    int remaining=fields.size();
                    for(var row:fields.entrySet()){
                        plain("");add(key(row.getKey()));plain(":");plain(" ");
                        visit(row.getValue(),depth+1);
                        if(--remaining>0){plain(",");plain(" ");}
                    }
                }
            }
            plain("}");
        }
    }
}

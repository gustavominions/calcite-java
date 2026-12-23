package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.util.Arrays;
import java.util.Objects;

/** Native world.equal: text colours compare by RGB; raw NBT stays byte/value exact. */
public final class StockComponentEquality {
    private StockComponentEquality(){}
    public static boolean component(String key,Tag a,Tag b){
        return rawKey(key)?raw(a,b):texts(a,b);
    }
    /** Exact compound/list equality except text colour keys and nested patches. */
    public static boolean texts(Tag a,Tag b){
        if(a==b)return true;
        if(a instanceof CompoundTag x&&b instanceof CompoundTag y){
            if(x.children().size()!=y.children().size())return false;
            for(var entry:x.children().entrySet()){
                String key=entry.getKey();Tag other=y.children().get(key);
                if(other==null)return false;
                Tag value=entry.getValue();
                boolean same=rawKey(key)?raw(value,other):
                        key.equals("components")?patch(value,other):
                        key.equals("color")?color(value,other):texts(value,other);
                if(!same)return false;
            }
            return true;
        }
        if(a instanceof ListTag x&&b instanceof ListTag y){
            if(x.elements().size()!=y.elements().size())return false;
            for(int i=0;i<x.elements().size();i++)if(!texts(x.elements().get(i),y.elements().get(i)))return false;
            return true;
        }
        return raw(a,b);
    }
    private static boolean patch(Tag a,Tag b){
        if(!(a instanceof CompoundTag x))return raw(a,b);
        if(!(b instanceof CompoundTag y)||x.children().size()!=y.children().size())return false;
        for(var e:x.children().entrySet())if(!component(e.getKey(),e.getValue(),y.children().get(e.getKey())))return false;
        return true;
    }
    private static boolean rawKey(String key){
        String path=key.startsWith("minecraft:")?key.substring(10):key;
        return switch(path){
            case "custom_data","entity_data","bucket_entity_data","block_entity_data"->true;
            default->false;
        };
    }
    /** The registry codec's same(), including raw float bits and ordered list contents. */
    public static boolean raw(Tag a,Tag b){
        if(a==b)return true;
        if(a instanceof IntArrayTag x&&b instanceof IntArrayTag y)return Arrays.equals(x.value(),y.value());
        if(a instanceof ByteArrayTag x&&b instanceof ByteArrayTag y)return Arrays.equals(x.value(),y.value());
        if(a instanceof LongArrayTag x&&b instanceof LongArrayTag y)return Arrays.equals(x.value(),y.value());
        if(a instanceof FloatTag x&&b instanceof FloatTag y)return Float.floatToRawIntBits(x.value())==Float.floatToRawIntBits(y.value());
        if(a instanceof DoubleTag x&&b instanceof DoubleTag y)return Double.doubleToRawLongBits(x.value())==Double.doubleToRawLongBits(y.value());
        if(a instanceof CompoundTag x&&b instanceof CompoundTag y){
            if(x.children().size()!=y.children().size())return false;
            for(var e:x.children().entrySet())if(!raw(e.getValue(),y.children().get(e.getKey())))return false;
            return true;
        }
        if(a instanceof ListTag x&&b instanceof ListTag y){
            if(x.elements().size()!=y.elements().size())return false;
            for(int i=0;i<x.elements().size();i++)if(!raw(x.elements().get(i),y.elements().get(i)))return false;
            return true;
        }
        return Objects.equals(a,b);
    }
    private static boolean color(Tag a,Tag b){
        if(raw(a,b))return true;
        if(!(a instanceof StringTag x)||!(b instanceof StringTag y))return false;
        int p=rgb(x.value()),q=rgb(y.value());return p>=0&&q>=0&&p==q;
    }
    private static int rgb(String text){
        if(text.startsWith("#"))try{
            int rgb=Integer.parseInt(text.substring(1),16);
            return rgb>=0&&rgb<=0xffffff?rgb:-1;
        }catch(NumberFormatException e){return -1;}
        return switch(text){
            case "black"->0;case "dark_blue"->0x0000aa;case "dark_green"->0x00aa00;case "dark_aqua"->0x00aaaa;
            case "dark_red"->0xaa0000;case "dark_purple"->0xaa00aa;case "gold"->0xffaa00;case "gray"->0xaaaaaa;
            case "dark_gray"->0x555555;case "blue"->0x5555ff;case "green"->0x55ff55;case "aqua"->0x55ffff;
            case "red"->0xff5555;case "light_purple"->0xff55ff;case "yellow"->0xffff55;case "white"->0xffffff;
            default->-1;
        };
    }
}

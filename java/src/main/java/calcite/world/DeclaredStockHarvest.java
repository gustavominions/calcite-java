package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;

/** Finite built-in full-cube harvest families. Default source and resulting
 * item/state are immutable pinned names, never guest descriptors or raw IDs. */
public enum DeclaredStockHarvest {
    STONE(1,"minecraft:stone","minecraft:cobblestone"),
    DEEPSLATE(2,"minecraft:deepslate","minecraft:cobbled_deepslate");
    private final int code;
    private final String source,item;
    DeclaredStockHarvest(int code,String source,String item){this.code=code;this.source=source;this.item=item;}
    public int code(){return code;}
    public String source(){return source;}
    public String item(){return item;}
    public int sourceState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(source));}
    public int placedState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(item));}
    public static DeclaredStockHarvest decode(int code)throws IOException{
        for(var family:values())if(family.code==code)return family;
        throw new IOException("unknown declared stock harvest family");
    }
    public static boolean supportedDrop(String item){
        for(var family:values())if(family.item.equals(item))return true;
        return false;
    }
    public static boolean supportedSource(String block){
        for(var family:values())if(family.source.equals(block))return true;
        return false;
    }
}

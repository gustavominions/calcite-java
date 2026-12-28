package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;

/** Finite built-in full-cube harvest families. Default source and resulting
 * item/state are immutable pinned names, never guest descriptors or raw IDs. */
public enum DeclaredStockHarvest {
    STONE(1,"minecraft:stone","minecraft:cobblestone"),
    DEEPSLATE(2,"minecraft:deepslate","minecraft:cobbled_deepslate"),
    ANDESITE(3,"minecraft:andesite","minecraft:andesite"),
    DIORITE(4,"minecraft:diorite","minecraft:diorite"),
    GRANITE(5,"minecraft:granite","minecraft:granite"),
    TUFF(6,"minecraft:tuff","minecraft:tuff"),
    CALCITE(7,"minecraft:calcite","minecraft:calcite"),
    BLACKSTONE(8,"minecraft:blackstone","minecraft:blackstone"),
    SANDSTONE(9,"minecraft:sandstone","minecraft:sandstone"),
    RED_SANDSTONE(10,"minecraft:red_sandstone","minecraft:red_sandstone"),
    COBBLESTONE(11,"minecraft:cobblestone","minecraft:cobblestone"),
    COBBLED_DEEPSLATE(12,"minecraft:cobbled_deepslate","minecraft:cobbled_deepslate");
    private final int code;
    private final String source,item;
    DeclaredStockHarvest(int code,String source,String item){this.code=code;this.source=source;this.item=item;}
    public int code(){return code;}
    public String source(){return source;}
    public String item(){return item;}
    public int sourceState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(source));}
    public int placedState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(item));}
    /** Checked actual pinned shapes/properties, not a claim that any
     * vanilla ID or orientable output can use a simple cube placement. */
    public void verifyPinnedFacts()throws IOException{
        var registry=VanillaWorldRegistries.v26_4_1();
        var shapes=calcite.game.MovementShapeCatalog.builtin();var facts=ChunkProperties.vanilla26_4_1();
        if(!shapes.pinnedStock()||!registry.commandText(placedState()).equals(item))
            throw new IOException("harvest output is not a direction-independent pinned stock state");
        var full=java.util.List.of(new calcite.game.Aabb(0,0,0,1,1,1));
        for(int state:new int[]{sourceState(),placedState()}){
            if(!registry.defaultState(state)||facts.air(state)||facts.ticking(state)||facts.fluid(state)||facts.tickingFluid(state)
                    ||BlockEntityStates.hasBlockEntity(state)||StockPoiStates.type(state)>=0||
                    !shapes.byState(state).boxes().equals(full))
                throw new IOException("harvest family is not a passive pinned full cube: "+source);
        }
    }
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

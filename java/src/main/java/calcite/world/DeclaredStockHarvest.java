package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.game.PlayerBlockUse.Face;
import java.util.Map;
import java.io.IOException;

/** Finite built-in full-cube harvest families. Default source and resulting
 * item/state are immutable pinned names, never guest descriptors or raw IDs. */
public enum DeclaredStockHarvest {
    STONE(1,"minecraft:stone","minecraft:cobblestone"),
    DEEPSLATE(2,"minecraft:deepslate","minecraft:cobbled_deepslate",true,false),
    ANDESITE(3,"minecraft:andesite","minecraft:andesite"),
    DIORITE(4,"minecraft:diorite","minecraft:diorite"),
    GRANITE(5,"minecraft:granite","minecraft:granite"),
    TUFF(6,"minecraft:tuff","minecraft:tuff"),
    CALCITE(7,"minecraft:calcite","minecraft:calcite"),
    BLACKSTONE(8,"minecraft:blackstone","minecraft:blackstone"),
    SANDSTONE(9,"minecraft:sandstone","minecraft:sandstone"),
    RED_SANDSTONE(10,"minecraft:red_sandstone","minecraft:red_sandstone"),
    COBBLESTONE(11,"minecraft:cobblestone","minecraft:cobblestone"),
    COBBLED_DEEPSLATE(12,"minecraft:cobbled_deepslate","minecraft:cobbled_deepslate"),
    // All native RotatedPillarBlock families with the pinned wooden
    // pickaxe correct tool and deterministic one-item stock loot.
    BASALT(13,"minecraft:basalt","minecraft:basalt",true),
    POLISHED_BASALT(14,"minecraft:polished_basalt","minecraft:polished_basalt",true),
    QUARTZ_PILLAR(15,"minecraft:quartz_pillar","minecraft:quartz_pillar",true),
    PURPUR_PILLAR(16,"minecraft:purpur_pillar","minecraft:purpur_pillar",true),
    BONE_BLOCK(17,"minecraft:bone_block","minecraft:bone_block",true),
    CALCITE_PILLAR(18,"minecraft:calcite_pillar","minecraft:calcite_pillar",true);
    private final int code;
    private final String source,item;
    private final boolean sourceAxis,placementAxis;
    DeclaredStockHarvest(int code,String source,String item){this(code,source,item,false);}
    DeclaredStockHarvest(int code,String source,String item,boolean axis){this(code,source,item,axis,axis);}
    DeclaredStockHarvest(int code,String source,String item,boolean sourceAxis,boolean placementAxis){
        this.code=code;this.source=source;this.item=item;this.sourceAxis=sourceAxis;this.placementAxis=placementAxis;
    }
    public int code(){return code;}
    public String source(){return source;}
    public String item(){return item;}
    public int sourceState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(source));}
    public int placedState(){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(item));}
    /** Only the output orientation determines the v8 receipt face field. */
    public boolean oriented(){return placementAxis;}
    public boolean orientedSource(){return sourceAxis;}
    /** Calx world/placing.calx axis_name and RotatedPillarBlock:
     * actual clicked face, not player yaw or the mined source rotation. */
    private static String axisName(Face face){
        return switch(java.util.Objects.requireNonNull(face)){
            case UP,DOWN->"y";case NORTH,SOUTH->"z";case WEST,EAST->"x";
        };
    }
    private static int axisState(String name,String axis){
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag(name),"properties",new CompoundTag(Map.of("axis",new StringTag(axis))))));
    }
    public int sourceState(Face face){return sourceAxis?axisState(source,axisName(face)):sourceState();}
    public int placementState(Face face){return placementAxis?axisState(item,axisName(face)):placedState();}
    public boolean matchesSource(int state){
        return sourceAxis?(state==axisState(source,"x")||state==axisState(source,"y")||state==axisState(source,"z")):state==sourceState();
    }
    /** Checked pinned shapes/properties of the exact ordinary family;
     * orientation is permitted only for the native RotatedPillarBlock rule. */
    public void verifyPinnedFacts()throws IOException{
        var registry=VanillaWorldRegistries.v26_4_1();
        var shapes=calcite.game.MovementShapeCatalog.builtin();var facts=ChunkProperties.vanilla26_4_1();
        if(!shapes.pinnedStock())throw new IOException("harvest shapes not pinned");
        var full=java.util.List.of(new calcite.game.Aabb(0,0,0,1,1,1));
        for(int side=0;side<2;side++){
            String name=side==0?source:item;boolean axis=side==0?sourceAxis:placementAxis;
            if(axis){
                if(registry.blockPropertyStatus(name,"axis")!=1)throw new IOException("oriented stock harvest axis absent");
                for(String direction:new String[]{"x","y","z"}){
                    int state=axisState(name,direction);
                    if(!registry.commandText(state).equals(name+"[axis="+direction+"]"))
                        throw new IOException("oriented stock harvest has unexpected state properties");
                    verifyPassive(state,facts,shapes,full);
                }
            }else{
                int state=registry.blockStates().decode(new StringTag(name));
                if(!registry.defaultState(state)||!registry.commandText(state).equals(name))
                    throw new IOException("harvest output is not a direction-independent default stock state");
                verifyPassive(state,facts,shapes,full);
            }
        }
    }
    private void verifyPassive(int state,ChunkProperties facts,calcite.game.MovementShapeCatalog shapes,
            java.util.List<calcite.game.Aabb> full)throws IOException{
        if(facts.air(state)||facts.ticking(state)||facts.fluid(state)||facts.tickingFluid(state)
                ||BlockEntityStates.hasBlockEntity(state)||StockPoiStates.type(state)>=0||
                !shapes.byState(state).boxes().equals(full))
            throw new IOException("harvest family is not a passive pinned full cube: "+source);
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

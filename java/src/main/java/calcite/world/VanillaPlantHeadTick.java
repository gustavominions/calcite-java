package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Stock growing plant state families and the native random head write. */
public final class VanillaPlantHeadTick {
    public enum Family {
        KELP("kelp","kelp_plant",true,true,false),
        TWISTING("twisting_vines","twisting_vines_plant",true,false,false),
        WEEPING("weeping_vines","weeping_vines_plant",false,false,false),
        CAVE("cave_vines","cave_vines_plant",false,false,true);
        final String head,body;
        private final boolean up,water,berries;
        Family(String head,String body,boolean up,boolean water,boolean berries){
            this.head=head;this.body=body;this.up=up;this.water=water;this.berries=berries;
        }
        public boolean growsUp(){return up;}
        public boolean water(){return water;}
    }
    // age -1 identifies a body; berries is meaningful only for cave vines.
    public record Cell(Family family,int age,boolean berries){
        public boolean head(){return age>=0;}
    }
    private record States(int[][] heads,int[] bodies){}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final States[] FAMILIES;
    private static final Cell[] LOOKUP;
    private static final int FIRST;
    private static final int WATER=R.blockTypeId("minecraft:water");
    static{
        FAMILIES=new States[Family.values().length];
        var cells=new java.util.HashMap<Integer,Cell>();
        for(var family:Family.values()){
            int variants=family.berries?2:1;
            int[][] heads=new int[variants][26];int[] bodies=new int[variants];
            for(int v=0;v<variants;v++){
                boolean berries=v==1;
                bodies[v]=state(family.body,family.berries?Map.of("berries",new StringTag(Boolean.toString(berries))):Map.of());
                cells.put(bodies[v],new Cell(family,-1,berries));
                for(int age=0;age<=25;age++){
                    var props=new java.util.HashMap<String,calcite.wire.NbtCodec.Tag>();
                    props.put("age",new StringTag(Integer.toString(age)));
                    if(family.berries)props.put("berries",new StringTag(Boolean.toString(berries)));
                    heads[v][age]=state(family.head,props);
                    cells.put(heads[v][age],new Cell(family,age,berries));
                }
            }
            FAMILIES[family.ordinal()]=new States(heads,bodies);
        }
        FIRST=java.util.Collections.min(cells.keySet());
        LOOKUP=new Cell[java.util.Collections.max(cells.keySet())-FIRST+1];
        cells.forEach((id,cell)->LOOKUP[id-FIRST]=cell);
    }
    private VanillaPlantHeadTick(){}
    private static int state(String name,Map<String,calcite.wire.NbtCodec.Tag> properties){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(properties))));
    }
    public static Cell cell(int state){
        int i=state-FIRST;return i>=0&&i<LOOKUP.length?LOOKUP[i]:null;
    }
    public static int body(Cell cell){return FAMILIES[cell.family.ordinal()].bodies[cell.berries?1:0];}
    public static int head(Cell cell,int age){return head(cell.family,age,cell.berries);}
    private static int head(Family family,int age,boolean berries){
        return FAMILIES[family.ordinal()].heads[berries?1:0][age];
    }

    /** Only the new head is written here. updateShape converts the old head into its body. */
    public static List<VanillaColumnTick.Edit> tick(int state,BlockPos pos,ToIntFunction<BlockPos> blocks,
                                                     RandomGenerator random){
        var cell=cell(state);
        if(cell==null||!cell.head()||cell.age>=25)return List.of();
        var family=cell.family;
        if(random.nextDouble()>=(family.water?.14:.1))return List.of();
        var target=new BlockPos(pos.x(),pos.y()+(family.up?1:-1),pos.z());
        int into=blocks.applyAsInt(target);
        if(into<0||(family.water?R.blockType(into)!=WATER:!ChunkProperties.vanilla26_4_1().air(into)))return List.of();
        boolean berries=family.berries&&random.nextFloat()<.11F;
        return List.of(new VanillaColumnTick.Edit(target,head(family,cell.age+1,berries),3));
    }
}

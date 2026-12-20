package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.Function;

/** Fire state and survival checks for a projectile's block hit. */
final class LiveFirePlacement {
    private static final VanillaWorldRegistries BLOCKS=VanillaWorldRegistries.v26_4_1();
    // Pinned block registry IDs from world.block_facts.flammable_blocks.
    private static final BitSet FLAMMABLE=new BitSet();
    static {for(int id:new int[]{13,14,15,16,17,18,19,20,21,22,23,24,25,51,52,53,54,55,56,57,58,59,60,61,63,64,65,66,67,68,69,70,71,72,73,74,75,76,77,78,79,80,81,82,83,84,85,86,87,88,89,90,91,92,93,94,95,96,97,98,99,100,101,102,103,104,105,106,107,135,140,141,142,143,144,145,146,151,152,153,154,155,156,157,158,159,160,161,162,163,164,165,166,167,168,169,170,171,172,173,174,175,176,177,178,179,180,181,182,183,184,185,186,187,188,189,190,191,192,193,194,195,196,197,198,200,201,202,203,204,205,206,207,208,209,210,211,212,213,214,220,221,223,224,225,226,228,229,230,231,232,233,234,244,333,337,420,421,423,459,460,461,573,574,575,576,577,578,579,580,595,596,597,598,599,600,601,602,603,604,605,606,607,608,609,610,611,613,620,621,622,623,624,625,662,663,664,665,666,667,668,669,670,671,672,673,691,692,693,694,695,696,697,698,699,700,701,702,703,704,705,706,707,708,709,710,731,844,892,937,945,961,1009,1010,1011,1012,1250,1251,1252,1253,1254,1256,1257,1258,1260,1261,1262,1263,1303,1304,1305,1306,1307,1310})FLAMMABLE.set(id);}
    private static final int[][] SIDES={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final String[] FACES={"down","up","north","south","west","east"};
    private LiveFirePlacement(){}
    static OptionalInt state(BlockPos at,Function<BlockPos,OptionalInt> blocks,MovementShapeCatalog shapes){
        var here=blocks.apply(at);
        if(here.isEmpty()||!air(here.getAsInt()))return OptionalInt.empty();
        var below=blocks.apply(at.offset(0,-1,0));
        if(below.isEmpty())return OptionalInt.empty();
        String base=BLOCKS.commandText(below.getAsInt());
        if(base.equals("minecraft:soul_sand")||base.equals("minecraft:soul_soil"))
            return OptionalInt.of(BLOCKS.blockStates().decode(new StringTag("minecraft:soul_fire")));
        boolean sturdy=fullTop(shapes.byState(below.getAsInt()).boxes());
        boolean fuel=burns(below.getAsInt());
        boolean[] beside=new boolean[6];
        for(int i=0;i<6;i++){
            int[] d=SIDES[i];var s=blocks.apply(at.offset(d[0],d[1],d[2]));
            if(s.isPresent())beside[i]=burns(s.getAsInt());
        }
        boolean any=sturdy||fuel;
        for(boolean b:beside)any|=b;
        if(!any)return OptionalInt.empty();
        var props=new LinkedHashMap<String,Tag>();
        props.put("age",new StringTag("0"));
        if(!sturdy&&!fuel)for(int i=1;i<6;i++)props.put(FACES[i],new StringTag(Boolean.toString(beside[i])));
        var tag=new CompoundTag(Map.of("id",new StringTag("minecraft:fire"),"properties",new CompoundTag(props)));
        return OptionalInt.of(BLOCKS.blockStates().decode(tag));
    }
    private static boolean air(int state){
        String s=BLOCKS.commandText(state);
        return s.equals("minecraft:air")||s.equals("minecraft:cave_air")||s.equals("minecraft:void_air");
    }
    private static boolean burns(int state){
        return FLAMMABLE.get(BLOCKS.blockType(state))&&!BLOCKS.commandText(state).contains("waterlogged=true");
    }
    private static boolean fullTop(List<Aabb> boxes){
        var xs=new TreeSet<Double>(List.of(0.0,1.0));var zs=new TreeSet<Double>(List.of(0.0,1.0));
        var top=new ArrayList<Aabb>();
        for(var b:boxes)if(b.minY()<1&&b.maxY()>=1){
            top.add(b);xs.add(Math.clamp(b.minX(),0,1));xs.add(Math.clamp(b.maxX(),0,1));
            zs.add(Math.clamp(b.minZ(),0,1));zs.add(Math.clamp(b.maxZ(),0,1));
        }
        var x=new ArrayList<>(xs);var z=new ArrayList<>(zs);
        for(int i=1;i<x.size();i++)for(int j=1;j<z.size();j++){
            double px=(x.get(i-1)+x.get(i))*.5,pz=(z.get(j-1)+z.get(j))*.5;
            boolean covered=false;
            for(var b:top)if(px>=b.minX()&&px<=b.maxX()&&pz>=b.minZ()&&pz<=b.maxZ()){covered=true;break;}
            if(!covered)return false;
        }
        return true;
    }
}

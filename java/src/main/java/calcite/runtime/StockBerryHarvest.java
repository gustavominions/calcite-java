package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** CAL-310 stock harvest states, from the pinned ordinary block registry. */
final class StockBerryHarvest {
    static final String SWEET_TABLE="harvest/sweet_berry_bush",CAVE_TABLE="harvest/cave_vine";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int[] NEXT=new int[R.blockStates().size()];
    private static final int[] AGE=new int[NEXT.length];
    private static final BitSet SWEET=new BitSet(NEXT.length);
    static {
        Arrays.fill(NEXT,-1);Arrays.fill(AGE,-1);
        int sweet=state("sweet_berry_bush",Map.of("age","1"));
        for(int age=0;age<=3;age++){
            int s=state("sweet_berry_bush",Map.of("age",Integer.toString(age)));
            SWEET.set(s);AGE[s]=age;
            if(age>=2)NEXT[s]=sweet;
        }
        for(int age=0;age<=25;age++){
            String n=Integer.toString(age);
            NEXT[state("cave_vines",Map.of("age",n,"berries","true"))]=state("cave_vines",Map.of("age",n,"berries","false"));
        }
        NEXT[state("cave_vines_plant",Map.of("berries","true"))]=state("cave_vines_plant",Map.of("berries","false"));
    }
    private static int state(String name,Map<String,String> props){
        var values=new LinkedHashMap<String,Tag>();props.forEach((k,v)->values.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(values))));
    }
    static int next(int s){return s>=0&&s<NEXT.length?NEXT[s]:-1;}
    static boolean sweet(int s){return s>=0&&SWEET.get(s);}
    static int age(int s){return s>=0&&s<AGE.length?AGE[s]:-1;}
    static String table(int s){return next(s)<0?null:sweet(s)?SWEET_TABLE:CAVE_TABLE;}
    static String sound(int s){return sweet(s)?"minecraft:block.sweet_berry_bush.pick_berries":"minecraft:block.cave_vines.pick_berries";}
    private StockBerryHarvest(){}
}

package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.world.VanillaWorldRegistries;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Every stock source cell shape, native geometry plus collision predicates. */
public final class StockFarmCellShapesTest {
    private static final int COUNT=37840;
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    public static void main(String[] args)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1();
        var catalog=MovementShapeCatalog.builtin();
        check(catalog.pinnedStock()&&catalog.stateCount()==COUNT&&registry.blockStates().size()==COUNT,"stock shape identity");
        int scaffolding=registry.blockTypeId("minecraft:scaffolding"),powder=registry.blockTypeId("minecraft:powder_snow");
        var table=new byte[COUNT];int[] counts=new int[4];var raw=new ByteArrayOutputStream();
        for(int state=0;state<COUNT;state++){
            int kind=StockGenerationFarm.CellShapes.shape(state);table[state]=(byte)kind;raw.write(kind);counts[kind+1]++;
            int block=registry.blockType(state);
            if(block==scaffolding||block==powder)check(kind==-1,"contextual block excluded");
            if(kind<0)continue;
            var boxes=catalog.byState(state).boxes();
            for(var box:boxes)check(box.minX()>=0&&box.minY()>=0&&box.minZ()>=0&&box.maxX()<=1&&box.maxY()<=1&&box.maxZ()<=1,
                    "cell contained native shape");
            check(kind==0?boxes.isEmpty():kind==1?boxes.equals(java.util.List.of(new Aabb(0,0,0,1,1,1))):!boxes.isEmpty(),
                    "native shape class "+state);
        }
        check(Arrays.equals(counts,new int[]{24047,3382,2509,7902})&&hash(table).equals(
                "06162baa720767fcbaaee9e8cc58583b0be72169d5febedeca1c83e3b5a3ed54"),"native stock classification");
        var queries=new Aabb[]{
                new Aabb(-.45,0,-.45,.45,1.4,.45),new Aabb(.35,0,.35,.75,.7,.75),
                new Aabb(.5,.5,.5,1.4,1.4,1.4),new Aabb(0,1,0,1,2,1),
                new Aabb(0,.99999995,0,1,1.4,1),new Aabb(1,0,0,1.7,1,1),
                new Aabb(.0625,0,.0625,.9375,.125,.9375),new Aabb(.4375,.25,0,.5625,1,1)};
        for(int state=0;state<COUNT;state++){
            int kind=table[state];if(kind<0)continue;
            for(var box:queries){
                boolean hit=kind==0?false:kind==1?box.maxX()>0&&box.maxY()>0&&box.maxZ()>0&&box.minX()<1&&box.minY()<1&&box.minZ()<1
                        :StockGenerationFarm.partialOverlap(state,0,0,0,box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ());
                raw.write(hit?1:0);
            }
        }
        byte[] bytes=raw.toByteArray();
        if(args.length==1)check(Arrays.equals(bytes,Files.readAllBytes(Path.of(args[0]))),"native collision query transcript");
        check(bytes.length==148184&&hash(bytes).equals("a0c4c50880d8ce00a1e1bcd21325fc9378e23558f9111658d5e28f33d374fc7e"),"native fixed transcript");
        System.out.printf("%d native stock classes, %d safe dry cells, %d collision predicate checks, %d bytes %s%n",
                COUNT,COUNT-counts[0],(COUNT-counts[0])*8,bytes.length,hash(bytes));
    }
}

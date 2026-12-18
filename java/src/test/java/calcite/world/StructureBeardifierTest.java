package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.StructureBeardifier.Point;
import calcite.world.StructureBeardifier.Rigid;
import calcite.world.StructureStarts.Box;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StructureBeardifierTest {
    public static void main(String[] args) throws Exception {
        checkJunctions();
        var b=new StructureBeardifier(List.of(new Rigid(new Box(-6,-4,2,-1,3,7),1,0),
                new Rigid(new Box(4,-2,-8,8,1,-2),2,2),new Rigid(new Box(-3,0,-1,3,3,3),3,-1),
                new Rigid(new Box(2,-8,2,6,-5,7),4,0)),List.of(new Point(0,2,3),new Point(-4,-1,5)));
        var sha=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(4);
        for(int x=-19;x<21;x++) for(int y=-16;y<17;y++) for(int z=-20;z<21;z++) {
            bytes.putInt(0,Float.floatToRawIntBits(b.value(x,y,z)));
            sha.update(bytes.array());
        }
        String digest=HexFormat.of().formatHex(sha.digest());
        if(!"1eb68ab7d1cb7da7bf663cacff9cd3df86ea0d99041bb79d21734b09dfd3f1a2".equals(digest))
            throw new AssertionError("rigid pieces and jigsaw junctions: "+digest);
        if(b.value(-128,0,191)!=0f||b.value(0,170,0)!=0f) throw new AssertionError("detached influence bounds");
    }

    private static void checkJunctions() {
        var box=new Box(-18,22,-18,10,31,10);
        var rigid=new ArrayList<Rigid>();
        var points=new ArrayList<Point>();
        var in=new CompoundTag(Map.of("source_x",new IntTag(-11),"source_ground_y",new IntTag(27),"source_z",new IntTag(26)));
        var excluded=new CompoundTag(Map.of("source_x",new IntTag(-12),"source_ground_y",new IntTag(20),"source_z",new IntTag(12)));
        var junction=new ListTag(10,List.of(in,excluded));
        for(String projection:List.of("rigid","terrain_matching")) {
            var piece=new StructureStarts.Piece("minecraft:jigsaw",box,-1,1,Map.of("pool_element",
                    new CompoundTag(Map.of("projection",new StringTag(projection))),"ground_level_delta",new IntTag(2),"junctions",junction));
            StructureReferences.gather(piece,StructureBeardifier.BEARD_BOX,0,0,rigid,points);
        }
        if(!rigid.equals(List.of(new Rigid(box,StructureBeardifier.BEARD_BOX,2)))
                ||!points.equals(List.of(new Point(-11,27,26),new Point(-11,27,26))))
            throw new AssertionError("projection or strict junction boundary");
    }
}

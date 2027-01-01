package calcite.world;

import calcite.game.Aabb;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Tests the actual detached stock catalogue against native MovementStates,
 * including unclamped boxes, exact thirds, moved offsets and interaction order. */
public final class StockSelectionGeometryTest {
    private static final String NATIVE="6170ee1eb909548669f428e8cc7f1648ea551c2722f60aefad6df8a1ec216e09";
    private static final String OLD_RENDER="f54315c8a5d0a26cbfad087f0a7784e0b2951c9e64d97b921a5adb20e6eadaed";
    private static final int[][] POSITIONS={{0,0},{-17,16},{15,-33},{1048575,-1048576},{-30000000,29999999}};
    private static void eq(Object actual,Object expected,String note){if(!Objects.equals(actual,expected))throw new AssertionError(note+": "+actual+" != "+expected);}
    private static void row(MessageDigest digest,StringBuilder out,List<Aabb> parts){
        out.append(' ').append(parts.size());
        for(var b:parts)for(double n:new double[]{b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ()})
            out.append(' ').append(Long.toUnsignedString(Double.doubleToRawLongBits(n)));
        out.append('\n');digest.update(out.toString().getBytes(StandardCharsets.US_ASCII));
    }
    private static void legacyProjection(StockSelectionGeometry geometry)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");var render=SceneOutline.stock();
        try(var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),digest))){
            out.writeInt(0x53434e31);out.writeInt(StockSelectionGeometry.STATES);out.writeInt(StockSelectionGeometry.SHAPES);
            for(int state=0;state<StockSelectionGeometry.STATES;state++)out.writeShort(render.ofState(state));
            for(int state=0;state<StockSelectionGeometry.STATES;state++)out.writeByte(render.fluid(state));
            int at=0;for(int i=0;i<StockSelectionGeometry.SHAPES;i++){out.writeShort(at);at+=geometry.rawShape(i).size();}out.writeShort(at);
            eq(at,render.boxCount(),"renderer boxes");
            for(int i=0;i<StockSelectionGeometry.SHAPES;i++)for(var b:geometry.rawShape(i)){
                out.writeDouble(Math.max(0,b.minX()));out.writeDouble(Math.max(0,b.minY()));out.writeDouble(Math.max(0,b.minZ()));
                out.writeDouble(Math.min(1,b.maxX()));out.writeDouble(Math.min(1,b.maxY()));out.writeDouble(Math.min(1,b.maxZ()));
            }
        }
        eq(HexFormat.of().formatHex(digest.digest()),OLD_RENDER,"entire legacy clamped render payload");
    }
    public static void main(String...args)throws Exception{
        var source=StockSelectionGeometry.stock();var digest=MessageDigest.getInstance("SHA-256");
        int outlines=0,secondary=0,nonempty=0,offsets=0,unclamped=0;
        for(int state=0;state<StockSelectionGeometry.STATES;state++){
            var interaction=source.interaction(state);secondary+=interaction.size();if(!interaction.isEmpty())nonempty++;
            row(digest,new StringBuilder("I ").append(state),interaction);
            List<Aabb> raw=source.rawShape(source.shapeId(state));
            if(raw.stream().anyMatch(b->b.minX()<0||b.minY()<0||b.minZ()<0||b.maxX()>1||b.maxY()>1||b.maxZ()>1))unclamped++;
            boolean moved=false;
            for(int[] pos:POSITIONS){
                var boxes=source.outline(state,pos[0],pos[1]);outlines+=boxes.size();moved|=!boxes.equals(raw);
                row(digest,new StringBuilder("O ").append(state).append(' ').append(pos[0]).append(' ').append(pos[1]),boxes);
            }
            if(moved)offsets++;
        }
        eq(HexFormat.of().formatHex(digest.digest()),NATIVE,"actual native all-state selection rows");
        eq(outlines,448710,"native ordered outline boxes");eq(secondary,67,"native secondary boxes");eq(nonempty,59,"native nonempty interaction states");
        eq(offsets,110,"native position-dependent outline states");if(unclamped<=0)throw new AssertionError("missing native overhangs");
        legacyProjection(source);
        for(int invalid:new int[]{-1,StockSelectionGeometry.STATES}){
            try{source.outline(invalid,0,0);throw new AssertionError("foreign state admitted");}catch(IndexOutOfBoundsException expected){}
            try{source.interaction(invalid);throw new AssertionError("foreign interaction admitted");}catch(IndexOutOfBoundsException expected){}
        }
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        int cauldron=reg.decode(new calcite.wire.NbtCodec.StringTag("minecraft:cauldron"));
        try{source.interaction(cauldron).clear();throw new AssertionError("mutable secondary boxes");}catch(UnsupportedOperationException expected){}
        System.out.println("stock selection geometry: 227040 native rows, "+outlines+" outline boxes, "+secondary+" secondary boxes, "+offsets+" moved states, "+unclamped+" overhanging states; legacy renderer digest exact");
    }
}

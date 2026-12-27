package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EnvironmentOracle.StockPaintingSize;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class StockHeadlessPaintingBodyTest {
    static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    static int face(int dir){return switch(dir){case 2->2;case 3->0;case 4->1;case 5->3;default->throw new IllegalArgumentException();};}
    static CompoundTag row(StockHeadlessPainting.Body q){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:painting"));f.put("UUID",LiveItemEntities.uuidTag(q.uuid()));
        f.put("Pos",vec(q.position()));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(face(q.direction())*90F),new FloatTag(0))));
        f.put("block_pos",new IntArrayTag(new int[]{q.anchor().x(),q.anchor().y(),q.anchor().z()}));
        f.put("facing",new ByteTag((byte)face(q.direction())));f.put("variant",new StringTag(q.variant()));
        f.put("Fire",new ShortTag((short)0));if(q.silent())f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static String b(double n){return Long.toUnsignedString(Double.doubleToRawLongBits(n));}
    public static void main(String[] args)throws Exception{
        var out=new StringBuilder();int count=0;
        for(var at:List.of(new BlockPos(5,70,5),new BlockPos(2885,70,1445),new BlockPos(-27,70,-11)))
            for(var size:List.of(new StockPaintingSize(1,1),new StockPaintingSize(1,2),new StockPaintingSize(2,1),
                    new StockPaintingSize(2,2),new StockPaintingSize(3,3),new StockPaintingSize(3,4),
                    new StockPaintingSize(4,2),new StockPaintingSize(4,3),new StockPaintingSize(4,4)))
                for(int dir=2;dir<=5;dir++){
                    var body=new StockHeadlessPainting.Body(new UUID(1793,count++),at,dir,"minecraft:fixture",size.width(),size.height(),true);
                    var p=body.position();var a=body.popBox();var s=body.supportBox();var d=body.dropPosition();
                    out.append(String.join(" ",List.of(""+at.x(),""+at.y(),""+at.z(),""+size.width(),""+size.height(),""+dir,
                            b(p.x()),b(p.y()),b(p.z()),b(a.minX()),b(a.minY()),b(a.minZ()),b(a.maxX()),b(a.maxY()),b(a.maxZ()),
                            b(s.minX()),b(s.minY()),b(s.minZ()),b(s.maxX()),b(s.maxY()),b(s.maxZ()),b(d.x()),b(d.y()),b(d.z()),"101","202"))).append('\n');
                }
        byte[] bytes=out.toString().getBytes(StandardCharsets.UTF_8);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(count!=108||bytes.length!=41940||!sha.equals("ef5b59d213cf8c5d5ad54940704f27135d3a5ca758d255784434b38d21fe566e"))
            throw new AssertionError("native painting geometry "+count+" "+bytes.length+" "+sha);
        var sizes=Map.of("minecraft:fixture",new StockPaintingSize(4,4));
        var body=new StockHeadlessPainting.Body(new UUID(1793,999),new BlockPos(5,70,5),2,"minecraft:fixture",4,4,false);
        if(!body.equals(StockHeadlessPainting.read(row(body),new ChunkPos(0,0),-64,sizes)))throw new AssertionError("known actual geometry");
        var cross=new StockHeadlessPainting.Body(new UUID(1793,1000),new BlockPos(5,79,5),2,"minecraft:fixture",4,4,false);
        if(StockHeadlessPainting.read(row(cross),new ChunkPos(0,0),-64,sizes)!=null)throw new AssertionError("cross section admitted");
        var edge=new StockHeadlessPainting.Body(new UUID(1793,1001),new BlockPos(2,70,2),2,"minecraft:fixture",4,4,false);
        if(StockHeadlessPainting.read(row(edge),new ChunkPos(0,0),-64,sizes)!=null)throw new AssertionError("edge section search admitted");
        if(StockHeadlessPainting.read(row(body),new ChunkPos(0,0),-64,Map.of())!=null)throw new AssertionError("unknown registry admitted");
        System.out.println("native painting body: 108 exact raw center/pop/support/drop rows, 41940 bytes, all nine stock size pairs and four directions; edge/cross-section/unknown variant refused");
    }
}

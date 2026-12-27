package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Exact native empty frame pop/drop/center bits and canonical owner refusal. */
public final class StockHeadlessFrameBodyTest {
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(StockHeadlessFrame.Body body){
        var p=body.anchor();
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(body.item()));f.put("UUID",LiveItemEntities.uuidTag(body.uuid()));
        f.put("Pos",vec(body.position()));f.put("Motion",vec(new Vec3(0,0,0)));
        float yaw=switch(body.direction()){case 2->180;case 4->90;case 5->270;default->0;};
        float pitch=body.direction()==0?90:body.direction()==1?-90:0;
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        f.put("block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}));f.put("Facing",new ByteTag((byte)body.direction()));
        f.put("Fixed",new ByteTag((byte)0));f.put("ItemRotation",new ByteTag((byte)0));
        f.put("ItemDropChance",new FloatTag(1));f.put("Invisible",new ByteTag((byte)0));return new CompoundTag(f);
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static void refuse(StockHeadlessFrame.Body body,String key,Tag value){
        var f=new LinkedHashMap<>(row(body).children());f.put(key,value);
        var p=body.anchor();var c=new ChunkPos(p.x()>>4,p.z()>>4);
        if(StockHeadlessFrame.read(new CompoundTag(f),c,-64)!=null)throw new AssertionError("unproved frame "+key);
    }
    public static void main(String[] args)throws Exception{
        var trace=new StringBuilder();int count=0;
        for(var at:List.of(new BlockPos(2,70,2),new BlockPos(1282,70,1442),new BlockPos(-18,70,-2)))
            for(int glow=0;glow<2;glow++)for(int dir=0;dir<6;dir++){
                var body=new StockHeadlessFrame.Body(new UUID(1793,count++),at,dir,glow==1,false);
                var s=body.support();var p=body.position();var a=body.popBox();var d=body.dropPosition();
                trace.append(String.join(" ",List.of(""+at.x(),""+at.y(),""+at.z(),""+glow,""+dir,""+s.x(),""+s.y(),""+s.z(),
                        bits(p.x()),bits(p.y()),bits(p.z()),bits(a.minX()),bits(a.minY()),bits(a.minZ()),bits(a.maxX()),bits(a.maxY()),bits(a.maxZ()),
                        bits(d.x()),bits(d.y()),bits(d.z()),"101","202"))).append('\n');
                // The negative native geometry frame is at a column edge;
                // the live owner deliberately doesn't admit that footprint.
                var c=new ChunkPos(at.x()>>4,at.z()>>4);
                if(at.x()>=0&&!body.equals(StockHeadlessFrame.read(row(body),c,-64)))throw new AssertionError("canonical ordinary body");
            }
        byte[] bytes=trace.toString().getBytes(StandardCharsets.UTF_8);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(bytes.length!=9888||count!=36||!sha.equals("b597c46dc91bd9ea1b9a16cc8224735e0a910adfb4139ec15f4b48af903b594d"))
            throw new AssertionError("native body witness "+bytes.length+" "+sha);
        var body=new StockHeadlessFrame.Body(new UUID(1793,99),new BlockPos(2,70,2),2,true,false);
        refuse(body,"Fixed",new ByteTag((byte)1));refuse(body,"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"))));
        refuse(body,"Motion",vec(new Vec3(.1,0,0)));refuse(body,"Pos",vec(new Vec3(2.5,70.5,2.5)));
        refuse(body,"Facing",new ByteTag((byte)6));refuse(body,"CustomName",new StringTag("unsupported"));
        refuse(body,"Passengers",new ListTag(0,List.of()));
        System.out.println("36 native empty frame bit rows / "+bytes.length+" bytes, canonical body + seven refusal controls");
    }
}

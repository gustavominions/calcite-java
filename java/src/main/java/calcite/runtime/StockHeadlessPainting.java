package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.EntityUuids;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EnvironmentOracle.StockPaintingSize;
import java.util.*;

/** Native ordinary painting geometry from a canonical held stock row. */
final class StockHeadlessPainting {
    private static final Set<String> FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","fall_distance",
            "Fire","Air","OnGround","Invulnerable","PortalCooldown","NoGravity","Silent","facing","block_pos",
            "variant","Invisible","Glowing","CustomNameVisible");
    private static final int[][] STEP={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}}; // NORTH/SOUTH/WEST/EAST
    private static int[] step(int direction){return STEP[direction-2];}
    private static int[] left(int direction){return step(switch(direction){case 2->4;case 3->5;case 4->3;default->2;});}
    private StockHeadlessPainting(){}
    record Body(UUID uuid,BlockPos anchor,int direction,String variant,int width,int height,boolean silent){
        Aabb popBox(){
            int[] d=step(direction);
            double cx=anchor.x()+.5+d[0]*-.46875,cy=anchor.y()+.5,cz=anchor.z()+.5+d[2]*-.46875;
            int[] l=left(direction);double across=width%2==0?.5:0.0,up=height%2==0?.5:0.0;
            cx=cx+l[0]*across;cy=cy+up;cz=cz+l[2]*across;
            double xs=d[0]==0?width:.0625,zs=d[2]==0?width:.0625;
            double ys=height;
            return new Aabb(cx-xs/2,cy-ys/2,cz-zs/2,cx+xs/2,cy+ys/2,cz+zs/2);
        }
        Vec3 position(){
            var b=popBox();
            return new Vec3(b.minX()+.5*(b.maxX()-b.minX()),b.minY()+.5*(b.maxY()-b.minY()),b.minZ()+.5*(b.maxZ()-b.minZ()));
        }
        Aabb supportBox(){
            var b=popBox();int[] d=step(direction);double e=1.0E-7;
            double x=(double)(d[0]*-.5F),z=(double)(d[2]*-.5F);
            return new Aabb(b.minX()+x+e,b.minY()+0.0+e,b.minZ()+z+e,b.maxX()+x-e,b.maxY()+0.0-e,b.maxZ()+z-e);
        }
        Vec3 dropPosition(){
            var p=position();int[] d=step(direction);
            return new Vec3(p.x()+(double)(d[0]*.15F),p.y(),p.z()+(double)(d[2]*.15F));
        }
    }
    static Body read(CompoundTag row,ChunkPos owner,int minY,Map<String,StockPaintingSize> variants){
        return read(row,owner,minY,variants,false);
    }
    static Body read(CompoundTag row,ChunkPos owner,int minY,Map<String,StockPaintingSize> variants,boolean sectionRoster){
        var f=row.children();
        if(!new StringTag("minecraft:painting").equals(f.get("id"))||!FIELDS.containsAll(f.keySet())||
                !(f.get("variant") instanceof StringTag variant)||!(f.get("facing") instanceof ByteTag face)||
                face.value()<0||face.value()>3||!(f.get("block_pos") instanceof IntArrayTag arr)||arr.value().length!=3)return null;
        var size=variants.get(variant.value());
        if(size==null||size.width()>4||size.height()>4)return null;
        int direction=switch(face.value()){case 0->3;case 1->4;case 2->2;default->5;};
        var uuid=EntityUuids.read(f.get("UUID"));if(uuid==null)return null;
        var at=FixedFrameSignals.anchor(owner,f);if(at==null)return null;
        int[] xyz=arr.value();if(at.x()!=xyz[0]||at.y()!=xyz[1]||at.z()!=xyz[2])return null;
        for(var bool:List.of("OnGround","Invulnerable","NoGravity","Silent","Invisible","Glowing","CustomNameVisible"))
            if(f.containsKey(bool)&&(!(f.get(bool) instanceof ByteTag b)||(b.value()!=0&&b.value()!=1)))return null;
        if(f.containsKey("Fire")&&(!(f.get("Fire") instanceof ShortTag fire)||fire.value()>0))return null;
        if(f.containsKey("Air")&&(!(f.get("Air") instanceof ShortTag air)||air.value()!=300))return null;
        if(f.containsKey("PortalCooldown")&&(!(f.get("PortalCooldown") instanceof IntTag portal)||portal.value()!=0))return null;
        if(f.containsKey("fall_distance")&&(!(f.get("fall_distance") instanceof DoubleTag fall)||fall.value()!=0))return null;
        var pos=SavedBodyMotion.vector(f.get("Pos"));var motion=SavedBodyMotion.vector(f.get("Motion"));
        if(pos==null||motion==null||motion.x()!=0||motion.y()!=0||motion.z()!=0)return null;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elements().size()!=2||
                !(angles.elements().get(0) instanceof FloatTag yaw)||yaw.value()!=face.value()*90F||
                !(angles.elements().get(1) instanceof FloatTag pitch)||pitch.value()!=0F)return null;
        var body=new Body(uuid,at,direction,variant.value(),size.width(),size.height(),
                f.get("Silent") instanceof ByteTag silent&&silent.value()==1);
        if(!body.position().equals(pos))return null;
        var box=body.popBox();
        // Anchor and center remain inside this physical source column
        // by the earlier canonical anchor read. Geometry itself may
        // reach an already-held neighboring source with a complete roster.
        if(box.minY()<minY+1.0||!sectionRoster&&(crossesHorizontal(body,owner)||crossesSection(body)))return null;
        return body;
    }
    static boolean crossesHorizontal(Body body,ChunkPos owner){
        var box=body.popBox();double minX=owner.x()*16.0+2,minZ=owner.z()*16.0+2;
        return box.minX()<=minX||box.maxX()>=minX+12||box.minZ()<=minZ||box.maxZ()>=minZ+12;
    }
    static boolean crossesSection(Body body){
        var box=body.popBox();var back=body.supportBox();int sy=body.anchor().y()>>4;
        return ((int)Math.floor(box.minY())>>4)!=sy||
                ((int)Math.floor(Math.nextDown(box.maxY()))>>4)!=sy||
                ((int)Math.floor(back.minY())>>4)!=sy||((int)Math.floor(back.maxY())>>4)!=sy;
    }
}

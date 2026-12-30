package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.Aabb;
import calcite.game.EntityUuids;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ProtocolException;
import calcite.world.StockItemData;
import calcite.world.ChunkPos;
import java.util.*;

/** Canonical ordinary unfixed non-map frame body from its held saved row.
 * Native Hanging.made_box(false), drop_place and old tick check interval.
 * No map, item interaction, tracking or unknown saved body is admitted. */
final class StockHeadlessFrame {
    private static final Set<String> FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","fall_distance",
            "Fire","Air","OnGround","Invulnerable","PortalCooldown","NoGravity","Silent","Fixed","Facing",
            "block_pos","Item","ItemRotation","ItemDropChance","Invisible","Glowing","CustomNameVisible");
    private static final int[][] STEP={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private StockHeadlessFrame(){}
    record Body(UUID uuid,BlockPos anchor,int direction,boolean glow,boolean silent,CompoundTag contained,float dropChance){
        Body(UUID uuid,BlockPos anchor,int direction,boolean glow,boolean silent){
            this(uuid,anchor,direction,glow,silent,null,1F);
        }
        BlockPos support(){int[] d=STEP[direction];return anchor.offset(-d[0],-d[1],-d[2]);}
        Vec3 position(){
            int[] d=STEP[direction];
            return new Vec3(anchor.x()+.5+d[0]*-.46875,anchor.y()+.5+d[1]*-.46875,anchor.z()+.5+d[2]*-.46875);
        }
        Aabb popBox(){
            var p=position();int[] d=STEP[direction];
            double x=d[0]==0?.375:.03125,y=d[1]==0?.375:.03125,z=d[2]==0?.375:.03125;
            return new Aabb(p.x()-x,p.y()-y,p.z()-z,p.x()+x,p.y()+y,p.z()+z);
        }
        Vec3 dropPosition(){
            var p=position();int[] d=STEP[direction];
            return new Vec3(p.x()+(double)(d[0]*.15F),p.y()+(direction==0?(double)-.25F:0.0),p.z()+(double)(d[2]*.15F));
        }
        String item(){return glow?"minecraft:glow_item_frame":"minecraft:item_frame";}
    }
    static boolean boundary(BlockPos at){
        return Math.floorMod(at.x(),16)<2||Math.floorMod(at.x(),16)>13||
                Math.floorMod(at.z(),16)<2||Math.floorMod(at.z(),16)>13;
    }
    static Body read(CompoundTag row,ChunkPos owner,int minY){
        return read(row,owner,minY,false);
    }
    static Body read(CompoundTag row,ChunkPos owner,int minY,boolean heldRoster){
        var f=row.children();
        if(!(f.get("id") instanceof StringTag id)||
                !(id.value().equals("minecraft:item_frame")||id.value().equals("minecraft:glow_item_frame"))||
                !FIELDS.containsAll(f.keySet()))return null;
        if(!(f.get("Fixed") instanceof ByteTag fixed)||fixed.value()!=0)return null;
        if(!(f.get("ItemRotation") instanceof ByteTag rotation)||rotation.value()<0||rotation.value()>7)return null;
        if(!(f.get("ItemDropChance") instanceof FloatTag chance)||!Float.isFinite(chance.value()))return null;
        CompoundTag contained=null;
        if(f.containsKey("Item")){
            if(!(f.get("Item") instanceof CompoundTag item))return null;
            var result=StockItemData.fromOwnedStockPlay(item);
            if(result.status()!=StockItemData.Read.DecodedStatus.OK||result.partial()||result.stack()==null)return null;
            var stack=result.stack();String name=StockItemData.name(stack.item());
            // Canonical one plain stock item only. A map-like stack or
            // custom component must never enter an unframe/map owner.
            if(stack.count()!=1||!stack.patch().isEmpty()||name.equals("minecraft:map")||
                    ScalarItemStacks.stockFilledMap(name)||
                    ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.MAP_ID)!=null)return null;
            try{if(!item.equals(StockItemData.toSavedPlay(stack)))return null;}
            catch(ProtocolException invalid){return null;}
            contained=item;
        }
        if(!(f.get("Invisible") instanceof ByteTag invisible)||(invisible.value()!=0&&invisible.value()!=1))return null;
        if(!(f.get("block_pos") instanceof IntArrayTag arr)||arr.value().length!=3||
                !(f.get("Facing") instanceof ByteTag dir)||dir.value()<0||dir.value()>5)return null;
        var uuid=EntityUuids.read(f.get("UUID"));if(uuid==null)return null;
        var at=FixedFrameSignals.anchor(owner,f);if(at==null)return null;
        int[] xyz=arr.value();if(at.x()!=xyz[0]||at.y()!=xyz[1]||at.z()!=xyz[2])return null;
        if(at.y()<minY+1||!heldRoster&&boundary(at))return null;
        for(var bool:List.of("OnGround","Invulnerable","NoGravity","Silent","Invisible","Glowing","CustomNameVisible"))
            if(f.containsKey(bool)&&(!(f.get(bool) instanceof ByteTag b)||(b.value()!=0&&b.value()!=1)))return null;
        if(f.containsKey("Fire")&&(!(f.get("Fire") instanceof ShortTag fire)||fire.value()>0))return null;
        if(f.containsKey("Air")&&(!(f.get("Air") instanceof ShortTag air)||air.value()!=300))return null;
        if(f.containsKey("PortalCooldown")&&(!(f.get("PortalCooldown") instanceof IntTag portal)||portal.value()!=0))return null;
        if(f.containsKey("fall_distance")&&(!(f.get("fall_distance") instanceof DoubleTag fall)||fall.value()!=0))return null;
        var pos=SavedBodyMotion.vector(f.get("Pos"));var motion=SavedBodyMotion.vector(f.get("Motion"));
        if(pos==null||motion==null||motion.x()!=0||motion.y()!=0||motion.z()!=0)return null;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elements().size()!=2||
                !(angles.elements().get(0) instanceof FloatTag yaw)||!Float.isFinite(yaw.value())||
                !(angles.elements().get(1) instanceof FloatTag pitch)||!Float.isFinite(pitch.value()))return null;
        float expectedYaw=switch(dir.value()){case 2->180;case 4->90;case 5->270;default->0;};
        float expectedPitch=dir.value()==0?90:dir.value()==1?-90:0;
        if(yaw.value()!=expectedYaw||pitch.value()!=expectedPitch)return null;
        var body=new Body(uuid,at,dir.value(),id.value().equals("minecraft:glow_item_frame"),
                f.get("Silent") instanceof ByteTag silent&&silent.value()==1,contained,chance.value());
        if(!body.position().equals(pos))return null;
        return body;
    }
}

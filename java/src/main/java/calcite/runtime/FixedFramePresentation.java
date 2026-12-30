package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.EntityNumbers;
import calcite.game.EntityUuids;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.util.*;

/** Passive stock fixed frame admission and immutable native pairing. */
final class FixedFramePresentation {
    record LoadSound(Vec3 at,boolean glow){}
    record View(int entity,UUID uuid,BlockPos anchor,Vec3 position,List<byte[]> pairing,Stack mapStack,int mapRotation){}
    record Admission(View view,LoadSound loadSound){}
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Set<String> BOOLS=Set.of("Glowing","Invisible","Silent","NoGravity","CustomNameVisible");
    private record Candidate(UUID uuid,BlockPos at,int direction,boolean glow,byte flags,
                             boolean silent,boolean noGravity,boolean nameVisible,Stack item,int rotation,boolean framedMap) {
        Vec3 position(){
            double sx=direction==4?-1:direction==5?1:0;
            double sy=direction==0?-1:direction==1?1:0;
            double sz=direction==2?-1:direction==3?1:0;
            return new Vec3(at.x()+.5-sx*.46875,at.y()+.5-sy*.46875,at.z()+.5-sz*.46875);
        }
        Admission admit(int entity,Vec3 loadedPosition)throws IOException{
            byte pitch=(byte)(direction==0?64:direction==1?-64:0);
            byte yaw=(byte)switch(direction){case 2->128;case 4->64;case 5->192;default->0;};
            int type=StatisticRegistry.VANILLA_26_4_1.entityTypeId(glow?"minecraft:glow_item_frame":"minecraft:item_frame");
            var bundle=PlayEntityPackets.write(new PlayEntityPackets.Bundle());
            var packets=new ArrayList<byte[]>(4);packets.add(bundle);
            packets.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(entity,uuid,type,
                    new PackedVelocity.Vec(at.x(),at.y(),at.z()),new PackedVelocity.Vec(0,0,0),pitch,yaw,(byte)0,direction)));
            var fields=new ArrayList<PlayEntityMetadata.Field>();
            if(flags!=0)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny(flags)));
            if(nameVisible)fields.add(new PlayEntityMetadata.Field(3,new PlayEntityMetadata.Flag(true)));
            if(silent)fields.add(new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true)));
            if(noGravity)fields.add(new PlayEntityMetadata.Field(5,new PlayEntityMetadata.Flag(true)));
            if(direction!=3)fields.add(new PlayEntityMetadata.Field(8,new PlayEntityMetadata.IntegerField(12,direction)));
            if(item!=null)fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.ItemStack(item)));
            if(rotation!=0)fields.add(new PlayEntityMetadata.Field(10,new PlayEntityMetadata.IntegerField(1,rotation)));
            if(!fields.isEmpty())packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,fields)));
            packets.add(bundle);
            // Native load_onto briefly reattaches to the floored loaded
            // position, before final block_pos/Facing and before setting the
            // item. A freshly constructed frame faces SOUTH at this point.
            var sound=item==null||silent?null:new LoadSound(new Vec3(Math.floor(loadedPosition.x())+.5,
                    Math.floor(loadedPosition.y())+.5,Math.floor(loadedPosition.z())+.03125),glow);
            int mapRotation=switch(direction){case 3->0;case 4->90;case 2->180;case 5->270;default->-90;};
            return new Admission(new View(entity,uuid,at,position(),List.copyOf(packets),framedMap?item:null,mapRotation),sound);
        }
    }
    private static boolean flag(Map<String,Tag> m,String key){return EntityNumbers.byteOr(m.get(key),0)!=0;}
    static Optional<Admission> read(ChunkPos owner,CompoundTag row,int minY,java.util.function.Predicate<UUID> unique,
                               java.util.function.IntSupplier reserve,LiveItemEntities.FixedMapAdmission mapEligible)throws IOException{
        var m=row.children();
        if(!(m.get("id") instanceof StringTag name)||!(name.value().equals("minecraft:item_frame")||name.value().equals("minecraft:glow_item_frame")))return Optional.empty();
        if(!(m.get("Fixed") instanceof ByteTag fixed)||fixed.value()!=1||m.containsKey("Passengers")||m.containsKey("RootVehicle")||
                m.containsKey("CustomName")||EntityNumbers.intOr(m.get("Air"),300)!=300||
                EntityNumbers.intOr(m.get("Fire"),-1)>0||EntityNumbers.intOr(m.get("TicksFrozen"),0)!=0)return Optional.empty();
        for(var key:BOOLS)if(m.containsKey(key)&&!(m.get(key) instanceof ByteTag))return Optional.empty();
        var uuid=EntityUuids.read(m.get("UUID"));if(uuid==null)return Optional.empty();
        if(!(m.get("block_pos") instanceof IntArrayTag saved)||saved.value().length!=3)return Optional.empty();
        var at=FixedFrameSignals.anchor(owner,m);if(at==null)return Optional.empty();
        if(m.containsKey("Motion")){
            var motion=SavedBodyMotion.vector(m.get("Motion"));
            if(motion==null||motion.x()!=0||motion.y()!=0||motion.z()!=0)return Optional.empty();
        }
        int direction=0;
        if(m.containsKey("Facing")){
            if(!(m.get("Facing") instanceof ByteTag b)||b.value()<0||b.value()>5)return Optional.empty();
            direction=b.value();
        }
        int rotation=0;
        if(m.containsKey("ItemRotation")){
            if(!(m.get("ItemRotation") instanceof ByteTag b)||b.value()<0||b.value()>7)return Optional.empty();
            rotation=b.value();
        }
        Stack stack=null;boolean framedMap=false;
        if(m.containsKey("Item")){
            if(!(m.get("Item") instanceof CompoundTag item))return Optional.empty();
            var result=StockItemData.fromOwnedStockPlay(item);
            if(result.status()!=StockItemData.Read.DecodedStatus.OK||result.partial()||result.stack()==null)return Optional.empty();
            var savedStack=result.stack();
            boolean filled=ScalarItemStacks.stockFilledMap(StockItemData.name(savedStack.item()));
            var mapId=ITEMS.effective(savedStack,ScalarItemStacks.Component.MAP_ID);
            if(filled||mapId!=null){
                // Only an ordinary admitted saved map or the exact single
                // native explorer marker from this physical saved row may
                // enter the actual frame tick owner. Named input requires
                // the stronger bound physical admission, not a test callback.
                if(!filled||!(mapId instanceof NumberValue id)||id.value()<0)return Optional.empty();
                boolean ordinary=savedStack.patch().size()==1&&savedStack.patch().getFirst().component()==ScalarItemStacks.Component.MAP_ID;
                boolean named=StockLockedMapDelivery.namedFrameStack(savedStack);
                if(!(ordinary&&mapEligible.eligible(id.value(),at)||named&&mapEligible.namedEligible(id.value(),at,savedStack)))
                    return Optional.empty();
                framedMap=true;
            }
            stack=new Stack(savedStack.item(),1,savedStack.patch());
        }
        var candidate=new Candidate(uuid,at,direction,name.value().equals("minecraft:glow_item_frame"),
                (byte)((flag(m,"Invisible")?32:0)|(flag(m,"Glowing")?64:0)),
                flag(m,"Silent"),flag(m,"NoGravity"),flag(m,"CustomNameVisible"),stack,rotation,framedMap);
        if(candidate.position().y()<(double)minY-64||!unique.test(uuid))return Optional.empty();
        int entity=reserve.getAsInt();if(entity<0)throw new IOException("invalid frame entity identity");
        return Optional.of(candidate.admit(entity,SavedBodyMotion.vector(m.get("Pos"))));
    }
}

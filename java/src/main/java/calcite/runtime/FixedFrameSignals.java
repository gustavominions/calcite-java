package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.EntityUuids;
import calcite.game.FlowingFluid.Direction;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.OptionalInt;

/** The read-only comparator view of canonically anchored, fixed stock frames on a held column. */
final class FixedFrameSignals {
    private record Key(BlockPos pos,Direction dir){}
    private final HashMap<Key,Integer> signals=new HashMap<>();
    private static final Direction[] DIR=Direction.values();

    static FixedFrameSignals read(ChunkPos owner,List<CompoundTag> rows){
        FixedFrameSignals out=null;
        for(var row:rows){
            var m=row.children();
            if(!(m.get("id") instanceof StringTag kind)||
                    !("minecraft:item_frame".equals(kind.value())||"minecraft:glow_item_frame".equals(kind.value())))continue;
            // An unresolved frame could coincide with another: retain the old no-signal
            // behavior for this column instead of claiming a unique match.
            if(!(m.get("block_pos") instanceof IntArrayTag array))return null;
            var a=array.value();
            if(a.length!=3||(a[0]>>4)!=owner.x()||(a[2]>>4)!=owner.z())return null;
            if(!(m.get("Facing") instanceof ByteTag face)||face.value()<0||face.value()>=DIR.length)return null;
            var key=new Key(new BlockPos(a[0],a[1],a[2]),DIR[face.value()]);
            int value=-1;
            var pos=SavedBodyMotion.vector(m.get("Pos"));
            if(pos==null||Math.floor(pos.x())!=a[0]||Math.floor(pos.y())!=a[1]||Math.floor(pos.z())!=a[2])return null;
            if(m.get("Fixed") instanceof ByteTag fixed&&fixed.value()!=0
                    &&EntityUuids.read(m.get("UUID"))!=null&&!m.containsKey("Passengers")&&!m.containsKey("RootVehicle")){
                if(!m.containsKey("Item"))value=0;
                else if(m.get("Item") instanceof CompoundTag item){
                    var it=StockItemData.fromSavedPlay(item);
                    var rot=m.get("ItemRotation");
                    if(it.status()==StockItemData.Read.DecodedStatus.OK&&!it.partial()&&it.stack()!=null
                            &&(rot==null||rot instanceof ByteTag r&&r.value()>=0&&r.value()<8))
                        value=(rot==null?0:((ByteTag)rot).value())+1;
                }
            }
            if(out==null)out=new FixedFrameSignals();
            // Native level.frame_signal only accepts exactly ONE matching frame.
            // An unsupported row at the same anchor/face cannot make a supported row unambiguous.
            out.signals.merge(key,value,(prior,next)->-1);
        }
        return out;
    }
    OptionalInt get(BlockPos p,Direction d){
        int value=signals.getOrDefault(new Key(p,d),-1);
        return value<0?OptionalInt.empty():OptionalInt.of(value);
    }
}

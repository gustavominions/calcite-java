package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.EntityUuids;
import calcite.game.EntityNumbers;
import java.util.Map;
import calcite.game.FlowingFluid.Direction;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.OptionalInt;

/** The read-only comparator view of native-normalized fixed stock frames on a held column. */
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
            var anchor=anchor(owner,m);
            if(anchor==null)return null;
            // Codec.BYTE uses Number.intValue (truncates a float); from3D takes
            // the absolute signed remainder. A missing or nonnumeric field is DOWN.
            Number facing=SavedPlayerPosition.number(m.get("Facing"));
            var key=new Key(anchor,DIR[Math.abs((facing==null?0:(byte)facing.intValue())%6)]);
            int value=-1;
            if(EntityNumbers.byteOr(m.get("Fixed"),0)!=0
                    &&EntityUuids.read(m.get("UUID"))!=null&&!m.containsKey("Passengers")&&!m.containsKey("RootVehicle")){
                if(!m.containsKey("Item"))value=0;
                else if(m.get("Item") instanceof CompoundTag item){
                    var it=StockItemData.fromSavedPlay(item);
                    // ItemRotation is instead read by NumericTag.byteValue
                    // (floors+saturates floating point) then setRotation's % 8.
                    int rotation=EntityNumbers.byteOr(m.get("ItemRotation"),0)%8;
                    if(it.status()==StockItemData.Read.DecodedStatus.OK&&!it.partial()&&it.stack()!=null
                            &&rotation>=0)value=rotation+1;
                }
            }
            if(out==null)out=new FixedFrameSignals();
            // Native level.frame_signal only accepts exactly ONE matching frame.
            // An unsupported row at the same anchor/face cannot make a supported row unambiguous.
            out.signals.merge(key,value,(prior,next)->-1);
        }
        return out;
    }
    /** Hanging.load_onto: its saved block within 16 of the floored body
     * wins. Otherwise it reattaches to that floored block. Keep this cut
     * confined to the physical column in which both candidates reside. */
    private static BlockPos anchor(ChunkPos owner,Map<String,Tag> m){
        var pos=SavedBodyMotion.vector(m.get("Pos"));
        if(pos==null||!Double.isFinite(pos.x())||!Double.isFinite(pos.y())||!Double.isFinite(pos.z())
                ||Math.abs(pos.x())>3.0000512e7||Math.abs(pos.y())>2.0e7||Math.abs(pos.z())>3.0000512e7)return null;
        int px=(int)Math.floor(pos.x()),py=(int)Math.floor(pos.y()),pz=(int)Math.floor(pos.z());
        if((px>>4)!=owner.x()||(pz>>4)!=owner.z())return null;
        // Only the integral-array subset of BlockPos.CODEC. More than three
        // elements have the native codec's partial result.
        if(!(m.get("block_pos") instanceof IntArrayTag array))return null;
        var a=array.value();
        if(a.length<3||(a[0]>>4)!=owner.x()||(a[2]>>4)!=owner.z()
                ||Math.abs((long)a[1])>20_000_000L)return null;
        double dx=(double)a[0]-px,dy=(double)a[1]-py,dz=(double)a[2]-pz;
        return dx*dx+dy*dy+dz*dz<256.0
                ? new BlockPos(a[0],a[1],a[2]):new BlockPos(px,py,pz);
    }
    OptionalInt get(BlockPos p,Direction d){
        int value=signals.getOrDefault(new Key(p,d),-1);
        return value<0?OptionalInt.empty():OptionalInt.of(value);
    }
}

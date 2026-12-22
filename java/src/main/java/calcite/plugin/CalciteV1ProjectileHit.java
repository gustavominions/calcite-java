package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.world.BlockPos;
import java.io.IOException;
import java.util.LinkedHashMap;

/** One owner-loaned projectile impact. The world owns the eventual hit or pass-through. */
final class CalciteV1ProjectileHit implements CalciteV1Core.EventState {
    private final byte[] input;
    private final boolean writable;
    private boolean cancelled;
    CalciteV1ProjectileHit(long projectile,long entity,BlockPos pos,boolean cancelled,boolean writable) {
        if(!new CalciteV1.Handle(projectile).isKind(2)||
                entity!=0&&!new CalciteV1.Handle(entity).isKind(2)||(entity==0)==(pos==null))
            throw new IllegalArgumentException("invalid projectile hit");
        this.cancelled=cancelled;this.writable=writable;
        var fields=new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("projectile",new NbtCodec.LongTag(projectile));
        if(entity!=0)fields.put("entity",new NbtCodec.LongTag(entity));
        if(pos!=null)fields.put("pos",new NbtCodec.IntArrayTag(new int[]{pos.x(),pos.y(),pos.z()}));
        try{input=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException(impossible);}
    }
    @Override public byte[] input(){return input;}
    @Override public boolean canCancel() { return writable; }
    @Override public int cancel(boolean value){if(!canCancel())return -10;cancelled=value;return CalciteV1.OK;}
    @Override public int cancelled(){return cancelled?1:0;}
    @Override public int set(String name,byte[] memory,long ptr,long length){
        return switch(name){case "projectile","entity","pos" -> -10;default -> -9;};
    }
}

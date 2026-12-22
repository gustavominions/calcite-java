package calcite.plugin;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.LinkedHashMap;

/** A reserved entity, lent to listeners before the world inserts it. */
final class CalciteV1EntitySpawn implements CalciteV1Core.EventEntity {
    private final CalciteV1EntitySnapshot snapshot;
    private final byte[] input;
    private final boolean writable;
    private boolean cancelled;
    CalciteV1EntitySpawn(CalciteV1EntitySnapshot snapshot,int reason,boolean cancelled,boolean writable) {
        if(reason<0||reason>9)throw new IllegalArgumentException("invalid spawn reason");
        this.snapshot=snapshot;this.cancelled=cancelled;this.writable=writable;
        var fields=new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("entity",new NbtCodec.LongTag(snapshot.entity()));
        fields.put("reason",new NbtCodec.IntTag(reason));
        try{input=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException(impossible);}
    }
    @Override public byte[] input(){return input;}
    @Override public byte[] entitySnapshot(long raw){return raw==snapshot.entity()?snapshot.bytes():null;}
    @Override public boolean canCancel() { return writable; }
    @Override public int cancel(boolean value){if(!canCancel())return -10;cancelled=value;return CalciteV1.OK;}
    @Override public int cancelled(){return cancelled?1:0;}
    @Override public int set(String name,byte[] memory,long ptr,long length){
        return name.equals("entity")||name.equals("reason")?-10:-9;
    }
}

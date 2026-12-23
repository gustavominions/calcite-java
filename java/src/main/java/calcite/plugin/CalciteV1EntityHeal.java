package calcite.plugin;

import calcite.runtime.LiveItemEntities.HealDecision;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Objects;

/** ABI event 27. One loaned resident, read-only facts and a finite nonnegative editable heal. */
final class CalciteV1EntityHeal implements CalciteV1Core.EventEntity {
    private final CalciteV1EntitySnapshot victim;
    private final String reason;
    private final boolean writable;
    private boolean veto;
    private float amount;
    private byte[] input;

    CalciteV1EntityHeal(CalciteV1EntitySnapshot victim,String reason,HealDecision previous,boolean writable){
        this.victim=Objects.requireNonNull(victim);this.reason=Objects.requireNonNull(reason);
        this.writable=writable;this.veto=previous.cancelled();this.amount=previous.amount();
        input=frame();
    }

    private byte[] frame(){
        var fields=new HashMap<String,NbtCodec.Tag>();
        fields.put("entity",new NbtCodec.LongTag(victim.entity()));
        fields.put("amount",new NbtCodec.FloatTag(amount));
        fields.put("reason",new NbtCodec.StringTag(reason));
        try{return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException("resident heal frame",impossible);}
    }

    @Override public int eventId(){return 27;}
    @Override public byte[] input(){return input;}
    @Override public byte[] entitySnapshot(long raw){return raw==victim.entity()?victim.bytes():null;}
    @Override public boolean canCancel(){return writable;}
    @Override public boolean hasMutableField(){return writable;}
    @Override public int cancelled(){return veto?1:0;}
    @Override public int cancel(boolean value){if(!writable)return -10;veto=value;return 0;}
    HealDecision decision(){return new HealDecision(veto,amount);}

    @Override public int set(String key,byte[] memory,long ptr,long length){
        if(!key.equals("amount"))return key.equals("entity")||key.equals("reason")?-10:-9;
        if(!writable)return -10;
        if(length==0||length>1_048_576)return -1;
        final NbtCodec.Tag decoded;
        try{
            var reader=new PacketReader(ByteBuffer.wrap(memory,(int)ptr,(int)length));
            decoded=NbtCodec.readNetwork(reader,NbtCodec.DEFAULT_LIMITS);reader.finish();
        }catch(IOException invalid){return -14;}
        if(!(decoded instanceof NbtCodec.FloatTag next)||!Float.isFinite(next.value())||next.value()<0)return -1;
        amount=next.value();input=frame();return 0;
    }
}

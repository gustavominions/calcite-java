package calcite.plugin;

import calcite.runtime.LiveItemEntities.DamageDecision;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Objects;

/** ABI event 25 for an owned resident hit, before armor or any hit side effects. */
final class CalciteV1EntityDamage implements CalciteV1Core.EventEntity {
    private final CalciteV1EntitySnapshot victim;
    private final long source,attacker;
    private final boolean writable;
    private boolean veto;
    private float amount;
    private double push;
    private byte[] input;

    CalciteV1EntityDamage(CalciteV1EntitySnapshot victim,long source,long attacker,DamageDecision previous,boolean writable){
        this.victim=Objects.requireNonNull(victim);this.source=source;this.attacker=attacker;
        var type=new CalciteV1.Handle(source);
        if(!type.isKind(6)||type.generation()!=17||!new CalciteV1.Handle(attacker).isKind(2))
            throw new IllegalArgumentException("invalid resident damage source");
        this.writable=writable;this.veto=previous.cancelled();this.amount=previous.amount();this.push=previous.knockback();
        input=frame();
    }

    private byte[] frame(){
        var fields=new HashMap<String,NbtCodec.Tag>();
        fields.put("entity",new NbtCodec.LongTag(victim.entity()));
        fields.put("source",new NbtCodec.LongTag(source));fields.put("attacker",new NbtCodec.LongTag(attacker));
        fields.put("amount",new NbtCodec.FloatTag(amount));fields.put("knockback",new NbtCodec.DoubleTag(push));
        try{return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException("resident damage frame",impossible);}
    }

    @Override public int eventId(){return 25;}
    @Override public byte[] input(){return input;}
    @Override public byte[] entitySnapshot(long raw){return raw==victim.entity()?victim.bytes():null;}
    @Override public boolean canCancel(){return writable;}
    @Override public boolean hasMutableField(){return writable;}
    @Override public int cancelled(){return veto?1:0;}
    @Override public int cancel(boolean value){if(!writable)return -10;veto=value;return 0;}
    DamageDecision decision(){return new DamageDecision(veto,amount,push);}

    @Override public int set(String key,byte[] memory,long ptr,long length){
        if(!key.equals("amount")&&!key.equals("knockback"))return switch(key){case "entity","source","attacker"->-10;default->-9;};
        if(!writable)return -10;
        if(length==0||length>1_048_576)return -1;
        final NbtCodec.Tag decoded;
        try{
            var reader=new PacketReader(ByteBuffer.wrap(memory,(int)ptr,(int)length));
            decoded=NbtCodec.readNetwork(reader,NbtCodec.DEFAULT_LIMITS);reader.finish();
        }catch(IOException invalid){return -14;}
        if(key.equals("amount")){
            if(!(decoded instanceof NbtCodec.FloatTag next)||!Float.isFinite(next.value())||next.value()<0)return -1;
            amount=next.value();
        }else{
            if(!(decoded instanceof NbtCodec.DoubleTag next)||!Double.isFinite(next.value())||next.value()<0)return -1;
            push=next.value();
        }
        input=frame();return 0;
    }
}

package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.util.Arrays;
import java.util.Objects;

/** Natural-spawn owner inputs separate from entity ID or body reconstruction. */
public record StockNaturalReceipt(String dimension,long gameTime,int ordinal,Kind kind,byte[] key,byte[] value){
    public static final int TAG=254;
    public enum Kind { BEGIN,END,INT,FLOAT,DOUBLE,UUID,ALLOCATION,CALENDAR }
    private static final int KEY_LIMIT=2_097_152,VALUE_LIMIT=128;
    public StockNaturalReceipt{
        if(dimension==null||dimension.length()>256||!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")
                ||ordinal<=0||key.length>KEY_LIMIT||value.length>VALUE_LIMIT)
            throw new IllegalArgumentException("invalid stock natural receipt");
        Objects.requireNonNull(kind);key=key.clone();value=value.clone();
    }
    @Override public byte[] key(){return key.clone();}
    @Override public byte[] value(){return value.clone();}
    boolean sameInput(StockNaturalReceipt actual){
        return gameTime==actual.gameTime&&ordinal==actual.ordinal&&kind==actual.kind
                &&dimension.equals(actual.dimension)&&Arrays.equals(key,actual.key);
    }
    byte[] encode(){return new PacketWriter().string(dimension,256).i64(gameTime).varInt(ordinal).u8(kind.ordinal())
            .byteArray(key,KEY_LIMIT).byteArray(value,VALUE_LIMIT).toByteArray();}
    public static StockNaturalReceipt decode(byte[] body)throws ProtocolException{
        var r=new PacketReader(body);String dimension=r.string(256);long time=r.i64();int order=r.varInt(),kind=r.u8();
        var key=r.byteArray(KEY_LIMIT);var value=r.byteArray(VALUE_LIMIT);r.finish();
        if(kind>=Kind.values().length)throw new ProtocolException("invalid natural input kind");
        try{return new StockNaturalReceipt(dimension,time,order,Kind.values()[kind],key,value);}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid stock natural receipt");}
    }
}

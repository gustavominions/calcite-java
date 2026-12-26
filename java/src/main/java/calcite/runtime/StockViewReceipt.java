package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Diagnostic owner inputs, never packet bytes or a substitute for current stock chunk bodies. */
public record StockViewReceipt(long connection, String dimension, int epoch, Kind kind, List<ChunkPos> positions) {
    public static final int TAG=248;
    public enum Kind { NOT_READY, READY, ARRIVALS, ACCEPTED_BATCH }

    public StockViewReceipt {
        Objects.requireNonNull(kind);positions=List.copyOf(positions);
        if(connection<0||epoch<0||dimension.isEmpty()||dimension.length()>256||!validCount(kind,positions.size())
                ||new HashSet<>(positions).size()!=positions.size())throw new IllegalArgumentException("invalid stock view receipt");
    }
    private static boolean validCount(Kind kind,int n){
        return switch(kind){
            case READY,NOT_READY -> n==1;
            case ARRIVALS -> n>=0&&n<=8192;
            case ACCEPTED_BATCH -> n>=1&&n<=PlayerChunkView.MAX_CHUNKS_PER_TICK;
        };
    }
    byte[] encode(){
        var w=new PacketWriter().varLong(connection).string(dimension,256).varInt(epoch).u8(kind.ordinal()).varInt(positions.size());
        for(var p:positions)w.i32(p.x()).i32(p.z());
        return w.toByteArray();
    }
    public static StockViewReceipt decode(byte[] body)throws ProtocolException{
        var r=new PacketReader(body);long connection=r.varLong();String dimension=r.string(256);
        int epoch=r.varInt(),k=r.u8(),n=r.count(8192);
        if(connection<0||epoch<0||dimension.isEmpty()||k>=Kind.values().length||!validCount(Kind.values()[k],n)||r.remaining()!=8*n)
            throw new ProtocolException("invalid stock view receipt bounds");
        var pos=new ArrayList<ChunkPos>(n);var seen=new HashSet<ChunkPos>();
        for(int i=0;i<n;i++){var p=new ChunkPos(r.i32(),r.i32());if(!seen.add(p))throw new ProtocolException("duplicate stock view position");pos.add(p);}
        r.finish();return new StockViewReceipt(connection,dimension,epoch,Kind.values()[k],pos);
    }

    static final class Writer {
        private final ReplayInputTape tape;private final long connection;private final String dimension;private final int epoch;
        Writer(ReplayInputTape tape,long connection,String dimension){this(tape,connection,dimension,0);}
        private Writer(ReplayInputTape tape,long connection,String dimension,int epoch){
            this.tape=tape;this.connection=connection;this.dimension=dimension;this.epoch=epoch;
        }
        Writer reenter(String realm){return new Writer(tape,connection,realm,Math.incrementExact(epoch));}
        void write(Kind kind,List<ChunkPos> pos){tape.stockView(new StockViewReceipt(connection,dimension,epoch,kind,pos));}
    }
}

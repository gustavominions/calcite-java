package calcite.runtime;
import calcite.wire.*;
import calcite.world.ChunkPos;
import java.nio.file.*;
import java.util.*;

public final class StockViewReceiptTest {
    public static void main(String[] args)throws Exception{
        var p=List.of(new ChunkPos(-27,32),new ChunkPos(4,-5));
        for(var k:StockViewReceipt.Kind.values()){
            var v=new StockViewReceipt(207,"minecraft:the_end",3,k,
                    k==StockViewReceipt.Kind.READY||k==StockViewReceipt.Kind.NOT_READY?p.subList(0,1):p);
            if(!StockViewReceipt.decode(v.encode()).equals(v))throw new AssertionError("roundtrip");
        }
        var one=new StockViewReceipt(2,"minecraft:overworld",0,StockViewReceipt.Kind.ACCEPTED_BATCH,p.subList(0,1)).encode();
        for(int n=0;n<one.length;n++)bad(Arrays.copyOf(one,n));
        bad(Arrays.copyOf(one,one.length+1));
        for(int[] pair:new int[][]{{0,2},{1,0},{2,8193},{3,0},{3,257},{4,1}})
            bad(w().u8(pair[0]).varInt(pair[1]).toByteArray());
        bad(w().u8(2).varInt(2).i32(0).i32(1).i32(0).i32(1).toByteArray());
        Path dir=Files.createTempDirectory("stock-cut-default");Path log=dir.resolve("ordinary.input");
        try{
            try(var t=ReplayInputTape.record(log)){t.tick(10);}
            try(var t=ReplayInputTape.replay(log)){if(t.stockViewAudit())throw new AssertionError("ordinary recording marked diagnostic");t.replayTicks((now,in)->{});}
        }finally{Files.deleteIfExists(log);Files.deleteIfExists(dir);}
        System.out.println("stock view receipt bounds and legacy recording ok");
    }
    private static PacketWriter w(){return new PacketWriter().varLong(2).string("minecraft:the_end",256).varInt(1);}
    private static void bad(byte[] p)throws Exception{
        try{StockViewReceipt.decode(p);throw new AssertionError("accepted malformed receipt");}
        catch(ProtocolException expected){}
    }
}

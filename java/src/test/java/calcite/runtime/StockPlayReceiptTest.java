package calcite.runtime;

import calcite.wire.ProtocolException;
import java.nio.file.*;
import java.util.*;

public final class StockPlayReceiptTest {
    public static void main(String[] args)throws Exception{
        var player=new UUID(35,42);long connection=7;
        for(var kind:List.of(StockPlayReceipt.Kind.BEGIN,StockPlayReceipt.Kind.POLL,StockPlayReceipt.Kind.POLLED,StockPlayReceipt.Kind.OPEN)){
            var receipt=new StockPlayReceipt(connection,player,kind,
                    kind==StockPlayReceipt.Kind.POLLED?new byte[]{(byte)PlayerPlacement.State.READY.ordinal()}:new byte[0]);
            var encoded=receipt.encode();
            if(!StockPlayReceipt.decode(encoded).matches(receipt))throw new AssertionError("stock Play roundtrip");
            for(int i=0;i<encoded.length;i++)bad(Arrays.copyOf(encoded,i),false);
            bad(Arrays.copyOf(encoded,encoded.length+1),false);
        }
        var shutdown=new StockShutdownReceipt(43,true,List.of(new StockShutdownReceipt.Peer(2,player,1),
                new StockShutdownReceipt.Peer(1,new UUID(35,43),2)));
        var encoded=shutdown.encode();
        if(!StockShutdownReceipt.decode(encoded).equals(shutdown))throw new AssertionError("stock shutdown roundtrip");
        for(int i=0;i<encoded.length;i++)bad(Arrays.copyOf(encoded,i),true);
        bad(Arrays.copyOf(encoded,encoded.length+1),true);
        Path dir=Files.createTempDirectory("stock-play-receipts"),log=dir.resolve("play.input");
        try{
            var begin=new StockPlayReceipt(connection,player,StockPlayReceipt.Kind.BEGIN,new byte[0]);
            try(var tape=ReplayInputTape.recordStockViewAudit(log)){tape.tick(17);tape.stockPlay(begin);}
            // A privately enabled fixture cannot treat EOF as an implicitly successful drain.
            try(var tape=ReplayInputTape.replay(log)){
                if(tape.stockAuditReplay())throw new AssertionError("audit replay armed by file alone");
                tape.enableStockAuditReplay();
                try{
                    tape.replayTicks((now,in)->in.stockPlay(begin),receipt->{throw new AssertionError("invented shutdown");});
                    throw new AssertionError("truncated audit accepted as complete");
                }catch(ProtocolException expected){if(!expected.getMessage().contains("missing stock shutdown receipt"))throw expected;}
            }
        }finally{Files.deleteIfExists(log);Files.delete(dir);}
        System.out.println("stock placement/open/terminal receipt bounds and missing-drain refusal");
    }
    private static void bad(byte[] bytes,boolean shutdown)throws Exception{
        try{
            if(shutdown)StockShutdownReceipt.decode(bytes);else StockPlayReceipt.decode(bytes);
            throw new AssertionError("damaged receipt accepted");
        }catch(ProtocolException expected){}
    }
}

package calcite.runtime;

import calcite.wire.PlayHeldInputPackets;
import calcite.wire.ProtocolException;
import java.nio.file.Files;
import java.util.UUID;

/** Transport admission is observed, never raw packet substitution. */
public final class StockTransientReceiptTest {
    public static void main(String[] args)throws Exception{
        var path=Files.createTempFile("transient-owner",".input");Files.delete(path);
        var target=new UUID(0,27);
        var a=PlayHeldInputPackets.writeSwing(new PlayHeldInputPackets.SwingAnimation(4,0,0,6));
        var b=PlayHeldInputPackets.writeSwing(new PlayHeldInputPackets.SwingAnimation(5,0,0,6));
        try{
            try(var tape=ReplayInputTape.recordStockViewAudit(path)){
                tape.tick(30);
                if(tape.stockTransient(2,target,a,false))throw new AssertionError("recorded dropped output accepted");
                if(!tape.stockTransient(2,target,b,true))throw new AssertionError("recorded accepted output dropped");
                tape.stockShutdown(true,java.util.List.of());
            }
            try(var tape=ReplayInputTape.replay(path)){
                if(!tape.recordedTransient())throw new AssertionError("transient not detected");
                tape.enableStockAuditReplay();
                tape.replayTicks((time,input)->{
                    boolean refused=false;
                    try{input.stockTransient(2,target,b,false);}catch(ProtocolException expected){refused=true;}
                    if(!refused)throw new AssertionError("different actual packet consumed receipt");
                    if(input.stockTransient(2,target,a,true)||!input.stockTransient(2,target,b,false))
                        throw new AssertionError("actual recorded transient admission did not survive replay");
                },shutdown->{});
                if(tape.differences()!=0)throw new AssertionError("unexpected replay differences");
            }
            System.out.println("recipient-scoped accepted/drop transient receipt, exact body digest and non-consuming mismatch");
        }finally{Files.deleteIfExists(path);}
    }
}

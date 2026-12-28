package calcite.runtime;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;
import java.io.IOException;
/** Test-only entry to the private proof runner. */
public final class StockAuditFixture {
    /** Read-only owner probe used to select a stable fixture cut, no tape observation. */
    public static boolean fullReady(TicketedStockLevel level){
        var demand=level.fullDemand();return !demand.isEmpty()&&demand.stream().allMatch(level::available);
    }
    public static void checkLocateCuts(CalciteInputLog.Read decoded,java.util.List<calcite.world.ChunkPos> order)throws IOException{
        int tick=0,ask=-1,answer=-1,reads=-1,count=0,passes=0,ends=0;
        var started=new java.util.ArrayList<calcite.world.ChunkPos>();
        for(var raw:decoded.records()){
            if(raw.tag()==ReplayInputTape.TICK)tick++;
            if(raw.tag()==ReplayInputTape.PASS){
                if(reads!=tick||raw.body().length!=0)throw new AssertionError("wrong map managed step cut");
                passes++;
            }
            if(raw.tag()==ReplayInputTape.PASSED){
                if(reads!=tick||raw.body().length!=0)throw new AssertionError("wrong map managed end cut");
                ends++;
            }
            if(raw.tag()==StockCompletionReceipt.TAG){
                var receipt=StockCompletionReceipt.decode(raw.body());
                if(receipt.kind()==StockWorkReceipt.JobKind.STARTS&&receipt.state()==StockCompletionReceipt.State.ISSUED)
                    started.add(receipt.position());
            }
            if(raw.tag()!=ReplayInputTape.LOCATED)continue;
            var stage=switch(count++){
                case 0->LocateSearchTape.Stage.ASKED;case 1->LocateSearchTape.Stage.ANSWERED;
                case 2->LocateSearchTape.Stage.READS;default->throw new AssertionError("extra locate cut");};
            // Native Nether slot is 1 in this fixed stock fixture.
            byte[] key=LocateSearchTape.key(stage,stage==LocateSearchTape.Stage.ASKED?1:0);
            if(!raw.startsWith(key))throw new AssertionError("different locate key");
            var body=LocateSearchTape.decode(raw.body(),key.length);
            switch(stage){
                case ASKED->{if(body!=LocateSearchTape.Late.INSTANCE)throw new AssertionError("not a late ask");ask=tick;}
                case ANSWERED->{if(!(body instanceof LocateSearchTape.Found f)||
                        !f.at().equals(java.util.Optional.of(new calcite.game.BlockPos(304,0,480)))||
                        !f.reads().isEmpty())throw new AssertionError("wrong actual nearest");answer=tick;}
                case READS->{if(!(body instanceof LocateSearchTape.Found f)||!f.reads().equals(order)||
                        f.at().isPresent())throw new AssertionError("wrong actual ordered map reads");reads=tick;}
            }
        }
        if(!started.equals(order)||passes<1||ends!=order.size())throw new AssertionError("wrong managed map jobs/steps "+started+" "+passes+"/"+ends);
        if(count!=3||ask<1||answer<ask||reads<=answer)throw new AssertionError("wrong actual locate ticks "+ask+"/"+answer+"/"+reads);
    }
    public static ReplayInputTape recordLocate(Path path)throws IOException{
        var tape=ReplayInputTape.recordStockViewAudit(path);tape.enableStockLocateAudit();return tape;
    }
    public static ReplayDriver.Report runLocate(Path log,Path privateWorld,PinnedVanillaRegistrySnapshot registry,ReplayDriver.Factory factory)throws IOException{
        return ReplayDriver.runStockLocateAudit(log,privateWorld,registry,factory);
    }
    public static ReplayDriver.Report run(Path log,Path privateWorld,PinnedVanillaRegistrySnapshot registry,ReplayDriver.Factory factory)throws IOException{
        return ReplayDriver.runStockAudit(log,privateWorld,registry,factory);
    }
}

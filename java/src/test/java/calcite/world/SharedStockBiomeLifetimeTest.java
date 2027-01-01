package calcite.world;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual stock dependency lifecycle, private immutable receipt and semantic leaf fence. */
public final class SharedStockBiomeLifetimeTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final ChunkPos BLOCK=new ChunkPos(-1,1),OTHER=new ChunkPos(1,-1);
    private static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static void refuse(Runnable action,String message){
        try{action.run();throw new AssertionError(message);}catch(IllegalStateException expected){}
    }
    private static void empty(FreshStockBiomeDependencies pool){
        var s=pool.stats();
        check(s.leases()==0&&s.entries()==0&&s.references()==0&&s.inFlight()==0,"retention leak "+s);
    }
    private static AtomicBoolean permit(){return new AtomicBoolean(true);}
    private static void withdraw(FreshStockBiomeDependencies pool,AtomicBoolean p){p.set(false);pool.release(p);}
    private static FreshStockBiomeDependencies.Lease admit(FreshStockBiomeDependencies pool,StockWorldGeneration source,AtomicBoolean permit){
        var lease=pool.admit(source,permit,List.of(BLOCK,OTHER));check(lease!=null,"bounded lease");return lease;
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var tracked=NativeStockStructuredCohortTest.source(Path.of(path),false);
        var foreign=NativeStockStructuredCohortTest.source(Path.of(path),false);
        var src=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var graph=new ClimateRouter("minecraft:overworld",42);
        var first=src.resolver(graph);var peer=src.resolver(graph);var direct=src.resolver(graph);
        var state=first.stockLeaf();check(state.equals(peer.stockLeaf()),"same exact initial leaf");
        var pool=new FreshStockBiomeDependencies();

        // Issued producer may finish for a still-admitted healthy peer;
        // the retired leader no longer owns a mutable cohort or reference.
        var a=permit();var b=permit();
        var la=admit(pool,tracked,a);var lb=admit(pool,tracked,b);
        var leader=la.next(BLOCK,state);var follower=lb.next(BLOCK,state);
        check(leader.producer()&&!follower.producer()&&!follower.waiting().isDone()&&leader.start(),"one issued pure producer");
        withdraw(pool,a);
        check(!follower.waiting().isDone()&&pool.stats().leases()==1&&pool.stats().inFlight()==1,"issued result kept only for peer");
        var rows=NativeStockBiomeSchedule.makeBlock(first,LEVEL,BLOCK);
        var expected=NativeStockBiomeSchedule.makeBlock(direct,LEVEL,BLOCK);
        var receipt=new FreshStockBiomeDependencies.Receipt(state,first.stockLeaf(),rows);
        leader.made(receipt);
        var copied=follower.receipt().replay(peer);follower.used();
        check(peer.stockLeaf().equals(direct.stockLeaf()),"exact outgoing leaf");
        for(int i=0;i<16;i++)for(int j=0;j<24;j++)check(copied.get(i).get(j).sameExact(expected.get(i).get(j)),"private exact palette copy");
        var old=expected.getFirst().getFirst().get(0);var changed=(old+1)%copied.getFirst().getFirst().registrySize();
        rows.getFirst().getFirst().set(0,changed);copied.getFirst().getFirst().set(0,changed);
        var another=src.resolver(graph);
        check(receipt.replay(another).getFirst().getFirst().get(0)==old,"receipt is not a mutable alias");
        pool.release(b);empty(pool);
        // A canceled producer not yet issued cannot publish, its waiter
        // resumes the original local route, no dead worker or fake success.
        a=permit();b=permit();la=admit(pool,tracked,a);lb=admit(pool,tracked,b);
        leader=la.next(BLOCK,state);follower=lb.next(BLOCK,state);
        var awake=follower.waiting();withdraw(pool,a);
        check(awake.isDone()&&follower.receipt()==null&&!leader.start(),"unissued cancellation returned no receipt");
        check(lb.next(BLOCK,state)==null,"healthy remaining original route");
        pool.release(b);empty(pool);

        // Withdraw a waiting consumer immediately; it never holds up its
        // issued producer. The producer can complete without retaining rows.
        a=permit();b=permit();la=admit(pool,tracked,a);lb=admit(pool,tracked,b);
        leader=la.next(BLOCK,state);follower=lb.next(BLOCK,state);check(leader.start(),"issued owner");
        awake=follower.waiting();withdraw(pool,b);
        check(awake.isDone()&&pool.stats().leases()==1,"withdrawn waiter released");
        leader.made(receipt);pool.release(a);empty(pool);

        // Failure of the same actual dependency is terminal, not a retry.
        a=permit();b=permit();la=admit(pool,tracked,a);lb=admit(pool,tracked,b);
        leader=la.next(BLOCK,state);follower=lb.next(BLOCK,state);
        awake=follower.waiting();check(leader.start(),"fault owner issued");
        var fault=new IllegalStateException("fixture: pure biome computation refused");
        leader.failed(fault);
        try{awake.join();throw new AssertionError("fault became a successful receipt");}
        catch(CompletionException ex){check(ex.getCause()==fault,"exact failure reason");}
        pool.release(a);pool.release(b);empty(pool);

        // Different source identity, or equal-distance leaf history, may
        // never consume another source/block's semantic transition.
        a=permit();b=permit();la=admit(pool,tracked,a);lb=admit(pool,foreign,b);
        check(la.next(BLOCK,state)==null&&lb.next(BLOCK,state)==null,"different generator coalesced");
        pool.release(a);pool.release(b);empty(pool);
        var other=src.resolver(graph);other.biomeAtQuart(17,-3,-20);
        check(!state.equals(other.stockLeaf()),"distinct actual incoming leaf");
        a=permit();b=permit();la=admit(pool,tracked,a);lb=admit(pool,tracked,b);
        leader=la.next(BLOCK,state);check(lb.next(BLOCK,other.stockLeaf())==null,"different leaf accepted");
        refuse(()->receipt.replay(other),"wrong incoming leaf restored");
        check(leader.start(),"remaining owner");leader.made(receipt);
        pool.release(a);pool.release(b);empty(pool);
        var finalStats=pool.stats();
        check(finalStats.reused()==1&&finalStats.withdrawn()==3&&finalStats.canceledBeforeIssue()==1
                &&finalStats.faults()==1&&finalStats.mismatched()==1,"incomplete lifecycle coverage "+finalStats);
        System.out.println("actual stock immutable receipt, exact mismatch guards, issued/withdrawn/unissued/fault and source identity: "+finalStats);
    }
}

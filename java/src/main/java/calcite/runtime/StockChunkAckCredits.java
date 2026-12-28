package calcite.runtime;

/** Accepted-batch credit only, accessed under the cohort ingress lock. The peer cannot
 * expand the ordinary ingress limit or reserve more than its current sender's window. */
final class StockChunkAckCredits {
    static final int MAX=10;
    private Object owner;
    private long epoch;
    private int free,pending,reserved;
    boolean active(){return owner!=null;}
    long epoch(){return active()?epoch:0;}
    void owner(Object sender){
        if(owner==sender)return;
        owner=sender;epoch=Math.incrementExact(epoch);
        free=pending=reserved=0;
    }
    void accepted(int outstanding){
        if(!active()||outstanding<1||outstanding>MAX)throw new IllegalStateException("invalid stock batch credit");
        // An already queued ordinary ACK can consume this new owner's credit.
        if(pending>reserved)reserved++;
        else free=Math.min(MAX,free+1);
        reconcile(outstanding);
    }
    boolean available(){return active()&&free>0;}
    void admitted(boolean credited){
        if(!active())throw new IllegalStateException("inactive chunk ACK epoch");
        if(credited){
            if(free==0)throw new IllegalStateException("unissued chunk ACK credit");
            free--;reserved++;
        }
        pending++;
    }
    void consumed(long receiptEpoch){
        if(receiptEpoch==0||receiptEpoch!=epoch||!active())return;
        if(pending<=0)throw new IllegalStateException("missing admitted chunk ACK");
        pending--;if(reserved>0)reserved--;
    }
    void reconcile(int outstanding){
        if(active())free=Math.min(free,Math.max(0,outstanding-reserved));
    }
}

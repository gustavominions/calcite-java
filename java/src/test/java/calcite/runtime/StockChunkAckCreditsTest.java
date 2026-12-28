package calcite.runtime;

/** Credit is bounded by actual accepted sender batches and cannot survive a sender epoch. */
public final class StockChunkAckCreditsTest {
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args){
        var credits=new StockChunkAckCredits();var sender=new Object();
        check(!credits.available()&&credits.epoch()==0,"no live sender");
        credits.owner(sender);long epoch=credits.epoch();
        check(!credits.available(),"unissued credit");
        for(int i=1;i<=10;i++)credits.accepted(i);
        for(int i=0;i<10;i++){
            check(credits.available(),"missing accepted credit "+i);
            credits.admitted(true);
        }
        check(!credits.available(),"unbacked eleventh credit");
        try{credits.admitted(true);throw new AssertionError("unbacked credit accepted");}catch(IllegalStateException expected){}
        for(int i=0;i<10;i++){
            credits.consumed(epoch);credits.reconcile(9-i);
        }
        check(!credits.available(),"processed ACK invented new credit");
        credits.admitted(false); // ordinary exact ACK already queued, not a reserved slot
        credits.accepted(1);
        check(!credits.available(),"same issued credit used by a second frame");
        credits.consumed(epoch);credits.reconcile(0);
        credits.accepted(1);check(credits.available(),"actual subsequent accepted batch");
        credits.admitted(true);
        credits.owner(new Object());long next=credits.epoch();
        check(epoch!=next&&!credits.available(),"sender replacement inherited credit");
        credits.consumed(epoch); // an older FIFO envelope cannot change new credit
        credits.accepted(1);check(credits.available(),"old receipt poisoned fresh sender");
        credits.owner(null);check(credits.epoch()==0&&!credits.available(),"registry/realm retirement leaked credit");
        System.out.println("stock ACK credits: exact ten accepted sends, generic pending credit reservation, consumed/not duplicated, sender epoch retirement");
    }
}

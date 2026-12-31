package calcite.runtime;

import java.util.function.IntSupplier;

/** Cohort-wide entity ID source. Ordinary joins and residents take the same monotonic
 * counter. A regional spawn wave borrows it and returns the highest stride ID rather
 * than reserving a guessed range. Never wait for a storage callback while holding a loan. */
final class StockEntityIds implements IntSupplier {
    private int last;
    private Reservation pending;
    private boolean failed;
    @Override public synchronized int getAsInt(){
        while(pending!=null&&!failed){
            if(pending.owner==Thread.currentThread())throw new IllegalStateException("ordinary entity ID during regional reservation");
            try{wait();}catch(InterruptedException stop){Thread.currentThread().interrupt();throw new IllegalStateException("entity allocation interrupted",stop);}
        }
        if(failed)throw new IllegalStateException("entity allocation failed before regional return");
        return last=Math.incrementExact(last);
    }
    /** A single held trial reward may preview one exact next constructor
     * without borrowing or consuming the cohort counter. */
    synchronized java.util.OptionalInt previewNextStockTrial(){
        return failed||pending!=null||last==Integer.MAX_VALUE?java.util.OptionalInt.empty():java.util.OptionalInt.of(last+1);
    }
    synchronized Reservation reserve(){
        if(failed||pending!=null)throw new IllegalStateException("entity counter already reserved or failed");
        return pending=new Reservation(last);
    }
    final class Reservation implements AutoCloseable {
        private final Thread owner=Thread.currentThread();
        private final int initial;
        private boolean done;
        private Reservation(int initial){this.initial=initial;}
        int last(){return initial;}
        void commit(int highest){
            synchronized(StockEntityIds.this){
                check();if(highest<initial)throw new IllegalArgumentException("regional counter moved backwards");
                last=highest;done=true;pending=null;StockEntityIds.this.notifyAll();
            }
        }
        private void check(){if(done||pending!=this||Thread.currentThread()!=owner)throw new IllegalStateException("stale or foreign entity counter reservation");}
        @Override public void close(){
            synchronized(StockEntityIds.this){
                if(done)return;check();done=true;failed=true;pending=null;StockEntityIds.this.notifyAll();
            }
        }
    }
}

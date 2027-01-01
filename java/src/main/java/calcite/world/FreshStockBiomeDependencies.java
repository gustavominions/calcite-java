package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One ordinary ticket frontier's bounded, already admitted pure BIOMES
 * reservations. No mutable body or STARTS state is shared. Entries have
 * only outstanding admitted consumers, never a global position cache.
 */
public final class FreshStockBiomeDependencies {
    private static final int MAX_LEASES=16,MAX_BLOCKS=1024;
    private record Key(StockWorldGeneration source,ChunkPos block){}
    static final class Receipt {
        private final ClimateBiomeSource.StockLeaf before,after;
        private final List<List<RuntimePalette>> frozen;
        Receipt(ClimateBiomeSource.StockLeaf before,ClimateBiomeSource.StockLeaf after,List<List<RuntimePalette>> rows){
            if(!before.transitionTo(after))throw new IllegalArgumentException("foreign stock biome transition");
            this.before=before;this.after=after;frozen=copy(rows);
        }
        List<List<RuntimePalette>> replay(ClimateBiomeSource.Resolver resolver){
            var rows=copy(frozen);
            resolver.restoreStockLeaf(before,after);
            return rows;
        }
        private static List<List<RuntimePalette>> copy(List<List<RuntimePalette>> rows){
            return rows.stream().map(row->row.stream().map(RuntimePalette::copyExact).toList()).toList();
        }
    }
    private static final class Entry {
        final Key key;
        final Set<Lease> users=new HashSet<>();
        Attempt attempt;
        Entry(Key key){this.key=key;}
    }
    private static final class Attempt {
        final Lease producer;
        final ClimateBiomeSource.StockLeaf before;
        final CompletableFuture<Receipt> result=new CompletableFuture<>();
        boolean started;
        Attempt(Lease producer,ClimateBiomeSource.StockLeaf before){this.producer=producer;this.before=before;}
    }
    final class Lease {
        final AtomicBoolean permit;
        final Map<ChunkPos,Entry> remaining=new HashMap<>();
        final CompletableFuture<Void> closed=new CompletableFuture<>();
        boolean open=true;
        Lease(AtomicBoolean permit){this.permit=permit;}
        Claim next(ChunkPos block,ClimateBiomeSource.StockLeaf state){return claim(this,block,state);}
    }
    final class Claim {
        final Lease user;
        final Entry entry;
        final Attempt attempt;
        final boolean own;
        Claim(Lease user,Entry entry,Attempt attempt,boolean own){
            this.user=user;this.entry=entry;this.attempt=attempt;this.own=own;
        }
        boolean producer(){return own;}
        CompletableFuture<?> waiting(){
            if(own||attempt.result.isDone())return null;
            return CompletableFuture.anyOf(attempt.result,user.closed);
        }
        Receipt receipt(){return attempt.result.join();}
        boolean start(){return startClaim(this);}
        void made(Receipt receipt){
            if(!attempt.before.equals(receipt.before))throw new IllegalStateException("biome receipt history changed");
            complete(this,receipt,null);
        }
        void failed(Throwable error){complete(this,null,error);}
        void used(){consumed(this);}
    }
    public record Stats(int leases,int entries,int references,int inFlight,long producers,long reused,
                        long mismatched,long direct,long withdrawn,long canceledBeforeIssue,long faults){}
    private final Map<Key,Entry> entries=new HashMap<>();
    private final IdentityHashMap<AtomicBoolean,Lease> leases=new IdentityHashMap<>();
    private long producers,reused,mismatched,direct,withdrawn,canceledBeforeIssue,faults;

    synchronized Lease admit(StockWorldGeneration source,AtomicBoolean permit,List<ChunkPos> blocks){
        java.util.Objects.requireNonNull(source);
        if(!permit.get()||leases.size()>=MAX_LEASES||entries.size()+blocks.size()>MAX_BLOCKS)return null;
        if(leases.containsKey(permit)||blocks.isEmpty()||Set.copyOf(blocks).size()!=blocks.size())
            throw new IllegalStateException("duplicate fresh biome reservation");
        var lease=new Lease(permit);
        leases.put(permit,lease);
        for(var block:blocks){
            var key=new Key(source,block);
            var e=entries.computeIfAbsent(key,Entry::new);
            e.users.add(lease);lease.remaining.put(block,e);
        }
        return lease;
    }

    private synchronized Claim claim(Lease lease,ChunkPos block,ClimateBiomeSource.StockLeaf state){
        if(!lease.open||!lease.permit.get())return null;
        var e=lease.remaining.get(block);
        if(e==null)throw new IllegalStateException("biome block not in remaining admitted plan");
        if(e.attempt==null&&e.users.size()==1){
            // No currently overlapping consumer: original producer, no
            // captured payload, no cache entry for a late admission.
            direct++;remove(lease,e);return null;
        }
        if(e.attempt==null){
            var a=new Attempt(lease,state);e.attempt=a;return new Claim(lease,e,a,true);
        }
        if(!e.attempt.before.equals(state)){
            // Equal-distance climate ties remember their incoming leaf.
            // A different history must perform its exact local transition.
            mismatched++;direct++;remove(lease,e);return null;
        }
        if(e.attempt.producer==lease)throw new IllegalStateException("duplicate dependency producer");
        return new Claim(lease,e,e.attempt,false);
    }

    private synchronized boolean startClaim(Claim c){
        if(!c.own||c.attempt.started)throw new IllegalStateException("duplicate shared biome dispatch");
        if(!c.user.open||!c.user.permit.get()||entries.get(c.entry.key)!=c.entry||c.entry.attempt!=c.attempt)return false;
        c.attempt.started=true;producers++;
        return true;
    }
    private void complete(Claim c,Receipt receipt,Throwable error){
        boolean notify=false;
        synchronized(this){
            if(!c.own||!c.attempt.started)throw new IllegalStateException("unissued shared biome receipt");
            // An issued computation can finish solely for its healthy
            // remaining consumers even if its own admission withdrew.
            if(entries.get(c.entry.key)==c.entry&&c.entry.attempt==c.attempt){
                if(c.entry.users.contains(c.user))remove(c.user,c.entry);
                if(error!=null)faults++;
                notify=true;
            }
        }
        if(notify){
            if(error!=null)c.attempt.result.completeExceptionally(error);
            else c.attempt.result.complete(receipt);
        }
    }

    private synchronized void consumed(Claim c){
        if(c.own||!c.attempt.result.isDone())throw new IllegalStateException("invalid shared biome consumption");
        // Revocation can occur while this owner copies a ready receipt.
        // The ordinary worker fence will discard its mutable cohort.
        if(!c.user.open&&!c.user.permit.get())return;
        if(!c.entry.users.contains(c.user))throw new IllegalStateException("unowned shared biome consumption");
        reused++;remove(c.user,c.entry);
    }
    private void remove(Lease lease,Entry e){
        if(lease.remaining.remove(e.key.block)!=e||!e.users.remove(lease))
            throw new IllegalStateException("unbalanced biome dependency reference");
        if(e.users.isEmpty()&&!entries.remove(e.key,e))throw new IllegalStateException("foreign dependency entry");
    }

    /** Called on every completion/failure and immediately on permit withdrawal.
     * No consumer is left occupying a worker while its source is pending. */
    public void release(AtomicBoolean permit){
        Lease lease;
        var canceled=new ArrayList<Attempt>();
        synchronized(this){
            lease=leases.remove(permit);
            if(lease==null)return;
            lease.open=false;
            if(!permit.get())withdrawn++;
            for(var e:List.copyOf(lease.remaining.values())){
                var a=e.attempt;
                remove(lease,e);
                if(a==null)continue;
                if(e.users.isEmpty()||a.producer==lease&&!a.started){
                    if(a.producer==lease&&!a.started)canceledBeforeIssue++;
                    e.attempt=null;
                    canceled.add(a);
                }
            }
        }
        lease.closed.complete(null);
        for(var a:canceled)a.result.complete(null);
    }

    public synchronized Stats stats(){
        int refs=0,running=0;
        for(var e:entries.values()){
            refs+=e.users.size();
            if(e.attempt!=null&&e.attempt.started&&!e.attempt.result.isDone())running++;
        }
        return new Stats(leases.size(),entries.size(),refs,running,producers,reused,mismatched,direct,withdrawn,canceledBeforeIssue,faults);
    }
}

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

/** Existing ordinary frontier's immutable indexed stronghold searches.
 * Only admitted RING jobs share. No STARTS, terrain, pieces, or new demand. */
public final class FreshStockRingDependencies {
    private static final int MAX_LEASES=16,MAX_SEARCHES=512;
    record Request(int index,ChunkPos origin){
        Request{
            if(index<0||index>=128||origin==null)throw new IllegalArgumentException("invalid stock ring index");
        }
        boolean inside(ChunkPos at){return at!=null&&Math.abs((long)at.x()-origin.x())<=8&&Math.abs((long)at.z()-origin.z())<=8;}
    }
    private record Key(StockWorldGeneration source,Request request){}
    record Receipt(Request request,ClimateBiomeSource.StockLeaf before,ClimateBiomeSource.StockLeaf after,ChunkPos resolved){
        Receipt{
            if(!before.transitionTo(after)||!request.inside(resolved))throw new IllegalArgumentException("foreign ring transition");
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
        boolean started,finished;
        Attempt(Lease producer,ClimateBiomeSource.StockLeaf before){this.producer=producer;this.before=before;}
    }
    final class Lease {
        final AtomicBoolean permit;
        final Map<Request,Entry> remaining=new HashMap<>();
        final CompletableFuture<Void> closed=new CompletableFuture<>();
        boolean open=true;
        Lease(AtomicBoolean permit){this.permit=permit;}
        Claim next(Request request,ClimateBiomeSource.StockLeaf before){return claim(this,request,before);}
    }
    final class Claim {
        final Lease user;
        final Entry entry;
        final Attempt attempt;
        final boolean own;
        Claim(Lease user,Entry entry,Attempt attempt,boolean own){this.user=user;this.entry=entry;this.attempt=attempt;this.own=own;}
        boolean producer(){return own;}
        CompletableFuture<?> waiting(){
            if(own||attempt.result.isDone())return null;
            return CompletableFuture.anyOf(attempt.result,user.closed);
        }
        Receipt receipt(){return attempt.result.join();}
        boolean start(){return startClaim(this);}
        void made(Receipt receipt){
            if(!entry.key.request.equals(receipt.request)||!attempt.before.equals(receipt.before))
                throw new IllegalStateException("ring receipt identity/history changed");
            complete(this,receipt,null);
        }
        void failed(Throwable error){complete(this,null,java.util.Objects.requireNonNull(error));}
        void used(){consumed(this);}
    }
    public record Stats(int leases,int entries,int references,int inFlight,long producers,long reused,
                        long mismatched,long withdrawn,long canceledBeforeIssue,long faults){}
    private final Map<Key,Entry> entries=new HashMap<>();
    private final IdentityHashMap<AtomicBoolean,Lease> leases=new IdentityHashMap<>();
    private long producers,reused,mismatched,withdrawn,canceledBeforeIssue,faults;

    synchronized Lease admit(StockWorldGeneration source,AtomicBoolean permit,List<Request> requests){
        java.util.Objects.requireNonNull(source);
        if(!permit.get()||leases.size()>=MAX_LEASES||entries.size()+requests.size()>MAX_SEARCHES)return null;
        if(leases.containsKey(permit)||requests.isEmpty()||Set.copyOf(requests).size()!=requests.size())
            throw new IllegalStateException("duplicate fresh ring reservation");
        var lease=new Lease(permit);leases.put(permit,lease);
        for(var request:requests){
            var e=entries.computeIfAbsent(new Key(source,request),Entry::new);
            e.users.add(lease);lease.remaining.put(request,e);
        }
        return lease;
    }

    private synchronized Claim claim(Lease lease,Request request,ClimateBiomeSource.StockLeaf before){
        if(!lease.open||!lease.permit.get())return null;
        var e=lease.remaining.get(request);
        if(e==null)throw new IllegalStateException("ring search not in admitted plan");
        if(e.attempt==null){
            // Even a sole in-flight search can acquire another already
            // admitted consumer. No result remains after its last lease.
            var a=new Attempt(lease,before);e.attempt=a;return new Claim(lease,e,a,true);
        }
        if(!e.attempt.before.equals(before)){
            // Equal-distance climate ties remember the incoming leaf.
            mismatched++;remove(lease,e);return null;
        }
        if(e.attempt.producer==lease)throw new IllegalStateException("duplicate ring producer");
        return new Claim(lease,e,e.attempt,false);
    }

    private synchronized boolean startClaim(Claim c){
        if(!c.own||c.attempt.started)throw new IllegalStateException("duplicate shared ring dispatch");
        if(!c.user.open||!c.user.permit.get()||entries.get(c.entry.key)!=c.entry||c.entry.attempt!=c.attempt)return false;
        c.attempt.started=true;producers++;return true;
    }
    private void complete(Claim c,Receipt receipt,Throwable error){
        boolean notify=false;
        synchronized(this){
            if(!c.own||!c.attempt.started||c.attempt.finished)throw new IllegalStateException("unissued or duplicate ring receipt");
            c.attempt.finished=true;
            if(entries.get(c.entry.key)==c.entry&&c.entry.attempt==c.attempt){
                // Issued pure work may finish for remaining consumers
                // after its original mutable permit is withdrawn.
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
        if(c.own||!c.attempt.result.isDone())throw new IllegalStateException("invalid shared ring consumption");
        if(!c.user.open&&!c.user.permit.get())return;
        if(!c.entry.users.contains(c.user))throw new IllegalStateException("unowned shared ring consumption");
        reused++;remove(c.user,c.entry);
    }
    private void remove(Lease lease,Entry e){
        if(lease.remaining.remove(e.key.request)!=e||!e.users.remove(lease))
            throw new IllegalStateException("unbalanced ring dependency reference");
        if(e.users.isEmpty()&&!entries.remove(e.key,e))throw new IllegalStateException("foreign ring entry");
    }

    public void release(AtomicBoolean permit){
        Lease lease;
        var canceled=new ArrayList<Attempt>();
        synchronized(this){
            lease=leases.remove(permit);
            if(lease==null)return;
            lease.open=false;if(!permit.get())withdrawn++;
            for(var e:List.copyOf(lease.remaining.values())){
                var a=e.attempt;remove(lease,e);
                if(a==null)continue;
                if(e.users.isEmpty()||a.producer==lease&&!a.started){
                    if(a.producer==lease&&!a.started)canceledBeforeIssue++;
                    e.attempt=null;canceled.add(a);
                }
            }
        }
        lease.closed.complete(null);
        for(var a:canceled)a.result.complete(null);
    }
    public synchronized Stats stats(){
        int refs=0,running=0;
        for(var e:entries.values()){
            refs+=e.users.size();if(e.attempt!=null&&e.attempt.started&&!e.attempt.finished)running++;
        }
        return new Stats(leases.size(),entries.size(),refs,running,producers,reused,mismatched,withdrawn,canceledBeforeIssue,faults);
    }
}

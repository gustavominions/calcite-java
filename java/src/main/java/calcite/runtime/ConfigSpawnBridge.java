package calcite.runtime;

import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PlayJoinBootstrap.Bootstrap;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bounded bridge from authenticated connection threads to the authoritative world coordinator.
 * Configuration preparation yields before the client can acknowledge FinishConfiguration; only
 * then does the coordinator allocate an entity ID and assemble the bootstrap. It does not add
 * players to a level, send packets or enable login on the public WireServer.
 */
public final class ConfigSpawnBridge implements LoginConfigurationSession.SpawnPreparation, AutoCloseable {
    public interface Host {
        /** Begin with real world and save access on the world coordinator. */
        PlayerPlacement begin(Result authenticated) throws IOException;
        /** Recheck current admission state after the client acknowledges, before allocating an ID. */
        void recheckAdmission(Result finalClientOptions) throws IOException;
        int nextEntityId();
        default void beforePlacementPoll(Result initial)throws IOException{}
        default void afterPlacementPoll(Result initial,PlayerPlacement.State state)throws IOException{}
        /** Build detached packet data, without activating a player. */
        Bootstrap bootstrap(Result finalClientOptions, PlayerPlacement.Join joined) throws IOException;
    }

    private final Host host;
    private final int capacity;
    private final long timeoutNanos;
    private final Object lock=new Object();
    private final LinkedHashMap<UUID,Request> waiting=new LinkedHashMap<>();
    private final AtomicReference<Thread> owner=new AtomicReference<>();
    private boolean closed;

    public ConfigSpawnBridge(Host host, int capacity, Duration timeout) {
        this.host=Objects.requireNonNull(host);
        if(capacity<1||capacity>4096)throw new IllegalArgumentException("join capacity out of range");
        if(timeout.isNegative()||timeout.isZero()||timeout.compareTo(Duration.ofMinutes(10))>0)
            throw new IllegalArgumentException("spawn wait must be positive and at most ten minutes");
        this.capacity=capacity;timeoutNanos=timeout.toNanos();
    }

    private final class Request implements LoginConfigurationSession.PreparedSpawn {
        final Result initial;
        final UUID id;
        final CompletableFuture<Void> ready=new CompletableFuture<>();
        final CompletableFuture<Bootstrap> result=new CompletableFuture<>();
        final AtomicReference<Result> ack=new AtomicReference<>();
        volatile boolean cancelled;
        PlayerPlacement placement;  // owner thread only
        Request(Result initial){this.initial=initial;this.id=initial.profile().id();}
        @Override public Bootstrap admit(Result latest)throws IOException{
            requireConnectionThread();
            if(cancelled||!ready.isDone()||ready.isCompletedExceptionally()||!initial.profile().equals(latest.profile()))
                throw new IOException("configuration admission does not match the prepared player");
            if(!ack.compareAndSet(null,latest))throw new IOException("configuration admission already acknowledged");
            try{return await(result,"spawn admission");}
            catch(IOException error){abort(error);throw error;}
        }
        @Override public void close(){abort(new IOException("configuration connection closed"));}
        void abort(IOException reason){
            cancelled=true;ready.completeExceptionally(reason);result.completeExceptionally(reason);
        }
    }

    @Override public boolean prepareOffThread(){return true;}

    /** Wait for real readiness without running world work on this thread. */
    @Override public LoginConfigurationSession.PreparedSpawn prepare(Result auth)throws IOException{
        requireConnectionThread();
        var request=new Request(Objects.requireNonNull(auth));
        synchronized(lock){
            if(closed)throw new IOException("spawn coordinator closed");
            if(waiting.containsKey(request.id))throw new IOException("player already has a prepared login");
            if(waiting.size()>=capacity)throw new IOException("too many pending world joins");
            waiting.put(request.id,request);
        }
        try{await(request.ready,"waiting for spawn area");return request;}
        catch(IOException error){request.abort(error);throw error;}
    }

    private <T> T await(CompletableFuture<T> future,String action)throws IOException{
        try{return future.get(timeoutNanos,TimeUnit.NANOSECONDS);}
        catch(InterruptedException e){
            Thread.currentThread().interrupt();
            var failure=new InterruptedIOException(action);failure.initCause(e);throw failure;
        }catch(TimeoutException e){
            var failure=new SocketTimeoutException(action+" timed out");failure.initCause(e);throw failure;
        }catch(ExecutionException e){
            if(e.getCause() instanceof IOException io)throw io;
            throw new IOException(action+" failed",e.getCause());
        }
    }

    private void requireConnectionThread(){
        if(Thread.currentThread()==owner.get())throw new IllegalStateException("world coordinator cannot wait for itself");
    }
    private void bind(){
        Thread here=Thread.currentThread();
        if(!owner.compareAndSet(null,here)&&owner.get()!=here)
            throw new IllegalStateException("spawn coordinator thread changed");
    }
    public int pending(){synchronized(lock){return waiting.size();}}

    /**
     * Call during the authoritative tick's configuration phase. Each request advances at most
     * once in acceptance order. A READY request refreshes its spawn ticket until the ack arrives.
     */
    public void tick(){tick(System.nanoTime()/1_000_000L);}
    public void tick(long ownerMillis){
        bind();
        List<Request> entries;
        synchronized(lock){entries=List.copyOf(waiting.values());}
        for(var request:entries){
            if(request.cancelled){dispose(request);continue;}
            try{
                if(request.placement==null)request.placement=Objects.requireNonNull(host.begin(request.initial));
                if(request.cancelled){dispose(request);continue;}
                if(request.placement.state()==PlayerPlacement.State.COMMITTED)continue;
                host.beforePlacementPoll(request.initial);
                var state=request.placement.tick();
                host.afterPlacementPoll(request.initial,state);
                if(state!=PlayerPlacement.State.READY)continue;
                request.ready.complete(null);  // releases ClientboundFinishConfiguration on wire thread
                Result ack=request.ack.get();
                if(ack!=null&&!request.cancelled){
                    host.recheckAdmission(ack); // no entity ID or Play packets until this passes
                    if(request.cancelled){dispose(request);continue;}
                    var joined=request.placement.commit(host::nextEntityId,OptionalInt.empty(),ownerMillis);
                    if(!joined.player().equals(ack.profile().id()))throw new IOException("prepared spawn identity mismatch");
                    var bootstrap=Objects.requireNonNull(host.bootstrap(ack,joined));
                    var login=bootstrap.prefix().login();
                    var pos=bootstrap.position();var where=joined.position();var rotation=joined.rotation();
                    if(login.entityId()!=joined.entityId()||!login.onlineMode()||!login.spawn().dimension().equals(joined.dimension())
                            ||pos.x()!=where.x()||pos.y()!=where.y()||pos.z()!=where.z()
                            ||pos.yaw()!=rotation.yaw()||pos.pitch()!=rotation.pitch()||pos.relativeFlags()!=0)
                        throw new IOException("bootstrap does not match authoritative spawn");
                    request.result.complete(bootstrap);
                }
            }catch(IOException|RuntimeException error){
                request.abort(error instanceof IOException io ? io : new IOException("world spawn task failed",error));
                dispose(request);
            }
        }
    }

    private void dispose(Request request){
        if(request.placement!=null&&request.placement.state()!=PlayerPlacement.State.COMMITTED
                &&request.placement.state()!=PlayerPlacement.State.CANCELLED)request.placement.cancel();
        synchronized(lock){waiting.remove(request.id,request);}
    }

    /** Stops intake, unblocks wire waiters. The owner should tick once more to drain cancellations. */
    @Override public void close(){
        synchronized(lock){
            closed=true;
            for(var r:waiting.values())r.abort(new IOException("spawn coordinator closed"));
        }
    }
    /** Use as the last operation of the owner's shutdown hook/loop, before unloading the world. */
    public void shutdownOnCoordinator(){bind();close();tick();}
}

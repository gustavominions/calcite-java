package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** Two explicitly supplied local pose peers. One owner and one world lease, no listener or shared tracking. */
public final class PreparedLocalCohort {
    private PreparedLocalCohort() {}

    public record Peer(Result admitted,LongSupplier spawnRandom,Function<SavedWorldStart,PreparedWorldPlay.JoinPackets> presentation,
                       PreparedWorldPlay.LocalPeer channel) {
        public Peer {
            Objects.requireNonNull(admitted);
            Objects.requireNonNull(spawnRandom);
            Objects.requireNonNull(presentation);
            Objects.requireNonNull(channel);
        }
    }

    public record Player(UUID id,Optional<AuthoritativeMovement.Snapshot> pose,boolean retired) {}
    public record Exit(UUID id,boolean saved,Optional<String> failure) {}
    public record Completion(long completedTicks,List<Exit> exits) {
        public Completion { exits=List.copyOf(exits); }
    }

    @FunctionalInterface public interface AfterTick {
        /** The list follows local acceptance order. False requests stop at this turn's boundary. */
        boolean continuePlaying(long tick,List<Player> players)throws IOException;
    }

    private static final class Slot {
        final Peer peer;
        final PreparedWorldPlay owner;
        Future<?> transport,write;
        boolean joined,closed,drained,saved;
        IOException failure;

        Slot(Peer peer,PreparedWorldPlay owner){this.peer=peer;this.owner=owner;}
        UUID id(){return peer.admitted().profile().id();}

        void close(){
            if(closed)return;
            closed=true;
            try { owner.close(); }
            catch(RuntimeException error){fail(error);}
        }

        void fail(Throwable error){
            var io=error instanceof IOException known?known:new IOException("prepared local peer failed",error);
            if(failure==null)failure=io;
            else if(failure!=io)failure.addSuppressed(io);
        }

        void drain(long nanos)throws InterruptedException{
            if(drained)return;
            drained=true;
            try { transport.get(Math.max(0,nanos),TimeUnit.NANOSECONDS); }
            catch(ExecutionException error){fail(error.getCause());}
            catch(TimeoutException timeout){fail(new IOException("prepared local peer writer did not drain",timeout));transport.cancel(true);}
        }

        void queueWrite(ExecutorService storage){
            if(!drained||failure!=null||write!=null||!owner.hasLocalPoseToSave())return;
            write=storage.submit(()->{ owner.flush(); return null; });
        }
    }

    public static Completion run(Path path,List<Peer> accepted,int tickBudget,AfterTick step)throws IOException,InterruptedException {
        var peers=List.copyOf(accepted);
        Objects.requireNonNull(step);
        if(peers.size()!=2||peers.getFirst().admitted().profile().id().equals(peers.getLast().admitted().profile().id())||
                peers.getFirst().channel()==peers.getLast().channel()||tickBudget<1)
            throw new IllegalArgumentException("local cohort requires two distinct peers and a positive tick budget");
        try (var lease=SavedWorldStart.openWithPlayerPoseContinuity(path);
             var storage=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-cohort-storage").factory());
             var transport=Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("calcite-cohort-peer-",0).factory())) {
            var slots=prepare(lease,storage,peers);
            for(var slot:slots)slot.transport=transport.submit(()->{slot.owner.runLocal(slot.peer.channel());return null;});
            try {
                return runAccepted(slots,storage,tickBudget,step);
            } finally {
                for(var slot:slots)if(!slot.transport.isDone())slot.transport.cancel(true);
            }
        }
    }

    private static List<Slot> prepare(SavedWorldStart lease,ExecutorService storage,List<Peer> peers)
            throws IOException,InterruptedException {
        var task=storage.submit(()->{
            var slots=new ArrayList<Slot>(2);
            int[] nextEntity={0}; // Used only by this cohort's single authoritative tick.
            try {
                for(var peer:peers)slots.add(new Slot(peer,PreparedWorldPlay.prepare(lease,peer.admitted(),peer.spawnRandom(),
                        ()->++nextEntity[0],peer.presentation().apply(lease))));
                slots.getFirst().owner.requireIndependentLocalPair(slots.getLast().owner);
                return List.copyOf(slots);
            } catch(IOException|RuntimeException failure){
                for(var slot:slots)slot.close();
                throw failure;
            }
        });
        try { return task.get(10,TimeUnit.SECONDS); }
        catch(TimeoutException expired){task.cancel(true);throw new IOException("prepared local cohort timed out",expired);}
        catch(ExecutionException error){
            if(error.getCause() instanceof IOException io)throw io;
            throw new IOException("prepared local cohort could not open",error.getCause());
        }
    }

    private static Completion runAccepted(List<Slot> slots,ExecutorService storage,int budget,AfterTick step)
            throws IOException,InterruptedException {
        var joined=new ArrayList<Slot>(2); // Native shutdown walks join order, not acceptance order.
        var failure=new AtomicReference<Throwable>();
        var loop=new AtomicReference<TickLoop>();
        try (var ticks=new TickLoop(new TickRate(),now->{
            var live=loop.get();
            long number=live.completedTicks()+1;
            var frame=new ArrayList<Player>(slots.size());
            try {
                for(var slot:slots){
                    if(!slot.closed){
                        if(slot.transport.isDone()){
                            slot.close();
                            slot.drain(0);
                            slot.queueWrite(storage); // An ordinary departure need not wait for the other player.
                        }else{
                            slot.owner.tick(TimeUnit.NANOSECONDS.toMillis(now));
                            if(!slot.joined&&slot.owner.snapshot().isPresent()){
                                slot.joined=true;
                                joined.add(slot);
                            }
                        }
                    }
                    frame.add(new Player(slot.id(),slot.closed?Optional.empty():slot.owner.snapshot(),slot.closed));
                }
                if(slots.stream().allMatch(slot->slot.closed)||!step.continuePlaying(number,List.copyOf(frame)))
                    live.requestStop();
                else if(number>=budget)throw new IOException("prepared local cohort exhausted its tick budget");
                return true;
            }catch(IOException|RuntimeException|InterruptedException error){
                if(error instanceof InterruptedException)Thread.currentThread().interrupt();
                failure.set(error);
                live.requestStop();
                return false;
            }
        },ignored->{},()->{
            for(var slot:joined)slot.close();
            for(var slot:slots)slot.close();
        })){
            loop.set(ticks);
            ticks.start();
            ticks.awaitStopped();
            if(ticks.failure().isPresent())throw new IOException("prepared local cohort owner could not stop",ticks.failure().orElseThrow());
            if(failure.get()!=null)throw new IOException("prepared local cohort owner failed",failure.get());

            // Stop every owner before waiting. One shared deadline fences all still-draining peers.
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            for(var slot:joined)slot.drain(deadline-System.nanoTime());
            for(var slot:slots)slot.drain(deadline-System.nanoTime());
            for(var slot:joined)slot.queueWrite(storage);
            for(var slot:slots){
                if(slot.write==null)continue;
                try { PreparedLocalService.awaitStorageWrite(slot.write);slot.saved=true; }
                catch(IOException error){slot.fail(error);}
            }
            return new Completion(ticks.completedTicks(),slots.stream().map(slot->new Exit(slot.id(),slot.saved,
                    Optional.ofNullable(slot.failure).map(IOException::getMessage))).toList());
        }
    }
}

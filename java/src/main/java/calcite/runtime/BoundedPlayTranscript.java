package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One explicit post-bootstrap Play transcript. Run only after authenticated join packet delivery,
 * never as the default listener. Socket I/O and authoritatively owned world state are separate.
 */
public final class BoundedPlayTranscript {
    private record Output(List<byte[]> bodies,long bytes) {}
    private static final class TickOutput {
        final List<byte[]> bodies=new ArrayList<>();
        private long bytes;
        void add(byte[] packet){
            bytes+=packet.length;
            if(bytes>EGRESS_BYTE_LIMIT)throw new IllegalStateException("Play transcript tick egress limit exceeded");
            bodies.add(packet);
        }
    }
    private static final int EGRESS_BYTE_LIMIT=32<<20, PACKET_LIMIT=16<<10, CHUNK_ACK=id("chunk_batch_received"), KEEP_ALIVE=id("keep_alive");
    private static final MinecraftProtocol.State PLAY=MinecraftProtocol.State.PLAY;
    private static int id(String name){return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,name);}

    public interface PacketChannel {
        byte[] receive() throws IOException; // null = a clean frame-boundary EOF
        void send(byte[] body) throws IOException;
        /** Must unblock receive, without closing the writer unless the transport itself failed. */
        void stopReading() throws IOException;
    }
    @FunctionalInterface public interface Host {
        /** Consume committed login data for exactly this authenticated result. Owner thread only. */
        Session open(Result authenticated)throws IOException;
        /** Owner only, exactly once for a successfully installed session; not a socket callback. */
        default void closed(Result authenticated, CloseInfo info)throws IOException {}
    }
    public enum CloseReason { PEER_EOF, REJECTED_PACKET, TRANSPORT_FAILURE, OWNER_FAILURE, OWNER_SHUTDOWN }
    public record CloseInfo(CloseReason reason, AuthoritativeMovement.Snapshot snapshot,
                            Optional<IOException> failure) {
        public CloseInfo { Objects.requireNonNull(reason); Objects.requireNonNull(snapshot); Objects.requireNonNull(failure); }
    }
    @FunctionalInterface public interface OwnerObservation {
        void accepted(Result authenticated,PlayMotionBinding.Reply reply);
    }

    public static final class Session implements AutoCloseable {
        private final PlayMotionBinding motion;
        private final PlayerChunkView view;
        private final SavedChunkViewSource saved;
        private final int radius,readBudget;
        private final AuthoritativeMovement.Snapshot initial;
        private final OwnerObservation observed;
        private final PlayInventoryIngress inventory;
        private final PlayHeldIngress held;

        /** Actual admitted snapshot and matching motion controller, not packet defaults. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed){
            this(motion,view,saved,radius,readBudget,initial,observed,null);
        }
        /** Optional owner-bound container-zero route; the original transcript remains unchanged without it. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,null);
        }
        /** Optional independent owner-bound inventory and held input, absent in old transcripts. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held){
            this.motion=Objects.requireNonNull(motion);this.view=Objects.requireNonNull(view);
            this.saved=Objects.requireNonNull(saved);this.initial=Objects.requireNonNull(initial);
            this.observed=Objects.requireNonNull(observed);
            if(radius<1||radius>PlayerChunkView.VANILLA_MAX_VIEW||readBudget<1||readBudget>64)
                throw new IllegalArgumentException("invalid Play transcript view limits");
            this.radius=radius;this.readBudget=readBudget;
            if(inventory!=null)inventory.attach();
            if(held!=null)held.attach();
            this.inventory=inventory;this.held=held;
        }
        @Override public void close(){saved.close();}
    }

    private final Host host;
    private final int inboundCount,outboundGroups;
    private final long drainNanos;
    private final AtomicReference<Thread> owner=new AtomicReference<>();
    private final AtomicReference<Exchange> lease=new AtomicReference<>();
    private volatile boolean stopped;

    /** An opaque sink for transient swings for one live connection, not for a profile or future lease. */
    public static final class SwingViewer {
        private final WeakReference<Exchange> lease;
        private final Thread owner;
        private SwingViewer(Exchange exchange,Thread owner){this.lease=new WeakReference<>(exchange);this.owner=owner;}
        void offer(byte[] body){
            if(Thread.currentThread()!=owner)return;
            var exchange=lease.get();
            if(exchange==null||!exchange.canTrack())return;
            // A saturated remote viewer does not disconnect or block the sender. Only this animation can be dropped.
            try{exchange.emit(List.of(body));}catch(IOException saturated){/* transient output only */}
        }
    }
    private static final class Exchange {
        final Result authenticated;
        final PacketChannel channel;
        final BlockingQueue<byte[]> inbound;
        final BlockingQueue<Output> outbound;
        final AtomicLong outboundBytes=new AtomicLong();
        final CountDownLatch done=new CountDownLatch(1);
        final AtomicReference<IOException> reported=new AtomicReference<>();
        volatile boolean eof,finished,transportLeft;
        Session session;    // owner only
        AuthoritativeMovement.Snapshot latest;
        ConnectionKeepAlive liveness;
        SwingViewer viewer;
        boolean closing;
        boolean canTrack(){return !eof&&!closing&&!finished&&reported.get()==null;}
        Exchange(Result auth,PacketChannel channel,int in,int out){
            authenticated=auth;this.channel=channel;inbound=new ArrayBlockingQueue<>(in);outbound=new ArrayBlockingQueue<>(out);
        }
        void stopInput(IOException e){
            if(e!=null)reported.compareAndSet(null,e);
            eof=true;
            try{channel.stopReading();}catch(IOException close){reported.compareAndSet(null,close);}
        }
        void emit(List<byte[]> bodies)throws IOException{
            if(bodies.isEmpty())return;
            long bytes=0;for(byte[] p:bodies)bytes+=p.length;
            if(outboundBytes.addAndGet(bytes)>EGRESS_BYTE_LIMIT||!outbound.offer(new Output(List.copyOf(bodies),bytes))){
                outboundBytes.addAndGet(-bytes);
                throw new IOException("Play transcript egress limit exceeded");
            }
        }
    }

    public BoundedPlayTranscript(Host host,int inboundCount,int outboundGroups,Duration drainTimeout){
        this.host=Objects.requireNonNull(host);
        if(inboundCount<1||inboundCount>128||outboundGroups<1||outboundGroups>32
                ||drainTimeout.isNegative()||drainTimeout.isZero()||drainTimeout.compareTo(Duration.ofSeconds(30))>0)
            throw new IllegalArgumentException("invalid bounded transcript limits");
        this.inboundCount=inboundCount;this.outboundGroups=outboundGroups;drainNanos=drainTimeout.toNanos();
    }
    public boolean connected(){return lease.get()!=null;}

    /** Only the current owner may resolve an expressly chosen tracking recipient. */
    public Optional<SwingViewer> swingViewer(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("Play swing viewer is owner only");
        var e=lease.get();
        return e!=null&&e.canTrack()?Optional.ofNullable(e.viewer):Optional.empty();
    }

    /** Network-reader thread entry point, with an independent bounded writer. */
    public void run(Result authenticated,PacketChannel channel)throws IOException {
        if(Thread.currentThread()==owner.get())throw new IllegalStateException("world owner cannot run socket I/O");
        var e=new Exchange(Objects.requireNonNull(authenticated),Objects.requireNonNull(channel),inboundCount,outboundGroups);
        if(stopped||!lease.compareAndSet(null,e))throw new IOException("Play transcript already stopped or occupied");
        if(stopped){lease.compareAndSet(e,null);throw new IOException("Play transcript stopped");}
        Thread writer=Thread.ofVirtual().name("calcite-play-transcript-writer").start(()->send(e));
        try{
            try{
                while(!e.eof){
                    byte[] p=channel.receive();
                    if(p==null)break;
                    if(p.length==0||p.length>PACKET_LIMIT||!e.inbound.offer(p.clone()))
                        throw new ProtocolException("Play transcript ingress limit exceeded");
                }
            }catch(IOException io){
                if(!e.eof)e.reported.compareAndSet(null,io);
            }finally{e.eof=true;}
            if(!e.done.await(drainNanos,TimeUnit.NANOSECONDS))throw new IOException("world owner did not drain Play transcript");
            if(!writer.join(Duration.ofNanos(drainNanos)))throw new IOException("Play transcript writer did not drain");
            if(e.reported.get()!=null)throw e.reported.get();
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            var io=new InterruptedIOException("Play transcript connection interrupted");io.initCause(interrupted);throw io;
        }finally{
            // Leave an undrained owner exchange visible until the owner can dispose its state.
            e.transportLeft=true;
            if(e.finished)lease.compareAndSet(e,null);
            else e.stopInput(new IOException("Play transcript abandoned before owner drain"));
            if(writer.isAlive())writer.interrupt();
        }
    }
    private void send(Exchange e){
        try{
            while(!e.finished||!e.outbound.isEmpty()){
                var group=e.outbound.poll(20,TimeUnit.MILLISECONDS);
                if(group!=null)try{for(byte[] p:group.bodies)e.channel.send(p);}
                finally{e.outboundBytes.addAndGet(-group.bytes);}
            }
        }catch(IOException io){e.stopInput(io);}
        catch(InterruptedException stop){Thread.currentThread().interrupt();}
    }

    private void bindOwner(){
        Thread t=Thread.currentThread();if(!owner.compareAndSet(null,t)&&owner.get()!=t)
            throw new IllegalStateException("Play transcript owner thread changed");
    }
    /** One authoritative tick; time is recorded monotonic milliseconds. */
    public void tick(long now){
        bindOwner();var e=lease.get();if(e==null||e.finished)return;
        if(e.reported.get()!=null){
            finish(e,e.reported.get() instanceof ProtocolException?CloseReason.REJECTED_PACKET:CloseReason.TRANSPORT_FAILURE);
            return;
        }
        try{
            if(e.session==null){
                if(e.eof&&e.inbound.isEmpty()){finish(e,CloseReason.PEER_EOF);return;}
                e.session=Objects.requireNonNull(host.open(e.authenticated));
                e.latest=e.session.initial;
                e.viewer=new SwingViewer(e,Thread.currentThread());
                e.liveness=new ConnectionKeepAlive(now);
                // The pre-chunk tail already emitted the initial center field.
                e.session.view.track(new PlayerChunkView.View(chunk(e.session.initial),e.session.radius),e.session.initial.profile().body().alive());
            }
            var s=e.session;var outputs=new TickOutput();s.motion.beginOwnerTick();
            // Do not process any packet concurrently with the mutable gameplay or chunk view.
            for(int i=0;i<inboundCount;i++){
                byte[] packet=e.inbound.poll();if(packet==null)break;
                int id=new PacketReader(packet).varInt();
                if(id==CHUNK_ACK)s.view.batchReceived(packet);
                else if(id==KEEP_ALIVE){
                    var d=PacketRegistry.Direction.SERVERBOUND;
                    if(!e.liveness.answer(ConnectionKeepAlive.challenge(PLAY,d,packet),now))throw new ProtocolException(ConnectionKeepAlive.TIMEOUT_TRANSLATION);
                }else if(PlayMotionBinding.supports(id))apply(e,s.motion.receive(packet),outputs);
                else if(s.inventory!=null&&PlayInventoryIngress.supports(id))s.inventory.receive(id,packet,outputs::add);
                else if(s.held!=null&&PlayHeldIngress.supports(id))s.held.receive(packet,outputs::add,e.viewer);
                else throw new ProtocolException("unsupported Play transcript packet "+id);
            }
            if(s.held!=null)s.held.tick();
            var end=s.motion.endOwnerTick(true);apply(e,end,outputs);
            if(s.inventory!=null)s.inventory.broadcast(outputs::add);
            if(e.eof&&e.inbound.isEmpty()){e.emit(outputs.bodies);finish(e,CloseReason.PEER_EOF);return;}
            // View center changes precede subsequent chunk batches, not gameplay correction packets.
            e.emit(outputs.bodies);moveView(e,end.snapshot());s.saved.pump(s.view,s.readBudget);
            var center=chunk(end.snapshot());
            for(var batch:s.view.next(center,false))e.emit(batch.packets());
            var alive=e.liveness.tick(now);
            if(alive.kind()==ConnectionKeepAlive.Kind.TIMEOUT)throw new ProtocolException(ConnectionKeepAlive.TIMEOUT_TRANSLATION);
            if(alive.kind()==ConnectionKeepAlive.Kind.CHALLENGE)e.emit(List.of(ConnectionKeepAlive.packet(PLAY,PacketRegistry.Direction.CLIENTBOUND,alive.challenge())));
        }catch(IOException|RuntimeException failed){
            e.stopInput(failed instanceof IOException io?io:new IOException("owner could not process Play",failed));
            finish(e,failed instanceof ProtocolException?CloseReason.REJECTED_PACKET:CloseReason.OWNER_FAILURE);
        }
    }
    private static void apply(Exchange e,PlayMotionBinding.Reply reply,TickOutput outputs)throws IOException{
        e.latest=reply.snapshot();
        e.session.observed.accepted(e.authenticated,reply);
        if(reply.disconnectKey()!=null)throw new ProtocolException(reply.disconnectKey());
        byte[] correction=reply.correctionPacket();if(correction!=null)outputs.add(correction);
    }
    private static ChunkPos chunk(AuthoritativeMovement.Snapshot pos){return ChunkPos.containing(pos.position().x(),pos.position().z());}
    private static void moveView(Exchange e,AuthoritativeMovement.Snapshot snapshot)throws IOException{
        e.emit(e.session.view.track(new PlayerChunkView.View(chunk(snapshot),e.session.radius),snapshot.profile().body().alive()).packets());
    }
    private void finish(Exchange e, CloseReason reason){
        if(e.finished||e.closing)return;
        e.closing=true;
        try{
            if(e.session!=null){
                try{e.session.close();}
                catch(RuntimeException failure){e.reported.compareAndSet(null,new IOException("Play resource close failed",failure));}
                try{host.closed(e.authenticated,new CloseInfo(reason,e.latest,Optional.ofNullable(e.reported.get())));}
                catch(IOException | RuntimeException failure){
                    e.reported.compareAndSet(null,failure instanceof IOException io?io:new IOException("Play owner close callback failed",failure));
                }
            }
        }finally{e.finished=true;e.done.countDown();if(e.transportLeft)lease.compareAndSet(e,null);}
    }
    /** Stop admitting connections and drain/cancel disk, view and owner state on the owner thread. */
    public void shutdownOnCoordinator(){
        bindOwner();stopped=true;
        var e=lease.get();if(e==null||e.finished)return;
        e.stopInput(null);finish(e,CloseReason.OWNER_SHUTDOWN);
    }
}

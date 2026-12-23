package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class StockBlockDeltaViewTest {
    private record Native(byte[] raw,byte[] plain,byte[] fallback) {}
    private static List<Native> nativeRows() throws IOException {
        try(var in=StockBlockDeltaViewTest.class.getResourceAsStream("stock-block-deltas-26.4.1.tsv")) {
            var rows=new ArrayList<Native>();
            for(var row:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(row.startsWith("#"))continue;
                var v=row.split("\t");var hex=HexFormat.of();rows.add(new Native(hex.parseHex(v[1]),hex.parseHex(v[2]),hex.parseHex(v[3])));
            }
            return rows;
        }
    }
    private static byte[] nativeFull(String key) throws IOException {
        try(var in=StockBlockDeltaViewTest.class.getResourceAsStream("/calcite/world/stock-chunk-block-view-26.4.1.tsv")) {
            for(var row:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(!row.startsWith(key+"\t"))continue;
                var bytes=Base64.getDecoder().decode(row.split("\t")[1]);
                try(var gz=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes))) { return gz.readAllBytes(); }
            }
        }
        throw new AssertionError("no FULL vector");
    }
    private static final class Peer implements AutoCloseable {
        final BlockingQueue<byte[]> sent=new LinkedBlockingQueue<>();
        final CountDownLatch stop=new CountDownLatch(1),ready=new CountDownLatch(1);
        final Result auth;
        final ArrayList<byte[]> observations=new ArrayList<>();
        final BoundedPlayTranscript service;
        final Thread runner;
        private volatile Throwable error;

        Peer(Path folder,StockChunkBlockView view)throws IOException,InterruptedException {
            this(SavedChunkViewSource.forStockClient(folder,new SavedChunkFeed.Dimension(0,1,false),view));
        }
        Peer(SavedChunkViewSource.Reader reader)throws IOException,InterruptedException {
            this(reader,new Result(new LoginPackets.Profile(UUID.randomUUID(),"LocalTest",List.of()),
                ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true),null);
        }
        Peer(SavedChunkViewSource.Reader reader,Result auth,LoginConfigurationSession.ActivePlayChannel transport)throws IOException,InterruptedException {
            this.auth=auth;
            service=new BoundedPlayTranscript(verified->{
                var source=new SavedChunkViewSource(reader,1);
                var chunks=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                var world=new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                    public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot state,Aabb area,MovementCollisionWorld.Query query){return List.of();}
                    public boolean isAir(AuthoritativeMovement.Snapshot state,calcite.game.BlockPos at){return true;}
                });
                var motion=new AuthoritativeMovement(world,new Vec3(0,4,0),new AuthoritativeMovement.Angles(0,0));
                return new BoundedPlayTranscript.Session(new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                        chunks,source,1,1,motion.snapshot(),(s,r)->{});
            },4,8,Duration.ofSeconds(2));
            service.observeOwnerOutput(p->observations.add(p.clone()));
            runner=Thread.ofVirtual().start(()->{
                try {service.run(auth,new BoundedPlayTranscript.PacketChannel() {
                    public byte[] receive() throws IOException {
                        ready.countDown();
                        try { stop.await(); } catch(InterruptedException interrupted){throw new IOException(interrupted);}
                        return null;
                    }
                    public void send(byte[] body)throws IOException {if(transport!=null)transport.send(body);sent.add(body.clone());}
                    public void sendShared(SharedPlayPackets bodies)throws IOException {
                        if(transport!=null)transport.sendShared(bodies);
                        for(byte[] body:bodies)sent.add(body);
                    }
                    public void stopReading() { stop.countDown(); }
                });} catch(Throwable ex) { error=ex; }
            });
            check(ready.await(3,TimeUnit.SECONDS),"reader didn't start");
            service.tick(1);
            check(service.hasActivePreparedPlay(),"play not active");observations.clear();
        }

        void expect(List<byte[]> expected)throws Exception {
            check(observations.size()==expected.size(),"owner observation group size");
            for(int i=0;i<expected.size();i++)check(Arrays.equals(observations.get(i),expected.get(i)),"owner projected group");
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            for(int i=0;i<expected.size();i++) {
                byte[] body;
                // The first tick may already have queued ordinary session traffic.
                do { body=sent.poll(Math.max(0,end-System.nanoTime()),TimeUnit.NANOSECONDS);check(body!=null,"writer did not publish"); }
                while(i==0&&!Arrays.equals(body,expected.get(i)));
                check(Arrays.equals(expected.get(i),body),"writer projected packet "+i);
            }
            observations.clear();
        }

        public void close()throws Exception {
            service.shutdownOnCoordinator();stop.countDown();runner.join(3000);
            check(!runner.isAlive(),"socket worker not retired");
            if(error!=null && !(error instanceof ProtocolException))throw new AssertionError(error);
        }
    }

    public static void checkPublication(Path folder,StockChunkBlockView view,List<byte[]> input,List<byte[]> expected)throws Exception {
        try(var peer=new Peer(folder,view)) {
            check(peer.service.emitPreparedPeer(input),"publication refused");
            peer.expect(expected);
        }
    }

    public static void checkPublication(SavedChunkViewSource.Reader reader,List<byte[]> input,List<byte[]> expected)throws Exception {
        try(var peer=new Peer(reader)) {
            check(peer.service.emitPreparedPeer(input),"publication refused");
            peer.expect(expected);
        }
    }

    public static void publishToTransport(SavedChunkViewSource.Reader reader,Result auth,LoginConfigurationSession.ActivePlayChannel channel,
            List<byte[]> input,List<byte[]> ownerExpected)throws IOException {
        try(var peer=new Peer(reader,auth,channel)) {
            check(peer.service.emitPreparedPeer(input),"composed publication refused");
            peer.expect(ownerExpected);
            byte[] unknown=input.getFirst().clone();unknown[unknown.length-2]=(byte)0x82; // final damage_type 130, outside this CONFIG
            check(peer.service.emitPreparedPeer(SharedPlayPackets.forRecipients(List.of(input.getFirst(),unknown),2)),
                    "block-only stage rejected a value owned by damage CONFIG");
        }catch(IOException e){throw e;}
        catch(Exception e){throw new IOException("prepared writer failed",e);}
    }

    public static void main(String[] args)throws Exception {
        var rows=nativeRows();
        var states=new ArrayList<GeneratedBlockRegistry.State>();
        var solid=new ChunkProperties.CustomState(false,false,false,false,true);
        Tag lamp=new CompoundTag(Map.of("id",new StringTag("test:lamp"),"properties",new CompoundTag(Map.of("lit",new StringTag("true")))));
        for(int i=GeneratedBlockRegistry.stock().names().size();i<=70000;i++)
            states.add(new GeneratedBlockRegistry.State(i==70000?lamp:new StringTag("test:state_"+i),solid));
        var reg=GeneratedBlockRegistry.withAppendedStates(states);
        var plain=StockChunkBlockView.of(reg,Map.of(lamp,"redstone_lamp"));
        var changed=plain.withFallbacks(Map.of(11626,2,2,3));
        var raw=rows.stream().map(Native::raw).toList();var shared=SharedPlayPackets.forRecipients(raw,2);
        var folder=Files.createTempDirectory("stock-block-delta");
        try(var a=new Peer(folder,plain);var b=new Peer(folder,changed)) {
            check(a.service.emitPreparedPeer(shared)&&b.service.emitPreparedPeer(shared),"publication rejected");
            a.expect(rows.stream().map(Native::plain).toList());b.expect(rows.stream().map(Native::fallback).toList());
            // Seeded FULL is already connection-specific: applying b's 2->3 again would corrupt it.
            var fullA=nativeFull("plain");var fullB=nativeFull("fallback");
            check(a.service.emitPreparedPeer(List.of(fullA))&&b.service.emitPreparedPeer(List.of(fullB)),"prepared FULL rejected");
            a.expect(List.of(fullA));b.expect(List.of(fullB));
            for(int i=0;i<rows.size();i++)check(Arrays.equals(shared.get(i),rows.get(i).raw()),"shared packet mutated");
            int update=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"block_update");
            byte[] unknown=new PacketWriter().varInt(update).i64(35).varInt(69999).toByteArray();
            check(!b.service.emitPreparedPeer(List.of(rows.getFirst().raw(),unknown)),"unmapped state escaped");
            check(b.observations.isEmpty(),"partially emitted refused group");
            check(a.service.emitPreparedPeer(List.of(rows.getFirst().raw())),"other connection stopped");
            a.expect(List.of(rows.getFirst().plain()));
            int blockEvent=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"block_event");
            try { plain.projectDelta(new PacketWriter().varInt(blockEvent).i64(0).u8(1).u8(2).varInt(70000).toByteArray());throw new AssertionError("unmapped block type"); }
            catch(ProtocolException valid){}
        } finally { Files.delete(folder); }
        System.out.println("stock block deltas: 16 byte-exact native outputs through two active Play writers; shared source intact, rejected whole unmappable group");
    }
    private static void check(boolean value,String msg){if(!value)throw new AssertionError(msg);}
}

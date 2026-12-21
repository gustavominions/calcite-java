package calcite.runtime;

import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/** Mix overlapping, disjoint, near-edge, radius-only and dead moves with partial readiness. */
public final class ChunkViewMoveParityTest {
    public static void main(String[] args) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        var random = new Random(440151);
        var center = new ChunkPos(-173, 218);
        var trace = new ArrayList<ChunkPos>();
        var light = ChunkPacket.Light.fromLayers(List.of(),List.of());
        var v = new PlayerChunkView(at -> {
            trace.add(at);
            if ((at.x() * 151 ^ at.z() * 79) % 3 == 0) return Optional.empty();
            return Optional.of(new ChunkPacket(at, List.of(), new byte[0], List.of(), light));
        }, PlayerChunkView.Rate.calcite(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        var buf = ByteBuffer.allocate(Long.BYTES);
        for(int i=0;i<144;i++){
            int radius = i%2==0 ? 1 : 8 + random.nextInt(25);
            int x = random.nextInt(-2,3), z = random.nextInt(-2,3);
            if (i%7==0) { x *= 16; z *= 16; }
            if (i%17==0) { x *= 100; z *= 100; }
            center = new ChunkPos(center.x()+x,center.z()+z);
            var layout = new PlayerChunkView.View(center, radius);
            trace.clear();
            var delta = v.track(layout, i%5!=1);
            stamp(digest, buf, trace.size());
            for (var pos : trace) stamp(digest,buf,pos.pack());
            stamp(digest,buf,delta.forgotten().size());
            for (var pos : delta.forgotten()) stamp(digest,buf,pos.pack());
            if(i%8==0)v.readyAgain(center);
            v.batchReceived(i%9==0?256:9 + i%42);
            var batches = v.next(center, i%5==0);
            stamp(digest,buf,batches.size());
            for(var batch:batches){
                stamp(digest,buf,batch.chunks().size());
                for(var body:batch.packets())digest.update(body);
            }
        }
        if(args.length==0){
            // A saved-view projection is permitted to suppress an existing packet.
            // The presence predicate must honor it even though the ordinary path skips Optional creation.
            try(var source = new SavedChunkViewSource(at->Optional.empty(),1)){
                source.projectWith(ignored->null);
                source.seedPrepared(new ChunkPacket(center,List.of(),new byte[0],List.of(),light));
                if(source.isReady(center)||source.ready(center).isPresent())throw new AssertionError("suppressed packet became ready");
            }
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        if(args.length==0&&!hash.equals("f70cc5df4f29be9bb8a1ab17c1dd555bff298ad8c82a949f088db2dfd58bb538"))throw new AssertionError(hash);
        System.out.println(hash);
    }
    private static void stamp(MessageDigest digest, ByteBuffer buf, long value) {
        digest.update(buf.putLong(0,value).array());
    }
}

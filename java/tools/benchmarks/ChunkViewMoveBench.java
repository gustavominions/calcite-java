import calcite.runtime.PlayerChunkView;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import java.util.List;
import java.util.Optional;

/** Repeated overlapping and disjoint view moves with a stable mixture of ready and missing chunks. */
public final class ChunkViewMoveBench {
    private static volatile PlayerChunkView retained;
    public static void main(String[] args) throws Exception {
        int radius = Integer.parseInt(args[0]);
        var example = new ChunkPacket(new ChunkPos(0,0), List.of(), new byte[0], List.of(),
                new ChunkPacket.Light(new byte[0],new byte[0],new byte[0],new byte[0],List.of(),List.of()));
        var yes = Optional.of(example);
        var source = (PlayerChunkView.Chunks) p -> (p.x()*13+p.z()*17)%3==0 ? Optional.empty() : yes;
        var route = new PlayerChunkView.View[128];
        for (int i=0;i<route.length;i++) {
            int at=i%64;
            int offset=i<64?-22:71;
            route[i]=new PlayerChunkView.View(new ChunkPos(offset+(at>>>1),-29+at%16), radius-(i/11%3));
        }
        long hash = 0;
        for (int r=0;r<24;r++) {
            var player = new PlayerChunkView(source, PlayerChunkView.Rate.calcite(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            long start=System.nanoTime();
            for (var next : route) {
                var delta=player.track(next, true);
                hash=31*hash+delta.forgotten().size();
            }
            long elapsed=System.nanoTime()-start;
            retained=player;
            for (var at : player.tracked()) hash=31*hash+(player.pending(at)?at.pack():0);
            if(r>=10)System.out.println(elapsed/(route.length*1000.0));
        }
        System.out.println("checksum "+hash);
    }
}

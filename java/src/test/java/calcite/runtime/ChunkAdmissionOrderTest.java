package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;

public final class ChunkAdmissionOrderTest {
    public static void main(String[] args) {
        var rng=new Random(427);
        long checked=0;
        for(int size:new int[]{0,1,8,100,1000,10000})for(int mode=0;mode<3;mode++)for(int slots:new int[]{0,1,8,128,10000})for(int failure:new int[]{0,2,7,1}) {
            var list=new ArrayList<PlayerChunkWorkQueue.Candidate>();
            for(int i=0;i<size;i++) list.add(new PlayerChunkWorkQueue.Candidate(new ChunkPos(i,-i),rng.nextInt(64),rng.nextInt(12),i));
            if(mode==1)list.sort(null);
            if(mode==2)list.sort(Comparator.reverseOrder());
            var expected=new ArrayList<PlayerChunkWorkQueue.Candidate>();
            var sorted=new ArrayList<>(list);sorted.sort(Comparator.comparingInt(PlayerChunkWorkQueue.Candidate::playerDistance).thenComparingInt(PlayerChunkWorkQueue.Candidate::loadingLevel).thenComparingInt(PlayerChunkWorkQueue.Candidate::order));
            int left=slots;
            for(var c:sorted){ if(left==0)break;expected.add(c);if(success(c,failure))left--; }
            var actual=new ArrayList<PlayerChunkWorkQueue.Candidate>();
            PlayerChunkWorkQueue.admit(new ArrayList<>(list),slots,c->{actual.add(c);return success(c,failure);});
            if(!actual.equals(expected))throw new AssertionError(size+" "+mode+" "+slots+" "+failure);
            checked++;
        }
        System.out.println("identical admission traces="+checked);
    }
    private static boolean success(PlayerChunkWorkQueue.Candidate c,int divisor) {
        return divisor==0||c.order()%divisor!=0;
    }
}

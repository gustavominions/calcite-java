package calcite.world;

import java.util.Arrays;
import java.util.List;

/** Exact, private pre-decoration witness for one anchor-owned column. No decorated data is memoized. */
final class AnchorTerrainWitness {
    private final NoiseTerrain.Level level;
    private final char[] compact;
    private final int[] wide,floor,surface;
    private final List<List<Integer>> marks;
    final StockTerrainMemo.Leaves before,after;

    AnchorTerrainWitness(FeatureRegion.Chunk c,StockTerrainMemo.Leaves before,StockTerrainMemo.Leaves after) {
        this.before=before;this.after=after;level=c.level;
        int length=c.blocks.length;
        while(length>0&&c.blocks[length-1]==0)length--;
        char[] packed=new char[length];
        for(int i=0;i<length;i++){
            int v=c.blocks[i];
            if((v&~0xffff)!=0){packed=null;break;}
            packed[i]=(char)v;
        }
        compact=packed;wide=packed==null?c.blocks.clone():null;
        floor=c.baseFloor.clone();surface=c.baseSurface.clone();
        marks=c.post.stream().map(List::copyOf).toList();
    }

    /** Consume an unowned candidate from a different entering leaf pair. */
    boolean matches(NoiseTerrain.Chunk candidate) {
        if(!level.equals(candidate.level()))return false;
        int[] states=candidate.takeStates();
        if(wide!=null) {
            if(!Arrays.equals(wide,states))return false;
        } else {
            if(states.length!=level.height()*256)return false;
            for(int i=0;i<compact.length;i++)if(states[i]!=compact[i])return false;
            for(int i=compact.length;i<states.length;i++)if(states[i]!=0)return false;
        }
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int index=(z<<4)|x;
            if(floor[index]!=candidate.oceanFloor(x,z)||surface[index]!=candidate.worldSurface(x,z))return false;
        }
        for(int s=0;s<marks.size();s++)
            if(!marks.get(s).equals(candidate.fluidUpdates((level.minY()>>4)+s)))return false;
        return true;
    }
}

package calcite.world;

import calcite.game.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/** Native nearest_biome (D601): one detached source resolver, no terrain reads. */
final class StockNearestBiome {
    private static final int STEP=32, STEP_Y=64;
    private static final long FARTHEST=85_000_000L, MOST_SAMPLES=16_000_000L;
    private final ClimateBiomeSource.Resolver source;
    private final List<String> possible;
    private final int low,high;
    private long bestDistance;
    private BlockPos best;
    private String biome;
    StockNearestBiome(ClimateBiomeSource biomeSource,ClimateRouter climate,NoiseTerrain.Level level){
        source=biomeSource.resolver(climate);possible=biomeSource.possibleBiomes();
        low=level.minY()+1;high=level.minY()+level.height();
    }
    StockWorldGeneration.NearestBiome find(Set<String> wanted,BlockPos from){
        if(possible.stream().noneMatch(wanted::contains))
            return new StockWorldGeneration.NearestBiome(false,Optional.empty(),Optional.empty(),OptionalLong.empty());
        bestDistance=Long.MAX_VALUE;best=null;biome=null;
        long samples=0;OptionalLong stopped=OptionalLong.empty();
        int x=from.x(),y=from.y(),z=from.z();var ys=heights(y,low,high);
        for(int radius=0;;radius++){
            long near=(long)radius*STEP;
            if(near>FARTHEST||near*near>=bestDistance)break;
            if(samples>MOST_SAMPLES){stopped=OptionalLong.of(near);break;}
            for(int dx=-radius;dx<=radius;dx++){
                int bx=x+dx*STEP;
                if(dx==-radius||dx==radius){
                    for(int dz=-radius;dz<=radius;dz++)samples+=sample(wanted,ys,from,bx,z+dz*STEP);
                }else{
                    samples+=sample(wanted,ys,from,bx,z-radius*STEP);
                    samples+=sample(wanted,ys,from,bx,z+radius*STEP);
                }
            }
        }
        if(best!=null){
            int bx=best.x(),by=best.y(),bz=best.z();
            int lowY=Math.max(by-STEP_Y/2,low),highY=Math.min(by+STEP_Y/2,high);
            for(int qx=(bx-STEP)>>2;qx<=((bx+STEP)>>2);qx++)
                for(int qz=(bz-STEP)>>2;qz<=((bz+STEP)>>2);qz++)
                    for(int qy=lowY>>2;qy<=highY>>2;qy++){
                        String candidate=source.biomeAtQuart(qx,qy,qz);
                        if(!wanted.contains(candidate))continue;
                        int px=clamp(x,qx<<2,(qx<<2)+3),py=clamp(y,Math.max(qy<<2,low),Math.min((qy<<2)+3,high)),
                                pz=clamp(z,qz<<2,(qz<<2)+3);
                        long distance=flatDistance(from,px,pz)+square((long)py-y);
                        if(distance<bestDistance){bestDistance=distance;best=new BlockPos(px,py,pz);biome=candidate;}
                    }
        }
        var result=new StockWorldGeneration.NearestBiome(true,Optional.ofNullable(best),Optional.ofNullable(biome),stopped);
        // Only the native resolver last-leaf/cache belongs to this owner.
        // The previous answer is never retained as a shortcut.
        best=null;biome=null;bestDistance=Long.MAX_VALUE;
        return result;
    }
    private long sample(Set<String> wanted,List<Integer> ys,BlockPos from,int bx,int bz){
        long horizontal=flatDistance(from,bx,bz);
        if(horizontal>=bestDistance)return 0;
        long count=0;
        for(int by:ys){
            long distance=horizontal+square((long)by-from.y());
            if(distance>=bestDistance)break;
            count++;
            String candidate=source.biomeAtQuart(bx>>2,by>>2,bz>>2);
            if(wanted.contains(candidate)){bestDistance=distance;best=new BlockPos(bx,by,bz);biome=candidate;break;}
        }
        return count;
    }
    /** Native Mth.outFromOrigin order, including clamped out-of-range origins. */
    static List<Integer> heights(int origin,int low,int high){
        if(low>high)return List.of();
        int center=clamp(origin,low,high),cursor=center;
        var out=new ArrayList<Integer>();
        for(;;){
            int d=Math.abs(center-cursor);
            if(!(center-d>=low||center+d<=high))break;
            out.add(cursor);
            boolean below=cursor<=center,rise=center+d+STEP_Y<=high;
            int next=center+d+STEP_Y;
            if(!below||!rise){int tried=center-d-(below?STEP_Y:0);if(tried>=low)next=tried;}
            cursor=next;
        }
        return out;
    }
    private static int clamp(int v,int low,int high){return Math.min(Math.max(v,low),high);}
    private static long square(long n){return n*n;}
    private static long flatDistance(BlockPos from,int x,int z){return square((long)x-from.x())+square((long)z-from.z());}
}

package calcite.world;

import calcite.world.SavedMapRenderer.Line;
import calcite.world.SavedMapRenderer.Column;
import java.util.*;

/** The native render/slice.calx along() partition of the sampled line.
 * Both axes are monotone, even at signed half ties. Intersect each present
 * region with the integer sampler instead of visiting absent terrain.
 * No floating-point inverse, and no guessed extra chunk at a corner. */
final class SliceSampling {
    record Run(ChunkPos chunk,int from,int to){}
    record RegionRun(ChunkPos region,int from,int to){}
    private final Line line;
    private final long steps;
    final int width,scale;
    SliceSampling(Line line,int scale){
        if(scale<1||scale>1024)throw new IllegalArgumentException("slice scale");
        this.line=Objects.requireNonNull(line);this.scale=scale;
        long distance=line.blocks()-1;
        steps=Math.max(distance,1);width=Math.toIntExact(distance/scale+1);
    }
    private int coordinate(int pixel,boolean x){
        long i=(long)pixel*scale;
        int start=x?line.x1():line.z1(),end=x?line.x2():line.z2();
        return (int)(start+Math.floorDiv(2*((long)end-start)*i+steps,2*steps));
    }
    Column at(int pixel){return new Column(coordinate(pixel,true),coordinate(pixel,false));}
    private long key(int pixel,int shift){
        return ((long)(coordinate(pixel,true)>>shift)<<32)|Integer.toUnsignedLong(coordinate(pixel,false)>>shift);
    }
    private int endOfRun(int from,int limit,int shift){
        long k=key(from,shift);
        int low=from+1;
        if(low>=limit||key(low,shift)!=k)return low;
        // Exponential bound followed by a first-different binary search.
        // Equality to this cell is contiguous because both axes are monotone.
        int span=2,high=Math.min(limit,from+span);
        while(high<limit&&key(high,shift)==k){
            low=high+1;span*=2;high=Math.min(limit,from+span);
        }
        while(low<high){
            int mid=low+(high-low)/2;
            if(key(mid,shift)==k)low=mid+1;else high=mid;
        }
        return low;
    }
    Iterator<Run> chunks(int from,int to){
        if(from<0||to<from||to>width)throw new IllegalArgumentException("slice run range");
        return new Iterator<>(){
            int next=from;
            public boolean hasNext(){return next<to;}
            public Run next(){
                if(!hasNext())throw new NoSuchElementException();
                int start=next;next=endOfRun(start,to,4);
                return new Run(at(start).chunk(),start,next);
            }
        };
    }
    /** First sample >= target on an increasing (possibly reflected) axis. */
    private int lower(boolean x,boolean reflected,long target){
        int low=0,high=width;
        while(low<high){
            int mid=low+(high-low)/2;long value=coordinate(mid,x);
            if(reflected)value=-value;
            if(value<target)low=mid+1;else high=mid;
        }
        return low;
    }
    private int[] interval(boolean x,int region){
        long min=(long)region*512,max=min+511;
        int first=coordinate(0,x),last=coordinate(width-1,x);
        if(Math.max(first,last)<min||Math.min(first,last)>max)return null;
        boolean flip=first>last;
        int from=lower(x,flip,flip?-max:min),to=lower(x,flip,(flip?-min:max)+1);
        return from==to?null:new int[]{from,to};
    }
    /** Native along() keeps only existing region groups, each from the first
     * endpoint, not in disk enumeration order. A large dense directory uses
     * region runs instead, so a short cut never inverts every saved MCA. */
    List<RegionRun> present(Set<ChunkPos> regions){
        var out=new ArrayList<RegionRun>();
        long possible=(long)Math.abs((line.x2()>>9)-(line.x1()>>9))+
                Math.abs((line.z2()>>9)-(line.z1()>>9))+1;
        if(regions.size()>4*Math.min(possible,width)){
            for(int from=0;from<width;){
                int next=endOfRun(from,width,9);
                var point=at(from);var region=new ChunkPos(point.x()>>9,point.z()>>9);
                if(regions.contains(region))out.add(new RegionRun(region,from,next));
                from=next;
            }
        }else{
            for(var region:regions){
                int[] x=interval(true,region.x()),z=interval(false,region.z());
                if(x==null||z==null)continue;
                int from=Math.max(x[0],z[0]),to=Math.min(x[1],z[1]);
                if(from<to)out.add(new RegionRun(region,from,to));
            }
            out.sort(Comparator.comparingInt(RegionRun::from));
        }
        return out;
    }
}

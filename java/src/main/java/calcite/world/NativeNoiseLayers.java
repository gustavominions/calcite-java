package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** CPU data reference for native gpu_program's noise layers and axis tables.
 * It binds only the immutable stock lattice data that already exists in the
 * Java graph and cannot introduce a sampler or alter generation. */
final class NativeNoiseLayers {
    record Signature(long x,long y,long z,long frequency,long amp,long fudge){}
    record Scale(long xz,long y){}
    record Layer(byte[] permutation,double x,double y,double z,double frequency,float amp,double fudge,boolean simplex) {
        Signature signature(){return new Signature(bits(x),bits(y),bits(z),bits(frequency),bits(amp),bits(fudge));}
        boolean matches(byte[] p,int at){return Arrays.equals(permutation,0,256,p,at,at+256);}
    }
    private static long bits(double n){return Double.doubleToRawLongBits(n);}

    static final class Inventory {
        private final long lo,hi;
        private final Map<TerrainNoise,List<Candidate>> noises=new IdentityHashMap<>();
        private final Map<Signature,List<Candidate>> layers=new HashMap<>();
        private static final class Candidate {
            final Layer layer;
            final List<Scale> scales=new ArrayList<>();
            Candidate(Layer layer){this.layer=layer;}
        }
        Inventory(long lo,long hi){this.lo=lo;this.hi=hi;}
        void add(TerrainNoise noise){entries(noise);}
        void use(TerrainNoise noise,double xz,double y){
            for(var c:entries(noise)){
                var value=new Scale(bits(xz*c.layer.frequency),bits(y*c.layer.frequency));
                if(!c.scales.contains(value))c.scales.add(value);
            }
        }
        private List<Candidate> entries(TerrainNoise noise){
            return noises.computeIfAbsent(noise,n->{
                var list=new ArrayList<Candidate>();
                for(var layer:n.nativeLayers()){
                    var c=new Candidate(layer);list.add(c);
                    layers.computeIfAbsent(layer.signature(),k->new ArrayList<>()).add(c);
                }
                return list;
            });
        }
        Bound bind(List<byte[]> constants){
            byte[] permutations=constants.get(0);
            var meta=little(constants.get(1));var amp=little(constants.get(2));
            var index=little(constants.get(3));var scale=little(constants.get(4));
            int n=permutations.length/256;
            var bound=new ArrayList<List<Candidate>>(n);
            for(int i=0;i<n;i++){
                var signature=new Signature(meta.getLong(),meta.getLong(),meta.getLong(),meta.getLong(),meta.getLong(),meta.getLong());
                if(meta.getLong()!=(i==0?lo:0)||meta.getLong()!=(i==0?hi:0))
                    throw new IllegalArgumentException("native aquifer seed words differ");
                var options=layers.get(signature);
                if(options==null)throw new IllegalArgumentException("unknown native stock layer "+i+" "+signature);
                var matched=new ArrayList<Candidate>();
                for(var c:options)if(c.layer.matches(permutations,i*256))matched.add(c);
                if(matched.isEmpty())throw new IllegalArgumentException("native permutation differs at layer "+i);
                bound.add(matched);
            }
            var entries=new ArrayList<Table>();
            while(index.hasRemaining()){
                int i=index.getInt(),a=amp.getInt();long xz=scale.getLong(),y=scale.getLong();
                if(i<0||i>=n)throw new IllegalArgumentException("native table index outside layer");
                var key=new Scale(xz,y);Layer picked=null;
                for(var c:bound.get(i))if(!c.layer.simplex&&c.scales.contains(key)
                        &&Float.floatToRawIntBits(c.layer.amp)==a){picked=c.layer;break;}
                if(picked==null)throw new IllegalArgumentException("native stock scale differs at binding "+entries.size()+" "+i+" "+key);
                entries.add(new Table(i,picked,Double.longBitsToDouble(xz),Double.longBitsToDouble(y)));
            }
            // Match contiguous native noise spans to the actual graph
            // instances, not just to anonymous equal layer numbers.
            var starts=new IdentityHashMap<TerrainNoise,Integer>();
            for(var e:noises.entrySet()){
                List<Candidate> sequence=e.getValue();
                int start=-1;
                if(sequence.isEmpty())continue;
                for(int i=0;i+sequence.size()<=n;i++){
                    boolean match=true;
                    for(int k=0;k<sequence.size();k++)if(!bound.get(i+k).contains(sequence.get(k))){match=false;break;}
                    if(match){if(start>=0){start=-1;break;}start=i;}
                }
                if(start>=0)starts.put(e.getKey(),start);
            }
            return new Bound(n,entries,starts);
        }
    }
    private record Table(int index,Layer layer,double xz,double y){}
    static final class Bound {
        private final int layers;
        private final List<Table> tables;
        private final Map<TerrainNoise,Integer> starts;
        Bound(int layers,List<Table> tables,Map<TerrainNoise,Integer> starts){
            this.layers=layers;this.tables=List.copyOf(tables);this.starts=new IdentityHashMap<>(starts);
        }
        int layers(){return layers;}
        int tableCount(){return tables.size();}
        int layerStart(TerrainNoise noise){
            Integer id=starts.get(noise);
            if(id==null)throw new IllegalArgumentException("native noise has no unique owner span");
            return id;
        }
        int tableStart(TerrainNoise noise,double xz,double y){
            int start=layerStart(noise),n=noise.nativeLayerCount(),found=-1;
            for(int i=0;i+n<=tables.size();i++){
                boolean match=true;
                for(int k=0;k<n;k++){
                    var t=tables.get(i+k);
                    if(t.index!=start+k||bits(t.xz)!=bits(xz*t.layer.frequency)||bits(t.y)!=bits(y*t.layer.frequency)){
                        match=false;break;
                    }
                }
                if(match){if(found>=0)throw new IllegalArgumentException("ambiguous native table span");found=i;}
            }
            if(found<0)throw new IllegalArgumentException("native owner noise has no table span");
            return found;
        }
        /** Reproduce the once-Y cells/fractions and per-chunk X/Z
         * cells/fractions, in native buffer order 6,7,8,9. */
        int[] axes(NativeTerrainCorners.Layout grid) {
            int n=tables.size(),nx=grid.across(),ny=grid.up();
            int yCells=n*ny,yFractions=yCells*2,xzCells=n*2*nx;
            int[] out=new int[yCells+yFractions+2*xzCells];
            int xzAt=yCells+yFractions;
            for(int l=0;l<n;l++){
                var t=tables.get(l);var p=t.layer;
                for(int iy=0;iy<ny;iy++){
                    double o=(grid.floorY()+iy*grid.ys())*t.y;
                    double v=NoiseLattice.wrap(o)+p.y,floor=Math.floor(v),r=v-floor;
                    double pull=p.fudge==0.0?r:r-Math.floor((o>=0.0&&o<r?o:r)/p.fudge+(double)1e-7f)*p.fudge;
                    int at=l*ny+iy;out[at]=(int)floor;
                    out[yCells+at*2]=Float.floatToRawIntBits((float)pull);
                    out[yCells+at*2+1]=Float.floatToRawIntBits((float)r);
                }
                for(int a=0;a<2;a++)for(int i=0;i<nx;i++){
                    int chunk=a==0?grid.chunkX():grid.chunkZ();
                    double v=NoiseLattice.wrap((chunk*16+i*grid.xz())*t.xz)+(a==0?p.x:p.z);
                    double floor=Math.floor(v);int at=(l*2+a)*nx+i;
                    out[xzAt+at]=(int)floor;
                    out[xzAt+xzCells+at]=Float.floatToRawIntBits((float)(v-floor));
                }
            }
            return out;
        }
    }
    private static ByteBuffer little(byte[] data){return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);}
}

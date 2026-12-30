package calcite.world;

import java.util.List;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** XZ and Y broadcasts for pure stock graph nodes below interpolated terrain samplers. */
final class StockAxisFields {
    private static final byte CONSTANT=0, XZ=1, Y=2, MIXED=3;
    private final byte[] axis;

    StockAxisFields(List<?> table) {
        axis=new byte[table.size()];
        for(int i=0;i<axis.length;i++) {
            var n=list(table.get(i));
            axis[i]=(byte)switch((String)n.getFirst()) {
                case "v" -> CONSTANT;
                case "a","b","end" -> XZ;
                case "n0" -> (((Number)n.get(2)).doubleValue()==0.0?0:XZ) |
                        (((Number)n.get(3)).doubleValue()==0.0?0:Y);
                case "n" -> {
                    var sy=list(table.get(integer(n.get(5))));
                    boolean flat=sy.getFirst().equals("v")&&Float.floatToRawIntBits(((Number)sy.get(1)).floatValue())==0;
                    yield flat&&((Number)n.get(3)).doubleValue()==0.0 ? XZ|ref(n,4)|ref(n,6) : MIXED;
                }
                case "g" -> integer(n.get(6))!=0?MIXED:integer(n.get(1))==1?Y:XZ;
                case "abs","square","cube","squeeze","half_negative","quarter_negative" -> ref(n,1);
                case "add","sub","mul","div","min","max" -> ref(n,1)|ref(n,2);
                case "l" -> ref(n,1)|ref(n,2)|ref(n,3);
                case "range" -> ref(n,1)|ref(n,4)|ref(n,5);
                case "clamp" -> {
                    float lo=((Number)n.get(2)).floatValue(),hi=((Number)n.get(3)).floatValue();
                    yield !Float.isNaN(lo)&&!Float.isNaN(hi)&&Float.compare(lo,hi)<=0?ref(n,1):MIXED;
                }
                case "s" -> {
                    int mask=ref(n,1);
                    for(var raw:list(n.get(2))) mask|=ref(list(raw),2);
                    yield mask;
                }
                case "select" -> {
                    int mask=ref(n,1);
                    for(var id:list(n.get(3))) mask|=axis[integer(id)];
                    yield mask;
                }
                default -> MIXED;
            };
        }
    }
    private byte ref(List<?> n,int at) { return axis[integer(n.get(at))]; }

    boolean horizontal(int node){return (axis[node]&Y)==0;}

    Scope scope(TerrainNoise.Volume volume) { return new Scope(volume); }

    final class Scope {
        private static final int LIMIT=65_536;
        private final TerrainNoise.Volume volume;
        private final Plane[] planes;
        private int left=LIMIT;

        Scope(TerrainNoise.Volume volume) {
            this.volume=volume; planes=new Plane[axis.length];
        }

        float sample(int node,int x,int y,int z,ClimateRouter.Sampler src,ClimateRouter.Context ctx) {
            int index,size;
            if(axis[node]==XZ && volume.height()>1) {
                int ix=index(x,volume.x(),volume.stepX(),volume.width());
                int iz=index(z,volume.z(),volume.stepZ(),volume.depth());
                if(ix<0||iz<0) return src.sample(ctx,x,y,z);
                index=ix*volume.depth()+iz; size=volume.width()*volume.depth();
            } else if(axis[node]==Y && (volume.width()>1 || volume.depth()>1)) {
                index=index(y,volume.y(),volume.stepY(),volume.height()); size=volume.height();
                if(index<0) return src.sample(ctx,x,y,z);
            } else return src.sample(ctx,x,y,z);
            Plane plane=planes[node];
            if(plane==null) {
                if(size>left) return src.sample(ctx,x,y,z);
                planes[node]=plane=new Plane(size); left-=size;
            }
            long bit=1L<<(index&63);
            if((plane.present[index>>>6]&bit)==0) {
                plane.values[index]=axis[node]==XZ?src.sample(ctx,x,0,z):src.sample(ctx,0,y,0);
                plane.present[index>>>6]|=bit;
            }
            return plane.values[index];
        }

        private static int index(int position,int min,int step,int count) {
            long delta=(long)position-min;
            if(delta<0 || delta>(count-1L)*step || delta%step!=0) return -1;
            return (int)(delta/step);
        }
    }

    private record Plane(float[] values,long[] present) {
        Plane(int size) { this(new float[size],new long[(size+63)>>>6]); }
    }
}

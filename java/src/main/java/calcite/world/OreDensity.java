package calcite.world;

import java.util.Map;
import java.util.function.Function;
import static calcite.world.SurfaceAssets.i;
import static calcite.world.SurfaceAssets.number;
import static calcite.world.SurfaceAssets.map;
import static calcite.world.SurfaceAssets.text;

/** The compact ore material density subgraphs, with separate scalar and volume interpolation. */
final class OreDensity {
    @FunctionalInterface interface Field {
        float at(int x,int y,int z,boolean volume);
    }
    private final SurfaceAssets assets;
    private final Function<String,TerrainNoise> noise;
    private final Field overworldDepth;
    private final ChunkScope scope;

    OreDensity(SurfaceAssets assets,Function<String,TerrainNoise> noise,Field overworldDepth) {
        this(assets,noise,overworldDepth,null);
    }

    OreDensity(SurfaceAssets assets,Function<String,TerrainNoise> noise,Field overworldDepth,ChunkScope scope) {
        this.assets=assets; this.noise=noise; this.overworldDepth=overworldDepth; this.scope=scope;
    }

    /** Coordinates only, shared by this stock material worker's ore grids. */
    static final class ChunkScope {
        int blockX,blockZ;
        boolean active;

        void select(int x,int z) {
            active=((x|z)&15)==0&&x>=-30_000_000&&x<=29_999_984&&z>=-30_000_000&&z<=29_999_984;
            blockX=x; blockZ=z;
        }
    }

    Field read(Object raw,int depth) {
        if(depth>96) throw new IllegalArgumentException("ore density exceeds depth limit");
        if(raw instanceof Number value) {
            float v=value.floatValue();
            if(!Float.isFinite(v)) throw new IllegalArgumentException("density constant too large");
            return (x,y,z,bulk)->v;
        }
        if(raw instanceof String key) {
            String id=ClimateRouter.qualified(key);
            if(id.equals("minecraft:overworld/depth")) return overworldDepth;
            return read(assets.densities.get(id),depth+1);
        }
        var f=map(raw);
        return switch(text(f.get("type"))) {
            case "minecraft:cache" -> read(f.get("input"),depth+1);
            case "minecraft:constant" -> read(f.get("value"),depth+1);
            case "minecraft:sub","minecraft:add","minecraft:min","minecraft:max","minecraft:mul" -> {
                var l=read(f.get("left"),depth+1); var r=read(f.get("right"),depth+1);
                String op=text(f.get("type"));
                yield (x,y,z,bulk)->{
                    float a=l.at(x,y,z,bulk);
                    if(a==0f&&op.equals("minecraft:mul")) return 0f;
                    float b=r.at(x,y,z,bulk);
                    return switch(op) {
                        case "minecraft:sub" -> a-b;
                        case "minecraft:add" -> a+b;
                        case "minecraft:min" -> Math.min(a,b);
                        case "minecraft:max" -> Math.max(a,b);
                        default -> a*b;
                    };
                };
            }
            case "minecraft:abs","minecraft:negate","minecraft:clamp" -> {
                var in=read(f.get("input"),depth+1);
                yield switch(text(f.get("type"))) {
                    case "minecraft:abs" -> (x,y,z,bulk)->Math.abs(in.at(x,y,z,bulk));
                    case "minecraft:negate" -> (x,y,z,bulk)->-in.at(x,y,z,bulk);
                    default -> {
                        float lo=(float)number(f.get("min")),hi=(float)number(f.get("max"));
                        yield (x,y,z,bulk)->Math.clamp(in.at(x,y,z,bulk),lo,hi);
                    }
                };
            }
            case "minecraft:range_choice" -> {
                var in=read(f.get("input"),depth+1);
                var yes=read(f.get("when_in_range"),depth+1);
                var no=read(f.get("when_out_of_range"),depth+1);
                float lo=(float)number(f.get("min_inclusive")),hi=(float)number(f.get("max_exclusive"));
                yield (x,y,z,bulk)->{
                    float d=in.at(x,y,z,bulk);
                    return (d>=lo&&d<hi?yes:no).at(x,y,z,bulk);
                };
            }
            case "minecraft:noise" -> {
                TerrainNoise n=noise.apply(ClimateRouter.qualified(text(f.get("noise"))));
                double xz=number(f.get("xz_scale")),ys=number(f.get("y_scale"));
                yield (x,y,z,bulk)->bulk?n.volumePoint(x,y,z,xz,ys,1f):n.sample(x*xz,y*ys,z*xz);
            }
            case "minecraft:gradient" -> {
                String axis=text(f.get("axis"));
                int a=i(f.get("from_coordinate")),b=i(f.get("to_coordinate"));
                float lo=(float)number(f.get("from_value")),hi=(float)number(f.get("to_value"));
                yield (x,y,z,bulk)->{
                    int n=switch(axis) { case "x"->x; case "y"->y; default->z; };
                    if(n<=a) return lo;
                    if(n>=b) return hi;
                    if(lo==a&&hi==b) return n;
                    return lo+(float)(n-a)/(b-a)*(hi-lo);
                };
            }
            case "minecraft:upscale" -> {
                Field input=read(f.get("input"),depth+1);
                int sx=cell(map(f.get("x"))),sy=cell(map(f.get("y"))),sz=cell(map(f.get("z")));
                if(scope!=null&&sx==4&&sy==8&&sz==4)yield new OreGrid(input,scope);
                var source=new Corners(input,null);
                yield (x,y,z,bulk)->grid(source,sx,sy,sz,x,y,z,bulk);
            }
            default -> throw new IllegalArgumentException("unsupported density: "+f.get("type"));
        };
    }

    // An ore expression belongs to one seeded surface worker. Adjacent blocks evaluate
    // the same bulk corner repeatedly. Keep only exact hits; distinct coordinates or
    // scalar evaluations still visit the original expression, with no reordered draws.
    private static final class Corners implements Field {
        private static final int SIZE=256;
        private final Field input;
        private final ChunkScope scope;
        private final float[] chunkValues;
        private final boolean[] chunkPresent;
        private int chunkX,chunkZ;
        private final int[] xs=new int[SIZE], ys=new int[SIZE], zs=new int[SIZE];
        private final float[] value=new float[SIZE];
        private final boolean[] present=new boolean[SIZE];

        Corners(Field input,ChunkScope scope) {
            this.input=input; this.scope=scope;
            chunkValues=scope==null?null:new float[5*5*17];
            chunkPresent=scope==null?null:new boolean[chunkValues.length];
        }

        @Override public float at(int x,int y,int z,boolean volume) {
            if(!volume) return input.at(x,y,z,false);
            if(scope!=null&&scope.active&&y>=-64&&y<=64) {
                int baseX=scope.blockX,baseZ=scope.blockZ;
                int dx=x-baseX,dz=z-baseZ;
                if((dx|dz)>=0&&dx<=16&&dz<=16) {
                    if(chunkX!=baseX||chunkZ!=baseZ) {
                        java.util.Arrays.fill(chunkPresent,false);
                        chunkX=baseX; chunkZ=baseZ;
                    }
                    int at=((dx>>2)*5+(dz>>2))*17+((y+64)>>3);
                    if(chunkPresent[at]) return chunkValues[at];
                    float output=input.at(x,y,z,true);
                    chunkValues[at]=output; chunkPresent[at]=true;
                    return output;
                }
            }
            int hash=x*0x1f1f1f1f+y*0x9e3779b9+z*0x85ebca6b;
            int i=(hash^(hash>>>16))&(SIZE-1);
            if(present[i]&&xs[i]==x&&ys[i]==y&&zs[i]==z) return value[i];
            float v=input.at(x,y,z,true);
            xs[i]=x; ys[i]=y; zs[i]=z; value[i]=v; present[i]=true;
            return v;
        }
    }

    // Stock material evaluation visits descending Y on a fixed X/Z column.
    // Only the final Y interpolation changes within the same eight-block cell.
    private static final class OreGrid implements Field {
        private final Corners input;
        private int x,z,baseY;
        private boolean ready;
        private float bottom,step;

        OreGrid(Field field,ChunkScope scope) { input=new Corners(field,scope); }

        @Override public float at(int bx,int by,int bz,boolean bulk) {
            if(!bulk)return grid(input,4,8,4,bx,by,bz,false);
            int dx=bx&3,dz=bz&3,dy=by&7;
            if((dx|dy|dz)==0)return input.at(bx,by,bz,true);
            int y=by-dy;
            if(!ready||x!=bx||z!=bz||baseY!=y) {
                int x0=bx-dx,z0=bz-dz;
                float wx=dx*0.25f,wz=dz*0.25f;
                float a=(1f-wz)*x(input,x0,y,z0,4,wx)+wz*x(input,x0,y,z0+4,4,wx);
                float b=(1f-wz)*x(input,x0,y+8,z0,4,wx)+wz*x(input,x0,y+8,z0+4,4,wx);
                x=bx; z=bz; baseY=y;
                bottom=a; step=(b-a)*0.125f;
                ready=true;
            }
            return bottom+step*dy;
        }
    }

    private static int cell(Map<?,?> f) {
        if(!"interpolate_linear".equals(f.get("mode"))) throw new IllegalArgumentException("unsupported ore interpolation");
        int size=i(f.get("cell_size"));
        if(size<=0) throw new IllegalArgumentException("invalid ore interpolation cell");
        return size;
    }

    private static float grid(Field input,int sx,int sy,int sz,int x,int y,int z,boolean bulk) {
        int dx=Math.floorMod(x,sx),dy=Math.floorMod(y,sy),dz=Math.floorMod(z,sz);
        if((dx|dy|dz)==0) return input.at(x,y,z,bulk);
        int x0=x-dx,y0=y-dy,z0=z-dz;
        float wx=(float)dx/sx,wy=(float)dy/sy,wz=(float)dz/sz;
        float x00=x(input,x0,y0,z0,sx,wx),x01=x(input,x0,y0,z0+sz,sx,wx);
        float x10=x(input,x0,y0+sy,z0,sx,wx),x11=x(input,x0,y0+sy,z0+sz,sx,wx);
        float a=(1f-wz)*x00+wz*x01,b=(1f-wz)*x10+wz*x11;
        return bulk?a+(b-a)*(1f/sy)*dy:(1f-wy)*a+wy*b;
    }

    private static float x(Field input,int x,int y,int z,int sx,float wx) {
        return (1f-wx)*input.at(x,y,z,true)+wx*input.at(x+sx,y,z,true);
    }
}

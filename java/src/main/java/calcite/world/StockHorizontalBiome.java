package calcite.world;

// Native Calcite worldgen/biome_source.calx find_horizontal_multi (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.StringTag;
import java.util.Set;

/** One ordinary structure biome owner's exact horizontal plane and
 * reservoir. Each used scratch prefix is freshly overwritten; no prior
 * coordinate/result is looked up. Only the resolver owns last-leaf ties. */
final class StockHorizontalBiome {
    record Point(int x,int z){}
    record Result(boolean handled,Point point){}
    private static final Result DECLINED=new Result(false,null);
    private final ClimateRouter climate;
    private ClimateRouter.Context context;
    private float[] plane=new float[0];

    StockHorizontalBiome(ClimateRouter climate){this.climate=climate;}

    Result pick(ClimateBiomeSource.Resolver resolver,int x,int y,int z,int radius,Set<String> choices,WorldgenRandomBits random){
        int r=radius>>2,cx=x>>2,cz=z>>2,qy=y>>2;
        if(r<1||r>127||qy< -16||qy>79||cx-r< -7_500_000||cx+r>=7_500_000
                ||cz-r< -7_500_000||cz+r>=7_500_000||!resolver.stockHorizontalOwner(climate))
            return DECLINED;
        // Unknown written names and non-stock source registries belong to
        // the existing scalar caller. Stock allowed names use exact Set
        // membership, the equivalent of native's bounded ID lookup.
        try{
            var ids=VanillaWorldRegistries.v26_4_1().biomes();
            for(String name:choices)ids.decode(new StringTag(name));
        }catch(IllegalArgumentException invalid){return DECLINED;}
        int side=r*2+1,size=side*side*6;
        if(context==null)context=climate.context();
        if(plane.length<size)plane=new float[size];
        climate.stockHorizontalPlane(context,cx-r,qy,cz-r,side,plane);
        // Native visits every quart in Z-major/X-minor order, preserving
        // the exact last-leaf update even with no possible match. Only the
        // second and subsequent accepted entries consume a random draw.
        Point selected=null;int found=0,i=0;
        for(int dz=-r;dz<=r;dz++)for(int dx=-r;dx<=r;dx++){
            var target=new ClimateRouter.Target(ClimateRouter.quantize(plane[i]),ClimateRouter.quantize(plane[i+1]),
                    ClimateRouter.quantize(plane[i+2]),ClimateRouter.quantize(plane[i+3]),
                    ClimateRouter.quantize(plane[i+4]),ClimateRouter.quantize(plane[i+5]));i+=6;
            if(choices.contains(resolver.find(target))){
                if(found==0||random.nextInt(found+1)==0)selected=new Point((cx+dx)<<2,(cz+dz)<<2);
                found++;
            }
        }
        return new Result(true,selected);
    }

    /** The original ordinary scalar reservoir isolated for source A/B.
     * StructurePlacements keeps its normal fallback unchanged. */
    static Point scalar(ClimateBiomeSource.Resolver resolver,int x,int y,int z,int radius,Set<String> choices,WorldgenRandomBits random){
        int cx=x>>2,cz=z>>2,r=radius>>2,qy=y>>2,found=0;
        Point selected=null;
        for(int dz=-r;dz<=r;dz++)for(int dx=-r;dx<=r;dx++){
            int qx=cx+dx,qz=cz+dz;
            if(choices.contains(resolver.biomeAtQuart(qx,qy,qz))){
                if(found==0||random.nextInt(found+1)==0)selected=new Point(qx<<2,qz<<2);
                found++;
            }
        }
        return selected;
    }
}

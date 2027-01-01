package calcite.world;

/** Exact retained f32 samples and omitted ordinary AIR, without promoting
 * a raw density shortcut. Independent native columns use the wire fixture. */
public final class StockColumnSkyPrefixTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"), WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"), STONE=SurfaceAssets.state("minecraft:stone");
    static TerrainAquifer aquifer(TerrainDensity d,long seed,TerrainNoise.Volume v){
        return new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,v.x(),v.y(),v.z(),v.x(),v.y()+v.height()-1,v.z());
    }
    static void eq(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    public static void main(String[] args){
        int checked=0,cut=0,empty=0,pruned=0,retained=0,unchanged=0;
        int[][] limits={{-64,384},{-64,192},{128,192},{256,64},{304,16},{-64,16},{32,160},{80,240}};
        for(long seed:new long[]{0,1,-1,Long.MIN_VALUE,Long.MAX_VALUE,-7365753926806909212L,0x8249efbc32142L}){
            var d=new TerrainDensity("overworld",seed);
            var ctx=d.context();long rng=123456781;
            var owner=new NoiseTerrain("overworld",seed);
            for(int k=0;k<96;k++){
                rng=rng*6364136223846793005L+1;int x=(int)(rng>>32)%29000000;
                rng=rng*6364136223846793005L+1;int z=(int)(rng>>32)%29000000;
                if(k<32){x=(k%4)-3;z=(k/4)-4;}
                if(k==32){x=29_999_984;z=-30_000_000;}
                int low=limits[k%limits.length][0],height=limits[k%limits.length][1];
                var v=new TerrainNoise.Volume(1,height,1,x,low,z,1,1,1);
                var aq=aquifer(d,seed,v);
                var prefix=d.stockColumnMaterialPrefix(ctx,v,aq);
                var full=d.densityForBaseTerrain(d.context(),v);
                var after=d.densityForBaseTerrain(ctx,v);
                int kept=prefix==null?height:prefix.length;
                eq(full.length==height&&kept<=height,"shape");
                if(prefix!=null){cut++;if(kept==0)empty++;}else unchanged++;
                int floor=low,surface=low;
                var actual=owner.stoneColumn(x,z,new NoiseTerrain.Level(low,height));
                eq(actual.minY()==low&&actual.height()==height,"column extent");
                for(int y=0;y<height;y++){
                    eq(Float.floatToRawIntBits(full[y])==Float.floatToRawIntBits(after[y]),"raw context changed");
                    int id=aq.substance(x,low+y,z,full[y]);
                    if(id!=AIR)surface=low+y+1;if(id==STONE)floor=low+y+1;
                    eq(actual.state(low+y)==id,"production material");
                    if(y<kept){
                        if(prefix!=null)eq(Float.floatToRawIntBits(prefix[y])==Float.floatToRawIntBits(full[y]),"retained raw mismatch");
                        retained++;
                    }else{
                        eq(low+y>=aq.skyAbove()&&Float.isFinite(full[y])&&full[y]<0f&&id==AIR&&!aq.marksFluid(),"unsafe omitted lane");
                        pruned++;
                    }
                }
                eq(actual.oceanFloor()==floor&&actual.worldSurface()==surface,"heightmaps");
                checked++;
            }
        }
        // Foreign/preset/legacy/blended/strided/nonaligned cuts cannot
        // borrow even a geometrically identical singleton proof.
        var v=new TerrainNoise.Volume(1,384,1,3,-64,-3,1,1,1);
        var d=new TerrainDensity("overworld",1);var aq=aquifer(d,1,v);
        int refusals=0;
        for(String preset:new String[]{"amplified","large_biomes"}){
            var other=new TerrainDensity(preset,1);
            eq(other.stockColumnMaterialPrefix(other.context(),v,aquifer(other,1,v))==null,"foreign preset");refusals++;
        }
        var legacy=new TerrainDensity("overworld",1,true);
        eq(legacy.stockColumnMaterialPrefix(legacy.context(),v,aquifer(legacy,1,v))==null,"legacy");refusals++;
        var other=new TerrainDensity("overworld",1);
        eq(d.stockColumnMaterialPrefix(other.context(),v,aq)==null,"foreign context");refusals++;
        eq(d.stockColumnMaterialPrefix(d.context(),v,aquifer(other,1,v))==null,"foreign owner");refusals++;
        var blend=new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .5f;}
            public float offset(int x,int z){return .1f;}
            public float density(int x,int y,int z,float in){return in+.125f;}
        };
        var blended=d.context();blended.blendAccess(blend);
        eq(d.stockColumnMaterialPrefix(blended,v,aq)==null,"blended context");refusals++;
        eq(d.stockColumnMaterialPrefix(d.context(),v,new TerrainAquifer(d,1,63,AIR,WATER,LAVA,STONE,
                v.x(),v.y(),v.z(),v.x(),319,v.z(),blend))==null,"blended aquifer");refusals++;
        eq(d.stockColumnMaterialPrefix(d.context(),v,new TerrainAquifer(d,1,63,AIR,WATER,LAVA,STONE,
                v.x(),v.y(),v.z(),v.x()+1,319,v.z()))==null,"non-singleton aquifer");refusals++;
        for(var refused:new TerrainNoise.Volume[]{
                new TerrainNoise.Volume(1,383,1,3,-64,-3,1,1,1),
                new TerrainNoise.Volume(1,384,1,3,-64,-3,1,2,1),
                new TerrainNoise.Volume(1,384,1,30_000_000,-64,-3,1,1,1),
                new TerrainNoise.Volume(1,384,1,-30_000_001,-64,-3,1,1,1)}){
            eq(d.stockColumnMaterialPrefix(d.context(),refused,aquifer(d,1,refused))==null,"invalid/outside exact cut");refusals++;
        }
        eq(d.stockColumnMaterialPrefix(d.context(),new TerrainNoise.Volume(1,128,1,3,0,-3,1,1,1),aq)==null,"wrong cut");refusals++;
        eq(cut>0&&empty>0&&unchanged>0&&pruned>0&&retained>0,"nontrivial proof");
        System.out.printf("%d material columns, %d strict sky prefixes (%d empty), %d fallback; %d retained raw, %d omitted negative AIR, %d guard refusals%n",
                checked,cut,empty,unchanged,retained,pruned,refusals);
    }
}

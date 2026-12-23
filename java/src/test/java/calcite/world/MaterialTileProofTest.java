package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.List;

public final class MaterialTileProofTest {
    private static final OverworldDenseGrid.Plan PLAN=new OverworldDenseGrid.Plan(0,1,2,3,4,5,-1_000_000f,0f,64f,1.5f);
    private static final TerrainNoise.Volume SMALL=new TerrainNoise.Volume(16,16,16,0,0,0,1,1,1);
    private static final int[] counts=new int[3];

    public static void main(String[] args) {
        synthetic((n,x,y,z)->n==1?0.8f:n==2?-1f:0f,8,OverworldDenseGrid.Kind.SOLID,OverworldDenseGrid.Kind.SOLID);
        synthetic((n,x,y,z)->n==1?-0.8f:n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.SKY);
        synthetic((n,x,y,z)->n==1?-0.8f:n==2?-1f:0f,17,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?1e-5f:n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?0.8f:n==2?0f:n==3?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?0.8f:n==2?-1_000_000f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?Float.POSITIVE_INFINITY:n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?Float.NaN:n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?Float.MAX_VALUE:n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        synthetic((n,x,y,z)->n==1?((x==0&&z==0)?-0.0f:0.0f):n==2?-1f:0f,8,OverworldDenseGrid.Kind.UNKNOWN,OverworldDenseGrid.Kind.UNKNOWN);
        int[] synthetic=counts.clone();
        java.util.Arrays.fill(counts,0);
        long blocks=0;
        for(String setting:List.of("overworld","amplified")){
            long[] seeds={0L,Long.MIN_VALUE,-4958278579644911341L,73L};
            int[][] chunks={{0,0},{-5,7},{28,-73},{1874999,-1874999}};
            for(int i=0;i<seeds.length;i++){
                var density=new TerrainDensity(setting,seeds[i]);
                int x=chunks[i][0]*16,z=chunks[i][1]*16;
                var aquifer=new TerrainAquifer(density,seeds[i],63,id("air"),id("water"),id("lava"),id("stone"),
                        x,-64,z,x+15,319,z+15);
                int sky=aquifer.signOnlySkyFloor();
                for(int y:new int[]{-64,128}){
                    var v=new TerrainNoise.Volume(16,192,16,x,y,z,1,1,1);
                    float[] exact=density.densityForBaseTerrain(density.context(),v,true);
                    var materials=density.materialForBaseTerrain(density.context(),v,sky);
                    if(materials==null)throw new AssertionError("pinned graph rejected");
                    verify(exact,materials,v,sky);blocks+=v.size();
                }
            }
        }
        var mixed=new TerrainDensity("overworld",0L);
        var ctx=mixed.context();ctx.blendAccess(new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return 1f;}
            public float offset(int x,int z){return 0f;}
            public float density(int x,int y,int z,float input){return input;}
        });
        assert mixed.materialForBaseTerrain(ctx,SMALL,8)==null:"blender must use original route";
        var large=new TerrainDensity("large_biomes",0L);
        assert large.materialForBaseTerrain(large.context(),SMALL,8)==null;
        var legacy=new TerrainDensity("overworld",0L,true);
        assert legacy.materialForBaseTerrain(legacy.context(),SMALL,8)==null;
        System.out.printf("material tiles exact: %,d actual pinned voxels; %,d unknown, %,d solid, %,d sky%n",
                blocks,counts[0],counts[1],counts[2]);
        System.out.println("synthetic voxels "+java.util.Arrays.toString(synthetic));
    }

    private static void synthetic(OverworldDenseGrid.Corner sample,int sky,OverworldDenseGrid.Kind low,OverworldDenseGrid.Kind high) {
        var exact=OverworldDenseGrid.sample(PLAN,SMALL,sample);
        var materials=OverworldDenseGrid.materials(PLAN,SMALL,sky,sample);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            assert materials.kind(x,0,z)==low;
            assert materials.kind(x,8,z)==high;
        }
        verify(exact,materials,SMALL,sky);
    }
    private static void verify(float[] exact,OverworldDenseGrid.MaterialVolume materials,TerrainNoise.Volume v,int sky) {
        int at=0;
        for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<v.height();y++){
            float value=exact[at++];
            var kind=materials.kind(x,y,z);counts[kind.ordinal()]++;
            switch(kind){
                case UNKNOWN -> {
                    if(Float.floatToRawIntBits(value)!=Float.floatToRawIntBits(materials.density(x,y,z)))
                        throw new AssertionError("raw unknown density changed "+x+","+y+","+z+" "+value+" "+materials.density(x,y,z));
                }
                case SOLID -> {if(!(value>0f))throw new AssertionError("false solid proof");}
                case SKY -> {if(value>0f||v.y()+y<sky)throw new AssertionError("false sky proof");}
            }
        }
    }
    private static int id(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
}

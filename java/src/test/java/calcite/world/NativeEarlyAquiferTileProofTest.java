package calcite.world;

import java.util.Arrays;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** The native early-proof lane must leave every solved raw-density slot
 * untouched, and every unknown slot is the existing complete f32 value. */
public final class NativeEarlyAquiferTileProofTest{
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),STONE=SurfaceAssets.state("minecraft:stone");
    private static final String[] PRESETS={"overworld","amplified","large_biomes"};
    private static final long[] SEEDS={0,42,7691288805808601729L};
    private static final int[][] CUTS={{-3,5},{75,-75},{1256,1257}};
    private static int solids,negatives,filled,untouched,raw,scalarChecks,nativeLayers,nativeSky;
    private static final MessageDigest NATIVE=nativeDigest();
    private static MessageDigest nativeDigest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void nativeLine(String line){NATIVE.update((line+"\n").getBytes(StandardCharsets.US_ASCII));}
    private static void nativeRows(String preset,long seed,int cx,int cz,int[] rows){
        int active=preset.equals("amplified")?48:40;
        nativeLine("case|"+preset+"|"+seed+"|"+cx+"|"+cz);
        for(int tile=1;tile<16;tile++)for(int layer=0;layer<48;layer++){
            int at=tile*384+layer*8;
            if(layer>=active){
                // These complete planes were already discarded by native
                // pre_sky_top; the public Java full cut still proves air.
                for(int dy=0;dy<8;dy++)check(rows[at+dy]==(TerrainAquifer.EARLY_FLUID_ROW|AIR),"native pre-sky omitted layer differs");
                nativeSky++;continue;
            }
            var line=new StringBuilder("proof|").append(tile).append('|').append(layer);
            for(int dy=0;dy<8;dy++)line.append('|').append(rows[at+dy]);
            nativeLine(line.toString());nativeLayers++;
        }
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static TerrainAquifer aquifer(TerrainDensity d,long seed,int bx,int low,int bz,int height,ClimateRouter.BlendAccess blend){
        return new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,low+height-1,bz+15,blend);
    }
    private static float[][] storage(int height){
        var out=new float[(height+191)/192][];
        for(int p=0;p<out.length;p++){out[p]=new float[Math.min(192,height-p*192)*256];Arrays.fill(out[p],POISON);}
        return out;
    }
    private static void unchanged(float[][] out,int[] rows){
        for(float[] part:out)for(float f:part)check(Float.floatToRawIntBits(f)==Float.floatToRawIntBits(POISON),"refusal wrote raw samples");
        for(int row:rows)check(row==77,"refusal wrote proof rows");
    }
    private static void cut(String preset,long seed,int cx,int cz,int low,int height){
        int bx=cx*16,bz=cz*16;
        var graph=new TerrainDensity(preset,seed);
        var aq=aquifer(graph,seed,bx,low,bz,height,null);var scalar=aquifer(graph,seed,bx,low,bz,height,null);
        float[][] out=storage(height);int[] rows=new int[16*height];Arrays.fill(rows,77);
        var context=graph.context();
        var wrong=new TerrainDensity(preset,seed+1);
        check(wrong.writeEarlyTiles(wrong.context(),bx,low,bz,height,out,rows,aq)==null,"alien density owner accepted");
        check(graph.writeEarlyTiles(context,bx+16,low,bz,height,out,rows,aq)==null,"alien chunk accepted");
        check(graph.writeEarlyTiles(context,bx,low+16,bz,height,out,rows,aq)==null,"alien Y cut accepted");
        check(graph.writeEarlyTiles(context,bx,low,bz,height,new float[0][],rows,aq)==null,"short output accepted");
        unchanged(out,rows);
        var stats=graph.writeEarlyTiles(context,bx,low,bz,height,out,rows,aq);
        check(stats!=null&&stats.solid()+stats.negative()+stats.filled()==height/8*16,"invalid early proof coverage");
        solids+=stats.solid();negatives+=stats.negative();filled+=stats.filled();
        for(int y=0;y<height;y++)check(rows[y]==TerrainAquifer.UNKNOWN_ROW,"first tile not actually filled");
        int actualSolid=0,actualNegative=0,actualFilled=0;
        for(int t=0;t<16;t++)for(int y=0;y<height;y+=8){
            int r=rows[t*height+y];
            if(r==TerrainAquifer.SOLID_ROW)actualSolid++;
            else if(TerrainAquifer.earlyRow(r))actualNegative++;
            else actualFilled++;
        }
        check(actualSolid==stats.solid()&&actualNegative==stats.negative()&&actualFilled==stats.filled(),"proof count differs");
        if(height==384)nativeRows(preset,seed,cx,cz,rows);
        var reference=graph.context();
        for(int p=0;p<out.length;p++){
            int n=Math.min(192,height-p*192);
            var dense=graph.densityForBaseTerrain(reference,new TerrainNoise.Volume(16,n,16,bx,low+p*192,bz,1,1,1));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<n;y++){
                int off=(x*16+z)*n+y,by=low+p*192+y,row=rows[((z>>2)*4+(x>>2))*height+p*192+y];
                float v=dense[off];
                if(TerrainAquifer.earlyRow(row)){
                    check(Float.floatToRawIntBits(out[p][off])==Float.floatToRawIntBits(POISON),"solved row wrote a density");
                    int expected=row==TerrainAquifer.SOLID_ROW?STONE:row&~TerrainAquifer.EARLY_FLUID_ROW;
                    check(row==TerrainAquifer.SOLID_ROW?v>0f:v<0f,"bound sign was not sound");
                    check(scalar.substance(bx+x,by,bz+z,v)==expected&&!scalar.marksFluid(),"native early fluid/solid row was not exact");
                    scalarChecks++;untouched++;
                }else{
                    check(Float.floatToRawIntBits(out[p][off])==Float.floatToRawIntBits(v),"unknown density mismatch");
                    raw++;
                }
            }
        }
    }
    private static void trace(){
        for(String preset:PRESETS)for(int i=0;i<CUTS.length;i++){
            long seed=SEEDS[i];int cx=CUTS[i][0],cz=CUTS[i][1],bx=cx*16,bz=cz*16,height=384;
            var d=new TerrainDensity(preset,seed);var aq=aquifer(d,seed,bx,-64,bz,height,null);
            float[][] out=storage(height);int[] rows=new int[16*height];
            check(d.writeEarlyTiles(d.context(),bx,-64,bz,height,out,rows,aq)!=null,"trace refused");
            System.out.printf("case|%s|%d|%d|%d%n",preset,seed,cx,cz);
            for(int t=1;t<16;t++)for(int y=0;y<height;y+=8){
                System.out.printf("proof|%d|%d",t,y/8);
                for(int dy=0;dy<8;dy++)System.out.printf("|%d",rows[t*height+y+dy]);
                System.out.println();
            }
        }
    }
    public static void main(String[] args){
        if(args.length==1&&args[0].equals("trace")){trace();return;}
        for(String preset:PRESETS)for(int i=0;i<CUTS.length;i++)cut(preset,SEEDS[i],CUTS[i][0],CUTS[i][1],-64,384);
        for(String preset:PRESETS)cut(preset,42,-3,5,-48,16);
        var d=new TerrainDensity("overworld",42);int bx=-48,bz=80;int[] rows=new int[16*16];Arrays.fill(rows,77);
        float[][] out=storage(16);var blend=new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .75f;}
            public float offset(int x,int z){return .05f;}
            public float density(int x,int y,int z,float input){return input+.025f;}
        };
        var aq=aquifer(d,42,bx,-64,bz,16,blend);var context=d.context();context.blendAccess(blend);
        check(d.writeEarlyTiles(context,bx,-64,bz,16,out,rows,aq)==null,"blended source accepted");
        unchanged(out,rows);
        check(solids>0&&negatives>0&&filled>0&&untouched==scalarChecks,"incomplete early proof");
        String normalized=HexFormat.of().formatHex(NATIVE.digest());
        check(nativeLayers==5760&&nativeSky==720&&normalized.equals("7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7"),"actual native normalized prove decisions differ: "+normalized);
        System.out.println(nativeLayers+" exact native layer decisions / "+nativeLayers*8+" rows; "+nativeSky+" earlier native sky-pruned layers are exact air; SHA-256 "+normalized);
        System.out.printf("Native early tile proof: %d solid layers, %d negative uniform/sky, %d filled; %d untouched poison slots and exact state/no-schedule checks, %d exact unknown raw f32; first tile and 49 owner/cut/shape/blend refusals preserved%n",
                solids,negatives,filled,untouched,raw);
    }
}

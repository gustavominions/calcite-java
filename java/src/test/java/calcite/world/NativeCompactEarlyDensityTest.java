package calcite.world;

import java.io.*;
import java.util.*;

/** Compare the new per-fill UNKNOWN-cell receipt with the independent
 * existing dense output, preserving every f32 (including signed zero). */
public final class NativeCompactEarlyDensityTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),STONE=SurfaceAssets.state("minecraft:stone");
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static final String[] PRESETS={"overworld","amplified","large_biomes"};
    private static final int[][] CUTS={{-3,5,-64,384},{75,-75,-64,384},{1256,1257,-64,384},{-3,5,-48,16},{0,0,-32,208}};
    private static final long[] SEEDS={0,42,7691288805808601729L,42,-7365753926806909212L};
    private static long wholeWords,compactWords,holes,rawWords;
    private static int refusals;
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static void refuse(Runnable action){
        try{action.run();}catch(IllegalArgumentException expected){refusals++;return;}
        throw new AssertionError("invalid or proved cell was read");
    }
    private static TerrainAquifer aquifer(TerrainDensity d,long seed,int bx,int low,int bz,int height){
        return new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,low+height-1,bz+15,null);
    }
    private static float[][] dense(int h){
        float[][] out=new float[(h+191)/192][];
        for(int p=0;p<out.length;p++){out[p]=new float[256*Math.min(192,h-p*192)];Arrays.fill(out[p],POISON);}
        return out;
    }
    private static int bits(float v){return Float.floatToRawIntBits(v);}
    private static long digest(StockEarlyDensity s){
        long hash=0xcbf29ce484222325L;
        for(int tile=0;tile<16;tile++)for(float f:s.tile(tile))hash=(hash^bits(f))*0x100000001b3L;
        return hash;
    }
    public static void main(String[] args)throws Exception {
        check(StockEarlyDensity.enabled(),"enable explicit compact lane");
        refuse(()->new StockEarlyDensity(0));refuse(()->new StockEarlyDensity(400));refuse(()->new StockEarlyDensity(24));
        var kept=new ArrayList<StockEarlyDensity>();var hashes=new ArrayList<Long>();
        for(String preset:PRESETS)for(int i=0;i<CUTS.length;i++){
            int bx=CUTS[i][0]<<4,bz=CUTS[i][1]<<4,low=CUTS[i][2],h=CUTS[i][3];
            long seed=SEEDS[i];var d=new TerrainDensity(preset,seed);
            var a=aquifer(d,seed,bx,low,bz,h);var b=aquifer(d,seed,bx,low,bz,h);
            var out=dense(h);int[] rowsA=new int[h*16],rowsB=new int[h*16];Arrays.fill(rowsB,77);
            var compact=new StockEarlyDensity(h);float[][] noDense=new float[0][];
            var alien=new TerrainDensity(preset,seed+1);
            check(alien.writeEarlyTiles(alien.context(),bx,low,bz,h,noDense,rowsB,b,compact)==null,"alien graph admitted");
            check(d.writeEarlyTiles(d.context(),bx+16,low,bz,h,noDense,rowsB,b,compact)==null,"alien position admitted");
            check(d.writeEarlyTiles(d.context(),bx,low,bz,h,noDense,rowsB,b,new StockEarlyDensity(h==16?32:16))==null,"alien height admitted");
            check(compact.freshFor(h),"refusal consumed receipt");for(int r:rowsB)check(r==77,"refusal wrote rows");refusals+=3;
            var ra=d.writeEarlyTiles(d.context(),bx,low,bz,h,out,rowsA,a);
            var rb=d.writeEarlyTiles(d.context(),bx,low,bz,h,noDense,rowsB,b,compact);
            check(ra!=null&&ra.equals(rb)&&Arrays.equals(rowsA,rowsB),"proof order/rows changed");
            check(compact.readyFor(h)&&compact.words()==ra.filled()*128,"UNKNOWN span capacity changed");
            check(d.writeEarlyTiles(d.context(),bx,low,bz,h,noDense,rowsB,b,compact)==null,"single-fill receipt reused");
            refusals++;
            wholeWords+=(long)h*256;compactWords+=compact.words();
            Set<float[]> unique=Collections.newSetFromMap(new IdentityHashMap<>());
            for(int tile=0;tile<16;tile++){
                float[] data=compact.tile(tile);if(data.length!=0)check(unique.add(data),"mutable tile storage aliased");
                int active=0;
                for(int y=0;y<h;y+=8){
                    if(TerrainAquifer.earlyRow(rowsA[tile*h+y])){
                        final int t=tile,yy=y;refuse(()->compact.cellOffset(t,yy));holes+=128;
                    }else{
                        check(compact.cellOffset(tile,y)==active,"non-contiguous UNKNOWN cell");
                        active+=128;
                    }
                }
                check(active==data.length,"unread density allocation");
            }
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<h;y++){
                int part=y/192,n=Math.min(192,h-part*192),at=(x*16+z)*n+y%192;
                int tile=(z>>2)*4+(x>>2);
                if(TerrainAquifer.earlyRow(rowsA[tile*h+y])){
                    check(bits(out[part][at])==bits(POISON),"dense proof hole was written");
                }else{
                    check(bits(compact.value(x,y,z))==bits(out[part][at]),"raw pressure density changed");
                    rawWords++;
                }
            }
            kept.add(compact);hashes.add(digest(compact));
        }
        Set<float[]> all=Collections.newSetFromMap(new IdentityHashMap<>());
        for(int i=0;i<kept.size();i++){
            var cut=kept.get(i);check(digest(cut)==hashes.get(i),"earlier fill's scratch mutated");
            for(int t=0;t<16;t++)if(cut.tile(t).length>0)check(all.add(cut.tile(t)),"cross-fill alias");
        }
        check(wholeWords==compactWords+holes&&compactWords==rawWords&&holes>wholeWords/2,"incomplete compact receipt evidence");
        // Retained actual chunks keep their independent raw output after
        // another invocation on the same generator and a foreign graph.
        var generator=new NoiseTerrain("overworld",42);
        var level=new NoiseTerrain.Level(-64,384);
        var first=generator.stoneChunk(-3,5,level,null);byte[] before=encode(first);
        var second=generator.stoneChunk(-2,5,level,null);byte[] other=encode(second);
        new NoiseTerrain("amplified",42).stoneChunk(-3,5,level,null);
        check(Arrays.equals(before,encode(first))&&Arrays.equals(other,encode(second)),"retained chunk changed");
        System.out.printf("compact early density: %d independent receipts, %d dense words -> %d raw words, %d absent holes, %d raw f32 exact, %d refusals; retained chunks unchanged%n",
                kept.size(),wholeWords,compactWords,holes,rawWords,refusals);
    }
    private static byte[] encode(NoiseTerrain.Chunk c)throws IOException {
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){TerrainOracle.writeChunk(c,out);}
        return bytes.toByteArray();
    }
}

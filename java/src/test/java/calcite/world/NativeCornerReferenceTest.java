package calcite.world;

import java.util.*;

/** Actual compiled stock D2619 corner values -> native layout -> existing
 * CPU interpolation/fill. No helper process or simulated device execution. */
public final class NativeCornerReferenceTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void refuses(Runnable r){try{r.run();throw new AssertionError("accepted stale/foreign/bad corner cut");}catch(IllegalArgumentException expected){}}
    private static void nativeOrder(){
        // Independent literal D2619 indexing witness: selected compiler order, then
        // z, x, y. Asymmetric axes and signed bottom catch transposition
        // even if the same producer/consumer otherwise round-tripped it.
        var bindings=List.of(new NativeTerrainCorners.Binding(9,8,1,4,8),
                new NativeTerrainCorners.Binding(2,1,0,4,8));
        var capture=NativeTerrainCorners.capture(new Object(),bindings,2,-1,2,-3,17,
                (source,x,y,z)->source*100000f+x*1000f+z*10f+y);
        var layout=capture.layout();var words=capture.nativeWords();int at=0;
        check(layout.floorY()==-8&&layout.across()==5&&layout.up()==4,"literal native corner dimensions");
        for(int source:new int[]{8,1})for(int z=0;z<5;z++)for(int x=0;x<5;x++)for(int y=0;y<4;y++)
            check(words[at++]==Float.floatToRawIntBits(source*100000f+(-16+x*4)*1000f+(32+z*4)*10f-8+y*8),
                    "native ordered corner word");
    }
    private static int rawDensity(String preset,long seed,int cx,int cz,int low,int height){
        var density=new TerrainDensity(preset,seed);
        var given=density.cpuCornerReference(cx,cz,low,height);
        var layout=given.layout();var words=given.nativeWords();
        check(words.length==layout.words()&&layout.index(0,1,2,1)==(layout.across()+1)*layout.up()+2,"native Z/X/Y layout");
        check(layout.floorY()==Math.floorDiv(low,layout.ys())*layout.ys(),"native floor division");
        check(layout.grids().stream().map(NativeTerrainCorners.Binding::node).distinct().count()==layout.grids().size(),"local grid uniqueness");
        for(int word:words)check(Float.isFinite(Float.intBitsToFloat(word)),"finite corner reference");
        // Exposed words are a copy; no mutation can change the frozen cut.
        words[0]=Integer.MIN_VALUE;
        int count=0;
        for(int at=0;at<height;at+=192){
            int size=Math.min(192,height-at);
            var volume=new TerrainNoise.Volume(16,size,16,cx*16,low+at,cz*16,1,1,1);
            var old=density.densityForBaseTerrain(density.context(),volume);
            var ref=density.densityForBaseTerrain(density.context(),volume,given);
            for(int i=0;i<old.length;i++){
                check(Float.floatToRawIntBits(old[i])==Float.floatToRawIntBits(ref[i]),"density corner "+preset+" "+i);
                count++;
            }
        }
        var volume=new TerrainNoise.Volume(16,Math.min(height,192),16,cx*16,low,cz*16,1,1,1);
        var foreign=new TerrainDensity(preset,seed+1);
        refuses(()->foreign.densityForBaseTerrain(foreign.context(),volume,given));
        refuses(()->density.densityForBaseTerrain(density.context(),new TerrainNoise.Volume(16,1,16,cx*16+16,low,cz*16,1,1,1),given));
        refuses(()->density.densityForBaseTerrain(density.context(),new TerrainNoise.Volume(16,1,16,cx*16,low+height,cz*16,1,1,1),given));
        var blended=density.context();blended.blendAccess(new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .5f;}public float offset(int x,int z){return .1f;}
            public float density(int x,int y,int z,float input){return input+.2f;}
        });
        refuses(()->density.densityForBaseTerrain(blended,volume,given));
        System.out.println(preset+" native "+layout.grids().size()+" grid(s), "+layout.across()+"x"+layout.up()+"x"+layout.across()+", "+layout.words()+" corner words, "+count+" raw f32");
        return count;
    }
    private static int terrain(String preset,long seed,int minY,int height,int cx,int cz){
        var owner=new NoiseTerrain(preset,seed);var level=new NoiseTerrain.Level(minY,height);
        var normal=owner.chunk(cx,cz,level);var reference=owner.chunkWithCpuCorners(cx,cz,level);
        int count=0,marks=0;
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            check(normal.worldSurface(x,z)==reference.worldSurface(x,z)&&normal.oceanFloor(x,z)==reference.oceanFloor(x,z),"heightmap "+preset);
            for(int y=minY;y<minY+height;y++){
                check(normal.state(x,y,z)==reference.state(x,y,z),"filled native corner "+preset+" "+x+","+y+","+z);count++;
            }
        }
        for(int sy=minY>>4;sy<(minY+height)>>4;sy++){
            check(normal.fluidUpdates(sy).equals(reference.fluidUpdates(sy)),"fluid mark order "+preset);
            marks+=normal.fluidUpdates(sy).size();
        }
        System.out.println(preset+" actual CPU reference: "+count+" block states, 512 heights, "+marks+" ordered fluid marks");
        return count;
    }
    public static void main(String[] args){
        nativeOrder();
        int density=rawDensity("overworld",42,-3,5,-64,384)+rawDensity("end",Long.MIN_VALUE,17,-39,3,40)
                +rawDensity("amplified",73,-7,-9,-61,43);
        String[] presets={"nether","end","caves","floating_islands","overworld","amplified","large_biomes"};
        int blocks=0;
        for(int i=0;i<presets.length;i++){
            int low=i<2?0:-64,height=i<2?256:384;
            blocks+=terrain(presets[i],42+i,low,height,-3-i,5+i);
        }
        System.out.println("D2619 CPU corner reference "+density+" raw f32, "+blocks+" blocks and all seven stock presets");
    }
}

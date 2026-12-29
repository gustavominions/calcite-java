package calcite.world;

import java.util.Arrays;

/** CPU reference only; no device is implied. Tests the producer and its consumer separately. */
public final class NativeFillReferenceTest {
    private static int blocks,marks,cells,carves;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void refuses(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid cut admitted");}
    private static int id(String s){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+s));}
    private static void compare(String preset,long seed,int cx,int cz,int bottom,int size) {
        var level=new NoiseTerrain.Level(bottom,size);
        var owner=new NoiseTerrain(preset,seed);
        var cut=owner.cpuFillReference(cx,cz,level);
        var result=owner.consumeCpuFill(cut,cx,cz,level);
        var expected=owner.chunk(cx,cz,level);
        int[] w=cut.nativeWords();var layout=cut.layout();var grid=cut.corners();
        int low=grid.low(),h=grid.height(),upper=low+h;
        int[] ids={id("air"),id(preset.equals("nether")?"netherrack":preset.equals("end")?"end_stone":"stone"),
                  id(preset.equals("end")?"air":preset.equals("nether")?"lava":"water"),id("lava")};
        int[] prefix=new TerrainDensity(preset,seed).cpuCornerReference(cx,cz,low,h).nativeWords();
        check(Arrays.equals(w,0,prefix.length,prefix,0,prefix.length),"corner prefix");
        check(layout.states()==prefix.length && layout.marks()==prefix.length+h*16
              && layout.markWords()==(h+31)/32 && layout.heights()==layout.marks()+layout.markWords()*256
              && layout.cells()==layout.heights()+512,"native offsets");
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            int[] top=new int[4];
            for(int y=bottom;y<bottom+size;y++) {
                int live=expected.state(x,y,z);check(result.chunk().state(x,y,z)==live,"decoded state");
                if(y>=low&&y<upper) {
                    int q=live==ids[0]?0:live==ids[1]?1:live==ids[3]?3:2;
                    check((w[layout.states()+(y-low)*16+z]>>>(x*2)&3)==q,"native state bits");
                    if(q!=0)top[q]=y-low+1;
                }
                blocks++;
            }
            int pos=layout.heights()+2*(x+z*16);
            check(w[pos]==(top[1]|top[2]<<16)&&w[pos+1]==top[3],"native category heights");
            check(result.chunk().oceanFloor(x,z)==expected.oceanFloor(x,z) &&
                  result.chunk().worldSurface(x,z)==expected.worldSurface(x,z),"decoded heights");
        }
        int[] flags=new int[256*layout.markWords()];
        for(int sy=bottom>>4;sy<(bottom+size)>>4;sy++) {
            var m=expected.fluidUpdates(sy);check(result.chunk().fluidUpdates(sy).equals(m),"ordered decoded fluid ticks");
            for(int p:m) {
                int x=p&15,z=p>>>8,y=(sy<<4)+(p>>4&15)-low;
                flags[(x*16+z)*layout.markWords()+(y>>5)]|=1<<(y&31);marks++;
            }
        }
        check(Arrays.equals(flags,0,flags.length,w,layout.marks(),layout.heights()),"native marks");
        if(layout.cellCount()!=0){
            int bx=cx<<4,bz=cz<<4,loGY=Math.floorDiv(low+1,12)-1,hiGY=Math.floorDiv(upper,12)+1;
            var aq=new TerrainAquifer(new TerrainDensity(preset,seed),seed,63,ids[0],ids[2],ids[3],ids[1],bx,low,bz,bx+15,upper-1,bz+15);
            check(aq.maximumSurface()==w[layout.cells()]&&layout.cellCount()==9*(hiGY-loGY+1),"aquifer extent/max");
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int gy=hiGY;gy>=loGY;gy--){
                int row=(gy-loGY)*9+(dz+1)*3+dx+1,at=layout.cells()+1+row*2;
                var stock=aq.gridStatus(cx+dx,gy,cz+dz);
                check(stock.level()==w[at]&&stock.block()==ids[w[at+1]],"native cell ordering");cells++;
            }
            // Real subsequent carving uses the seeded owner, never the producer's learned cache.
            var carve=owner.carveFluids(bx,low,bz,upper);
            for(int z=0;z<16;z+=3) for(int x=0;x<16;x+=3) for(int y=low;y<upper;y+=3) {
                check(result.fluids().at(bx+x,y,bz+z)==carve.at(bx+x,y,bz+z) &&
                    result.fluids().marks()==carve.marks(),"seeded aquifer carving");carves++;
            }
            int[] bad=w.clone();bad[layout.cells()]=1000001;refuses(()->NativeTerrainFill.checkWords(bad,layout,h));
            bad[layout.cells()]=0;bad[layout.cells()+2]=1;refuses(()->NativeTerrainFill.checkWords(bad,layout,h));
        }
        refuses(()->result.fluids().at((cx<<4)+16,low,cz<<4));
        refuses(()->result.fluids().at(cx<<4,upper,cz<<4));
        refuses(()->owner.consumeCpuFill(cut,cx+1,cz,level));
        refuses(()->new NoiseTerrain(preset,seed).consumeCpuFill(cut,cx,cz,level));
        refuses(()->NativeTerrainFill.checkWords(Arrays.copyOf(w,w.length-1),layout,h));
        int[] bad=w.clone();bad[layout.heights()]=h+1;refuses(()->NativeTerrainFill.checkWords(bad,layout,h));
        if(h%32!=0){bad[layout.heights()]=0;bad[layout.marks()+layout.markWords()-1]|=1<<(h%32);
            refuses(()->NativeTerrainFill.checkWords(bad,layout,h));}
    }
    public static void main(String[] args) {
        String[] all={"nether","end","caves","floating_islands","overworld","amplified","large_biomes"};
        for(int i=0;i<all.length;i++)compare(all[i],42+i,-3-i,5+i,i<2?0:-64,i<2?256:384);
        compare("overworld",42,-3,5,-48,16);
        check(marks>0 && cells>0 && carves>0,"no fluid evidence");
        System.out.println("stock fill: "+blocks+" raw/decoded block checks, "+marks+" ordered marks, "+
                cells+" grid cells, "+carves+" subsequent carve queries, seven presets and partial fill");
    }
}

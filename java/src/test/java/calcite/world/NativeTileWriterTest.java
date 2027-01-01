package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The writer's known rows, deferred aquifer points, physical Y/Z/X
 * layout, height retirement and mark order compared independently. */
public final class NativeTileWriterTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),STONE=SurfaceAssets.state("minecraft:stone"),
        WATER=SurfaceAssets.state("minecraft:water"),LAVA=SurfaceAssets.state("minecraft:lava");
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("foreign writer admitted");}
    private static TerrainAquifer aq(TerrainDensity d,long seed,int bx,int low,int bz,int h){
        return new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,low+h-1,bz+15,null);
    }
    private static List<List<Integer>> marks(int levelH){
        var a=new ArrayList<List<Integer>>();
        for(int i=0;i<levelH/16;i++)a.add(new ArrayList<>());
        return a;
    }
    private static int kind(int t,int y,int h){
        // Force an air-only tile and a trailing all-air band, plus
        // homogeneous solid/fluid, sign-only and real aquifer rows.
        if(t==0||y>=h-8)return TerrainAquifer.EARLY_FLUID_ROW|AIR;
        return switch((t+y/8)%8){
            case 0->TerrainAquifer.SOLID_ROW;
            case 1->TerrainAquifer.EARLY_FLUID_ROW|WATER;
            case 2->TerrainAquifer.EARLY_FLUID_ROW|LAVA;
            case 3->TerrainAquifer.EARLY_FLUID_ROW|AIR;
            case 4->AIR;
            case 5->WATER;
            default->TerrainAquifer.UNKNOWN_ROW;
        };
    }
    public static void main(String[] args){
        int[][] cases={{42,-48,-64,80,384},{3070,1200,-32,-1200,208},{191,-32,-48,48,16}};
        var s=new StockTileWriter.Scratch();
        long states=0,poison=0,signOnly=0,queued=0,marked=0,carve=0;
        for(var row:cases){
            int seed=row[0],bx=row[1],low=row[2],bz=row[3],h=row[4],levelMin=low-16,levelH=h+32;
            int words=levelH*256;
            int[] rows=new int[16*h];float[][] sample=new float[(h+191)/192][];
            for(int p=0;p<sample.length;p++){
                sample[p]=new float[256*Math.min(192,h-p*192)];Arrays.fill(sample[p],POISON);
            }
            for(int t=0;t<16;t++)for(int y=0;y<h;y++)rows[t*h+y]=kind(t,y,h);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<h;y++){
                int k=rows[((z>>2)*4+(x>>2))*h+y];
                if(TerrainAquifer.earlyRow(k)){poison++;continue;}
                int p=y/192,n=Math.min(192,h-p*192);
                float d=switch((x*13+z*7+y*3)%6){case 0->-.9f;case 1->-.125f;case 2->0f;case 3->-0f;default->.2f;};
                sample[p][(x*16+z)*n+y%192]=d;
                if(k!=TerrainAquifer.UNKNOWN_ROW)signOnly++;
                else if(!(d>0f))queued++;
            }
            var da=new TerrainDensity("overworld",seed,false);var db=new TerrainDensity("overworld",seed,false);
            var actualAq=aq(da,seed,bx,low,bz,h);var expectedAq=aq(db,seed,bx,low,bz,h);
            int[] actual=new int[words],expected=new int[words],f0=new int[256],f1=new int[256],w0=new int[256],w1=new int[256];
            Arrays.fill(actual,AIR);Arrays.fill(expected,AIR);Arrays.fill(f0,levelMin);Arrays.fill(f1,levelMin);Arrays.fill(w0,levelMin);Arrays.fill(w1,levelMin);
            var a0=marks(levelH);var a1=marks(levelH);
            StockTileWriter.fill(sample,rows,h,bx,low,bz,levelMin,STONE,AIR,actual,f0,w0,da,actualAq,a0,s);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=h-1;y>=0;y--){
                int rowKind=rows[((z>>2)*4+(x>>2))*h+y],by=low+y,id;
                if(TerrainAquifer.earlyRow(rowKind)){
                    id=rowKind==TerrainAquifer.SOLID_ROW?STONE:rowKind&~TerrainAquifer.EARLY_FLUID_ROW;
                    expectedAq.clearMark();
                }else{
                    int p=y/192,n=Math.min(192,h-p*192);
                    float d=sample[p][(x*16+z)*n+y%192];
                    if(rowKind!=TerrainAquifer.UNKNOWN_ROW){id=d>0f?STONE:rowKind;expectedAq.clearMark();}
                    else id=expectedAq.substance(bx+x,by,bz+z,d);
                }
                int c=(z<<4)|x;
                expected[((by-levelMin)<<8)|c]=id;
                if(id!=AIR)w1[c]=Math.max(w1[c],by+1);
                if(id==STONE)f1[c]=Math.max(f1[c],by+1);
                if(expectedAq.marksFluid())a1.get((by-levelMin)>>4).add(x|((by&15)<<4)|(z<<8));
            }
            check(Arrays.equals(actual,expected)&&Arrays.equals(f0,f1)&&Arrays.equals(w0,w1)&&a0.equals(a1),"physical row/height/mark mismatch "+h);
            check(actualAq.marksFluid()==expectedAq.marksFluid(),"last query mark mismatch");
            states+=words;for(var section:a0)marked+=section.size();
            // Deferred query order may differ inside a tile; the learned
            // aquifer must still reproduce the ordinary later carve.
            for(int x=0;x<16;x+=3)for(int z=0;z<16;z+=3)for(int y=h-1;y>=0;y-=5){
                int a=actualAq.substance(bx+x,low+y,bz+z,0f),b=expectedAq.substance(bx+x,low+y,bz+z,0f);
                check(a==b&&actualAq.marksFluid()==expectedAq.marksFluid(),"later carve mismatch");carve++;
            }
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<h;y++){
                int k=rows[((z>>2)*4+(x>>2))*h+y];
                if(TerrainAquifer.earlyRow(k)){
                    int p=y/192,n=Math.min(192,h-p*192);
                    check(Float.floatToRawIntBits(sample[p][(x*16+z)*n+y%192])==Float.floatToRawIntBits(POISON),"proved density changed");
                }
            }
            reject(()->StockTileWriter.fill(sample,rows,h,bx+16,low,bz,levelMin,STONE,AIR,actual,f0,w0,da,actualAq,a0,s));
            reject(()->StockTileWriter.fill(sample,rows,h,bx,low,bz,levelMin,STONE,AIR,actual,f0,w0,db,actualAq,a0,s));
            reject(()->StockTileWriter.fill(sample,new int[rows.length-1],h,bx,low,bz,levelMin,STONE,AIR,actual,f0,w0,da,actualAq,a0,s));
        }
        check(queued>0&&marked>0&&poison>0&&signOnly>0&&carve>0,"incomplete synthetic writer coverage");
        System.out.printf("%d physical padded block states; %d poison proved / %d sign-only / %d queued aquifer slots; %d exact flow marks, %d subsequently identical carve queries, 9 refusal controls%n",states,poison,signOnly,queued,marked,carve);
    }
}

package calcite.world;
public final class StockColumnGridTest {
 public static void main(String[] args) {
  long count=0;
  for(String key:new String[]{"overworld","amplified","large_biomes"})for(long seed:new long[]{0,1,-1,Long.MIN_VALUE,Long.MAX_VALUE}){
   var density=new TerrainDensity(key,seed);
   for(int x:new int[]{-30000000,-17,-4,-3,-2,-1,0,1,2,3,4,29999980}) for(int z:new int[]{-5,-4,0,1,2,3,4}) for(int low:new int[]{-64,0,192}){
    var v=new TerrainNoise.Volume(1,low==-64?384:128,1,x,low,z,1,1,1);
    float[] a=density.densityVolume(density.context(),v), b=density.densityForBaseTerrain(density.context(),v);
    for(int i=0;i<a.length;i++){if(Float.floatToRawIntBits(a[i])!=Float.floatToRawIntBits(b[i]))throw new AssertionError(key+" "+seed+" "+x+" "+z+" "+(low+i)+" "+a[i]+" "+b[i]); count++;}
   }
  }
  System.out.println("stock column raw equal: "+count);
 }
}

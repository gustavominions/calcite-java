package calcite.world;
import java.util.Random;
public final class MonotoneSkyFloorTest {
 public static void main(String[] args){
  long checked=0,admitted=0;
  for(long seed:new long[]{0,73,-1,Long.MIN_VALUE,Long.MAX_VALUE,-7365753926806909212L}){
   var r=new ClimateRouter("overworld",seed,true);var c=r.context();var random=new Random(seed);
   OverworldDenseGrid.Corner corner=(node,x,y,z)->{r.terrainValue(c,0,x,0,z,false);return c.asVolume(node,x,y,z);};
   for(int i=0;i<30;i++){
    int x=i==0?-29_999_984:i==1?29_999_968:(random.nextInt(-1000,1001)<<4);
    int z=i==0?29_999_968:i==1?-29_999_984:(random.nextInt(-1000,1001)<<4);
    for(int low:new int[]{-64,128}){
     var v=new TerrainNoise.Volume(16,192,16,x,low,z,1,1,1);
     int floor=OverworldDenseGrid.monotoneSkyFloor(v,64,corner);
     if(floor>=low+192)continue;admitted++;
     for(int y=floor;y<=low+192;y+=8)for(int dx=0;dx<=16;dx+=4)for(int dz=0;dz<=16;dz+=4){
      float d=corner.sample(557,x+dx,y,z+dz);
      if(!(d<0f))throw new AssertionError(seed+" "+x+" "+y+" "+z+" "+d);checked++;
     }
    }
   }
  }
  if(admitted==0)throw new AssertionError("no proof exercised");
  System.out.println("monotone sky "+admitted+" admitted volumes, "+checked+" independently sampled negative main corners");
 }
}

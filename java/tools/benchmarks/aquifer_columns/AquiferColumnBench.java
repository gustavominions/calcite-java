package calcite.world;
import java.util.*;
import java.security.*;
public final class AquiferColumnBench {
    static TerrainAquifer make(long seed, boolean legacy){
        return new TerrainAquifer(new TerrainDensity("overworld",seed,legacy),seed,63,0,2,3,1,
            -32,-64,-32,31,319,31);
    }
    static long sample(TerrainAquifer a,boolean shuffled,int count, MessageDigest digest){
        long acc=0xcbf29ce484222325L;
        for(int i=0;i<count;i++){
            int cell=(i/384)&4095;
            int x=(shuffled?(i*131)&63:cell&63)-32;
            int z=(shuffled?(i*17/3)&63:(cell>>6)&63)-32;
            int y=319-(i%384);
            float density=i%17==0?.05f:-(i%11)*.03125f;
            int state=a.substance(x,y,z,density), mark=a.marksFluid()?1:0;
            acc=(acc^state)*0x100000001b3L;acc=(acc^mark)*0x100000001b3L;
            if(digest!=null){digest.update((byte)(state>>24));digest.update((byte)(state>>16));digest.update((byte)(state>>8));digest.update((byte)state);digest.update((byte)mark);}
        }
        return acc;
    }
    public static void main(String[] args)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        for(long seed:new long[]{0,1,-1,7691288805808601729L})for(boolean legacy:new boolean[]{false,true}){
            var a=make(seed,legacy);sample(a,false,98304,digest);sample(a,true,98304,digest);
        }
        System.out.println("exact="+HexFormat.of().formatHex(digest.digest()));
        var a=make(7691288805808601729L,false);long acc=0;
        for(int j=0;j<3;j++)acc=(acc^sample(a,false,196608,null))*0x100000001b3L;
        long[] times=new long[7];
        for(int j=0;j<times.length;j++){long t=System.nanoTime();acc=(acc^sample(a,false,196608,null))*0x100000001b3L;times[j]=System.nanoTime()-t;}
        Arrays.sort(times);System.out.println("median_ns="+times[3]+" checksum="+Long.toUnsignedString(acc));
    }
}

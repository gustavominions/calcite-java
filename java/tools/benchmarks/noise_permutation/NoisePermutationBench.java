package calcite.world;
import java.util.*;
import java.io.*;
import java.security.*;
public final class NoisePermutationBench {
    static long mix(long acc,long n){return (acc ^ n)*0x100000001b3L;}
    static NoiseLattice[] tables(int num){
        var a=new NoiseLattice[num];
        for(int i=0;i<num;i++)a[i]=new NoiseLattice((i&1)==0?new WorldgenRandom.Legacy(i-100):new WorldgenRandom.Xoroshiro(i-100),(i&2)!=0);
        return a;
    }
    static long round(NoiseLattice[] tables,int count){
        long acc=0xcbf29ce484222325L;
        for(int i=0;i<count;i++){
            var n=tables[i&(tables.length-1)];
            double x=(i%137-68)*.178123,y=(i%79-39)*.1135,z=(i%953-476)*.03231;
            acc=mix(acc,Float.floatToRawIntBits(n.perlin(x,y,z,(i&4)==0,.17,(i&8)==0)));
            acc=mix(acc,Float.floatToIntBits(n.simplex(x,y,z)));
            acc=mix(acc,Double.doubleToLongBits(n.simplex(x,z)));
        }
        return acc;
    }
    static String exact() throws Exception{
        var out=new ByteArrayOutputStream();
        try(var data=new DataOutputStream(out)){
            double[] points={0,-0.0,1,-1,Math.nextDown(1.0),Math.nextUp(-1.0),Math.nextDown(0x1.0p24),-0x1.0p24,0x1.0p25,-0x1.0p25,Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
            long[] seeds={0,1,-1,Long.MIN_VALUE,Long.MAX_VALUE,1234567,-8471298};
            for(long seed:seeds)for(int kind=0;kind<2;kind++)for(int off=0;off<2;off++){
                WorldgenRandomBits rng=kind==0?new WorldgenRandom.Legacy(seed):new WorldgenRandom.Xoroshiro(seed);
                var n=new NoiseLattice(rng,off!=0);
                for(double x:points)for(double y:points)for(double z:points){
                    data.writeInt(Float.floatToIntBits(n.perlin(x,y,z,false,.17,false)));
                    data.writeInt(Float.floatToIntBits(n.perlin(x,y,z,true,.17,true)));
                    data.writeInt(Float.floatToIntBits(n.simplex(x,y,z)));
                    data.writeLong(Double.doubleToLongBits(n.simplex(x,z)));
                }
                data.writeLong(rng.nextLong());
            }
        }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toByteArray()));
    }
    public static void main(String[] args)throws Exception{
        System.out.println("exact="+exact());
        var tables=tables(128);
        long digest=0;
        for(int j=0;j<5;j++)digest^=round(tables,200000);
        long[] times=new long[7];
        for(int j=0;j<times.length;j++){long t=System.nanoTime();digest^=round(tables,400000);times[j]=System.nanoTime()-t;}
        Arrays.sort(times);System.out.println("median_ns="+times[times.length/2]+" checksum="+Long.toUnsignedString(digest));
    }
}

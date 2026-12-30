package calcite.world;

import java.util.Arrays;
import java.util.Random;

/** The exact default zlib format, including its real bounded-output refusal. */
public final class StockTerrainEncodingBoundTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var random=new Random(42);long rawBytes=0,packedBytes=0;
        for(int n:new int[]{1,388,450,65536,500000,900000}){
            for(boolean noise:new boolean[]{false,true}){
                byte[] raw=new byte[n];if(noise)random.nextBytes(raw);
                int limit=(int)Math.min(255L*AnvilRegionFile.SECTOR_BYTES-5,n+((n+7L)>>>3)+((n+63L)>>>6)+64);
                byte[] expected=AnvilCompression.DEFLATE.compress(raw),bounded=AnvilCompression.DEFLATE.compressDeflateBounded(raw,limit);
                check(Arrays.equals(expected,bounded)&&Arrays.equals(raw,AnvilCompression.DEFLATE.decompress(bounded)),"bounded zlib differs");
                if(expected.length>1){
                    try{AnvilCompression.DEFLATE.compressDeflateBounded(raw,expected.length-1);throw new AssertionError("actual encoded size cap accepted");}
                    catch(AnvilCompression.SizeLimit refused){check(refused.getMessage().contains("reservation"),refused.toString());}
                }
                rawBytes+=n;packedBytes+=bounded.length;
            }
        }
        // Conservative raw admission does not newly admit large compressible
        // source bodies; physical identity/codec checks remain in the owner.
        check(StockTerrainPeriodicCut.reserve(new StockTerrainPeriodicCut.Row(null,new byte[1],new byte[900000]))>0,"ordinary inline raw reservation");
        check(StockTerrainPeriodicCut.reserve(new StockTerrainPeriodicCut.Row(null,new byte[1],new byte[1048576]))==-1,"large raw should use old synchronous fallback");
        System.out.println("12 exact default-zlib bodies; "+rawBytes+" raw/"+packedBytes+" encoded bytes, actual one-byte-short output limits refused");
    }
}

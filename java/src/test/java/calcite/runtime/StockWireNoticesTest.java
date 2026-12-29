package calcite.runtime;

import calcite.game.BlockPos;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** The exact seven native notification centers, including collisions and
 * unsigned spread across wrapped negative/positive BlockPos hashes. */
public final class StockWireNoticesTest {
    private static final String NATIVE="46f2de35e3923d1aca009d41cf53d1eb63d84fef04aa9d33b5e1c98bc0a3637c";
    public static void main(String[] args)throws Exception{
        var out=new StringBuilder();
        int cases=0;
        for(int x=-17;x<18;x++)for(int y:new int[]{-64,8,319})for(int z:new int[]{-29999983,-33,0,33,29999983}){
            var p=new BlockPos(x,y,z);out.append(x).append(',').append(y).append(',').append(z).append('|');
            int[] count={0};
            StockWireNotices.around(p,(at,origin)->{
                if(!java.util.Objects.equals(origin,at.equals(p)?null:p))throw new AssertionError("native wire source origin");
                if(count[0]++>0)out.append(';');
                out.append(at.x()-p.x()).append(',').append(at.y()-p.y()).append(',').append(at.z()-p.z()).append(',').append(origin==null?0:1);
            });
            if(count[0]!=7)throw new AssertionError("native seven notice centers");
            out.append('\n');cases++;
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(StandardCharsets.UTF_8)));
        if(cases!=525||!hash.equals(NATIVE))throw new AssertionError("native wire order "+hash);
        System.out.println(cases+" native wire orders / "+(cases*7)+" centers, SHA-256 "+hash);
    }
}

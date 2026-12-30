package calcite.world;

import calcite.data.JsonReader;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Actual pinned native raw density volumes, including regular and singleton axes. */
public final class NativeStockFiveGridTest {
    public static void main(String[] args)throws Exception{
        try(InputStream in=Objects.requireNonNull(NativeStockFiveGridTest.class.getResourceAsStream("/native-stock-five-grid/cases.json"))){
            var rows=ClimateRouter.list(JsonReader.parseFrame(new String(in.readAllBytes(),StandardCharsets.UTF_8)));
            int words=0,wrong=0;
            for(Object raw:rows){
                var row=SurfaceAssets.map(raw);var box=ClimateRouter.list(row.get("box"));
                int[] b=box.stream().mapToInt(SurfaceAssets::i).toArray();
                var v=new TerrainNoise.Volume(b[0],b[1],b[2],b[3],b[4],b[5],b[6],b[7],b[8]);
                var d=new TerrainDensity(SurfaceAssets.text(row.get("setting")),Long.parseLong(SurfaceAssets.text(row.get("seed"))));
                float[] data=d.densityVolume(d.context(),v);var bytes=ByteBuffer.allocate(data.length*4);
                for(float x:data)bytes.putInt(Float.floatToRawIntBits(x));
                String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.array()));
                boolean match=bytes.capacity()==SurfaceAssets.i(row.get("bytes"))&&sha.equals(row.get("sha256"));
                if(!match){wrong++;System.err.println("native raw case "+row.get("id")+" differs "+sha);}
                words+=data.length;
            }
            System.out.printf("native five-grid density: %d frames, %d raw words, %d differing frames%n",rows.size(),words,wrong);
            if(rows.size()!=36||words!=891648||wrong!=0)throw new AssertionError("native five-grid witness");
        }
    }
}

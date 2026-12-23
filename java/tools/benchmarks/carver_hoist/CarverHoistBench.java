package calcite.world;

import calcite.data.JsonReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class CarverHoistBench {
    public static void main(String[] args)throws Exception{
        Map<?,?> row;
        try(var raw=Objects.requireNonNull(CarverHoistBench.class.getResourceAsStream("/calcite/oracle/carver-synthetic-fixtures.json"))){
            var fixtures=(List<?>)JsonReader.parseFrame(new String(raw.readAllBytes(),StandardCharsets.UTF_8));
            row=(Map<?,?>)((Map<?,?>)fixtures.getFirst()).get("source");
        }
        var shape=ClimateRouter.list(row.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var bounds=new CarverProviders.Bounds(-64,384,63);
        var source=ClimateRouter.list(row.get("carvers")).stream().map(CarvingGeometry::parse).toList();
        var ops=ClimateRouter.list(row.get("ops"));
        long seed=Long.parseLong(SurfaceAssets.text(row.get("seed")));
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int rep=-4;rep<8;rep++){
            long b=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime();
            var result=new ByteArrayOutputStream();
            try(var bytes=new DataOutputStream(result)){
                for(var item:ops){
                    var step=ClimateRouter.list(item);
                    int x=SurfaceAssets.i(step.get(1)),z=SurfaceAssets.i(step.get(2));
                    var mask=CarvingGeometry.generate(seed,x,z,level,bounds,false,(cx,cz)->source);
                    long[] words=mask.words();
                    bytes.writeInt(words.length);
                    for(long word:words)bytes.writeLong(word);
                }
            }
            var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(result.toByteArray()));
            if(!hash.equals("601379ec2095dcff9d8b97c96ba3b07295368e9b0953547f6603a0a53c2b45ca"))throw new AssertionError(hash);
            if(rep>=0)System.out.printf("%d %d %s%n",bean.getCurrentThreadCpuTime()-cpu,bean.getCurrentThreadAllocatedBytes()-b,hash);
        }
    }
}

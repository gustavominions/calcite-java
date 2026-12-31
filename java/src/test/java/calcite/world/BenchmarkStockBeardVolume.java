package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Paired same-source root contribution, plus real stock pre-surface fill. */
public final class BenchmarkStockBeardVolume {
    private static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static volatile long sink;
    record Timing(double wall,double cpu,long allocated,long checksum){}
    record Volume(StructureBeardifier beard,TerrainNoise.Volume volume,float[] expected){}
    record Filled(StockBeardVolumeTest.TerrainCase test,NoiseTerrain generator){}
    private static long cpu(){return CPU.getCurrentThreadCpuTime();}
    private static long allocation(){return CPU.getThreadAllocatedBytes(Thread.currentThread().threadId());}
    private static void add(Volume row,float[] out,boolean bulk){
        if(bulk){if(!row.beard.addTo(out,row.volume))throw new AssertionError("supported stock volume");}
        else StockBeardVolumeTest.scalar(row.beard,out,row.volume);
    }
    private static NoiseTerrain.Chunk fill(Filled row,boolean bulk){
        var p=row.test.pos();NoiseTerrain.DensityAdjustment b=bulk?row.test.beard():row.test.beard()::value;
        return row.generator.chunk(p.x(),p.z(),row.test.level(),b);
    }
    private static Timing volumes(List<Volume> cases,boolean bulk,int reps){
        long hash=0,a=allocation(),t=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var row:cases){
            var out=new float[row.volume.size()];add(row,out,bulk);
            // Consume all f32 outputs in the same order on both paths.
            for(float f:out)hash=Long.rotateLeft(hash,3)^Float.floatToRawIntBits(f);
        }
        return new Timing((System.nanoTime()-start)*1e-6,(cpu()-t)*1e-6,allocation()-a,hash);
    }
    private static Timing filled(List<Filled> cases,boolean bulk){
        long hash=0,a=allocation(),t=cpu(),start=System.nanoTime();
        for(var row:cases){
            var c=fill(row,bulk);
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                hash=Long.rotateLeft(hash,3)^c.worldSurface(x,z)^c.oceanFloor(x,z);
            for(int sy=c.level().minY()>>4;sy<c.level().topExclusive()>>4;sy++)hash=Long.rotateLeft(hash,3)^c.fluidUpdates(sy).size();
        }
        return new Timing((System.nanoTime()-start)*1e-6,(cpu()-t)*1e-6,allocation()-a,hash);
    }
    private static void print(String stage,int r,Timing t){
        sink=t.checksum();System.out.printf(Locale.ROOT,"%s %d %.4f %.4f %d %d%n",stage,r,t.wall(),t.cpu(),t.allocated(),t.checksum());
    }
    public static void main(String[] args)throws Exception{
        var cases=StockBeardVolumeTest.cases();boolean bulk=args[0].equals("bulk");
        var stress=cases.volumes().stream().map(r->new Volume(r.beard(),r.volume(),r.filled())).toList();
        var fills=cases.terrain().stream().map(r->new Filled(r,new NoiseTerrain(r.preset(),r.seed()))).toList();
        var stock=new ArrayList<Volume>();
        for(var row:cases.terrain()){
            int low=row.level().minY(),height=row.preset().equals("nether")?128:row.level().height();
            for(int y=0;y<height;y+=192){
                var v=new TerrainNoise.Volume(16,Math.min(192,height-y),16,row.pos().x()<<4,low+y,row.pos().z()<<4,1,1,1);
                var a=new float[v.size()];StockBeardVolumeTest.scalar(row.beard(),a,v);stock.add(new Volume(row.beard(),v,a));
            }
        }
        for(var row:stress){var a=new float[row.volume.size()];add(row,a,bulk);StockBeardVolumeTest.same(row.expected,a,"complete native stress bytes");}
        for(var row:stock){var a=new float[row.volume.size()];add(row,a,bulk);StockBeardVolumeTest.same(row.expected,a,"exact production cut contributions");}
        for(var row:fills)StockBeardVolumeTest.check(Arrays.equals(row.test.blocks(),fill(row,bulk).copyBlocks()),"actual native normalized full density fill");
        for(int i=0;i<3;i++){sink=volumes(stock,bulk,20).checksum();sink=volumes(stress,bulk,2).checksum();sink=filled(fills,bulk).checksum();}
        for(int i=0;i<5;i++){
            print("stock-volume",i,volumes(stock,bulk,20));
            print("native-volume-stress",i,volumes(stress,bulk,2));
            print("stock-base-fill",i,filled(fills,bulk));
        }
    }
}

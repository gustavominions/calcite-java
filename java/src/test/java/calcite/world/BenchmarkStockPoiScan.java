package calcite.world;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** A/B the actual fresh-slot scan destination, and the existing read/
 * reconcile plan on the same physical prior sidecars (no writes timed). */
public final class BenchmarkStockPoiScan {
    record Receipt(boolean may,PoiChunkData.Slots points){}
    static volatile Receipt scanned;
    static volatile Optional<StockPoiUpdates.Plan> planned;
    static Receipt scan(RuntimePalette p,ChunkPos at,int sy,boolean mapped){
        var slots=new PoiChunkData.Slots();
        if(mapped){
            var row=StockPoiScan.scan(p,at,sy);
            for(var r:row.points())slots.putNew(r);
            return new Receipt(row.may(),slots);
        }
        boolean has=p.counts().stream().anyMatch(c->StockPoiStates.type(c.value())>=0);
        if(has)for(int z=0;z<16;z++)for(int y=0;y<16;y++)for(int x=0;x<16;x++){
            int type=StockPoiStates.type(p.get(x,y,z));
            if(type>=0)slots.putNew(StockPoiStates.record((at.x()<<4)+x,(sy<<4)+y,(at.z()<<4)+z,type));
        }
        return new Receipt(has||p.bits()>8,slots);
    }
    static void source(List<NativeStockPoiScanTest.Frame> frames,List<List<RuntimePalette>> palettes,boolean mapped,int passes){
        for(int n=0;n<passes;n++)for(int f=0;f<frames.size();f++){
            var s=frames.get(f).scene();var states=palettes.get(f);
            for(int section=0;section<s.sections();section++)scanned=scan(states.get(section),s.pos(),(s.bottom()>>4)+section,mapped);
        }
    }
    static void plans(List<NativeStockPoiScanTest.Physical> files,int passes)throws IOException{
        for(int n=0;n<passes;n++)for(var file:files)planned=NativeStockPoiScanTest.plan(file);
    }
    public static void main(String[] args)throws Exception{
        boolean mapped=args[0].equals("--mapped");
        var frames=NativeStockPoiScanTest.frames();
        var palettes=frames.stream().map(f->NativeStockPoiScanTest.palettes(f.scene(),false)).toList();
        var dir=Files.createTempDirectory("bench-stock-poi-scan");
        try{
            var files=new ArrayList<NativeStockPoiScanTest.Physical>();
            for(int f=0;f<frames.size();f++)files.add(NativeStockPoiScanTest.physical(frames.get(f),dir,palettes.get(f)));
            var cpu=ManagementFactory.getThreadMXBean();var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
            source(frames,palettes,mapped,30);plans(files,5);
            for(int phase=0;phase<2;phase++){
                var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocations=new ArrayList<Long>();
                for(int batch=0;batch<8;batch++){
                    long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
                    if(phase==0)source(frames,palettes,mapped,12);else plans(files,2);
                    walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocations.add(alloc.getThreadAllocatedBytes(tid)-a);
                }
                System.out.println("phase="+phase+" wall="+walls+" cpu="+cpus+" alloc="+allocations);
            }
            var bytes=new ByteArrayOutputStream();var data=new DataOutputStream(bytes);
            for(int f=0;f<frames.size();f++){
                var s=frames.get(f).scene();var states=palettes.get(f);
                for(int j=0;j<s.sections();j++){
                    var row=scan(states.get(j),s.pos(),(s.bottom()>>4)+j,mapped);
                    data.writeBoolean(row.may);
                    var points=row.points.writeOrder();data.writeInt(points.size());
                    for(var r:points){data.writeInt(r.x());data.writeInt(r.y());data.writeInt(r.z());data.writeUTF(r.type());data.writeInt(r.freeTickets());}
                }
                var plan=NativeStockPoiScanTest.plan(files.get(f));
                var before=frames.get(f).before();var after=frames.get(f).after();
                NativeStockPoiScanTest.same(NativeStockPoiScanTest.read(files.get(f).poi(),s.pos()),before,"bench prior");
                NativeStockPoiScanTest.same(plan.map(StockPoiUpdates.Plan::after).orElse(null),after,"bench plan");
                data.writeInt(after==null?0:after.length);if(after!=null)data.write(after);
            }
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
            NativeStockPoiScanTest.eq(sha,"c18ff607935facebb01e9358aef62a8d9740f824781b8b15547fbac37976fe3b");
            System.out.println("state="+sha);
        }finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

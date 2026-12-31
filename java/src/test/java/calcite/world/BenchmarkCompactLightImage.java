package calcite.world;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Controlled local immutable snapshot/filter/encode A/B. Run the same
 * class against the old and candidate production ChunkPacket/NibbleLayer. */
public final class BenchmarkCompactLightImage {
    record Body(ChunkPos at,List<NibbleLayer> sky,List<NibbleLayer> block,BitSet wantedSky,BitSet wantedBlock){}
    record Images(ChunkPacket.Light full,ChunkPacket.Light part){}
    record Encoded(byte[] full,byte[] part){}
    static volatile Images receipt;
    static volatile Encoded encoded;
    static List<Body> bodies(){
        var out=new ArrayList<Body>();
        for(int p=0;p<12;p++){
            var sky=new ArrayList<NibbleLayer>();var block=new ArrayList<NibbleLayer>();
            var ws=new BitSet();var wb=new BitSet();
            for(int i=0;i<26;i++){
                // Ordinary 26-layer stock column images: full sky above
                // terrain, sparse/horizontal transition, few block emitters.
                if(p!=11){
                    var daylight=p==10?NibbleLayer.fromBytes(StockCompactLightImageTest.dense(i+p)):
                            i<4+p%4?new NibbleLayer(0):i==4+p%4?NibbleLayer.fromBytes(StockCompactLightImageTest.horizontal()):
                            i==5+p%4?NibbleLayer.fromBytes(StockCompactLightImageTest.sparse(p+i)):new NibbleLayer(15);
                    sky.add(daylight);
                }
                var dark=p==10?NibbleLayer.fromBytes(StockCompactLightImageTest.dense(i+p)):
                        i%11==p%11?NibbleLayer.fromBytes(StockCompactLightImageTest.sparse(i+p)):
                        i%13==p%13?NibbleLayer.fromBytes(StockCompactLightImageTest.dense(i+p)):
                        i%7==0?null:new NibbleLayer(0);
                block.add(dark);
                if((i+p)%4==0)ws.set(i);
                if((i+2*p)%4==0)wb.set(i);
            }
            out.add(new Body(new ChunkPos(p-7,32-p),sky,block,ws,wb));
        }
        return out;
    }
    static Images create(Body b){
        var full=ChunkPacket.Light.fromLayers(b.sky,b.block);
        return new Images(full,full.sections(b.wantedSky,b.wantedBlock));
    }
    static Encoded encode(Body b,Images i)throws Exception{
        return new Encoded(new ChunkPacket.LightUpdate(b.at,i.full).encode(),new ChunkPacket.LightUpdate(b.at,i.part).encode());
    }
    static void phase(int kind,List<Body> bodies,List<Images> stored,int passes)throws Exception{
        for(int n=0;n<passes;n++)for(int j=0;j<bodies.size();j++){
            var body=bodies.get(j);
            switch(kind){
                case 0 -> receipt=create(body);
                case 1 -> encoded=encode(body,receipt=create(body));
                case 2 -> encoded=encode(body,stored.get(j));
                default -> throw new AssertionError(kind);
            }
        }
    }
    static int payload(ChunkPacket.Light image)throws Exception{
        try{return (int)ChunkPacket.Light.class.getDeclaredMethod("retainedPayloadBytes").invoke(image);}
        catch(NoSuchMethodException old){return image.sky().stream().mapToInt(a->a.length).sum()+image.block().stream().mapToInt(a->a.length).sum();}
    }
    public static void main(String[] args)throws Exception{
        var bodies=bodies();var stored=bodies.stream().map(BenchmarkCompactLightImage::create).toList();
        var cpu=ManagementFactory.getThreadMXBean();var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        for(int n=0;n<3;n++)for(int phase=0;phase<3;phase++)phase(phase,bodies,stored,40);
        for(int phase=0;phase<3;phase++){
            var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocated=new ArrayList<Long>();
            for(int batch=0;batch<8;batch++){
                long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
                phase(phase,bodies,stored,24);
                walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocated.add(alloc.getThreadAllocatedBytes(tid)-a);
            }
            System.out.println("phase="+phase+" wall="+walls+" cpu="+cpus+" alloc="+allocated);
        }
        var digest=MessageDigest.getInstance("SHA-256");int full=0,part=0;
        for(int j=0;j<bodies.size();j++){
            var i=create(bodies.get(j));var e=encode(bodies.get(j),i);
            digest.update(e.full);digest.update(e.part);full+=payload(i.full);part+=payload(i.part);
        }
        String state=HexFormat.of().formatHex(digest.digest());
        StockCompactLightImageTest.eq(state,"e5e3dd8b07e9107679e5287a22d2223fba6c841475079bf9840bcf63adc11430");
        System.out.println("state="+state+" full="+full+" part="+part);
    }
}

package calcite.world;

import calcite.wire.NbtCodec.*;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * Whole admitted stock cut: ordinary generic reference versus normal
 * native-aligned cohort, through the identical existing FULL and packet
 * finish. One cold physical Anvil reopen per trial outside the generation
 * timer. This measures single-worker Java-vs-Java, never whole server TPS.
 */
public final class BenchmarkStockBiomeCohort {
    private static final ChunkPos AT=new ChunkPos(3,1);
    private static final long TIME=42L;
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

    private static StockWorldGeneration generator(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }

    private record Trial(long wall,long processCpu,long threadCpu,long alloc,long cold,int steps,byte[] full,byte[] packet){}
    private static Trial once(StockWorldGeneration src,boolean nativeOrder,ThreadMXBean thread,OperatingSystemMXBean proc,Path output)throws Exception{
        long tid=Thread.currentThread().threadId();
        long a0=thread.getThreadAllocatedBytes(tid),t0=thread.getCurrentThreadCpuTime(),p0=proc.getProcessCpuTime(),w0=System.nanoTime();
        var cohort=nativeOrder?src.beginOrdinaryFresh(AT):src.begin(AT);
        int steps=0;
        while(cohort.advance())steps++;
        if(steps!=(nativeOrder?344:319))throw new AssertionError("unexpected actual stages "+steps);
        var body=FreshStockLighting.finish(AT,cohort.take().orElseThrow(),true,TICKS,TIME);
        byte[] full=body.document().bytes(),packet=body.full().packet().encode();
        long wall=System.nanoTime()-w0,processCpu=proc.getProcessCpuTime()-p0,threadCpu=thread.getCurrentThreadCpuTime()-t0,
                alloc=thread.getThreadAllocatedBytes(tid)-a0;
        if(wall<0||processCpu<0||threadCpu<0||alloc<0)throw new AssertionError("invalid timing counters");
        Path coldDir=Files.createTempDirectory(output,"cold-");
        long cold;
        try{
            long c0=System.nanoTime();
            try(var region=AnvilRegionFile.open(coldDir,AT.regionX(),AT.regionZ(),true)){
                region.write(AT,full,AnvilCompression.DEFLATE,(int)TIME);
            }
            byte[] read;
            try(var region=AnvilRegionFile.openReadOnly(coldDir,AT.regionX(),AT.regionZ())){
                read=region.read(AT).orElseThrow();
            }
            cold=System.nanoTime()-c0;
            if(!Arrays.equals(read,full))throw new AssertionError("cold FULL differs");
        }finally{try(var files=Files.walk(coldDir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return new Trial(wall,processCpu,threadCpu,alloc,cold,steps,full,packet);
    }

    private static String sha(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    public static void main(String[] args)throws Exception{
        if(args.length!=5||!Set.of("A","B").contains(args[0]))
            throw new IllegalArgumentException("A|B warm measured verified-assets-dir output-dir");
        int warm=Integer.parseInt(args[1]),measured=Integer.parseInt(args[2]);
        if(warm<0||measured<1)throw new IllegalArgumentException("invalid trial count");
        var src=generator(Path.of(args[3]));
        var output=Path.of(args[4]);Files.createDirectories(output);
        var thread=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        var process=ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        if(!thread.isThreadAllocatedMemorySupported()||!thread.isThreadCpuTimeSupported()||process==null)
            throw new AssertionError("required timing/alloc counters unavailable");
        thread.setThreadAllocatedMemoryEnabled(true);thread.setThreadCpuTimeEnabled(true);
        byte[] firstFull=null,firstPacket=null;
        System.out.println("variant,phase,trial,wall_ns,process_cpu_ns,thread_cpu_ns,allocated_bytes,cold_ns,steps,full_bytes,packet_bytes,full_sha256,packet_sha256");
        for(int i=-warm;i<measured;i++){
            var trial=once(src,args[0].equals("B"),thread,process,output);
            if(firstFull==null){
                firstFull=trial.full;firstPacket=trial.packet;
                Files.write(output.resolve("full.nbt"),firstFull);
                Files.write(output.resolve("packet.bin"),firstPacket);
            }else if(!Arrays.equals(firstFull,trial.full)||!Arrays.equals(firstPacket,trial.packet))
                throw new AssertionError("warm/measured body changed");
            System.out.printf(Locale.ROOT,"%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s,%s%n",
                    args[0],i<0?"warm":"measured",i,trial.wall,trial.processCpu,trial.threadCpu,trial.alloc,trial.cold,trial.steps,
                    trial.full.length,trial.packet.length,sha(trial.full),sha(trial.packet));
        }
    }
}

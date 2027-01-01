package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static calcite.world.StockPoiRegionCheckpointTest.*;

/** Actual stock POI load/decode, final physical preflight, append and
 * descriptor force after the rescue clock advanced with the ready prefix held. */
public final class OrdinarySpatialJournalReceiptTest {
    private static final String FOLDER="dimensions/minecraft/overworld/poi";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void run(Path root,boolean fail,Path export)throws Exception{
        Path w=root.resolve("world"),logs=Files.createDirectories(root.resolve("logs"));fixture(w);
        if(export!=null)snapshot(w,export,"before");
        Path directory=poi(w);var plans=new ArrayList<StockPoiUpdates.Plan>();
        var regions=new LinkedHashMap<Path,byte[]>();var exact=new ArrayList<byte[]>();
        for(var at:POS){
            var full=ChunkNbtDocument.read(read(directory.resolveSibling("region"),at));
            var plan=StockPoiUpdates.load(directory,at,-4,24,full.sections()).orElseThrow();
            check(plan.ordinaryCheckpoint()&&Arrays.equals(plan.after(),expected(at)),"actual validated stock repair");
            plans.add(plan);byte[] z=AnvilCompression.DEFLATE.compress(plan.after());
            exact.add(ByteBuffer.allocate(z.length+5).putInt(z.length+1).put((byte)2).put(z).array());
            var r=directory.resolve(at.regionFilename());if(!regions.containsKey(r))regions.put(r,Files.readAllBytes(r));
        }
        try(var ch=FileChannel.open(w.resolve("session.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=ch.lock();var journal=StockWorldRescue.open(w,logs,"world",16L<<20,lock)){
            journal.tick(29);
            var log=logs.resolve("journal-1.bin");var old=Files.readAllBytes(log);int[] begins={0},syncs={0};
            Runnable boundary=()->{
                ++begins[0];journal.tick(41);
                try{
                    check(Arrays.equals(Files.readAllBytes(log),old),"premature journal");
                    for(var f:regions.entrySet())check(Arrays.equals(Files.readAllBytes(f.getKey()),f.getValue()),"premature MCA");
                    if(fail)journal.close();
                }catch(IOException e){throw new java.io.UncheckedIOException(e);}
            };
            var order=new ArrayList<ChunkPos>();
            try{
                int n=StockJournaledPoiCut.checkpointPrefix(w,directory,FOLDER,plans.iterator(),45,journal,boundary,(phase,file)->{
                    if(phase==SavedWorldStart.OrdinaryRegionFencePhase.SYNCED)syncs[0]++;
                    if(phase!=SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED||!order.isEmpty())return;
                    var read=RescueJournalFrames.read(Files.readAllBytes(log));
                    check(read.problem()==null&&read.torn()==0&&read.batches().size()==1,"exact journal frame");
                    var batch=read.batches().getFirst();
                    check(batch.tick()==41&&batch.records().size()==POS.size(),"current POI frame tick");
                    for(int i=0;i<POS.size();i++){
                        var at=POS.get(i);var row=batch.records().get(i);
                        check(row.kind()==1&&row.tick()==41&&row.key().equals(FOLDER+"/c."+at.x()+"."+at.z()+".chunk")
                                &&Arrays.equals(row.payload(),exact.get(i)),"old payload, current tick and order");order.add(at);
                    }
                });
                check(!fail&&n==POS.size()&&order.equals(POS)&&syncs[0]==regions.size(),"completed exact cut");
            }catch(IOException e){
                if(!fail)throw e;
                check(order.isEmpty()&&syncs[0]==0&&Arrays.equals(old,Files.readAllBytes(log)),"failed append published");
                for(var f:regions.entrySet())check(Arrays.equals(f.getValue(),Files.readAllBytes(f.getKey())),"failed append changed MCA");
            }
            check(begins[0]==1,"original physical admission");
        }
        if(!fail){
            verify(w);if(export!=null)snapshot(w,export,"after");
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("ordinary-spatial-receipt");
        try{
            run(root.resolve("accepted"),false,args.length==1?Path.of(args[0]):null);
            run(root.resolve("closed"),true,null);
            System.out.println("16 actual POI repair rows: source at 29, entire durable frame/rows at 41, three descriptor forces and cold sources; closed journal accepts zero rows and writes zero MCA bytes");
        }finally{try(var all=Files.walk(root)){for(var path:all.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}

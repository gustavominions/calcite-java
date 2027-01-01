package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static calcite.world.StockPoiRegionCheckpointTest.*;

/** A spatial source is ordered and owns exact bytes, but is not an MCA or journal receipt. */
public final class OrdinarySpatialJournalCaptureTest {
    private static final String ROOT="dimensions/minecraft/overworld/", REGION=ROOT+"region", POI=ROOT+"poi";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Attempt {void run() throws IOException;}
    private static void refused(Attempt action)throws Exception{
        try{action.run();throw new AssertionError("invalid source accepted");}catch(IOException expected){}
    }
    private static byte[] framed(byte[] packed){return ByteBuffer.allocate(5+packed.length).putInt(1+packed.length).put((byte)2).put(packed).array();}
    private static void exact(RescueJournalFrames.Record r,String folder,ChunkPos at,long tick,byte[] body){
        check(r.kind()==1&&r.tick()==tick&&r.key().equals(folder+"/c."+at.x()+"."+at.z()+".chunk")&&Arrays.equals(r.payload(),body),"spatial record/order "+at);
    }
    private static void run(Path root)throws Exception{
        Path world=root.resolve("world"),logs=Files.createDirectory(root.resolve("logs"));fixture(world);
        var files=new LinkedHashMap<Path,byte[]>();
        for(var at:POS)for(String folder:List.of(POI,REGION)){
            Path p=world.resolve(folder).resolve(at.regionFilename());if(!files.containsKey(p))files.put(p,Files.readAllBytes(p));
        }
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=ch.lock();var owner=StockWorldRescue.open(world,logs,"world",16L<<20,lock)){
            Path log=logs.resolve("journal-1.bin");byte[] old=Files.readAllBytes(log);
            long gen=owner.captureTerrainGeneration();owner.tick(29);
            var pois=new ArrayList<AnvilRegionFile.EncodedChunk>();var wanted=new ArrayList<byte[]>();
            for(var at:POS){byte[] z=AnvilCompression.DEFLATE.compress(expected(at));wanted.add(framed(z));pois.add(new AnvilRegionFile.EncodedChunk(at,z));}
            var p=owner.captureOrdinaryPoi(POI,pois);
            var terrain=new ArrayList<StockWorldRescue.TerrainImage>();var terrainBytes=new ArrayList<byte[]>();
            for(int i=0;i<2;i++){
                var at=POS.get(i);var live=ChunkNbtDocument.read(read(world.resolve(REGION),at));
                var next=PeriodicQueueRegionGateTest.changed(live);
                var fields=new LinkedHashMap<>(next.tag().children());fields.put("LastUpdate",new LongTag(17+i*2));
                next=next.withTag(new CompoundTag(fields));byte[] z=AnvilCompression.DEFLATE.compress(next.bytes());
                terrain.add(new StockWorldRescue.TerrainImage(at,next.tag(),z));terrainBytes.add(framed(z));
            }
            var q=owner.captureOrdinaryQueue(REGION,terrain,23,gen);
            check(p.frameTick()==29&&q.frameTick()==23&&p.baseGeneration()==gen&&q.baseGeneration()==gen,"separate frame ticks/base");
            refused(()->owner.captureOrdinaryPoi(POI,List.of(pois.getFirst(),pois.getFirst())));
            refused(()->owner.captureOrdinaryQueue(REGION,terrain,23,gen+1));
            refused(()->owner.captureOrdinaryQueue(REGION,List.of(terrain.getFirst(),terrain.getFirst()),23,gen));
            // A later real source tick and mutable caller arrays cannot retroactively change an older source.
            var changed=POS.get(4);byte[] newerRow=AnvilCompression.DEFLATE.compress(read(world.resolve(POI),changed));
            check(!Arrays.equals(framed(newerRow),wanted.get(4)),"younger body must differ");
            pois.set(4,new AnvilRegionFile.EncodedChunk(changed,newerRow));
            owner.tick(41);var younger=owner.captureOrdinaryPoi(POI,pois);
            byte[] youngerBody=framed(newerRow);
            check(younger.frameTick()==41,"later frame tick");
            for(var row:pois)Arrays.fill(row.packed(),(byte)0);pois.clear();terrain.clear();
            p.records().getFirst().payload()[0]^=1;q.records().getFirst().payload()[0]^=1;
            try{p.records().clear();throw new AssertionError("mutable source ordering");}catch(UnsupportedOperationException expected){}
            for(int i=0;i<POS.size();i++){exact(p.records().get(i),POI,POS.get(i),29,wanted.get(i));exact(younger.records().get(i),POI,POS.get(i),41,i==4?youngerBody:wanted.get(i));}
            for(int i=0;i<2;i++)exact(q.records().get(i),REGION,POS.get(i),17+2*i,terrainBytes.get(i));
            check(Arrays.equals(old,Files.readAllBytes(log)),"capture changed journal");
            for(var f:files.entrySet())check(Arrays.equals(f.getValue(),Files.readAllBytes(f.getKey())),"capture changed "+f.getKey());
            check(files.size()==6,"terrain and POI physical region count");
            System.out.println("ordinary spatial capture: 16 native POI after-images at tick 29, independent tick 41 with a changed fifth body, two FULL queue images at 17/19 in frame 23, six physical MCA files and journal unchanged; three source refusals");
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("ordinary-spatial-capture");
        try{run(root);}finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

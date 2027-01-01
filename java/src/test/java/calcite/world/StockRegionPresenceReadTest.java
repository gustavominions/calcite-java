package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/** D334 physical generation look across signed MCA seams. Header presence
 * is only a receipt of the very same open healthy file, not an absence cache. */
public final class StockRegionPresenceReadTest {
    private static final String DIM="fixture:deep";
    private static final ChunkPos CENTER=new ChunkPos(-33,-33);
    private static final Set<ChunkPos> TERRAIN=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
    private static final ChunkPos OLD=new ChunkPos(-49,-49),OLD2=new ChunkPos(-17,-17),OUTSIDE=new ChunkPos(-48,-18);
    private static final Comparator<ChunkPos> LOOK_ORDER=Comparator.comparingInt(ChunkPos::regionX)
            .thenComparingInt(ChunkPos::regionZ).thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("region-presence-read");
        try{
            SavedWorldStartTest.setUp(root);
            Path region=root.resolve("dimensions/fixture/deep/region");
            var fixture=new HashMap<ChunkPos,ChunkNbtDocument>();
            var inOrder=TERRAIN.stream().sorted(LOOK_ORDER).toList();
            for(int n=0;n<inOrder.size();n+=13){
                var at=inOrder.get(n);fixture.put(at,body(at,n,false));
            }
            // The four signed seam slots, plus z=1 and 31 of each word row.
            for(var at:List.of(CENTER,new ChunkPos(-32,-33),new ChunkPos(-33,-32),new ChunkPos(-32,-32),new ChunkPos(-32,-31))){
                check(TERRAIN.contains(at),"fixture seam outside actual dependency closure");
                fixture.put(at,body(at,20,false));
            }
            check(!TERRAIN.contains(OLD)&&!TERRAIN.contains(OLD2)&&!TERRAIN.contains(OUTSIDE),"fixture outside dependency");
            fixture.put(OLD,body(OLD,41,true));fixture.put(OLD2,body(OLD2,42,true));
            fixture.put(OUTSIDE,body(OUTSIDE,43,false));
            for(var doc:fixture.values())write(region,doc);
            // Healthy present-but-empty header, distinct from an absent file.
            var emptyAt=new ChunkPos(0,-64);write(region,body(emptyAt,44,false));clear(region,emptyAt);
            check(Files.exists(filename(region,emptyAt.regionX(),emptyAt.regionZ())),"missing empty header");
            var firstWords=presence(region);
            check(firstWords.present>0&&firstWords.missing>0&&firstWords.empty>0,"presence fixture lacks signed/empty/absent coverage");
            byte[] initialHeader=firstWords.raw;
            var expected=expected(fixture);
            CompoundTag settings=settings(root);
            try(var world=SavedWorldStart.open(root)){
                var disk=world.openStockChunkStorage(DIM,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var before=images(region);
                match(disk.neighbors(CENTER),expected);
                match(disk.neighbors(CENTER),expected); // warm old-area index, same exact order
                unchanged(before,region);
                nativePresence(region,initialHeader);
                unchanged(before,region);

                // The storage lease really rereads required source slots.
                // Retire a present old slot, replace a present terrain row,
                // and put new terrain in a previously absent header entry.
                var added=inOrder.stream().filter(at->!fixture.containsKey(at)).findFirst().orElseThrow();
                var gone=inOrder.stream().filter(fixture::containsKey).filter(at->!at.equals(CENTER)).findFirst().orElseThrow();
                clear(region,gone);fixture.remove(gone);clear(region,OLD);fixture.remove(OLD);
                var changed=body(CENTER,999,false);fixture.put(CENTER,changed);write(region,changed);
                var newRow=body(added,1000,false);fixture.put(added,newRow);write(region,newRow);
                var next=presence(region);
                check(!Arrays.equals(initialHeader,next.raw),"replacement header did not change the physical presence");
                var latest=images(region);match(disk.neighbors(CENTER),expected(fixture));
                nativePresence(region,next.raw);unchanged(latest,region);
            }
            // Cold owner reconstructs its old-area index, still reads only
            // the actual current physical generation input.
            var latest=images(region);
            try(var cold=SavedWorldStart.open(root)){
                var disk=cold.openStockChunkStorage(DIM,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                match(disk.neighbors(CENTER),expected(fixture));unchanged(latest,region);
                damagedRefusal(disk,region);
            }
            System.out.println("ordinary native presence: "+firstWords.present+" present slots across 9 signed region headers, "+firstWords.empty+
                    " empty and "+firstWords.missing+" absent files; exact "+expected.size()+" initial / "+expected(fixture).size()+
                    " changed ordered physical inputs, warm and cold; damaged refusal unchanged");
        }finally{try(var all=Files.walk(root)){for(var f:all.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static CompoundTag settings(Path root)throws IOException{
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }
    private static ChunkNbtDocument body(ChunkPos at,int marker,boolean old){
        var doc=ChunkNbtDocument.createFull(at,0);
        var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("fixture:presence_marker",new IntTag(marker));
        if(old)tags.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
        return doc.withTag(new CompoundTag(tags));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,42);}
    }
    private static void clear(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){file.clear(at,43);}
    }
    private static Path filename(Path folder,int rx,int rz){return folder.resolve("r."+rx+"."+rz+".mca");}
    private static List<ChunkNbtDocument> expected(Map<ChunkPos,ChunkNbtDocument> fixture){
        return fixture.values().stream().filter(doc->{
            var at=doc.position();
            return Math.abs((long)at.x()-CENTER.x())<=16&&Math.abs((long)at.z()-CENTER.z())<=16
                    &&(TERRAIN.contains(at)||doc.tag().children().containsKey("blending_data"));
        }).sorted(Comparator.comparing(ChunkNbtDocument::position,LOOK_ORDER)).toList();
    }
    private static void match(List<ChunkNbtDocument> actual,List<ChunkNbtDocument> expected)throws IOException{
        check(actual.size()==expected.size(),"wrong saved cut "+actual.size()+" != "+expected.size());
        for(int i=0;i<actual.size();i++)
            check(actual.get(i).position().equals(expected.get(i).position())&&Arrays.equals(actual.get(i).bytes(),expected.get(i).bytes()),
                    "physical before-image/order changed at "+i+" "+actual.get(i).position());
    }
    private record Presence(byte[] raw,int present,int missing,int empty){}
    private static Presence presence(Path folder)throws IOException{
        var bytes=ByteBuffer.allocate(9*16*8).order(ByteOrder.LITTLE_ENDIAN);
        int present=0,missing=0,empty=0;
        for(int rx=-2;rx<=0;rx++)for(int rz=-2;rz<=0;rz++){
            var path=filename(folder,rx,rz);var expected=new long[16];
            if(!Files.exists(path)){missing++;for(long word:expected)bytes.putLong(word);continue;}
            // Independently interpret the physical big-endian location table
            // using native x+z*32 bit order, before opening the Java owner.
            try(var raw=Files.newInputStream(path)){
                var header=ByteBuffer.wrap(raw.readNBytes(4096));
                for(int i=0;i<1024;i++)if(header.getInt()!=0)expected[i>>>6]|=1L<<(i&63);
            }
            try(var f=AnvilRegionFile.openReadOnly(folder,rx,rz)){
                check(Arrays.equals(expected,f.presenceWords()),"native header words "+path);
                int count=0;for(long word:expected){count+=Long.bitCount(word);bytes.putLong(word);}
                present+=count;if(count==0)empty++;
            }
        }
        return new Presence(bytes.array(),present,missing,empty);
    }
    private static Map<String,byte[]> images(Path folder)throws IOException{
        var rows=new TreeMap<String,byte[]>();
        try(var files=Files.list(folder)){
            for(var path:files.filter(f->f.toString().endsWith(".mca")).toList())rows.put(path.getFileName().toString(),Files.readAllBytes(path));
        }
        return rows;
    }
    private static void unchanged(Map<String,byte[]> before,Path folder)throws IOException{
        var after=images(folder);check(after.keySet().equals(before.keySet()),"read created or removed an MCA");
        for(var e:before.entrySet())check(Arrays.equals(e.getValue(),after.get(e.getKey())),"read altered "+e.getKey());
    }
    private static void nativePresence(Path folder,byte[] expected)throws Exception{
        String exe=System.getenv("CALCITE_TEST_REGION_PRESENCE_NATIVE");
        if(exe==null)return;
        var nativeProcess=new ProcessBuilder(exe,folder.toString()).start();
        try{
            check(nativeProcess.waitFor(20,TimeUnit.SECONDS),"native presence timed out");
            var raw=nativeProcess.getInputStream().readAllBytes();
            check(nativeProcess.exitValue()==0&&Arrays.equals(raw,expected),"actual native RegionStorage.presence differed: "+new String(nativeProcess.getErrorStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            System.out.println("actual native RegionStorage.presence "+raw.length+" exact bytes");
        }finally{nativeProcess.destroyForcibly();}
    }
    private static void damagedRefusal(TicketedStockChunks.Storage disk,Path folder)throws IOException{
        var at=new ChunkPos(160,-160);write(folder,body(at,55,false));
        var path=filename(folder,at.regionX(),at.regionZ());
        int slot=(at.x()&31)+((at.z()&31)<<5);
        try(var f=FileChannel.open(path,StandardOpenOption.WRITE)){
            var invalid=ByteBuffer.allocate(4).putInt(0xffffff01).flip();
            while(invalid.hasRemaining())f.write(invalid,(long)slot*4+invalid.position());
        }
        var before=images(folder);
        try(var f=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            check(!f.diagnostics().isEmpty(),"damaged fixture considered healthy");
            try{f.presenceWords();throw new AssertionError("damaged header yielded absence receipt");}
            catch(IOException expected){check(expected.getMessage().contains("unsafe"),"unexpected damaged presence error");}
        }
        try{disk.neighbors(at);throw new AssertionError("damaged neighborhood became absent");}
        catch(IOException expected){check(expected.getMessage().contains("unsafe generation neighborhood"),"wrong neighborhood refusal "+expected);}
        unchanged(before,folder);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}

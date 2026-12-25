package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CAL-2953: re-issue equal bytes at startup, not merely observe a matching cache. */
public final class RescueMatchedRewriteTest {
    private static final String REGION="dimensions/minecraft/overworld/region",
            ENTITIES="dimensions/minecraft/overworld/entities", LOG="journal-7.bin";
    private static final ChunkPos INLINE=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0),
            EXT=new ChunkPos(10,10),CHANGE=new ChunkPos(11,10),CLEAR=new ChunkPos(12,10),
            ENTITY_OTHER=new ChunkPos(13,10);
    private static final FileTime OLD=FileTime.fromMillis(1_000_000);
    private record Fixture(Path world,Path rescue,byte[] journal,byte[] level,byte[] rawRegion,byte[] rawEntities,
                           byte[] inline,byte[] external,byte[] externalBody,byte[] neighbor,byte[] entityOther,
                           byte[] orphan,byte[] changed) {
        Path terrain(){return world.resolve(REGION).resolve(INLINE.regionFilename());}
        Path entities(){return world.resolve(ENTITIES).resolve(CLEAR.regionFilename());}
        Path sidecar(){return world.resolve(REGION).resolve(EXT.externalFilename());}
        Path orphanPath(){return world.resolve(ENTITIES).resolve(CLEAR.externalFilename());}
        Path primary(){return world.resolve("level.dat");}
        Path log(){return rescue.resolve(LOG);}
    }

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("rescue-matched-rewrite-");
        try{
            matched(root.resolve("matched"));
            if(args.length==0){
                mixed(root.resolve("mixed"));
                denied(root.resolve("denied"));
            }
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueMatchedRewriteTest: matched ordinary files, inline/external/cleared sector, live force-only, mixed and denied rewrite");
    }

    private static byte[] terrain(ChunkPos at,long time,int n,boolean large)throws IOException{
        var map=new LinkedHashMap<String,Tag>();
        map.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        map.put("xPos",new IntTag(at.x()));map.put("zPos",new IntTag(at.z()));
        map.put("LastUpdate",new LongTag(time));map.put("fixture",new IntTag(n));
        if(large){map.put("pad1",new ByteArrayTag(new byte[900_000]));map.put("pad2",new ByteArrayTag(new byte[900_000]));}
        return NbtCodec.writeNamed(new Named("",new CompoundTag(map)));
    }
    private static byte[] entity(ChunkPos p)throws IOException{
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"Position",new IntArrayTag(new int[]{p.x(),p.z()}),
                "Entities",new ListTag((byte)10,List.of())))));
    }
    private static byte[] frame(byte[] bytes,AnvilCompression codec)throws IOException{
        byte[] packed=codec.compress(bytes);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)codec.id()).put(packed).array();
    }
    private static String key(String region,ChunkPos p){return region+"/c."+p.x()+"."+p.z()+".chunk";}
    private static RescueJournalFrames.Record row(String key,byte[] bytes){
        return new RescueJournalFrames.Record(1,2953,key,bytes);
    }

    private static Fixture fixture(Path parent,boolean mixed)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),rescue=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        Path regionFolder=world.resolve(REGION),entityFolder=Files.createDirectories(world.resolve(ENTITIES));
        byte[] inline,external,neighbor,entityOther;
        try(var region=AnvilRegionFile.open(regionFolder,0,0,true)){
            region.write(EXT,terrain(EXT,100,1,true),AnvilCompression.STORED,1234);
            if(mixed)region.write(CHANGE,terrain(CHANGE,20,1,false),AnvilCompression.DEFLATE,2244);
            check(region.isExternal(EXT),"fixture external slot not external");
            inline=region.readJournalRecord(INLINE).orElseThrow();
            external=region.readJournalRecord(EXT).orElseThrow();
            neighbor=region.readJournalRecord(NEIGHBOR).orElseThrow();
        }
        try(var region=AnvilRegionFile.open(entityFolder,0,0,true)){
            region.write(CLEAR,entity(CLEAR),AnvilCompression.DEFLATE,2222);
            region.write(ENTITY_OTHER,entity(ENTITY_OTHER),AnvilCompression.DEFLATE,3333);
            region.clear(CLEAR,4444);
            entityOther=region.readJournalRecord(ENTITY_OTHER).orElseThrow();
        }
        // The cleared pointer does not reference this stream, which must not be removed.
        byte[] orphan={1,2,3,4};
        Files.write(entityFolder.resolve(CLEAR.externalFilename()),orphan,StandardOpenOption.CREATE_NEW);
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"matched-2953",
                SavedWorldWritePlan.digest(level),0);
        var records=new ArrayList<RescueJournalFrames.Record>();
        records.add(row("level.dat",level));
        records.add(row(key(REGION,INLINE),inline));records.add(row(key(REGION,EXT),external));
        records.add(row(key(ENTITIES,CLEAR),new byte[0]));
        byte[] change=frame(terrain(CHANGE,30,2,false),AnvilCompression.DEFLATE);
        if(mixed)records.add(row(key(REGION,CHANGE),change));
        try(var journal=RescueJournalFile.create(rescue.resolve(LOG),header)){journal.append(2953,records);}
        var f=new Fixture(world,rescue,Files.readAllBytes(rescue.resolve(LOG)),level,
                Files.readAllBytes(regionFolder.resolve(INLINE.regionFilename())),
                Files.readAllBytes(entityFolder.resolve(CLEAR.regionFilename())),inline,external,
                Files.readAllBytes(regionFolder.resolve(EXT.externalFilename())),neighbor,entityOther,orphan,change);
        for(Path path:paths(f))Files.setLastModifiedTime(path,OLD);
        Files.setLastModifiedTime(f.orphanPath(),OLD);
        return f;
    }
    private static List<Path> paths(Fixture f){return List.of(f.primary(),f.terrain(),f.entities(),f.sidecar());}

    private static void matched(Path parent)throws Exception{
        var f=fixture(parent,false);
        try(var channel=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=channel.lock()){
            var logs=Map.of(LOG,f.journal);
            check(StockRescueReplay.attemptPlan(f.world,lease,"world",logs)==null,"matched-only created changing plan");
            check(StockRescueReplay.durableCheckpoint(f.world,lease,"world",logs),"matched live checkpoint failed");
            for(Path path:paths(f))check(Files.getLastModifiedTime(path).equals(OLD),"live checkpoint rewrote "+path);
        }
        start(f);
        // The native test uses the mtime as witness that unchanged bytes were actually reissued.
        for(Path path:paths(f))check(!Files.getLastModifiedTime(path).equals(OLD),"startup only forced matched bytes: "+path);
        check(Arrays.equals(f.level,Files.readAllBytes(f.primary())),"primary bytes changed");
        check(Arrays.equals(f.rawRegion,Files.readAllBytes(f.terrain())),"whole matched region changed");
        check(Arrays.equals(f.rawEntities,Files.readAllBytes(f.entities())),"cleared header/region changed");
        verifyMatches(f);
        check(Files.notExists(f.log()),"matched journal not retired");
        try(var marks=Files.newDirectoryStream(f.rescue,"applied-*")){check(!marks.iterator().hasNext(),"logical no-op archived as changing attempt");}
    }

    private static void mixed(Path parent)throws Exception{
        var f=fixture(parent,true);start(f);
        verifyMatches(f);
        for(Path path:paths(f))check(!Files.getLastModifiedTime(path).equals(OLD),"mixed replay failed to reissue "+path);
        byte[] after=Files.readAllBytes(f.terrain());
        for(var p:List.of(INLINE,EXT,NEIGHBOR)){
            check(Arrays.equals(physicalSlot(f.rawRegion,p),physicalSlot(after,p)),"matched sector/padding moved or changed: "+p);
            check(timestamp(f.rawRegion,p)==timestamp(after,p),"matched timestamp changed: "+p);
        }
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.changed,region.readJournalRecord(CHANGE).orElseThrow()),"changed terrain not recovered");
        }
        Path archive;
        try(var marks=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=marks.iterator();check(it.hasNext(),"mixed attempt not archived");archive=it.next();check(!it.hasNext(),"multiple archives");
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"mixed journal changed");
        check(Arrays.equals(f.rawRegion,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(INLINE.regionFilename()))),"mixed before-image differs");
        check(Files.notExists(archive.resolve("replaced/level.dat")),"matched primary given a fake before-image");
        check(Files.notExists(archive.resolve("replaced").resolve(REGION).resolve(EXT.externalFilename())),"matched external given a fake before-image");
    }

    private static void denied(Path parent)throws Exception{
        var f=fixture(parent,false);
        if(!Files.getFileStore(f.world).supportsFileAttributeView("posix"))return;
        var prior=Files.getPosixFilePermissions(f.world);
        // The fixture's level file is writable; its parent cannot publish an identical new file.
        // Skip if the effective user ignores ordinary permission bits.
        try{
            Files.setPosixFilePermissions(f.world,PosixFilePermissions.fromString("r-xr-xr-x"));
            try{
                Path probe=Files.createTempFile(f.world,"probe-",".tmp");
                Files.delete(probe);return;
            }catch(AccessDeniedException expected){}
            try{start(f);throw new AssertionError("denied matched rewrite allowed journal retirement");}
            catch(IOException refusal){
                boolean actual=false;
                for(Throwable c=refusal;c!=null;c=c.getCause())if(c instanceof AccessDeniedException)actual=true;
                check(actual,"not an actual file publication refusal "+refusal);
            }
            check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"denied matched rewrite lost journal");
            check(Arrays.equals(f.level,Files.readAllBytes(f.primary())),"denied matched rewrite changed primary");
            check(Arrays.equals(f.rawRegion,Files.readAllBytes(f.terrain())),"denied matched rewrite changed region");
        }finally{Files.setPosixFilePermissions(f.world,prior);}
        start(f);verifyMatches(f);
        check(Files.notExists(f.log()),"denied matched rewrite did not recover after refusal cleared");
    }

    private static byte[] physicalSlot(byte[] data,ChunkPos p){
        int slot=ByteBuffer.wrap(data).getInt(p.regionIndex()*4);
        int start=(slot>>>8)*AnvilRegionFile.SECTOR_BYTES,end=start+(slot&255)*AnvilRegionFile.SECTOR_BYTES;
        return Arrays.copyOfRange(data,start,Math.min(end,data.length));
    }
    private static int timestamp(byte[] data,ChunkPos p){return ByteBuffer.wrap(data).getInt(4096+p.regionIndex()*4);}
    private static void verifyMatches(Fixture f)throws IOException{
        check(Arrays.equals(f.level,Files.readAllBytes(f.primary())),"matched level changed");
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.inline,region.readJournalRecord(INLINE).orElseThrow()),"inline record changed");
            check(Arrays.equals(f.external,region.readJournalRecord(EXT).orElseThrow())&&region.isExternal(EXT),"external pointer/record changed");
            check(region.timestamp(EXT)==1234,"external save timestamp changed");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"unrelated terrain changed");
        }
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(ENTITIES),0,0)){
            check(region.readJournalRecord(CLEAR).isEmpty()&&region.timestamp(CLEAR)==4444,"already cleared slot changed");
            check(Arrays.equals(f.entityOther,region.readJournalRecord(ENTITY_OTHER).orElseThrow()),"entity sibling changed");
        }
        check(Arrays.equals(f.externalBody,Files.readAllBytes(f.sidecar())),"external body bytes differ");
        check(Arrays.equals(f.orphan,Files.readAllBytes(f.orphanPath()))&&Files.getLastModifiedTime(f.orphanPath()).equals(OLD),
                "unreferenced sidecar changed or removed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}

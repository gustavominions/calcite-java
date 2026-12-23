package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class JavaRecoveryMarkTest {
    private static final String FOLDER="dimensions/minecraft/overworld/entities";
    private static final String KEY=FOLDER+"/c.0.0.chunk";
    private static final String NAME="journal-9.bin";
    private static final ChunkPos AT=new ChunkPos(0,0),SIBLING=new ChunkPos(1,0);

    public static void main(String[] args)throws Exception {
        if(args.length==2){
            Path world=Path.of(args[0]),rescue=Path.of(args[1]);
            byte[] journal=Files.readAllBytes(rescue.resolve(NAME));
            try(var file=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);
                var lease=file.lock()){
                Path mark=NativeRecoveryAttempt.mark(world,rescue,"world",lease,Map.of(NAME,journal));
                assert mark!=null&&Files.isRegularFile(mark.resolve("attempt.bin"));
                var frame=RescueJournalFrames.read(journal).batches().getFirst().records().getFirst().payload();
                Path folder=Files.createDirectories(world.resolve(FOLDER));
                Path stream=folder.resolve(AT.externalFilename());
                // Cut at the publication boundary: the new stream, before the staged region.
                Files.write(stream,Arrays.copyOfRange(frame,5,frame.length),StandardOpenOption.CREATE_NEW);
                try(var body=FileChannel.open(stream,StandardOpenOption.WRITE)){body.force(true);}
                RescueFilesystem.syncDirectory(folder);
                Runtime.getRuntime().halt(82);
            }
            throw new AssertionError("did not reach crash boundary");
        }
        Path root=Files.createTempDirectory("java-rescue-mark-");
        try {
            for(boolean existing:List.of(false,true))cut(root.resolve(existing?"inline":"absent"),existing);
            ordinary(root.resolve("normal"));
        }finally{
            try(var files=Files.walk(root)){
                for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("JavaRecoveryMarkTest: marked real startup, stream-first cuts, exact retries and safe incomplete marker cleanup");
    }

    private static void cut(Path root,boolean existing)throws Exception {
        Path world=world(root),rescue=Files.createDirectory(root.resolve("rescue"));
        Path dir=world.resolve(FOLDER),region=dir.resolve(AT.regionFilename()),stream=dir.resolve(AT.externalFilename());
        byte[] original=null,sibling=null;
        if(existing) {
            var small=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
            var store=new ItemEntityAnvil(dir);
            store.write(Map.of(AT,store.read(AT),SIBLING,store.read(SIBLING)),
                    Map.of(AT,List.of(small),SIBLING,List.of(small)),11,()->{});
            original=Files.readAllBytes(region);
            try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){sibling=file.readJournalRecord(SIBLING).orElseThrow();}
        }
        byte[] frame=externalFrame(),journal=makeJournal(world,rescue,frame);
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-Xmx384m","-ea","-cp",System.getProperty("java.class.path"),
                JavaRecoveryMarkTest.class.getName(),world.toString(),rescue.toString()).inheritIO().start();
        if(!child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)){child.destroyForcibly();throw new AssertionError("child hung");}
        assert child.exitValue()==82;
        Path mark;
        try(var names=Files.newDirectoryStream(rescue,"recovering-*")){
            var it=names.iterator();mark=it.next();assert !it.hasNext();
        }
        assert Files.exists(mark.resolve("attempt.bin"))&&Arrays.equals(journal,Files.readAllBytes(rescue.resolve(NAME)));
        byte[] body=Arrays.copyOfRange(frame,5,frame.length);
        assert Arrays.equals(body,Files.readAllBytes(stream));
        assert existing?Arrays.equals(original,Files.readAllBytes(region)):Files.notExists(region);

        byte[] changed=body.clone();changed[100]^=2;Files.write(stream,changed);
        refuses(world,rescue,"not a referenced slot");
        assert Files.exists(mark)&&Arrays.equals(changed,Files.readAllBytes(stream));
        assert existing?Arrays.equals(original,Files.readAllBytes(region)):Files.notExists(region);
        Files.write(stream,body);
        start(world,rescue);
        assert Files.notExists(mark)&&Files.notExists(rescue.resolve(NAME));
        try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){
            assert file.isExternal(AT)&&Arrays.equals(frame,file.readJournalRecord(AT).orElseThrow());
            if(existing)assert Arrays.equals(sibling,file.readJournalRecord(SIBLING).orElseThrow())&&file.timestamp(SIBLING)==11;
        }
        Path archive=archive(rescue);
        assert Arrays.equals(journal,Files.readAllBytes(archive.resolve(NAME)));
        if(existing)assert Arrays.equals(original,Files.readAllBytes(archive.resolve("replaced").resolve(FOLDER).resolve(AT.regionFilename())));
        byte[] completed=Files.readAllBytes(region);
        start(world,rescue);
        assert Arrays.equals(completed,Files.readAllBytes(region));
    }

    private static void ordinary(Path root)throws Exception {
        Path world=world(root),rescue=Files.createDirectory(root.resolve("rescue"));
        byte[] frame=externalFrame(),journal=makeJournal(world,rescue,frame);
        Path cut=Files.createDirectory(rescue.resolve("recovering-00000000000000000000000000000001.part"));
        Files.writeString(cut.resolve("attempt.bin"),"partial marker");
        var unexpected=Files.writeString(cut.resolve("journal-unknown.bin"),"must keep");
        refuses(world,rescue,"cut attempt holds data");
        assert Files.readString(unexpected).equals("must keep");
        Files.delete(unexpected);
        start(world,rescue);
        assert Files.notExists(cut);
        Path archive=archive(rescue);
        assert Arrays.equals(journal,Files.readAllBytes(archive.resolve(NAME)));
        assert Files.readString(archive.resolve("attempt.bin")).startsWith("calcite-rescue-attempt\nformat=2\n");
        Path region=world.resolve(FOLDER).resolve(AT.regionFilename());
        byte[] before=Files.readAllBytes(region);
        // Already matching journal: no new changing attempt/archive.
        makeJournal(world,rescue,frame);
        start(world,rescue);
        assert Files.notExists(rescue.resolve(NAME))&&archive.equals(archive(rescue));
        assert Arrays.equals(before,Files.readAllBytes(region));

        // Native permits replacing an external stream with another codec when the
        // attempt preserves the old bytes and makes either publication cut restartable.
        byte[] raw=Arrays.copyOfRange(frame,5,frame.length);
        byte[] packed=AnvilCompression.DEFLATE.compress(raw);
        var other=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
        assert other.length>255L*AnvilRegionFile.SECTOR_BYTES;
        makeJournal(world,rescue,other);
        start(world,rescue);
        try(var disk=AnvilRegionFile.openReadOnly(world.resolve(FOLDER),0,0)){
            assert disk.isExternal(AT)&&Arrays.equals(other,disk.readJournalRecord(AT).orElseThrow());
        }
        try(var names=Files.newDirectoryStream(rescue,"applied-*")){
            var found=new java.util.ArrayList<Path>();for(var p:names)if(!p.equals(archive))found.add(p);
            assert found.size()==1;
            assert Arrays.equals(raw,Files.readAllBytes(found.getFirst().resolve("replaced").resolve(FOLDER).resolve(AT.externalFilename())));
            assert Arrays.equals(before,Files.readAllBytes(found.getFirst().resolve("replaced").resolve(FOLDER).resolve(AT.regionFilename())));
        }
    }

    private static Path world(Path root)throws Exception {
        Path world=Files.createDirectories(root.resolve("world"));
        SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));
        return world;
    }

    private static byte[] externalFrame()throws Exception {
        byte[] a=new byte[650_000],b=new byte[650_000];var random=new Random(2980);
        random.nextBytes(a);random.nextBytes(b);
        var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"a",new ByteArrayTag(a),"b",new ByteArrayTag(b)));
        byte[] raw=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(AT,List.of(entity))));
        return ByteBuffer.allocate(raw.length+5).putInt(raw.length+1).put((byte)AnvilCompression.STORED.id()).put(raw).array();
    }

    private static byte[] makeJournal(Path world,Path rescue,byte[] frame)throws Exception{
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"00000000000000000000000000000090",
                SavedWorldWritePlan.digest(level),0);
        Path path=rescue.resolve(NAME);
        try(var journal=RescueJournalFile.create(path,header)){
            journal.append(21,List.of(new RescueJournalFrames.Record(1,21,KEY,frame)));
        }
        return Files.readAllBytes(path);
    }

    private static Path archive(Path rescue)throws IOException{
        try(var names=Files.newDirectoryStream(rescue,"applied-*")){
            var it=names.iterator();Path archive=it.next();assert !it.hasNext();return archive;
        }
    }
    private static void start(Path world,Path rescue)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            assert owner.metadata().name().equals("Earlier world");
        }
    }
    private static void refuses(Path world,Path rescue,String reason)throws Exception{
        try{start(world,rescue);throw new AssertionError("expected refusal: "+reason);}
        catch(IOException expected){if(!expected.getMessage().contains(reason))throw expected;}
    }
}

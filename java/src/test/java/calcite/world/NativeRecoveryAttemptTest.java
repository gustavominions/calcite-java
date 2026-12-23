package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class NativeRecoveryAttemptTest {
    private static final String ID="00112233445566778899aabbccddeeff";
    private static final String FIRST="journal-8.bin", SECOND="journal-9.bin";
    private static final String REGION="dimensions/minecraft/overworld/region";
    private static final String KEY=REGION+"/c.0.0.chunk";

    public static void main(String[] args)throws Exception {
        if(args.length==3) {
            Path world=Path.of(args[0]),rescue=Path.of(args[1]);
            try(var replay=StockRescueReplay.lockPrivateCopy(world)) {
                replay.apply("world",logs(rescue),20,path->{
                    if(path.equals(args[2]))Runtime.getRuntime().halt(74);
                });
            }
            throw new AssertionError("child did not reach requested boundary");
        }
        Path root=Files.createTempDirectory("native-attempt-");
        try {
            for(boolean moved:List.of(false,true))exercise(root.resolve(moved?"retiring":"partial"),moved);
            for(boolean clear:List.of(false,true))missingExternal(root.resolve(clear?"clear":"replace"),clear,false);
            missingExternal(root.resolve("repoint"),false,true);
        }finally{
            try(var paths=Files.walk(root)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("NativeRecoveryAttemptTest: killed partial recovery, split retirement and three external stream boundaries resume exactly");
    }

    private static void exercise(Path root,boolean moved)throws Exception {
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("rescue"));
        Path attempt=Files.createDirectory(rescue.resolve("recovering-"+ID));
        SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));
        byte[] oldLevel=Files.readAllBytes(world.resolve("level.dat"));
        LevelDatFile.saveCurrent(world,LevelDatFile.readCurrent(world).withTime(123),1234);
        byte[] newLevel=Files.readAllBytes(world.resolve("level.dat"));
        Files.write(world.resolve("level.dat"),oldLevel);
        byte[] oldChunk,updated,sibling;
        Path region=world.resolve(REGION);
        Path regionFile=region.resolve("r.0.0.mca");
        byte[] originalRegion=Files.readAllBytes(regionFile);
        try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
            oldChunk=file.read(new ChunkPos(0,0)).orElseThrow();
            sibling=file.readJournalRecord(new ChunkPos(1,0)).orElseThrow();
            var fields=new LinkedHashMap<>(((CompoundTag)NbtCodec.readNamed(oldChunk,NbtCodec.DEFAULT_LIMITS).tag()).children());
            fields.put("LastUpdate",new LongTag(456));
            updated=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
        }
        byte[] packed=AnvilCompression.DEFLATE.compress(updated);
        byte[] frame=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,sha(oldLevel),0);
        try(var journal=RescueJournalFile.create(rescue.resolve(FIRST),h)){
            // Deliberately put the region before the level in the journal's insertion order.
            journal.append(8,List.of(new RescueJournalFrames.Record(1,8,KEY,frame),
                    new RescueJournalFrames.Record(1,8,"level.dat",newLevel)));
        }
        try(var journal=RescueJournalFile.create(rescue.resolve(SECOND),h)){
            journal.append(9,List.of(new RescueJournalFrames.Record(1,9,KEY,frame)));
        }
        var logs=logs(rescue);
        String plan=plan(List.of(Map.entry(KEY,frame),Map.entry("level.dat",newLevel)));
        String marker="calcite-rescue-attempt\nformat=2\nlevel=776f726c64\nworld=776f726c64\nid="+ID
                +"\nplan-sha256="+plan+"\nphase=changing\nstore=anvil "+REGION+"\n";
        for(var entry:logs.entrySet())marker+="journal="+entry.getValue().length+" "+sha(entry.getValue())+
                " "+entry.getKey()+"\n";
        Path mark=attempt.resolve("attempt.bin");
        Files.writeString(mark,marker);
        Files.createFile(attempt.resolve("changing"));
        Files.createDirectory(attempt.resolve("replaced"));
        Files.write(attempt.resolve("replaced/level.dat"),oldLevel);
        if(moved) {
            Path copy=attempt.resolve("replaced").resolve(REGION).resolve("r.0.0.mca");
            Files.createDirectories(copy.getParent());Files.write(copy,originalRegion);
        }
        // Execute the real replay in a separate JVM, killed after a durable mutation.
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        String boundary=moved?REGION+"/r.0.0.mca":"level.dat";
        var child=new ProcessBuilder(executable,"-Xmx384m","-ea","-cp",System.getProperty("java.class.path"),
                NativeRecoveryAttemptTest.class.getName(),world.toString(),rescue.toString(),boundary)
                .inheritIO().start();
        if(!child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)){
            child.destroyForcibly();throw new AssertionError("replay child hung");
        }
        assert child.exitValue()==74;
        assert Arrays.equals(newLevel,Files.readAllBytes(world.resolve("level.dat")));
        if(moved)Files.move(rescue.resolve(FIRST),attempt.resolve(FIRST));
        byte[] partial=Files.readAllBytes(regionFile);
        Files.writeString(mark,marker.replace(plan,"0".repeat(64)));
        refuses(world,rescue,"attempt plan differs");
        assert Files.exists(attempt)&&Arrays.equals(partial,Files.readAllBytes(regionFile));
        Files.writeString(mark,marker.replace("store=anvil ","store=pinned "));
        refuses(world,rescue,"unsupported or duplicate store");
        assert Files.exists(attempt)&&Arrays.equals(partial,Files.readAllBytes(regionFile));
        Files.writeString(mark,marker);
        var secondPath=rescue.resolve(SECOND);
        byte[] changed=logs.get(SECOND).clone();changed[changed.length-1]^=1;
        Files.write(secondPath,changed);
        refuses(world,rescue,"attempt journal changed");
        assert Files.exists(attempt)&&Arrays.equals(partial,Files.readAllBytes(regionFile));
        Files.write(secondPath,logs.get(SECOND));
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            assert owner.metadata().time()==123;
        }
        assert Files.notExists(attempt)&&Files.notExists(rescue.resolve(FIRST))&&Files.notExists(secondPath);
        Path archived;
        try(var names=Files.newDirectoryStream(rescue,"applied-*-"+ID)){
            var it=names.iterator();archived=it.next();assert !it.hasNext();
        }
        assert Files.readString(archived.resolve("attempt.bin")).equals(marker);
        for(var entry:logs.entrySet())assert Arrays.equals(entry.getValue(),Files.readAllBytes(archived.resolve(entry.getKey())));
        assert Arrays.equals(oldLevel,Files.readAllBytes(archived.resolve("replaced/level.dat")));
        assert Arrays.equals(originalRegion,Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r.0.0.mca")));
        try(var reopened=AnvilRegionFile.openReadOnly(region,0,0)){
            assert Arrays.equals(updated,reopened.read(new ChunkPos(0,0)).orElseThrow());
            assert Arrays.equals(sibling,reopened.readJournalRecord(new ChunkPos(1,0)).orElseThrow());
        }
        byte[] recovered=Files.readAllBytes(regionFile);
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            assert owner.metadata().time()==123;
        }
        assert Arrays.equals(recovered,Files.readAllBytes(regionFile));
    }

    private static void missingExternal(Path root,boolean clearing,boolean repoint)throws Exception {
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("rescue"));
        Path attempt=Files.createDirectory(rescue.resolve("recovering-"+ID));
        SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        String folder="dimensions/minecraft/overworld/entities",key=folder+"/c.0.0.chunk";
        Path dir=world.resolve(folder);
        var at=new ChunkPos(0,0);var neighbor=new ChunkPos(1,0);
        byte[] one=new byte[650_000],two=new byte[650_000];
        var random=new java.util.Random(2980);random.nextBytes(one);random.nextBytes(two);
        var large=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                "a",new ByteArrayTag(one),"b",new ByteArrayTag(two)));
        var small=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
        var store=new ItemEntityAnvil(dir);
        store.write(Map.of(at,store.read(at),neighbor,store.read(neighbor)),
                Map.of(at,List.of(large),neighbor,List.of(small)),60,()->{});
        Path sidecar=dir.resolve(at.externalFilename()), region=dir.resolve(at.regionFilename());
        byte[] originalRegion=Files.readAllBytes(region),originalExternal=Files.readAllBytes(sidecar),sibling;
        try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){sibling=file.readJournalRecord(neighbor).orElseThrow();}
        assert originalExternal.length>255L*4096;
        Path backup=Files.createDirectories(attempt.resolve("replaced").resolve(folder));
        Files.write(backup.resolve(at.regionFilename()),originalRegion);
        Files.write(backup.resolve(at.externalFilename()),originalExternal);
        one[0]^=99;
        var replacement=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                "a",new ByteArrayTag(one),"b",new ByteArrayTag(two)));
        byte[] destination=NbtCodec.writeNamed(new NbtCodec.Named("",EntityChunkData.writeCurrent(at,List.of(replacement))));
        byte[] framed=clearing?new byte[0]:ByteBuffer.allocate(destination.length+5).putInt(destination.length+1)
                .put((byte)AnvilCompression.STORED.id()).put(destination).array();
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,sha(level),0);
        Path log=rescue.resolve(FIRST);
        try(var journal=RescueJournalFile.create(log,header)){
            journal.append(70,List.of(new RescueJournalFrames.Record(1,70,key,framed)));
        }
        byte[] bytes=Files.readAllBytes(log);
        String marker="calcite-rescue-attempt\nformat=2\nlevel=776f726c64\nworld=776f726c64\nid="+ID
                +"\nplan-sha256="+plan(List.of(Map.entry(key,framed)))+"\nphase=changing\nstore=anvil "+folder
                +"\njournal="+bytes.length+" "+sha(bytes)+" "+FIRST+"\n";
        Files.writeString(attempt.resolve("attempt.bin"),marker);
        Files.createFile(attempt.resolve("changing"));
        // Native publication's exact hazardous boundary: valid external pointer, stream missing.
        if(repoint)Files.write(sidecar,destination);
        else Files.delete(sidecar);
        try(var replay=StockRescueReplay.lockPrivateCopy(world)){
            try {
                replay.apply("world",Map.of(FIRST,bytes),71);
                throw new AssertionError("unmarked replay admitted unreadable external slot");
            }catch(IOException expected){
                assert repoint?expected.getMessage().contains("cannot change compression"):expected instanceof java.nio.file.NoSuchFileException;
            }
        }
        assert Arrays.equals(originalRegion,Files.readAllBytes(region));
        assert repoint?Arrays.equals(destination,Files.readAllBytes(sidecar)):Files.notExists(sidecar);
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            assert owner.metadata().name().equals("Earlier world");
        }
        try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){
            if(clearing)assert !file.hasChunk(at)&&Files.notExists(sidecar);
            else {
                assert file.isExternal(at);
                assert Arrays.equals(framed,file.readJournalRecord(at).orElseThrow());
                assert Arrays.equals(destination,file.read(at).orElseThrow());
            }
            assert Arrays.equals(sibling,file.readJournalRecord(neighbor).orElseThrow())&&file.timestamp(neighbor)==60;
        }
        Path archived;
        try(var names=Files.newDirectoryStream(rescue,"applied-*-"+ID)){archived=names.iterator().next();}
        assert Arrays.equals(originalExternal,Files.readAllBytes(archived.resolve("replaced").resolve(folder).resolve(at.externalFilename())));
        assert Arrays.equals(originalRegion,Files.readAllBytes(archived.resolve("replaced").resolve(folder).resolve(at.regionFilename())));
    }

    private static void refuses(Path world,Path rescue,String reason)throws Exception {
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            throw new AssertionError("expected refusal: "+reason);
        }catch(IOException expected){
            if(!expected.getMessage().contains(reason))throw expected;
        }
    }

    private static Map<String,byte[]> logs(Path rescue)throws IOException {
        var out=new LinkedHashMap<String,byte[]>();
        out.put(FIRST,Files.readAllBytes(rescue.resolve(FIRST)));
        out.put(SECOND,Files.readAllBytes(rescue.resolve(SECOND)));
        return out;
    }

    private static String sha(byte[] bytes)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    // Independent literal construction of native plan_digest, before the Java planner groups keys.
    private static String plan(List<Map.Entry<String,byte[]>> data)throws Exception {
        var bytes=new ByteArrayOutputStream();
        for(var row:data){
            byte[] key=row.getKey().getBytes(StandardCharsets.UTF_8);
            bytes.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(key.length).array());
            bytes.writeBytes(key);
            bytes.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(row.getValue().length).array());
            bytes.writeBytes(MessageDigest.getInstance("SHA-256").digest(row.getValue()));
        }
        return sha(bytes.toByteArray());
    }
}

package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

public final class SavedWorldLockMarkerTest {
    private static final byte[] MARKER="☃".getBytes(StandardCharsets.UTF_8);
    private static final FileTime STAMP=FileTime.fromMillis(1_700_000_000_000L);

    public static void main(String[] args)throws Exception{
        Path temporary=Files.createTempDirectory("calcite-lock-marker");
        try {
            Path world=Files.createDirectory(temporary.resolve("world"));
            createWorld(world);
            Path level=world.resolve("level.dat"),lock=world.resolve("session.lock");
            byte[] before=Files.readAllBytes(level);
            open(world);
            equal(Files.readAllBytes(lock),MARKER,"fresh lease marker");

            // Exact preexisting marker remains unchanged, but the world is still exclusively locked.
            Files.setLastModifiedTime(lock,STAMP);
            var observed=Files.getLastModifiedTime(lock);
            try(var held=SavedWorldStart.open(world)){
                if(!Files.getLastModifiedTime(lock).equals(observed))
                    throw new AssertionError("correct session.lock was rewritten");
                try{
                    open(world);
                    throw new AssertionError("a second exclusive owner was admitted");
                }catch(IOException expected){
                    if(!expected.getMessage().contains("already held"))throw expected;
                }
                if(!Files.getLastModifiedTime(lock).equals(observed))
                    throw new AssertionError("rejected owner changed the lock");
            }
            equal(Files.readAllBytes(lock),MARKER,"untouched marker");

            if(Files.getFileStore(world).supportsFileAttributeView("unix")){
                replaced(world,lock,new byte[0],MARKER,"empty");
                replaced(world,lock,new byte[]{1,2,3},MARKER,"other");
                replaced(world,lock,new byte[]{MARKER[0],MARKER[1]},MARKER,"short");
                replaced(world,lock,new byte[]{1,2,3,4,5},new byte[]{MARKER[0],MARKER[1],MARKER[2],4,5},"prefix without truncate");
                replaced(world,lock,new byte[]{MARKER[0],MARKER[1],MARKER[2],9},
                        new byte[]{MARKER[0],MARKER[1],MARKER[2],9},"marked prefix with tail is not exact");

                // A read-denied but writable lock retains the old behavior.
                if(Files.getFileStore(world).supportsFileAttributeView("posix")){
                    var perms=Files.getPosixFilePermissions(lock);
                    Files.write(lock,new byte[]{1,2,3});
                    try{
                        Files.setPosixFilePermissions(lock,Set.of(PosixFilePermission.OWNER_WRITE));
                        open(world);
                    }finally{Files.setPosixFilePermissions(lock,perms);}
                    equal(Files.readAllBytes(lock),MARKER,"write-only marker fallback");
                }

                Files.delete(lock);
                Path other=Files.write(temporary.resolve("separate"),MARKER);
                Files.createLink(lock,other);
                try{
                    open(world);
                    throw new AssertionError("hard-linked lease accepted");
                }catch(IOException expected){
                    if(!expected.getMessage().contains("more than one link"))throw expected;
                }
                equal(Files.readAllBytes(other),MARKER,"correct marker cannot bypass hard-link refusal");
            }
            equal(Files.readAllBytes(level),before,"opening the lease does not write world metadata");
            System.out.println("saved world startup: exact marker untouched, exclusive lease retained, other markers repaired without truncating or following hard links");
        }finally{
            try(var files=Files.walk(temporary)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void replaced(Path world,Path lock,byte[] initial,byte[] wanted,String description)throws IOException{
        Files.write(lock,initial);Files.setLastModifiedTime(lock,STAMP);
        var before=Files.getLastModifiedTime(lock);
        open(world);
        equal(Files.readAllBytes(lock),wanted,description);
        if(Files.getLastModifiedTime(lock).equals(before))throw new AssertionError("marker wasn't rewritten: "+description);
    }

    private static void open(Path world)throws IOException{
        try(var start=SavedWorldStart.open(world)){
            if(!start.metadata().name().equals("lock fixture"))throw new AssertionError("world did not open");
        }
    }

    private static void createWorld(Path world)throws IOException{
        LevelDatFile.saveCurrent(world,LevelData.parseSnbt("{LevelName:\"lock fixture\",initialized:1b}"),0);
        Path meta=Files.createDirectories(world.resolve("data/minecraft"));
        var dimension=new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),
                "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat")))));
        var settings=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",new CompoundTag(Map.of("seed",new LongTag(17),
                        "dimensions",new CompoundTag(Map.of("minecraft:overworld",dimension))))));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(meta.resolve("world_gen_settings.dat")))){
            gzip.write(NbtCodec.writeNamed(new Named("",settings)));
        }
    }

    private static void equal(byte[] actual,byte[] wanted,String name){
        if(!Arrays.equals(actual,wanted))throw new AssertionError(name);
    }
}

package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class SavedWorldLockMarkerTest {
    private static final byte[] MARKER="☃".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args)throws Exception{
        Path temporary=Files.createTempDirectory("calcite-lock-marker");
        try {
            Path world=Files.createDirectory(temporary.resolve("world"));
            createWorld(world);
            Path level=world.resolve("level.dat"),lock=world.resolve("session.lock");
            byte[] before=Files.readAllBytes(level);
            open(world);
            equal(Files.readAllBytes(lock),MARKER,"fresh lease marker");

            if(Files.getFileStore(world).supportsFileAttributeView("unix")){
                Files.write(lock,new byte[]{1,2,3,4,5});
                open(world);
                equal(Files.readAllBytes(lock),new byte[]{MARKER[0],MARKER[1],MARKER[2],4,5},"prefix without truncate");

                Files.delete(lock);
                Path other=Files.write(temporary.resolve("separate"),new byte[]{4,5,6});
                Files.createLink(lock,other);
                try{
                    open(world);
                    throw new AssertionError("hard-linked lease accepted");
                }catch(IOException expected){
                    if(!expected.getMessage().contains("more than one link"))throw expected;
                }
                equal(Files.readAllBytes(other),new byte[]{4,5,6},"separate hard-link target not modified");
            }
            equal(Files.readAllBytes(level),before,"opening the lease does not write world metadata");
            System.out.println("saved world startup marks exclusive leases without truncating or following hard links");
        }finally{
            try(var files=Files.walk(temporary)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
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

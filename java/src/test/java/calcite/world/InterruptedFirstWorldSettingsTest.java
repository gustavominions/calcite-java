package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3119 physical new-world cut, native flat settings and non-new refusals. */
public final class InterruptedFirstWorldSettingsTest {
    private static final Path SETTINGS=Path.of("data/minecraft/world_gen_settings.dat");
    private static final byte[] MARKER={(byte)0xe2,(byte)0x98,(byte)0x83};

    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void equal(Object actual,Object expected){check(Objects.equals(actual,expected),actual+" != "+expected);}
    private static void bytes(Path path,byte[] before)throws Exception{
        check(Arrays.equals(Files.readAllBytes(path),before),"changed "+path);
    }
    private static CompoundTag gold(){
        var old=new HashMap<>(StockWorldInitializer.settings(1234L,true,false).children());
        var dims=new HashMap<>(((CompoundTag)old.get("dimensions")).children());
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                new CompoundTag(Map.of("layers",new ListTag(10,List.of(
                        new CompoundTag(Map.of("height",new IntTag(1),"block",new StringTag("minecraft:bedrock"))),
                        new CompoundTag(Map.of("height",new IntTag(2),"block",new StringTag("minecraft:gold_block"))))),
                        "biome",new StringTag("minecraft:desert")))));
        dims.put("minecraft:overworld",new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",generator)));
        old.put("dimensions",new CompoundTag(dims));
        // Native server.properties generate-structures defaults to true.
        old.put("generate_structures",new ByteTag((byte)1));
        return new CompoundTag(old);
    }
    private static Path cut(Path base,String name,CompoundTag settings)throws Exception {
        Path world=base.resolve(name),file=world.resolve(SETTINGS);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),settings,ignored->{});
        return world;
    }
    private static void noLevel(Path world){check(Files.notExists(world.resolve("level.dat"),NOFOLLOW_LINKS),"refusal created level.dat");}
    private static void refuse(Path world,Path assets,String text)throws Exception{
        try {StockWorldInitializer.createFlat(world,assets,99L);throw new AssertionError("admitted "+world);}
        catch(IOException failed){check(failed.getMessage().contains(text),failed.toString());}
        noLevel(world);
    }

    public static void main(String[] args)throws Exception {
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(supplied==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(supplied),base=Files.createTempDirectory("interrupted-first-settings");
        try {
            Path gold=cut(base,"gold",gold()),file=gold.resolve(SETTINGS);
            var prior=Files.readAllBytes(file);
            StockWorldInitializer.createFlat(gold,assets,99L);
            check(!Arrays.equals(prior,Files.readAllBytes(file)),"gold settings survived the requested new world");
            var changed=Files.readAllBytes(file);
            try(var world=SavedWorldStart.openForStockStartup(gold,null,null,0)){
                equal(world.commandSeed(),99L);
                check(!world.metadata().initialized(),"first marker was not uninitialized");
                world.initializeStockSpawn(SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null,SavedChunkTicks.stockOwner());
                equal(world.metadata().spawn().pos(),new BlockPos(0,-60,0));
            }
            try(var reopened=SavedWorldStart.open(gold)){
                equal(reopened.commandSeed(),99L);
                check(reopened.metadata().initialized(),"cold level not initialized");
            }
            bytes(file,changed);
            bytes(gold.resolve("session.lock"),MARKER);

            Path same=cut(base,"same",StockWorldInitializer.settings(99L,true,false));
            byte[] unchanged=Files.readAllBytes(same.resolve(SETTINGS));
            Files.write(same.resolve("session.lock"),MARKER);
            StockWorldInitializer.createFlat(same,assets,99L);
            bytes(same.resolve(SETTINGS),unchanged);
            check(!LevelDatFile.readCurrent(same).initialized(),"same bytes did not publish new marker");

            Path extra=cut(base,"extra",gold());
            byte[] extraPrior=Files.readAllBytes(extra.resolve(SETTINGS));
            Files.createDirectories(extra.resolve("dimensions/minecraft/overworld"));
            refuse(extra,assets,"already exists");bytes(extra.resolve(SETTINGS),extraPrior);

            Path backup=cut(base,"backup",gold());
            byte[] backupPrior=Files.readAllBytes(backup.resolve(SETTINGS));
            byte[] backupLevel=Files.readAllBytes(same.resolve("level.dat"));
            Files.write(backup.resolve("level.dat_old"),backupLevel);
            refuse(backup,assets,"already exists");
            bytes(backup.resolve("level.dat_old"),backupLevel);bytes(backup.resolve(SETTINGS),backupPrior);

            Path held=cut(base,"held",gold());
            byte[] heldPrior=Files.readAllBytes(held.resolve(SETTINGS));
            Path lock=held.resolve("session.lock");Files.write(lock,MARKER);
            try(var channel=FileChannel.open(lock,StandardOpenOption.WRITE);var ignored=channel.lock()) {
                refuse(held,assets,"already held");
            }
            bytes(held.resolve(SETTINGS),heldPrior);bytes(lock,MARKER);
            StockWorldInitializer.createFlat(held,assets,99L);equal(LevelDatFile.readCurrent(held).initialized(),false);

            Path unknown=cut(base,"unknown",gold());
            byte[] unknownPrior=Files.readAllBytes(unknown.resolve(SETTINGS));
            byte[] foreign={1,2,3,4};Files.write(unknown.resolve("session.lock"),foreign);
            refuse(unknown,assets,"unknown interrupted");bytes(unknown.resolve(SETTINGS),unknownPrior);
            bytes(unknown.resolve("session.lock"),foreign);

            Path blocked=base.resolve("blocked"),keep=blocked.resolve(SETTINGS).resolve("kept");
            Files.createDirectories(keep.getParent());Files.write(keep,foreign);
            refuse(blocked,assets,"Could not save data to world_gen_settings.dat");bytes(keep,foreign);

            // POSIX hardlink refusal preserves the exact previous settings and
            // outside alias; other platforms keep their native provider behavior.
            Path alias=cut(base,"alias",gold());
            if(Files.getFileStore(alias).supportsFileAttributeView("posix")){
                Path outside=base.resolve("outside.dat");Files.createLink(outside,alias.resolve(SETTINGS));
                byte[] linked=Files.readAllBytes(outside);
                refuse(alias,assets,"already exists");bytes(outside,linked);bytes(alias.resolve(SETTINGS),linked);

                Path denied=cut(base,"denied",gold()),deniedFile=denied.resolve(SETTINGS);
                var full=Files.getPosixFilePermissions(deniedFile);
                byte[] deniedPrior=Files.readAllBytes(deniedFile);
                try {
                    Files.setPosixFilePermissions(deniedFile,java.nio.file.attribute.PosixFilePermissions.fromString("r--------"));
                    boolean actualRefusal=false;
                    try(var write=FileChannel.open(deniedFile,StandardOpenOption.WRITE)){}
                    catch(AccessDeniedException refused){actualRefusal=true;}
                    if(actualRefusal){
                        refuse(denied,assets,"Could not save data to world_gen_settings.dat");
                        bytes(deniedFile,deniedPrior);
                    }
                } finally {Files.setPosixFilePermissions(deniedFile,full);}
                StockWorldInitializer.createFlat(denied,assets,99L);
                check(!LevelDatFile.readCurrent(denied).initialized(),"retry after write refusal did not publish marker");
            }

            System.out.println("CAL-3119 settings-only: old native flat gold -> seed99/grass, identical settings cut, held/released lease, old backup/extra terrain/foreign lock/blocked path/hardlink/write refusals, actual initialized cold spawn.");
        } finally {
            try(var entries=Files.walk(base)){for(var p:entries.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

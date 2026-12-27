package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3142: a failed parent fence must never rotate the two metadata images again. */
public final class MetadataMoveFenceTest {
    private static final UUID OWNER=new UUID(7,11);
    private static LevelData level(String name){
        return LevelData.parseSnbt("{LevelName:\""+name+"\",Time:11L,initialized:0b}");
    }
    private static CompoundTag player(int value){
        return new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),
                "UUID",new IntArrayTag(new int[]{0,7,0,11}),"Value",new IntTag(value)));
    }
    @FunctionalInterface private interface Attempt { void run()throws IOException; }
    private static void failsFence(Attempt operation)throws IOException{
        try{
            operation.run();
            throw new AssertionError("metadata save returned success although directory force was denied");
        }catch(AccessDeniedException expected){}
    }

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        Path root=Files.createTempDirectory("calcite-metadata-move-fence");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("posix")){
                return "MetadataMoveFenceTest: directory permission fault not supported";
            }
            Path probe=Files.createDirectory(root.resolve("probe"));
            var permissions=Files.getPosixFilePermissions(probe);
            try{
                deny(probe);
                if(Files.isReadable(probe)){
                    return "MetadataMoveFenceTest: privileged user cannot inject denied directory reads";
                }
            }finally{Files.setPosixFilePermissions(probe,permissions);}
            existingLevel(root.resolve("level"));
            freshLevel(root.resolve("fresh-level"));
            playerFiles(root.resolve("players"));
            liveLevel(root.resolve("live-level"));
            retryOnlyDirectory(root.resolve("retry"));
            System.out.println("MetadataMoveFenceTest: real denied level/player/clock/checkpoint fences, 10 retries, same published identity and exact backup");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }

    private static void deny(Path folder)throws IOException{
        Files.setPosixFilePermissions(folder,Set.of(PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
    }

    private static void existingLevel(Path world)throws Exception{
        Files.createDirectory(world);
        LevelDatFile.saveCurrent(world,level("old"),1L);
        var current=world.resolve("level.dat");var backup=world.resolve("level.dat_old");
        byte[] before=Files.readAllBytes(current);
        var permissions=Files.getPosixFilePermissions(world);
        try{
            deny(world);
            failsFence(()->LevelDatFile.saveCurrent(world,level("new"),2L));
            // Java copies and fences old before replacing current. Do not weaken this
            // safety to force the new primary past a permanently failed backup fence.
            assert Arrays.equals(before,Files.readAllBytes(current));
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }finally{Files.setPosixFilePermissions(world,permissions);}
        LevelDatFile.saveCurrent(world,level("new"),2L);
        assert LevelDatFile.readCurrent(world).name().equals("new");
        assert Arrays.equals(before,Files.readAllBytes(backup));
        noPending(world);
    }

    private static void freshLevel(Path world)throws Exception{
        Files.createDirectory(world);
        var permissions=Files.getPosixFilePermissions(world);
        try{
            deny(world);
            failsFence(()->LevelDatFile.saveCurrent(world,level("fresh"),3L));
            assert LevelDatFile.readCurrent(world).name().equals("fresh");
            assert Files.notExists(world.resolve("level.dat_old"));
        }finally{Files.setPosixFilePermissions(world,permissions);}
        noPending(world);
    }

    private static void playerFiles(Path folder)throws Exception{
        var store=new PlayerSaveFiles(folder,Clock.systemUTC());
        var current=folder.resolve(OWNER+".dat");var backup=folder.resolve(OWNER+".dat_old");
        var permissions=Files.getPosixFilePermissions(folder);
        try{
            deny(folder);
            // No backup step: the primary move succeeds, only its name fence fails.
            failsFence(()->store.save(OWNER,player(1)));
            assert store.load(OWNER).orElseThrow().data().equals(player(1));
            assert Files.notExists(backup);
            byte[] before=Files.readAllBytes(current);
            failsFence(()->store.save(OWNER,player(2)));
            assert Arrays.equals(before,Files.readAllBytes(current));
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        var checkpoint=store.captureCheckpoint(OWNER).source();
        var ready=PlayerSaveFiles.prepareCheckpoint(checkpoint,player(3));
        var begins=new AtomicInteger();
        byte[] before=Files.readAllBytes(current);
        try{
            deny(folder);
            failsFence(()->store.publishCheckpoint(ready,begins::incrementAndGet));
            assert begins.get()==1;
            assert Arrays.equals(before,Files.readAllBytes(current));
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        // As in the real owner, recapture after an uncertain save rather than retrying
        // the stale checkpoint (which may now have a different backup).
        store.publishCheckpoint(PlayerSaveFiles.prepareCheckpoint(store.captureCheckpoint(OWNER).source(),player(3)),
                begins::incrementAndGet);
        assert store.load(OWNER).orElseThrow().data().equals(player(3));
        assert Arrays.equals(before,Files.readAllBytes(backup));
        noPending(folder);
    }

    private static void liveLevel(Path world)throws Exception{
        Files.createDirectory(world);LevelDatFile.saveCurrent(world,level("live"),4L);
        var current=world.resolve("level.dat");var backup=world.resolve("level.dat_old");
        var clocks=world.resolve("world_clocks.dat");
        var sources=WorldTimeFiles.Sources.capture(world,clocks);
        byte[] before=Files.readAllBytes(current);
        var permissions=Files.getPosixFilePermissions(world);
        var publishes=new AtomicInteger();
        var begins=new AtomicInteger();
        try{
            failsFence(()->WorldTimeFiles.write(sources,level("new-live"),5L,
                    SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of()))),()->deny(world),
                    begins::incrementAndGet,p->publishes.incrementAndGet()));
            assert begins.get()==1&&publishes.get()==0;
            assert Arrays.equals(before,Files.readAllBytes(current));
            assert Arrays.equals(before,Files.readAllBytes(backup));
            assert Files.notExists(clocks);
        }finally{Files.setPosixFilePermissions(world,permissions);}
        WorldTimeFiles.write(WorldTimeFiles.Sources.capture(world,clocks),level("new-live"),5L,
                SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of()))),()->{},
                begins::incrementAndGet,p->publishes.incrementAndGet());
        assert LevelDatFile.readCurrent(world).name().equals("new-live");
        assert Arrays.equals(before,Files.readAllBytes(backup))&&publishes.get()==2;
        noPending(world);
    }

    private static void noPending(Path folder)throws IOException{
        try(var names=Files.list(folder)){
            assert names.noneMatch(p->p.getFileName().toString().endsWith(".pending")
                    ||p.getFileName().toString().startsWith("player-prev-"));
        }
    }

    private static void retryOnlyDirectory(Path folder)throws Exception{
        Files.createDirectory(folder);
        Path target=Files.write(folder.resolve("level.dat"),new byte[]{2});
        Path backup=Files.write(folder.resolve("level.dat_old"),new byte[]{1});
        var staged=Files.write(folder.resolve("level-next"),new byte[]{3});
        Files.move(staged,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        var moved=Files.readAttributes(target,BasicFileAttributes.class).fileKey();
        var permissions=Files.getPosixFilePermissions(folder);
        var calls=new AtomicInteger();
        try{
            deny(folder);
            MetadataPublication.syncMoved(target,parent->{
                calls.incrementAndGet();
                assert Arrays.equals(Files.readAllBytes(target),new byte[]{3})
                        &&Arrays.equals(Files.readAllBytes(backup),new byte[]{1});
                assert Objects.equals(moved,Files.readAttributes(target,BasicFileAttributes.class).fileKey());
                try{RescueFilesystem.syncDirectory(parent);}
                catch(AccessDeniedException actual){
                    // Let the next fence succeed, but keep the actual first denial.
                    Files.setPosixFilePermissions(folder,permissions);throw actual;
                }
            });
            assert calls.get()==2&&!Files.exists(staged);
            calls.set(0);deny(folder);
            failsFence(()->MetadataPublication.syncMoved(target,parent->{
                calls.incrementAndGet();RescueFilesystem.syncDirectory(parent);
            }));
            assert calls.get()==10;
            assert Arrays.equals(Files.readAllBytes(target),new byte[]{3})
                    &&Arrays.equals(Files.readAllBytes(backup),new byte[]{1});
        }finally{Files.setPosixFilePermissions(folder,permissions);}
    }
}

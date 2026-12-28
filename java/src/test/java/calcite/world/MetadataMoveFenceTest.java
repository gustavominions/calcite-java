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
            pairFence(root.resolve("pair"));
            journaledPair(root.resolve("journaled"));
            System.out.println("MetadataMoveFenceTest: native denied pair outcomes, real level/player/clock/checkpoint saves, exact old/new identities, 10 final retries; stale/unknown controls");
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
            // Native CAL-3142: a completed backup rename survives the retry.
            // Even if neither directory fence works, both published images remain.
            assert LevelDatFile.readCurrent(world).name().equals("new");
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }finally{Files.setPosixFilePermissions(world,permissions);}
        byte[] prior=Files.readAllBytes(current);
        for(int i=0;i<3;i++){
            try{
                deny(world);
                String name="next-"+i;
                failsFence(()->LevelDatFile.saveCurrent(world,level(name),3L));
                assert LevelDatFile.readCurrent(world).name().equals(name);
                assert Arrays.equals(prior,Files.readAllBytes(backup));
                prior=Files.readAllBytes(current);
            }finally{Files.setPosixFilePermissions(world,permissions);}
        }
        LevelDatFile.saveCurrent(world,level("healthy"),4L);
        assert LevelDatFile.readCurrent(world).name().equals("healthy");
        assert Arrays.equals(prior,Files.readAllBytes(backup));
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
            assert store.load(OWNER).orElseThrow().data().equals(player(2));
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
            assert store.load(OWNER).orElseThrow().data().equals(player(3));
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        // As in the real owner, recapture after an uncertain save rather than retrying
        // the stale checkpoint (which may now have a different backup).
        byte[] published=Files.readAllBytes(current);
        store.publishCheckpoint(PlayerSaveFiles.prepareCheckpoint(store.captureCheckpoint(OWNER).source(),player(4)),
                begins::incrementAndGet);
        assert store.load(OWNER).orElseThrow().data().equals(player(4));
        assert Arrays.equals(published,Files.readAllBytes(backup));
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
            assert LevelDatFile.readCurrent(world).name().equals("new-live");
            assert Arrays.equals(before,Files.readAllBytes(backup));
            assert Files.notExists(clocks);
        }finally{Files.setPosixFilePermissions(world,permissions);}
        byte[] published=Files.readAllBytes(current);
        WorldTimeFiles.write(WorldTimeFiles.Sources.capture(world,clocks),level("healthy-live"),6L,
                SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of()))),()->{},
                begins::incrementAndGet,p->publishes.incrementAndGet());
        assert LevelDatFile.readCurrent(world).name().equals("healthy-live");
        assert Arrays.equals(published,Files.readAllBytes(backup))&&publishes.get()==2;
        noPending(world);
    }

    private static void pairFence(Path folder)throws Exception{
        Files.createDirectory(folder);
        var primary=Files.write(folder.resolve("level.dat"),new byte[]{2});
        var backup=Files.write(folder.resolve("level.dat_old"),new byte[]{1});
        var permissions=Files.getPosixFilePermissions(folder);
        var stagedOld=folder.resolve("old.pending");var stagedNext=folder.resolve("new.pending");
        Files.write(stagedOld,new byte[]{2});Files.write(stagedNext,new byte[]{3});
        var oldKey=Files.readAttributes(stagedOld,BasicFileAttributes.class).fileKey();
        var nextKey=Files.readAttributes(stagedNext,BasicFileAttributes.class).fileKey();
        var observed=new ArrayList<Path>();var calls=new AtomicInteger();
        try{
            deny(folder);
            MetadataPublication.replacePair(stagedOld,backup,stagedNext,primary,observed::add,p->{
                int turn=calls.incrementAndGet();
                if(turn==1){
                    assert Arrays.equals(Files.readAllBytes(primary),new byte[]{2});
                    assert Arrays.equals(Files.readAllBytes(backup),new byte[]{2});
                    try{RescueFilesystem.syncDirectory(p);throw new AssertionError("real denied fence accepted");}
                    catch(AccessDeniedException denied){Files.setPosixFilePermissions(folder,permissions);throw denied;}
                }
                assert observed.isEmpty();
                assert Arrays.equals(Files.readAllBytes(primary),new byte[]{3});
                assert Arrays.equals(Files.readAllBytes(backup),new byte[]{2});
                RescueFilesystem.syncDirectory(p);
            });
            assert calls.get()==2&&observed.equals(List.of(backup,primary));
            assert Objects.equals(oldKey,Files.readAttributes(backup,BasicFileAttributes.class).fileKey());
            assert Objects.equals(nextKey,Files.readAttributes(primary,BasicFileAttributes.class).fileKey());
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        // Changed same-size/same-mtime backup after the first actual denied
        // fence must refuse the continuation without touching primary.
        Files.write(stagedOld,new byte[]{3});Files.write(stagedNext,new byte[]{4});
        var actualBefore=Files.readAllBytes(primary);
        observed.clear();calls.set(0);
        try{
            deny(folder);
            try{
                MetadataPublication.replacePair(stagedOld,backup,stagedNext,primary,observed::add,p->{
                    calls.incrementAndGet();
                    try{RescueFilesystem.syncDirectory(p);}
                    catch(AccessDeniedException denied){
                        var stamp=Files.getLastModifiedTime(backup);
                        Files.write(backup,new byte[]{9});
                        Files.setLastModifiedTime(backup,stamp);
                        throw denied;
                    }
                });
                throw new AssertionError("changed backup accepted");
            }catch(IOException refused){assert refused.getMessage().contains("before-image changed");}
            assert calls.get()==1&&observed.isEmpty();
            assert Arrays.equals(actualBefore,Files.readAllBytes(primary));
            assert Arrays.equals(Files.readAllBytes(backup),new byte[]{9});
            assert Files.exists(stagedNext);
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        Files.delete(stagedNext);
        // Unknown postmove error is not a recognized directory-open denial.
        Files.write(stagedOld,new byte[]{3});Files.write(stagedNext,new byte[]{4});
        try{
            MetadataPublication.replacePair(stagedOld,backup,stagedNext,primary,observed::add,p->{throw new IOException("unknown fence");});
            throw new AssertionError("unknown fence accepted");
        }catch(IOException expected){assert expected.getMessage().equals("unknown fence");}
        assert Arrays.equals(Files.readAllBytes(primary),new byte[]{3});
        assert Arrays.equals(Files.readAllBytes(backup),new byte[]{3});
        assert observed.isEmpty();
        Files.delete(stagedNext);
        Files.write(stagedOld,new byte[]{3});Files.write(stagedNext,new byte[]{4});
        calls.set(0);
        try{
            deny(folder);
            failsFence(()->MetadataPublication.replacePair(stagedOld,backup,stagedNext,primary,observed::add,p->{
                calls.incrementAndGet();RescueFilesystem.syncDirectory(p);
            }));
            assert calls.get()==11&&observed.isEmpty();
            assert Arrays.equals(Files.readAllBytes(primary),new byte[]{4});
            assert Arrays.equals(Files.readAllBytes(backup),new byte[]{3});
            assert Files.notExists(stagedOld)&&Files.notExists(stagedNext);
        }finally{Files.setPosixFilePermissions(folder,permissions);}
        noPending(folder);
    }

    private static void journaledPair(Path folder)throws Exception{
        Files.createDirectory(folder);
        var world=Files.createDirectory(folder.resolve("world"));
        var journal=Files.createDirectory(folder.resolve("rescue"));
        PreparedWorldEditTest.seed(world,OWNER);
        Path primary=world.resolve("level.dat"),backup=world.resolve("level.dat_old"),
                clocks=world.resolve("data/minecraft/world_clocks.dat");
        byte[] before=Files.readAllBytes(primary),beforeClock=Files.readAllBytes(clocks);
        var permissions=Files.getPosixFilePermissions(world);
        byte[] pendingClock,pendingLevel,originalJournal;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
            var plan=owner.prepareLocalClockSave();
            long time=plan.start().metadata().time()+1;
            owner.rescueTick(time);
            try{
                plan.flush(time,plan.start().clocks().tick(true,true),123456,()->deny(world),
                        p->{throw new AssertionError("unsynced pair received a publication witness");});
                throw new AssertionError("unsynced journaled pair acknowledged");
            }catch(SavedWorldStart.SaveWriteUncertain expected){
                assert expected.part()==SavedWorldStart.SaveWriteUncertain.Part.WORLD_TIME;
            }finally{Files.setPosixFilePermissions(world,permissions);}
            assert LevelDatFile.readCurrent(world).time()==time;
            assert Arrays.equals(before,Files.readAllBytes(backup));
            assert Arrays.equals(beforeClock,Files.readAllBytes(clocks));
            originalJournal=Files.readAllBytes(journal.resolve("journal-1.bin"));
            var records=RescueJournalFrames.read(originalJournal).batches().getLast().records();
            pendingClock=records.stream().filter(r->r.key().equals("data/minecraft/world_clocks.dat")).findFirst().orElseThrow().payload();
            pendingLevel=records.stream().filter(r->r.key().equals("level.dat")).findFirst().orElseThrow().payload();
            assert Arrays.equals(pendingLevel,Files.readAllBytes(primary));
            try{owner.checkpointDrainedRescue();throw new AssertionError("lost pair retired rescue");}
            catch(IOException refused){}
            try{owner.close();throw new AssertionError("lost pair closed healthy");}
            catch(IOException refused){assert refused.getMessage().contains("rescue journal retained");}
        }
        assert Arrays.equals(originalJournal,Files.readAllBytes(journal.resolve("journal-1.bin")));
        // Rewind one physical member as a crash could; actual cold owner must
        // recover both from the unchanged original journal.
        Files.write(primary,before);
        try(var cold=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
            assert Arrays.equals(pendingLevel,Files.readAllBytes(primary));
            assert Arrays.equals(pendingClock,Files.readAllBytes(clocks));
            assert Arrays.equals(before,Files.readAllBytes(backup));
        }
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

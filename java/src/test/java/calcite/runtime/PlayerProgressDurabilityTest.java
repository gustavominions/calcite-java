package calcite.runtime;

import calcite.data.ProgressJson;
import calcite.wire.MinecraftProtocol;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class PlayerProgressDurabilityTest {
    private static final UUID PLAYER=new UUID(506,190),NEIGHBOR=new UUID(506,192);
    private static final String CUSTOM="minecraft:custom",JUMP="minecraft:jump";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_123_456_000L);

    public static void main(String[] args)throws Exception{
        var world=Files.createTempDirectory("player-progress-durable");
        try{
            SavedWorldStartTest.setUp(world);
            statistics(world);
            advancements(world);
            try(var reopened=SavedWorldStart.open(world)){assert reopened.metadata().name().equals("Earlier world");}
            System.out.println("PlayerProgressDurabilityTest: exact no-op, readonly refusal, durable progress publication, stale/witness protection and cold reopen");
        }finally{
            try(var files=Files.walk(world)){
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    private static void statistics(Path world)throws Exception{
        var writer=new PlayerStatisticsFiles(world);
        var one=stats(1);var two=stats(2);var three=stats(3);
        Path folder=world.resolve("players/stats"),target=folder.resolve(PLAYER+".json");
        byte[] original=one.saveJson().getBytes(StandardCharsets.UTF_8);
        writer.saveSnapshot(PLAYER,one.saveJson(),bytes->{
            assert Files.notExists(target)&&Arrays.equals(bytes,original);
            Arrays.fill(bytes,(byte)0); // witness borrows a detached image, not the source.
        });
        assert Arrays.equals(Files.readAllBytes(target),original);
        writer.save(NEIGHBOR,stats(7));var adjacent=folder.resolve(NEIGHBOR+".json");
        byte[] neighbor=Files.readAllBytes(adjacent);
        Files.setLastModifiedTime(target,STAMP);
        var identity=Files.readAttributes(target,BasicFileAttributes.class,NOFOLLOW_LINKS);
        writer.saveSnapshot(PLAYER,one.saveJson(),bytes->{throw new AssertionError("unchanged stats called journal");});
        sameIdentity(target,identity);
        readonly(target,()->writer.save(PLAYER,one),()->writer.save(PLAYER,two));
        refuses(()->writer.saveSnapshot(PLAYER,two.saveJson(),bytes->{
            assert Arrays.equals(Files.readAllBytes(target),original);
            throw new IOException("fixture: no journal witness");
        }));
        sameIdentity(target,identity);
        // A completed witness cannot authorize replacing a changed original.
        refuses(()->writer.saveSnapshot(PLAYER,two.saveJson(),bytes->Files.writeString(target,three.saveJson())));
        assert Files.readString(target).equals(three.saveJson());
        writer.saveSnapshot(PLAYER,two.saveJson(),bytes->{
            assert Arrays.equals(bytes,two.saveJson().getBytes(StandardCharsets.UTF_8));
            assert Files.readString(target).equals(three.saveJson());
        });
        assert new PlayerStatisticsFiles(world).load(PLAYER,false).orElseThrow().value(CUSTOM,JUMP)==2;
        assert Arrays.equals(Files.readAllBytes(adjacent),neighbor);
        noTemp(folder);
    }

    private static void advancements(Path world)throws Exception{
        var writer=new PlayerProgressFiles(world);
        byte[] one=progress("2026-12-23 11:00:00 +0000"),two=progress("2026-12-23 11:00:01 +0000"),
                three=progress("2026-12-23 11:00:02 +0000"),caller=one.clone();
        var folder=world.resolve("players/advancements");
        var target=folder.resolve(PLAYER+".json");
        writer.saveAdvancementsSnapshot(PLAYER,caller,bytes->{
            assert Files.notExists(target)&&Arrays.equals(bytes,one);
            Arrays.fill(bytes,(byte)0);
        });
        assert Arrays.equals(caller,one)&&Arrays.equals(Files.readAllBytes(target),one);
        writer.saveAdvancementsSnapshot(NEIGHBOR,three,bytes->{});
        var adjacent=folder.resolve(NEIGHBOR+".json");
        Files.setLastModifiedTime(target,STAMP);
        var identity=Files.readAttributes(target,BasicFileAttributes.class,NOFOLLOW_LINKS);
        writer.saveAdvancementsSnapshot(PLAYER,one,bytes->{throw new AssertionError("unchanged advancements called journal");});
        sameIdentity(target,identity);
        readonly(target,()->writer.saveAdvancementsSnapshot(PLAYER,one,bytes->{}),
                ()->writer.saveAdvancementsSnapshot(PLAYER,two,bytes->{}));
        refuses(()->writer.saveAdvancementsSnapshot(PLAYER,two,bytes->{
            assert Arrays.equals(Files.readAllBytes(target),one);
            throw new IOException("fixture: no journal witness");
        }));
        sameIdentity(target,identity);
        refuses(()->writer.saveAdvancementsSnapshot(PLAYER,two,bytes->Files.write(target,three)));
        assert Arrays.equals(Files.readAllBytes(target),three);
        writer.saveAdvancementsSnapshot(PLAYER,two,bytes->{
            assert Arrays.equals(bytes,two)&&Arrays.equals(Files.readAllBytes(target),three);
        });
        assert Arrays.equals(Files.readAllBytes(target),two)&&Arrays.equals(Files.readAllBytes(adjacent),three);
        var read=new PlayerProgressFiles(world).loadAdvancements(PLAYER).orElseThrow();
        assert read.sourceVersion()==MinecraftProtocol.DATA_VERSION&&read.progress().size()==1;
        noTemp(folder);
    }

    private static PlayerStatistics stats(int jumps){
        var stats=new PlayerStatistics(false);stats.awardCustom("jump",jumps);return stats;
    }

    private static byte[] progress(String time)throws IOException{
        return ProgressJson.advancements(Map.of("minecraft:story/root",Map.of("criteria",Map.of("done",time),"done",true)),
                MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT);
    }

    private static void sameIdentity(Path target,BasicFileAttributes prior)throws IOException{
        var current=Files.readAttributes(target,BasicFileAttributes.class,NOFOLLOW_LINKS);
        assert current.lastModifiedTime().equals(prior.lastModifiedTime())&&Objects.equals(current.fileKey(),prior.fileKey());
    }

    private static void readonly(Path target,Io same,Io changed)throws Exception{
        if(!Files.getFileStore(target).supportsFileAttributeView("posix"))return;
        var before=Files.readAllBytes(target);
        var permissions=Files.getPosixFilePermissions(target);
        try{
            Files.setPosixFilePermissions(target,PosixFilePermissions.fromString("r--------"));
            // The usual unprivileged CI JVM must be denied; privileged runners may still write.
            if(!Files.isWritable(target)){
                refuses(same);refuses(changed);
                assert Arrays.equals(before,Files.readAllBytes(target));
            }
        }finally{Files.setPosixFilePermissions(target,permissions);}
    }

    private static void noTemp(Path folder)throws IOException{
        try(var all=Files.list(folder)){assert all.noneMatch(p->p.getFileName().toString().endsWith(".pending"));}
    }
    private interface Io {void run()throws IOException;}
    private static void refuses(Io action)throws IOException{
        try{action.run();throw new AssertionError("unsafe progress write admitted");}
        catch(IOException expected){}
    }
}

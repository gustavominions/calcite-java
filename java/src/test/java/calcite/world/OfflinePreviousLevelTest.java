package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class OfflinePreviousLevelTest {
    private static final LocalDateTime NOW=LocalDateTime.of(2026,12,19,15,5,4);
    private static final byte[] BROKEN={1,2,3,4};

    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory("calcite-previous-level");
        try{
            Path source=Files.createDirectory(scratch.resolve("source")),copy=scratch.resolve("copy");
            Files.write(source.resolve("session.lock"),new byte[]{8});
            Path primary=source.resolve("level.dat"),previous=source.resolve("level.dat_old");
            LevelDatFile.saveCurrent(source,LevelData.parseSnbt("{LevelName:\"previous\"}"),0);
            Files.move(primary,previous);
            byte[] prior=Files.readAllBytes(previous);
            Files.write(primary,BROKEN);
            Files.writeString(source.resolve("retained.txt"),"untouched");
            Path archived=OfflineWorldRecovery.restoreLevel(source,copy,NOW).orElseThrow();
            check(archived.equals(copy.resolve("level.dat_corrupted_2026-12-19_15-05-04")),"native archive name");
            equalsBytes(archived,BROKEN);
            equalsBytes(copy.resolve("level.dat"),prior);
            check(LevelDatFile.readCurrent(copy).name().equals("previous"),"recovered metadata loads");
            check(Files.notExists(copy.resolve("level.dat_old")),"fallback consumed only in the copy");
            check(Files.readString(copy.resolve("retained.txt")).equals("untouched"),"ordinary files copied");
            OfflineWorldRecovery.requireFinishedCopy(copy);
            equalsBytes(primary,BROKEN);
            equalsBytes(previous,prior);
            equalsBytes(source.resolve("session.lock"),new byte[]{8});

            Files.delete(primary);
            Path missing=scratch.resolve("missing-primary");
            check(OfflineWorldRecovery.restoreLevel(source,missing,NOW).isEmpty(),"missing primary not archived");
            equalsBytes(missing.resolve("level.dat"),prior);
            check(Files.notExists(primary),"source primary still absent");
            equalsBytes(previous,prior);

            writeLegacyPrimary(primary);
            try{
                OfflineWorldRecovery.restoreLevel(source,scratch.resolve("legacy-refusal"),NOW);
                throw new AssertionError("readable old data replaced");
            }catch(IOException expected){
                check(expected.getMessage().contains("conversion"),"incompatible primary refused");
            }
            check(Files.notExists(scratch.resolve("legacy-refusal")),"no copy for incompatible data");

            // Native read_level returns a readable empty Data compound;
            // it does not treat that primary as corruption and replace it.
            byte[] foreign=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("unrelated",new IntTag(4))))));
            rejectPrimary(source,primary,previous,prior,foreign,scratch.resolve("readable-root"));
            var deep=new java.io.ByteArrayOutputStream();
            try(var out=new java.io.DataOutputStream(deep)){
                out.writeByte(10);out.writeShort(0);
                for(int i=0;i<NbtCodec.DEFAULT_LIMITS.depth()+2;i++){out.writeByte(10);out.writeShort(0);}
                for(int i=0;i<NbtCodec.DEFAULT_LIMITS.depth()+3;i++)out.writeByte(0);
            }
            rejectPrimary(source,primary,previous,prior,AnvilCompression.GZIP.compress(deep.toByteArray()),scratch.resolve("bounded-root"));
            // A valid raw NBT alternate file is not evidence of damaged
            // compressed world metadata either.
            rejectPrimary(source,primary,previous,prior,NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of()))),scratch.resolve("alternate-root"));

            Files.write(primary,BROKEN);
            Path priorArchive=Files.writeString(source.resolve("level.dat_corrupted_2026-12-19_15-05-04"),"keep me");
            Path collision=scratch.resolve("archive-collision");
            try{
                OfflineWorldRecovery.restoreLevel(source,collision,NOW);
                throw new AssertionError("earlier archive overwritten");
            }catch(IOException expected){
                check(expected.getMessage().contains("copy left incomplete"),"failed copy remains marked");
            }
            try{
                OfflineWorldRecovery.requireFinishedCopy(collision);
                throw new AssertionError("incomplete copy was eligible to start");
            }catch(IOException expected){
                check(expected.getMessage().contains("unfinished"),"startup refuses incomplete copy");
            }
            check(Files.readString(priorArchive).equals("keep me"),"previous archive untouched");
            equalsBytes(primary,BROKEN);
            equalsBytes(previous,prior);
            System.out.println("explicit previous level recovery: validated backup, unchanged source and bounded compatibility");
        }finally{
            try(var files=Files.walk(scratch)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void rejectPrimary(Path source,Path primary,Path previous,byte[] backup,byte[] body,Path target)throws Exception{
        Files.write(primary,body);
        try{OfflineWorldRecovery.restoreLevel(source,target,NOW);throw new AssertionError("unverified corruption admitted: "+target);}
        catch(IOException expected){}
        check(Files.notExists(target),"invalid private recovery started");
        equalsBytes(primary,body);equalsBytes(previous,backup);
    }

    private static void writeLegacyPrimary(Path path)throws IOException{
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){
            gzip.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("Data",new CompoundTag(Map.of(
                    "version",new IntTag(LevelData.FORMAT),"DataVersion",new IntTag(3700))))))));
        }
    }

    private static void equalsBytes(Path path,byte[] bytes)throws IOException{
        check(Arrays.equals(Files.readAllBytes(path),bytes),"exact bytes: "+path.getFileName());
    }

    private static void check(boolean test,String message){
        if(!test)throw new AssertionError(message);
    }
}

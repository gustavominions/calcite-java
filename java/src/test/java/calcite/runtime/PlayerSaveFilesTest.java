package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class PlayerSaveFilesTest {
    private static final UUID ID=new UUID(0,15);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static CompoundTag record(double x,int version){
        return new CompoundTag(Map.of("DataVersion",new IntTag(version),"marker",new StringTag("must preserve"),
                "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(1)))));
    }
    private static double x(PlayerSaveFiles.Loaded loaded){return SavedPlayerPosition.read(loaded.data()).position().orElseThrow().x();}
    private static void writeGzip(Path path,CompoundTag data)throws IOException{
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){
            gzip.write(NbtCodec.writeNamed(new Named("",data)));
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("calcite-player-saves");
        try{
            var store=new PlayerSaveFiles(dir,Clock.fixed(Instant.parse("2026-10-31T01:02:03Z"),ZoneOffset.UTC));
            var current=dir.resolve(ID+".dat");var backup=dir.resolve(ID+".dat_old");
            eq(store.load(ID),Optional.empty());
            store.save(ID,record(20,PlayerSaveFiles.VERSION));
            eq(Files.exists(backup),false);
            var data=record(7,PlayerSaveFiles.VERSION);
            var ready=PlayerSaveFiles.prepare(ID,data);
            eq(x(store.load(ID).orElseThrow()),20.0);
            eq(Files.exists(backup),false);
            try{PlayerSaveFiles.readOnly(dir).savePrepared(ready);throw new AssertionError("prepared bytes bypassed read-only");}
            catch(IOException expected){eq(expected.getMessage(),"player saves were opened read-only");}
            eq(x(store.load(ID).orElseThrow()),20.0);
            eq(Files.exists(backup),false);
            var witness=dir.resolve("witness.gz");
            writeGzip(witness,data);
            store.savePrepared(ready);
            eq(Arrays.mismatch(Files.readAllBytes(current),Files.readAllBytes(witness)),-1);
            eq(x(store.load(ID).orElseThrow()),7.0);
            try(var stream=new java.util.zip.GZIPInputStream(Files.newInputStream(backup))){
                var c=(CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                eq(SavedPlayerPosition.read(c).position().orElseThrow().x(),20.0);
            }
            eq(store.load(ID).orElseThrow().data().children().get("marker"),new StringTag("must preserve"));
            Files.write(current,new byte[]{1,2,3});var modified=FileTime.from(Instant.parse("2023-11-14T22:13:20Z"));
            Files.setLastModifiedTime(current,modified);
            var reused=store.load(ID).orElseThrow();eq(x(reused),20.0);eq(reused.from(),PlayerSaveFiles.From.PREVIOUS);
            eq(reused.currentWarning().isPresent(),true);
            var corrupt=dir.resolve(ID+"_corrupted_2026-10-31_01-02-03.dat");
            eq(Files.getLastModifiedTime(corrupt),modified);eq(HexFormat.of().formatHex(Files.readAllBytes(corrupt)),"010203");
            writeGzip(current,record(25,PlayerSaveFiles.VERSION-1));
            try{store.load(ID);throw new AssertionError("data fixer claimed without implementation");}
            catch(PlayerSaveFiles.VersionMismatch expected){}
            Files.write(current,new byte[]{7,8});Files.write(backup,new byte[]{6});
            try{store.load(ID);throw new AssertionError("both unreadable must not appear as new player");}
            catch(IOException expected){eq(expected.getSuppressed().length,1);}
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        System.out.println("Player files: named GZIP current, previous backup, corruption bytes/time, version and fail-closed checks passed");
    }
}

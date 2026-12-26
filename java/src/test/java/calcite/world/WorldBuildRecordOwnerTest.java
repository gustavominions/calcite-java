package calcite.world;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.*;

public final class WorldBuildRecordOwnerTest {
    static final String HASH="0985f5498af71178da54bfe2756fefe63cc56ddb99b4bdb5e79aafc3f5382a60";
    static final String TAG="nightly-2026-12-25", BASE="2026-12-25T12:00:00Z";
    static final List<String> OLD=List.of(
        "", "v1.0.0\n", "v1.0.0\n2026-12-26T12:00:00Z\n",
        "nightly-2026-12-24\n2026-12-24T00:00:00Z\n",
        "nightly-2026-12-26\n2026-12-26T00:00:00Z\n",
        "nightly-2026-12-25\n2026-12-26T12:00:00Z\n",
        "nightly-2026-12-26\nsoon\n", "not-a-tag\n2026-12-26T00:00:00Z\n",
        "v1.0.0\n\n", "v1.0.0\n2026-12-26T00:00:00Z\n\n",
        "v1.0.0\r\n2026-12-26T00:00:00Z\r\n",
        "v1.0.0\r2026-12-26T00:00:00Z",
        "nightly\n2026-12-25T12:00:00.0009Z\n",
        "nightly\n2026-12-25T12:00:00,001Z\n",
        "nightly\n2026-12-25T13:00:00+01:00\n",
        "nightly\n2026-12-25 13:01+0100\n",
        "nightly\n2026-12-25T13+01\n",
        "nightly\n2026-12-26Z\n",
        "nightly\n2026-12-25t13:00:00z\n",
        "nightly\n2026-12-25T13:00:00+23:59\n",
        "nightly\n2026-12-25T24:00:00Z\n",
        "nightly-26.4.1\n2026-12-26T00:00:00Z\n",
        "26.4.1-2026-12-26.1\n2026-12-26T00:00:00Z\n");
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static String witness(Path root)throws Exception{
        var result=new StringBuilder();
        // Synthetic comparison vectors only; startup identity is never sourced from these.
        var id=new WorldBuildRecord.Identity(TAG,BASE,"0".repeat(40));
        for(int i=0;i<OLD.size();i++){
            Path dir=Files.createDirectory(root.resolve("world-"+i)),file=dir.resolve(WorldBuildRecord.WORLD_FILE);
            String old=OLD.get(i);
            if(!old.isEmpty()){Files.createDirectories(file.getParent());Files.writeString(file,old);}
            result.append(i+":"+WorldBuildRecord.note(dir,id).orElse("-")+"\n");
            eq(Files.readString(file),TAG+"\n"+BASE+"\n");
            var mark=FileTime.fromMillis(946684800000L);Files.setLastModifiedTime(file,mark);
            eq(WorldBuildRecord.note(dir,id),Optional.empty());eq(Files.getLastModifiedTime(file),mark);
        }
        for(String[] r:List.of(
            new String[]{"v1.0.10","soon","v1.0.9","later"},
            new String[]{"v1.0.1","2026-12-24T00:00:00Z","v1.1.0","2026-12-23T00:00:00Z"},
            new String[]{"v1.0.0","2026-12-25T00:00:00Z","v1.0.0","2026-12-24T00:00:00Z"},
            new String[]{"nightly","soon","v1.0.0",""},
            new String[]{"v1.0.0","2026-12-26T00:00:00Z","nightly","2026-12-25T00:00:00Z"}))
            result.append("ahead:"+WorldBuildRecord.ahead(r[0],r[1],r[2],r[3])+"\n");
        for(String t:List.of("v1.0.0","v00.1.0","v9.9999.0","v9.10000.0","nightly","nightly-2026-13-99","nightly-26.4.1",
                "nightly-26","26.4.1-2026-12-26.001","26.4-2026-12-26.","26.4.1-2026-12-26/","../v1.0.0"))
            result.append("tag:"+t+":"+WorldBuildRecord.tag(t)+"\n");
        Path large=Files.createDirectory(root.resolve("large")),largeFile=large.resolve(WorldBuildRecord.WORLD_FILE);
        Files.createDirectories(largeFile.getParent());Files.writeString(largeFile,"x".repeat(257));
        eq(WorldBuildRecord.note(large,id),Optional.empty());eq(Files.readString(largeFile),TAG+"\n"+BASE+"\n");
        // An unwriteable path is passive, not a startup failure.
        Path blocked=Files.createDirectory(root.resolve("blocked"));Files.writeString(blocked.resolve("data"),"not a directory");
        eq(WorldBuildRecord.note(blocked,id),Optional.empty());eq(Files.readString(blocked.resolve("data")),"not a directory");
        result.append(WorldBuildRecord.warning("v1.0.0","v0.1.0")+"\n");
        return result.toString();
    }
    static void actualOwner(Path root,boolean stamped)throws Exception{
        Path world=Files.createDirectory(root.resolve("locked-world"));SavedWorldStartTest.setUp(world);
        Path file=world.resolve(WorldBuildRecord.WORLD_FILE);Files.createDirectories(file.getParent());
        String before="v1.0.0\n2026-12-26T00:00:00Z\n";Files.writeString(file,before);
        var warned=new ArrayList<String>();
        try(var save=SavedWorldStart.open(world)){
            WorldBuildRecord.noteRunning(world,warned::add);
            if(!stamped){eq(warned,List.of());eq(Files.readString(file),before);}
            else {
                var stamp=WorldBuildRecord.runningIdentity().orElseThrow();
                eq(stamp.tag(),"v0.1.0");eq(stamp.base(),"2026-12-24T12:00:00Z");
                eq(Files.readString(file),stamp.tag()+"\n"+stamp.base()+"\n");
                eq(warned,List.of(WorldBuildRecord.warning("v1.0.0",stamp.tag())));
            }
        }
        try(var reopened=SavedWorldStart.open(world)){
            var after=new ArrayList<String>();
            WorldBuildRecord.noteRunning(world,after::add);eq(after,List.of());
        }
    }
    public static void main(String[] args)throws Exception{
        boolean stamped=Arrays.asList(args).contains("--stamped");
        String trace;Path root=Files.createTempDirectory("world-build-record");
        try{trace=witness(root);actualOwner(root,stamped);}
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(Arrays.asList(args).contains("--witness"))System.out.print(trace);
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes(StandardCharsets.US_ASCII))),HASH);
        if(!Arrays.asList(args).contains("--witness"))System.out.println("41 native passive record rows exact; physical no-op and locked "+(stamped?"packaged":"dev")+" identity: "+HASH);
    }
}

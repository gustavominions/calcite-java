package calcite.world;

import calcite.wire.MinecraftProtocol;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RescueRetirementTest {
    private static final String FIRST="journal-8.bin",NEXT="journal-9.bin",THIRD="journal-10.bin";
    private static final String PROGRESS="players/stats/00000000-0000-0000-0000-000000000011.json";

    public static void main(String[] args)throws Exception {
        if(args.length==2){
            Path world=Path.of(args[0]),rescue=Path.of(args[1]);
            var logs=Map.of(FIRST,Files.readAllBytes(rescue.resolve(FIRST)),NEXT,Files.readAllBytes(rescue.resolve(NEXT)));
            try(var file=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=file.lock()){
                assert StockRescueReplay.durableCheckpoint(world,lease,"world",logs);
                RescueRetirement.mark(rescue,"world",lease,logs);
                Files.delete(rescue.resolve(FIRST));
                RescueFilesystem.syncDirectory(rescue);
                Runtime.getRuntime().halt(83);
            }
            throw new AssertionError("retirement child did not reach its cut");
        }
        Path root=Files.createTempDirectory("rescue-retirement-");
        try {
            javaRetire(root.resolve("cut"));
            nativeRetire(root.resolve("native"));
            refuses(root.resolve("refusals"));
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueRetirementTest: child death during retirement, archived native journals, changed same-size journal recovered");
    }

    private static void javaRetire(Path root)throws Exception{
        Path world=world(root),rescue=Files.createDirectory(root.resolve("rescue"));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        journal(rescue.resolve(FIRST),level,"level.dat",level);
        byte[] remaining=journal(rescue.resolve(NEXT),level,"level.dat",level);
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-Xmx384m","-ea","-cp",System.getProperty("java.class.path"),
                RescueRetirementTest.class.getName(),world.toString(),rescue.toString()).inheritIO().start();
        if(!child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)){child.destroyForcibly();throw new AssertionError("child hung");}
        assert child.exitValue()==83;
        assert Files.notExists(rescue.resolve(FIRST))&&Arrays.equals(remaining,Files.readAllBytes(rescue.resolve(NEXT)));
        String marker=Files.readString(rescue.resolve("retiring.bin"));
        assert marker.startsWith("calcite-rescue-retiring\nformat=1\nlevel=776f726c64\nto=-\ncount=2\n");
        Files.writeString(rescue.resolve("retiring.bin.part"),"unpublished part");
        start(world,rescue);
        assert Files.notExists(rescue.resolve(NEXT))&&Files.notExists(rescue.resolve("retiring.bin"))&&Files.notExists(rescue.resolve("retiring.bin.part"));
        assert Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")));
        start(world,rescue);
    }

    private static void nativeRetire(Path root)throws Exception{
        Path world=world(root),rescue=Files.createDirectory(root.resolve("rescue"));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        byte[] first=journal(rescue.resolve(FIRST),level,"level.dat",level);
        byte[] next=journal(rescue.resolve(NEXT),level,"level.dat",level);
        byte[] old=json(1),fresh=json(2);
        Path progress=world.resolve(PROGRESS);Files.createDirectories(progress.getParent());Files.write(progress,old);
        byte[] oldJournal=journal(rescue.resolve(THIRD),level,PROGRESS,old);
        Files.delete(rescue.resolve(THIRD));
        byte[] newJournal=journal(rescue.resolve(THIRD),level,PROGRESS,fresh);
        assert oldJournal.length==newJournal.length&&!Arrays.equals(oldJournal,newJournal);
        Path archive=Files.createDirectory(rescue.resolve("applied-native"));
        Files.move(rescue.resolve(FIRST),archive.resolve(FIRST));
        var retired=new LinkedHashMap<String,byte[]>();
        retired.put(FIRST,first);retired.put(NEXT,next);retired.put(THIRD,oldJournal);
        Files.writeString(rescue.resolve("retiring.bin"),marker("world","applied-native",retired));
        start(world,rescue);
        assert Arrays.equals(next,Files.readAllBytes(archive.resolve(NEXT)));
        assert Arrays.equals(first,Files.readAllBytes(archive.resolve(FIRST)));
        assert Files.notExists(archive.resolve(THIRD));
        // The new same-size file was not the journal whose retirement native committed.
        assert Arrays.equals(fresh,Files.readAllBytes(progress));
        assert Files.notExists(rescue.resolve(THIRD))&&Files.notExists(rescue.resolve("retiring.bin"));
        try(var archives=Files.newDirectoryStream(rescue,"applied-*")){
            var found=new java.util.ArrayList<Path>();for(var p:archives)if(!p.equals(archive))found.add(p);
            assert found.size()==1&&Arrays.equals(newJournal,Files.readAllBytes(found.getFirst().resolve(THIRD)));
        }
        assert Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")));
    }

    private static void refuses(Path root)throws Exception{
        Path world=world(root),rescue=Files.createDirectory(root.resolve("rescue"));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        byte[] a=journal(rescue.resolve(FIRST),level,"level.dat",level),b=journal(rescue.resolve(NEXT),level,"level.dat",level);
        var rows=new LinkedHashMap<String,byte[]>();rows.put(FIRST,a);rows.put(NEXT,b);
        for(var bad:List.of(marker("other","-",rows),marker("world","../outside",rows),
                marker("world","-",rows).replace(SavedWorldWritePlan.digest(a),"-"),
                marker("world","-",rows).replace("count=2","count=3"))){
            Files.writeString(rescue.resolve("retiring.bin"),bad);
            expectRefused(world,rescue);
            assert Arrays.equals(a,Files.readAllBytes(rescue.resolve(FIRST)))&&Arrays.equals(b,Files.readAllBytes(rescue.resolve(NEXT)));
        }
        Path archive=Files.createDirectory(rescue.resolve("refused-collision"));
        Files.write(archive.resolve(NEXT),new byte[]{1,2,3});
        Files.writeString(rescue.resolve("retiring.bin"),marker("world","refused-collision",rows));
        expectRefused(world,rescue);
        assert Arrays.equals(a,Files.readAllBytes(rescue.resolve(FIRST)))&&Arrays.equals(b,Files.readAllBytes(rescue.resolve(NEXT)));
        assert Arrays.equals(new byte[]{1,2,3},Files.readAllBytes(archive.resolve(NEXT)));
        Files.delete(archive.resolve(NEXT));
        start(world,rescue);
        assert Arrays.equals(a,Files.readAllBytes(archive.resolve(FIRST)))&&Arrays.equals(b,Files.readAllBytes(archive.resolve(NEXT)));
    }

    private static Path world(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world"));SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));return world;
    }
    private static byte[] json(int count){
        return ("{\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+",\"fixture\":"+count+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
    private static byte[] journal(Path path,byte[] level,String key,byte[] payload)throws Exception{
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"00000000000000000000000000000011",
                SavedWorldWritePlan.digest(level),0);
        try(var log=RescueJournalFile.create(path,header)){log.append(12,List.of(new RescueJournalFrames.Record(1,12,key,payload)));}
        return Files.readAllBytes(path);
    }
    private static String marker(String level,String to,Map<String,byte[]> journals){
        String hex=java.util.HexFormat.of().formatHex(level.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var out=new StringBuilder("calcite-rescue-retiring\nformat=1\nlevel=").append(hex).append("\nto=").append(to)
                .append("\ncount=").append(journals.size()).append('\n');
        journals.forEach((name,bytes)->out.append("journal=").append(bytes.length).append(' ')
                .append(SavedWorldWritePlan.digest(bytes)).append(' ').append(name).append('\n'));
        return out.toString();
    }
    private static void start(Path world,Path rescue)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            assert owner.metadata().name().equals("Earlier world");
        }
    }
    private static void expectRefused(Path world,Path rescue)throws IOException{
        try{start(world,rescue);throw new AssertionError("expected retirement refusal");}
        catch(IOException expected){assert Files.exists(rescue.resolve("retiring.bin"));}
    }
}

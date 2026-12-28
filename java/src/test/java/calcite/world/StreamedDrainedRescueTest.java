package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.security.MessageDigest;

/** Actual world/command-storage owner with a journal larger than the maximum
 * full-save image budget, not a synthetic raw journal benchmark. */
public final class StreamedDrainedRescueTest {
    private static final int NAMES=54,SIZE=650_000;
    private static final String REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos AT=new ChunkPos(0,0);
    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory("streamed-drain");
        try{
            Path world=Files.createDirectory(scratch.resolve("world")),logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var expected=new ArrayList<String>();
            byte[] terrain;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",64L<<20)){
                var clock=owner.prepareStockClockSave();var start=clock.start();
                owner.rescueTick(45);
                clock.checkpoint(45,start.clocks(),1_700_000_000_000L,PlayJoinPackets.Difficulty.NORMAL);
                var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                        world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
                var disk=owner.openStockChunkStorage("minecraft:overworld",(CompoundTag)settings.children().get("data"),
                        SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var before=disk.load(AT).orElseThrow().document();
                var fields=new LinkedHashMap<>(before.tag().children());fields.put("LastUpdate",new LongTag(45));
                var after=before.withTag(new CompoundTag(fields));
                disk.save(AT,before,after,new AtomicBoolean(true));terrain=after.bytes();
                var commands=owner.stockCommandStorage(world);
                var rng=new Random(733);
                for(int i=0;i<NAMES;i++){
                    var body=new byte[SIZE];rng.nextBytes(body);
                    commands.write("fixture"+i,"owned",new CompoundTag(Map.of("bytes",new ByteArrayTag(body))));
                    expected.add(hash(body));
                }
                Path active;
                try(var files=Files.list(logs)){active=files.filter(f->f.getFileName().toString().matches("journal-[0-9]+\\.bin")).findFirst().orElseThrow();}
                check(Files.size(active)>32L<<20,"large ordinary journal did not exceed maximum whole-image budget");
                String identity=hash(active);
                // A late group's mismatch must not retire the earlier matched
                // groups. Restoring that exact body allows a real full prune.
                Path last=world.resolve("data/fixture"+(NAMES-1)+"/command_storage.dat");
                byte[] saved=Files.readAllBytes(last);
                Files.copy(world.resolve("data/fixture0/command_storage.dat"),last,StandardCopyOption.REPLACE_EXISTING);
                check(!owner.checkpointDrainedRescue(),"mismatching late saved file retired the journal");
                check(Files.exists(active)&&hash(active).equals(identity),"failed receipt changed source journal");
                Files.write(last,saved);
                check(owner.checkpointDrainedRescue(),"physically matched large ordinary journal was not drained");
                check(!Files.exists(active),"large source journal was not retired");
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(world,logs,"world",64L<<20)){
                var commands=reopened.stockCommandStorage(world);
                for(int i=0;i<NAMES;i++){
                    var tag=commands.read("fixture"+i,"owned");
                    check(hash(((ByteArrayTag)tag.children().get("bytes")).value()).equals(expected.get(i)),"cold command storage differs");
                }
                try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),0,0)){
                    check(Arrays.equals(terrain,region.read(AT).orElseThrow()),"cold terrain differs");
                }
                check(reopened.metadata().time()==45,"cold level time differs");
            }
            System.out.println("ok");
        }finally{try(var files=Files.walk(scratch)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
    private static String hash(byte[] body)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));}
    private static String hash(Path file)throws Exception{
        var hash=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(file)){byte[] b=new byte[65536];for(int n;(n=in.read(b))!=-1;)hash.update(b,0,n);}
        return HexFormat.of().formatHex(hash.digest());
    }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}

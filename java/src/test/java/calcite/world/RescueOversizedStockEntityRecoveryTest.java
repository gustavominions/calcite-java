package calcite.world;

import calcite.game.DroppedItem;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** CAL-3208 native oversized entity branch: readable prior goes
 * back independently of terrain LastUpdate, with ordinary exact
 * existing inline entity storage owner and persistent raw witness. */
public final class RescueOversizedStockEntityRecoveryTest {
    private static final String ENTITIES="dimensions/minecraft/overworld/entities",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(10,0),B=new ChunkPos(42,0),C=new ChunkPos(43,0),OTHER=new ChunkPos(11,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C),OVERSIZED=List.of(A,B);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final List<String> CONTROLS=List.of("current-missing","current-external","current-orphan","current-uuid","current-item","current-position","current-extra",
            "fallback-invalid","no-prior-missing-current","superseded","mixed-terrain","mark","second-saver","dimension-pin","world-pin","missing-level",
            "unknown-current","changed-kept","lost-kept","changed-witness","missing-witness","changed-log","dim-pin-resume","raw-during","pin-during","pending-region-during","published-region-during");
    private record Slot(byte[] before,byte[] after,byte[] originalRaw,byte[] fallbackRaw,CompoundTag latest){}
    private record Fixture(Path world,Path logs,Path log,Path folder,byte[] journal,byte[] prefix,byte[] level,Map<ChunkPos,Slot> slots,
                           Map<Integer,byte[]> originalRegions,byte[] neighbor,byte[] terrain){}
    private static String key(ChunkPos at){return ENTITIES+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        if(args.length==3){
            if(args[2].startsWith("damaged-"))damagedChild(Path.of(args[0]),Path.of(args[1]),args[2]);
            else if(args[2].startsWith("mixed-"))mixedChild(Path.of(args[0]),Path.of(args[1]),args[2]);
            else child(Path.of(args[0]),Path.of(args[1]),args[2]);
            return;
        }
        Path root=Files.createTempDirectory("stock-oversized-entity");
        try{
            var source=fixture(root.resolve("source"));
            if(args.length==1&&args[0].equals("mixed")){mixed(source,root);return;}
            if(args.length==1&&args[0].equals("damaged-neighbor")){damagedNeighbor(source,root);return;}
            direct(copy(source,root.resolve("direct")));
            matched(copy(source,root.resolve("matched")));
            for(String cut:List.of("marked","first-region","all-regions","moved","resurfaced"))resumed(copy(source,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
            mixed(source,root);damagedNeighbor(source,root);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueOversizedStockEntityRecoveryTest: actual ItemEntityAnvil journal/physical ordinary stock items, 2 newest oversized + 1 readable, exact entity independent fallback, 5 killed JVMs, "+CONTROLS.size()+" integrity controls");
    }

    private static CompoundTag item(ChunkPos at,int count,int age,int identity){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",new IntArrayTag(new int[]{0,1814,0,identity}));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16.0+8.5),new DoubleTag(64),new DoubleTag(at.z()*16.0+8.5))));
        fields.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(count))),5,age,0,null,null).saveFields(fields);
        return new CompoundTag(fields);
    }
    private static int id(ChunkPos at){return at.x()+1;}
    private static byte[] frame(byte[] compressed){
        return ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
    }
    private static byte[] raw(byte[] body)throws IOException{return frame(AnvilCompression.DEFLATE.compress(body));}
    private static byte[] large(byte[] body)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(body[body.length-1]==0,"actual stock entity NBT incomplete");
            out.write(body,0,body.length-1);out.writeByte(7);out.writeUTF("pad");out.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));out.writeByte(0);
        }finally{deflater.end();}
        byte[] result=frame(bytes.toByteArray());check(result.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized entity fixture external");return result;
    }
    private static byte[] slot(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.readJournalRecord(at).orElseThrow();}
    }
    private static Fixture fixture(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue")),folder=world.resolve(ENTITIES);
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        // Actual ordinary ItemEntityAnvil owner creates the original known
        // stock item rows before the marked source. No entity simulation,
        // dynamic provider, client admission or unknown item registry.
        var warm=new ItemEntityAnvil(folder);
        for(var at:List.of(A,B,C,OTHER))warm.initializeIfAbsent(at,List.of(item(at,8,90,id(at))),200,()->{});
        byte[] neighbor=slot(folder,OTHER),terrain=Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"));
        var original=new LinkedHashMap<ChunkPos,byte[]>();for(var at:SLOTS)original.put(at,slot(folder,at));
        var slots=new LinkedHashMap<ChunkPos,Slot>();
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var rescue=StockWorldRescue.open(world,logs,"world",16L<<20,held)){
            // Same actual physical owner callback as
            // SavedWorldStart.stockEntityStorage, under the exact lease.
            var store=new ItemEntityAnvil(folder,records->rescue.entities(ENTITIES,records));
            var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
            for(var at:SLOTS){before.put(at,store.read(at));after.put(at,List.of(item(at,3,10,id(at))));}
            rescue.tick(20);var written=store.write(before,after,20,()->{});
            for(var at:SLOTS){
                byte[] prior=original.get(at),next=slot(folder,at);
                slots.put(at,new Slot(prior,next,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(prior,5,prior.length)),
                        AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(next,5,next.length)),written.get(at).entities().getFirst()));
            }
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1&&parsed.batches().getFirst().records().size()==3,"actual entity-only saver prefix differs");
        for(var row:parsed.batches().getFirst().records()){
            var at=SLOTS.stream().filter(p->row.key().equals(key(p))).findFirst().orElseThrow();
            check(Arrays.equals(slots.get(at).after,row.payload()),"actual ItemEntityAnvil raw journal receipt differs");
        }
        // Native fixture appends two whole current compound records with
        // oversized inflated arrays. Java production writer is not expanded.
        var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:OVERSIZED)rows.add(new RescueJournalFrames.Record(1,30,key(at),large(slots.get(at).fallbackRaw)));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var payload=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,30,rows));
            while(payload.hasRemaining())check(out.write(payload)>0,"native entity quota fixture append failed");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length)),"actual entity prefix changed");
        var regions=new LinkedHashMap<Integer,byte[]>();
        for(int x=0;x<2;x++){
            try(var region=AnvilRegionFile.open(folder,x,0,true)){
                for(var at:SLOTS)if(at.regionX()==x){
                    var s=slots.get(at);region.write(at,s.originalRaw,AnvilCompression.DEFLATE,200);
                    check(Arrays.equals(s.before,region.readJournalRecord(at).orElseThrow()),"original raw entity mismatch");
                }
            }
            regions.put(x,Files.readAllBytes(folder.resolve("r."+x+".0.mca")));
        }
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        Files.write(world.resolve("level.dat_old"),level);
        return new Fixture(world,logs,log,folder,journal,prefix,level,slots,regions,neighbor,terrain);
    }
    private static Fixture copy(Fixture f,Path root)throws IOException{
        Path world=root.resolve("world"),logs=root.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(ENTITIES),f.journal,f.prefix,f.level,f.slots,f.originalRegions,f.neighbor,f.terrain);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var out=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(out);else Files.copy(p,out,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static List<StockRescueReplay.LargeTerrain> notices(){
        return OVERSIZED.stream().map(at->new StockRescueReplay.LargeTerrain(key(at),true)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==3&&p.older().isEmpty()&&p.timedWitness()==null&&p.timedFiles().isEmpty()
                &&p.oversized().equals(notices()),"native unmarked oversized entity fallback differs: "+p);
        var expected=new LinkedHashMap<String,String>();for(var row:f.slots.entrySet())expected.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
        check(p.oversizedEntityOriginals().equals(expected),"exact entity original SHA witness absent");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        var reader=new ItemEntityAnvil(world.resolve(ENTITIES));
        for(var row:f.slots.entrySet()){
            var at=row.getKey();var s=row.getValue();
            check(Arrays.equals(s.after,slot(world.resolve(ENTITIES),at))&&reader.read(at).entities().equals(List.of(s.latest)),"actual item sidecar fallback/body differs");
        }
        check(Arrays.equals(f.neighbor,slot(world.resolve(ENTITIES),OTHER))&&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))
                &&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat_old")))
                &&Arrays.equals(f.terrain,Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated terrain/neighbor/level changed");
    }
    private static void start(Fixture f)throws IOException{
        var output=new ByteArrayOutputStream();var old=System.err;
        try(var stream=new PrintStream(output,true)){System.setErr(stream);try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}}
        finally{System.setErr(old);}
        String text=output.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var notice:notices())check(text.contains(notice.notice())&&text.indexOf(notice.notice())==text.lastIndexOf(notice.notice()),"oversized entity omission notice differs: "+text);
        verify(f,f.world);
    }
    private static Path archive(Fixture f,Map<ChunkPos,byte[]> original,Map<Integer,byte[]> regions)throws IOException{
        Path archive;try(var files=Files.list(f.logs)){var found=files.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"complete source oversized entity journal lost");
        String witness=Files.readString(archive.resolve("oversized-entities.bin"));
        check(witness.contains("entity-slots-sha256=")&&witness.contains("attempt-sha256="+SavedWorldWritePlan.digest(Files.readAllBytes(archive.resolve("attempt.bin")))),"entity witness not tied to marker");
        check(Files.notExists(archive.resolve("timed-past.bin")),"unmarked entity source gained timed witness");
        for(var row:original.entrySet())check(witness.contains("entity="+SavedWorldWritePlan.digest(row.getValue())+" "+key(row.getKey())+"\n"),"original entity slot SHA changed");
        for(var row:regions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(ENTITIES).resolve("r."+row.getKey()+".0.mca"))),"raw original entity MCA before-image changed");
        return archive;
    }
    private static Map<ChunkPos,byte[]> originals(Fixture f){
        var out=new LinkedHashMap<ChunkPos,byte[]>();for(var row:f.slots.entrySet())out.put(row.getKey(),row.getValue().before);return out;
    }
    private static final String TERRAIN="dimensions/minecraft/overworld/region";
    private static String terrainKey(ChunkPos at){return TERRAIN+"/c."+at.x()+"."+at.z()+".chunk";}
    private static byte[] terrain(ChunkPos at,Long time,int value)throws IOException{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("xPos",new IntTag(at.x()));
        fields.put("zPos",new IntTag(at.z()));if(time!=null)fields.put("LastUpdate",new LongTag(time));
        fields.put("fixture",new IntTag(value));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private record Mixed(Fixture owner,byte[] journal,byte[] originalRegion,Map<ChunkPos,byte[]> result,
                         Map<ChunkPos,String> originalDigests,List<StockRescueReplay.LargeTerrain> notices,byte[] neighbor){}
    private static Mixed mix(Fixture f)throws IOException{
        var folder=f.world.resolve(TERRAIN);
        var positions=java.util.stream.IntStream.range(12,19).mapToObj(x->new ChunkPos(x,0)).toList();
        var prior=new ArrayList<RescueJournalFrames.Record>();var newer=new ArrayList<RescueJournalFrames.Record>();
        var expected=new LinkedHashMap<ChunkPos,byte[]>();var digests=new LinkedHashMap<ChunkPos,String>();
        var notices=new ArrayList<>(notices());byte[] neighbor;
        try(var mca=AnvilRegionFile.open(folder,0,0,true)){
            neighbor=mca.readJournalRecord(new ChunkPos(0,0)).orElseThrow();
            for(int i=0;i<positions.size();i++){
                var at=positions.get(i);
                // Newer, tie, older, missing slot, untimed, damaged, ordinary latest.
                if(i==5)mca.writePreflightCompressed(at,new byte[]{0x7f,0x6f,0x01},AnvilCompression.DEFLATE,112);
                else if(i!=3)mca.write(at,terrain(at,i==4?null:i==0||i==6?70L:i==1?20L:10L,9),AnvilCompression.DEFLATE,112);
                byte[] before=mca.readJournalRecord(at).orElse(null);
                var fallback=raw(terrain(at,20L,2));var key=terrainKey(at);
                prior.add(new RescueJournalFrames.Record(1,40,key,fallback));
                if(i<6){
                    newer.add(new RescueJournalFrames.Record(1,50,key,large(terrain(at,50L,3))));
                    notices.add(new StockRescueReplay.LargeTerrain(key,i!=0));
                }
                expected.put(at,i==0?before:fallback);
                digests.put(at,RescueJournalPlan.mixedOversizedTerrainDigest(mca.timestamp(at),before));
            }
        }
        byte[] originalRegion=Files.readAllBytes(folder.resolve("r.0.0.mca"));
        var parsed=RescueJournalFrames.read(f.journal);long seq=parsed.batches().getLast().sequence();
        try(var channel=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            for(var frame:List.of(RescueJournalWriter.frame(seq+1,40,prior),RescueJournalWriter.frame(seq+2,50,newer))){
                var bytes=ByteBuffer.wrap(frame);while(bytes.hasRemaining())channel.write(bytes);
            }
            channel.force(true);
        }
        byte[] journal=Files.readAllBytes(f.log);
        check(Arrays.equals(f.journal,Arrays.copyOf(journal,f.journal.length)),"mixed source changed prior actual entity journal");
        notices.sort(Comparator.comparing(StockRescueReplay.LargeTerrain::key));
        return new Mixed(f,journal,originalRegion,Map.copyOf(expected),Map.copyOf(digests),List.copyOf(notices),neighbor);
    }
    private static void mixed(Fixture source,Path root)throws Exception{
        for(String cut:List.of("direct","mixed-marked","mixed-before-terrain","mixed-all-regions")){
            var f=mix(copy(source,root.resolve("mixed-"+cut)));
            var world=f.owner.world;var logs=f.owner.logs;
            var p=OfflineWorldRecovery.preview(world,logs,"world");
            var observed=new LinkedHashMap<String,String>();
            for(var row:f.owner.slots.entrySet())observed.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
            for(var row:f.originalDigests.entrySet())observed.put(terrainKey(row.getKey()),row.getValue());
            check(p.files()==0&&p.records()==9&&p.oversized().equals(f.notices)&&p.oversizedEntityOriginals().equals(observed),"mixed native source selection differs "+p);
            if(cut.equals("direct")){
                var dest=world.resolveSibling("private");
                var report=OfflineWorldRecovery.recover(world,logs,dest,"world",150);
                check(report.files()==0&&report.records()==9,"private mixed replacement count differs");
                mixedVerify(f,dest);
                check(Arrays.equals(f.originalRegion,Files.readAllBytes(world.resolve(TERRAIN).resolve("r.0.0.mca"))),"private mixed source changed");
            }else{
                var jvm=Path.of(System.getProperty("java.home"),"bin","java").toString();
                var child=new ProcessBuilder(jvm,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                        RescueOversizedStockEntityRecoveryTest.class.getName(),world.toString(),logs.toString(),cut).inheritIO().start();
                check(child.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==90,"physical mixed cut absent "+cut);
                if(cut.equals("mixed-before-terrain"))
                    check(Arrays.equals(f.originalRegion,Files.readAllBytes(world.resolve(TERRAIN).resolve("r.0.0.mca")))&&
                        Arrays.equals(f.owner.slots.get(A).after,slot(f.owner.folder,A)),"entity publication did not precede held terrain region");
            }
            var capture=new ByteArrayOutputStream();var old=System.err;
            try(var stream=new PrintStream(capture,true)){
                System.setErr(stream);
                try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){}
            }finally{System.setErr(old);}
            mixedVerify(f,world);
            for(var notice:f.notices)check(capture.toString().contains(notice.notice()),"mixed recovery notice absent "+notice);
            Path archive;try(var paths=Files.list(logs)){archive=paths.filter(x->x.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
            check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"mixed complete journal was discarded");
            check(Arrays.equals(f.originalRegion,Files.readAllBytes(archive.resolve("replaced").resolve(TERRAIN).resolve("r.0.0.mca"))),"mixed original MCA changed");
            String witness=Files.readString(archive.resolve("oversized-entities.bin"));
            check(witness.contains("mixed-terrain-slots-sha256="),"independent mixed terrain witness missing");
            for(var row:f.originalDigests.entrySet())check(witness.contains("mixed-terrain="+row.getValue()+" "+terrainKey(row.getKey())+"\n"),"mixed untouched original witness lost");
        }
        for(String kind:List.of("changed-current-header","changed-during-before-image","changed-kept-header")){
            var f=mix(copy(source,root.resolve("mixed-"+kind)));
            var world=f.owner.world;var logs=f.owner.logs;
            var p=OfflineWorldRecovery.preview(world,logs,"world");
            Path active;
            try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
                active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,f.journal));
                if(kind.equals("changed-during-before-image")){
                    try {
                        StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,f.journal),150,target->{
                            keep(world,active,target);
                            changeMixedTime(world.resolve(TERRAIN).resolve("r.0.0.mca"),333);
                        },p.oversizedEntityOriginals());
                        throw new AssertionError("stale mixed header passed physical before-image callback");
                    }catch(IOException expected){}
                    for(var row:f.owner.slots.entrySet())check(Arrays.equals(row.getValue().before,slot(f.owner.folder,row.getKey())),"mixed stale callback published entity");
                }else if(kind.equals("changed-kept-header")){
                    StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,f.journal),150,
                            target->keep(world,active,target),p.oversizedEntityOriginals());
                    changeMixedTime(active.resolve("replaced").resolve(TERRAIN).resolve("r.0.0.mca"),333);
                }else changeMixedTime(world.resolve(TERRAIN).resolve("r.0.0.mca"),333);
            }
            var before=Files.readAllBytes(world.resolve(TERRAIN).resolve("r.0.0.mca"));
            try{try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){};
                throw new AssertionError("corrupted mixed header/witness retired its journal "+kind);}
            catch(IOException expected){}
            check(Arrays.equals(f.journal,Files.readAllBytes(logs.resolve(LOG)))&&Files.exists(active),"mixed corrupted attempt discarded source");
            check(Arrays.equals(before,Files.readAllBytes(world.resolve(TERRAIN).resolve("r.0.0.mca"))),"mixed refusal rewrote current MCA");
        }
        System.out.println("mixed CAL-3208: 3 actual entity slots + 7 physical terrain slots; 9 replaced, retained newer raw/header, 3 halted JVM cuts and 3 stale-header controls");
    }
    private static final ChunkPos DAMAGED_KEPT=new ChunkPos(70,0),DAMAGED_OTHER=new ChunkPos(71,0);
    private static final String DAMAGED_FILE="r.2.0.mca",DAMAGED_KEY=terrainKey(DAMAGED_KEPT);
    private record Damaged(Mixed mixed,byte[] journal,byte[] originalRegion,byte[] current,String witness){}
    private static Path damagedPath(Path world){return world.resolve(TERRAIN).resolve(DAMAGED_FILE);}
    private static Damaged damaged(Mixed f)throws Exception{
        var world=f.owner.world;var folder=world.resolve(TERRAIN);byte[] current;
        try(var mca=AnvilRegionFile.open(folder,2,0,true)){
            mca.write(DAMAGED_KEPT,terrain(DAMAGED_KEPT,50L,5),AnvilCompression.DEFLATE,150);
            current=mca.readJournalRecord(DAMAGED_KEPT).orElseThrow();
        }
        // Same physical out-of-range neighbor location as native cal_3208.
        word(damagedPath(world),(DAMAGED_OTHER.x()&31)*4L,0x00ff0001);
        byte[] original=Files.readAllBytes(damagedPath(world));
        var parsed=RescueJournalFrames.read(f.journal);long seq=parsed.batches().getLast().sequence();
        var older=raw(terrain(DAMAGED_KEPT,20L,1));var huge=large(terrain(DAMAGED_KEPT,60L,2));
        try(var channel=FileChannel.open(f.owner.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            for(var frame:List.of(RescueJournalWriter.frame(seq+1,51,List.of(new RescueJournalFrames.Record(1,51,DAMAGED_KEY,older))),
                    RescueJournalWriter.frame(seq+2,60,List.of(new RescueJournalFrames.Record(1,60,DAMAGED_KEY,huge))))){
                var bytes=ByteBuffer.wrap(frame);while(bytes.hasRemaining())check(channel.write(bytes)>0,"damaged fixture append");
            }
            channel.force(true);
        }
        // Independent expected complete raw MCA and signed header digest,
        // not the production observation helper.
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        byte[] whole=digest.digest(original);digest.reset();
        digest.update("calcite-oversized-damaged-inline-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        digest.update(whole);digest.update(ByteBuffer.allocate(12).putInt(70).putInt(0).putInt(150).array());digest.update(current);
        return new Damaged(f,Files.readAllBytes(f.owner.log),original,current,"damaged:"+HexFormat.of().formatHex(digest.digest()));
    }
    private static Damaged damagedCopy(Damaged f,Path root)throws IOException{
        var m=f.mixed;
        var copy=new Mixed(copy(m.owner,root),m.journal,m.originalRegion,m.result,m.originalDigests,m.notices,m.neighbor);
        return new Damaged(copy,f.journal,f.originalRegion,f.current,f.witness);
    }
    private static void word(Path path,long offset,int value)throws IOException{
        try(var c=FileChannel.open(path,StandardOpenOption.WRITE)){
            var buf=ByteBuffer.allocate(4).putInt(value);buf.flip();
            while(buf.hasRemaining()){int n=c.write(buf,offset);check(n>0,"damaged fixture word stalled");offset+=n;}
            c.force(true);
        }
    }
    private static StockRescueReplay.Preview damagedPreview(Damaged f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.mixed.owner.world,f.mixed.owner.logs,"world");
        var expected=new LinkedHashMap<String,String>();var m=f.mixed;
        for(var row:m.owner.slots.entrySet())expected.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
        for(var row:m.originalDigests.entrySet())expected.put(terrainKey(row.getKey()),row.getValue());
        expected.put(DAMAGED_KEY,f.witness);
        var notices=new ArrayList<>(m.notices);notices.add(new StockRescueReplay.LargeTerrain(DAMAGED_KEY,false));notices.sort(Comparator.comparing(StockRescueReplay.LargeTerrain::key));
        check(p.files()==0&&p.records()==9&&p.oversized().equals(notices)&&p.oversizedEntityOriginals().equals(expected),"exact damaged independent native selection "+p);
        return p;
    }
    private static void verifyDamaged(Damaged f,Path world)throws IOException{
        mixedVerify(f.mixed,world);var path=damagedPath(world);
        check(Arrays.equals(f.originalRegion,Files.readAllBytes(path)),"damaged observed whole MCA changed");
        try(var region=AnvilRegionFile.openReadOnly(path.getParent(),2,0)){
            check(region.diagnostics().size()==1&&Arrays.equals(f.current,region.readInlineRecord(DAMAGED_KEPT).orElseThrow())&&
                    region.timestamp(DAMAGED_KEPT)==150&&!region.hasChunk(DAMAGED_OTHER),"damaged independent slot changed");
        }
    }
    private static void verifyDamagedArchive(Damaged f)throws IOException{
        var logs=f.mixed.owner.logs;Path archive;
        try(var paths=Files.list(logs)){archive=paths.filter(x->x.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG)))&&
                Arrays.equals(f.originalRegion,Files.readAllBytes(archive.resolve("replaced").resolve(TERRAIN).resolve(DAMAGED_FILE))),
                "damaged observed exact source journal or MCA before-image missing");
        check(Files.readString(archive.resolve("oversized-entities.bin")).contains("mixed-terrain="+f.witness+" "+DAMAGED_KEY+"\n"),
                "damaged typed original witness not retained");
    }
    private static void coldDamaged(Damaged f,boolean measure)throws Exception{
        var w=f.mixed.owner.world;var logs=f.mixed.owner.logs;var path=damagedPath(w);
        var before=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        var capture=new ByteArrayOutputStream();var stderr=System.err;Path recording=logs.resolveSibling("damaged-recovery.jfr");
        try(var out=new PrintStream(capture,true)){
            System.setErr(out);
            if(measure){
                try(var jfr=new jdk.jfr.Recording()){
                    jfr.enable("jdk.FileWrite").withThreshold(java.time.Duration.ZERO).withoutStackTrace();
                    jfr.enable("jdk.FileForce").withThreshold(java.time.Duration.ZERO).withoutStackTrace();
                    jfr.start();try(var owner=SavedWorldStart.openWithRescueJournal(w,logs,"world",16L<<20)){}jfr.stop();jfr.dump(recording);
                }
            }else try(var owner=SavedWorldStart.openWithRescueJournal(w,logs,"world",16L<<20)){}
        }finally{System.setErr(stderr);}
        check(capture.toString().contains(new StockRescueReplay.LargeTerrain(DAMAGED_KEY,false).notice()),"native damaged retained notice missing");
        var after=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        check(Objects.equals(before.fileKey(),after.fileKey())&&before.lastModifiedTime().equals(after.lastModifiedTime()),"damaged MCA inode/mtime changed");
        if(measure){
            for(var event:jdk.jfr.consumer.RecordingFile.readAllEvents(recording)){
                String type=event.getEventType().getName();
                if(!type.equals("jdk.FileWrite")&&!type.equals("jdk.FileForce"))continue;
                String name=event.getString("path");
                check(name==null||!Path.of(name).toAbsolutePath().normalize().equals(path),"damaged observed MCA was written or forced");
            }
        }
        verifyDamaged(f,w);verifyDamagedArchive(f);
    }
    private static void damagedNeighbor(Fixture source,Path root)throws Exception{
        var template=damaged(mix(copy(source,root.resolve("damaged-template"))));
        for(String cut:List.of("direct","damaged-observed","damaged-complete")){
            var f=damagedCopy(template,root.resolve("neighbor-"+cut));var w=f.mixed.owner.world;var logs=f.mixed.owner.logs;
            damagedPreview(f);
            if(cut.equals("direct")){
                Path copy=w.resolveSibling("private");
                var report=OfflineWorldRecovery.recover(w,logs,copy,"world",150);
                check(report.files()==0&&report.records()==9,"damaged private healthy recovery count");
                verifyDamaged(f,copy);
                check(Arrays.equals(f.originalRegion,Files.readAllBytes(damagedPath(w))),"damaged private source changed");
            }else{
                var jvm=Path.of(System.getProperty("java.home"),"bin","java").toString();
                var child=new ProcessBuilder(jvm,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                        RescueOversizedStockEntityRecoveryTest.class.getName(),w.toString(),logs.toString(),cut).inheritIO().start();
                check(child.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==91,"damaged observed physical cut absent");
                check(Arrays.equals(f.originalRegion,Files.readAllBytes(damagedPath(w))),"damaged crash cut wrote MCA");
            }
            coldDamaged(f,cut.equals("direct"));
        }
        for(String fault:List.of("target","overlap","partial","truncated","older","external","ordinary-readable")){
            var f=damagedCopy(template,root.resolve("neighbor-refuse-"+fault));var w=f.mixed.owner.world;var logs=f.mixed.owner.logs;var path=damagedPath(w);
            int targetLocation=ByteBuffer.wrap(f.originalRegion).getInt((DAMAGED_KEPT.x()&31)*4);
            switch(fault){
                case "target" -> word(path,(DAMAGED_KEPT.x()&31)*4L,0x00ff0001);
                case "overlap" -> word(path,(DAMAGED_OTHER.x()&31)*4L,targetLocation);
                case "partial" -> word(path,(DAMAGED_OTHER.x()&31)*4L,(((int)((Files.size(path)+4095)/4096)-1)<<8)|2);
                case "truncated" -> {try(var channel=FileChannel.open(path,StandardOpenOption.WRITE)){channel.truncate(4096);channel.force(true);}}
                case "older" -> {
                    // Restore a healthy temporary header, publish a true
                    // older inline row, then reinstate native bad neighbor.
                    word(path,(DAMAGED_OTHER.x()&31)*4L,0);
                    try(var mca=AnvilRegionFile.open(path.getParent(),2,0,true)){
                        mca.write(DAMAGED_KEPT,terrain(DAMAGED_KEPT,10L,5),AnvilCompression.DEFLATE,150);
                    }
                    word(path,(DAMAGED_OTHER.x()&31)*4L,0x00ff0001);
                }
                case "external" -> Files.write(path.resolveSibling(DAMAGED_KEPT.externalFilename()),new byte[]{1});
                case "ordinary-readable" -> {
                    var journal=RescueJournalFrames.read(f.journal);long seq=journal.batches().getLast().sequence()+1;
                    var row=new RescueJournalFrames.Record(1,61,DAMAGED_KEY,raw(terrain(DAMAGED_KEPT,61L,9)));
                    Files.write(f.mixed.owner.log,RescueJournalWriter.frame(seq,61,List.of(row)),StandardOpenOption.APPEND);
                }
            }
            byte[] before=Files.readAllBytes(path),journal=Files.readAllBytes(f.mixed.owner.log);
            try{OfflineWorldRecovery.preview(w,logs,"world");throw new AssertionError("damaged observed accepted "+fault);}catch(IOException expected){}
            try{try(var owner=SavedWorldStart.openWithRescueJournal(w,logs,"world",16L<<20)){};throw new AssertionError("damaged cold accepted "+fault);}catch(IOException expected){}
            check(Arrays.equals(before,Files.readAllBytes(path))&&Arrays.equals(journal,Files.readAllBytes(f.mixed.owner.log)),"damaged refusal rewrote source "+fault);
            for(var row:f.mixed.owner.slots.entrySet())check(Arrays.equals(row.getValue().before,slot(f.mixed.owner.folder,row.getKey())),"damaged refusal published unrelated entity");
        }
        for(String fault:List.of("callback","repaired","kept")){
            var f=damagedCopy(template,root.resolve("neighbor-rollback-"+fault));var w=f.mixed.owner.world;var logs=f.mixed.owner.logs;
            var path=damagedPath(w);var p=damagedPreview(f);Path active;
            try(var c=FileChannel.open(w.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
                active=NativeRecoveryAttempt.mark(w,logs,"world",held,Map.of(LOG,f.journal));
                if(fault.equals("repaired")){
                    word(path,(DAMAGED_OTHER.x()&31)*4L,0);
                    try(var mca=AnvilRegionFile.open(path.getParent(),2,0,true)){
                        mca.write(DAMAGED_KEPT,terrain(DAMAGED_KEPT,20L,1),AnvilCompression.DEFLATE,150);
                    }
                }else if(fault.equals("callback")){
                    try{
                        StockRescueReplay.applyOwnedOversizedEntityReport(w,held,"world",Map.of(LOG,f.journal),150,target->{
                            keep(w,active,target);
                            // Alter independent neighbor time after its exact
                            // archive: selected raw and own time are unchanged.
                            if(target.equals(path))word(path,4096L+(DAMAGED_OTHER.x()&31)*4L,161);
                        },p.oversizedEntityOriginals());
                        throw new AssertionError("changed entire damaged MCA callback accepted");
                    }catch(IOException expected){}
                    for(var row:f.mixed.owner.slots.entrySet())check(Arrays.equals(row.getValue().before,slot(f.mixed.owner.folder,row.getKey())),"damaged drift published entity");
                    check(Arrays.equals(f.mixed.originalRegion,Files.readAllBytes(w.resolve(TERRAIN).resolve("r.0.0.mca"))),"damaged drift published healthy terrain");
                }else{
                    var applied=StockRescueReplay.applyOwnedOversizedEntityReport(w,held,"world",Map.of(LOG,f.journal),150,
                            target->keep(w,active,target),p.oversizedEntityOriginals());
                    check(applied.applied().records()==9,"damaged original application");
                    word(active.resolve("replaced").resolve(TERRAIN).resolve(DAMAGED_FILE),4096L+(DAMAGED_OTHER.x()&31)*4L,161);
                }
            }
            try{try(var owner=SavedWorldStart.openWithRescueJournal(w,logs,"world",16L<<20)){};throw new AssertionError("damaged typed current/kept accepted "+fault);}catch(IOException expected){}
            check(Files.exists(active)&&Arrays.equals(f.journal,Files.readAllBytes(f.mixed.owner.log)),"damaged stale cut retired source");
            // Restore only our explicit isolated fixture mutation. The
            // actual held recovery reuses the original durable journal.
            if(fault.equals("kept"))Files.write(active.resolve("replaced").resolve(TERRAIN).resolve(DAMAGED_FILE),f.originalRegion);
            else Files.write(path,f.originalRegion);
            coldDamaged(f,false);
        }
        System.out.println("native CAL-3208 mixed damaged-neighbor: one newer independent inline MCA retained byte/inode/time exact, 9 healthy replacements, private/cold, 2 killed JVM cuts, 7 refusals and 3 repaired fixture retry cuts; no observed MCA write or force");
    }
    private static void damagedChild(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var report=StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,journal),150,target->{
                keep(world,active,target);
                if(cut.equals("damaged-observed")&&target.equals(damagedPath(world)))Runtime.getRuntime().halt(91);
            },p.oversizedEntityOriginals());
            check(report.applied().records()==9,"damaged child replacement count");Runtime.getRuntime().halt(91);
        }
    }

    private static void changeMixedTime(Path region,int time)throws IOException{
        try(var c=FileChannel.open(region,StandardOpenOption.WRITE)){
            var data=ByteBuffer.allocate(4).putInt(time);data.flip();
            long offset=4096+12*4L;
            while(data.hasRemaining())offset+=c.write(data,offset);
            c.force(true);
        }
    }
    private static void mixedChild(Path world,Path logs,String cut)throws Exception{
        var preview=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            if(cut.equals("mixed-marked"))Runtime.getRuntime().halt(90);
            var report=StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("mixed-before-terrain")&&target.equals(world.resolve(TERRAIN).resolve("r.0.0.mca")))Runtime.getRuntime().halt(90);
                keep(world,active,target);
            },preview.oversizedEntityOriginals());
            check(report.applied().records()==9,"mixed child write count");
            Runtime.getRuntime().halt(90);
        }
    }
    private static void mixedVerify(Mixed f,Path dest)throws IOException{
        var reader=new ItemEntityAnvil(dest.resolve(ENTITIES));
        for(var row:f.owner.slots.entrySet()){
            var at=row.getKey();var s=row.getValue();
            check(Arrays.equals(s.after,slot(dest.resolve(ENTITIES),at))&&reader.read(at).entities().equals(List.of(s.latest)),"mixed actual item sidecar changed");
        }
        check(Arrays.equals(f.owner.neighbor,slot(dest.resolve(ENTITIES),OTHER))&&Arrays.equals(f.owner.level,Files.readAllBytes(dest.resolve("level.dat"))),"mixed neighbor or level changed");
        try(var mca=AnvilRegionFile.openReadOnly(dest.resolve(TERRAIN),0,0)){
            for(var row:f.result.entrySet())check(Arrays.equals(row.getValue(),mca.readJournalRecord(row.getKey()).orElse(null)),"mixed terrain result differs "+row.getKey());
            check(mca.timestamp(new ChunkPos(12,0))==112&&Arrays.equals(f.neighbor,mca.readJournalRecord(new ChunkPos(0,0)).orElseThrow()),"retained newer or unaffected terrain header/body changed");
        }
    }

    private static void direct(Fixture f)throws Exception{
        preview(f);var copy=f.world.resolveSibling("private");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(report.files()==0&&report.records()==3,"private entity fallback count differs");verify(f,copy);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private source journal changed");
        for(var row:f.slots.entrySet())check(Arrays.equals(row.getValue().before,slot(f.folder,row.getKey())),"private source entity changed");
        start(f);archive(f,originals(f),f.originalRegions);
    }
    private static void matched(Fixture f)throws Exception{
        var original=new LinkedHashMap<ChunkPos,byte[]>();var regions=new LinkedHashMap<Integer,byte[]>();
        for(var row:f.slots.entrySet()){rewrite(f.folder,row.getKey(),row.getValue().after,200);original.put(row.getKey(),row.getValue().after);}
        for(int i=0;i<2;i++)regions.put(i,Files.readAllBytes(f.folder.resolve("r."+i+".0.mca")));
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.records()==0&&p.oversized().equals(notices()),"matched entity fallback still needs original omitted journal archive");
        start(f);archive(f,original,regions);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(active!=null,"oversized entity attempt absent");return active;
        }
    }
    private static void keep(Path world,Path active,Path target)throws IOException{
        try{
            var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);method.invoke(null,world,active.resolve("replaced"),target);
        }catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,Path active,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var report=StockRescueReplay.applyOwnedOversizedEntityReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,active,target);if(hook!=null)hook.keep(target);},p.oversizedEntityOriginals());
            check(report.oversized().equals(notices())&&report.older().isEmpty(),"actual first entity result differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));if(cut.equals("marked"))Runtime.getRuntime().halt(90);
            var report=StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first-region")&&target.equals(world.resolve(ENTITIES).resolve("r.1.0.mca")))Runtime.getRuntime().halt(90);
                keep(world,active,target);
            },p.oversizedEntityOriginals());
            check(report.applied().records()==3&&report.oversized().equals(notices()),"actual first entity publication differs");
            if(cut.equals("moved")||cut.equals("resurfaced"))split(logs,active);Runtime.getRuntime().halt(90);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void rewrite(Path folder,ChunkPos at,byte[] raw,int time)throws IOException{
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(raw,region.readJournalRecord(at).orElseThrow()),"fixture raw rewrite differs");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueOversizedStockEntityRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(child.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==90,"actual entity child cut absent "+cut);
        var active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),witness=Files.readAllBytes(active.resolve("oversized-entities.bin"));
        if(cut.equals("first-region")){
            check(Arrays.equals(f.slots.get(A).after,slot(f.folder,A))&&Arrays.equals(f.originalRegions.get(1),Files.readAllBytes(f.folder.resolve("r.1.0.mca"))),"first physical entity region cut differs");
        }else if(!cut.equals("marked"))verify(f,f.world);
        if(cut.equals("resurfaced"))rewrite(f.folder,A,f.slots.get(A).before,300);
        start(f);Path archived=archive(f,originals(f),f.originalRegions);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(witness,Files.readAllBytes(archived.resolve("oversized-entities.bin"))),"entity resumed source proof changed");
    }
    private static byte[] changed(ChunkPos at,String kind)throws IOException{
        var row=item(at,7,7,id(at));
        var fields=new LinkedHashMap<>(row.children());
        switch(kind){
            case "current-uuid" -> fields.put("UUID",new IntArrayTag(new int[]{0,1814,0,999}));
            case "current-item" -> fields.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:diamond"),"count",new IntTag(3))));
            case "current-position" -> fields.put("Pos",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(64),new DoubleTag(0))));
            case "current-extra","fallback-invalid" -> fields.put("Owner",new IntArrayTag(new int[]{0,1,2,3}));
        }
        return raw(NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(at,List.of(new CompoundTag(fields))))));
    }
    private static void pin(Fixture f,boolean dim)throws IOException{
        Path folder=dim?f.folder.getParent().resolve("storage"):f.world.resolve("storage");
        Files.writeString(Files.createDirectories(folder).resolve("pin.txt"),PIN);
    }
    private static void alter(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);
        if(kind.equals("second-saver")){
            try(var second=RescueJournalFile.create(f.logs.resolve("journal-2.bin"),parsed.header())){second.append(40,parsed.batches().getLast().records());}return;
        }
        Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var batch:parsed.batches()){
                var rows=new ArrayList<>(batch.records());
                if(batch.tick()==20)switch(kind){
                    case "no-prior-missing-current" -> rows.removeIf(row->row.key().equals(key(A)));
                    case "fallback-invalid" -> rows.set(0,new RescueJournalFrames.Record(1,20,key(A),changed(A,"fallback-invalid")));
                    case "mixed-terrain" -> {
                        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve("dimensions/minecraft/overworld/region"),0,0)){
                            rows.add(new RescueJournalFrames.Record(1,20,"dimensions/minecraft/overworld/region/c.0.0.chunk",region.readJournalRecord(new ChunkPos(0,0)).orElseThrow()));
                        }
                    }
                }
                out.append(batch.tick(),rows);
            }
            if(kind.equals("superseded"))out.append(40,List.of(new RescueJournalFrames.Record(1,40,key(A),f.slots.get(A).after)));
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path active=null;
        switch(kind){
            case "current-missing" -> {try(var region=AnvilRegionFile.open(f.folder,0,0,true)){region.clear(A,200);}}
            case "current-orphan" -> Files.write(f.folder.resolve(A.externalFilename()),new byte[]{1});
            case "current-external" -> {
                var doc=NbtCodec.readNamed(f.slots.get(A).originalRaw,NbtCodec.DEFAULT_LIMITS);
                var fields=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());fields.put("pad",new ByteArrayTag(new byte[1_100_000]));
                try(var region=AnvilRegionFile.open(f.folder,0,0,true)){
                    region.write(A,NbtCodec.writeNamed(new Named("",new CompoundTag(fields))),AnvilCompression.STORED,200);
                    check(region.isExternal(A),"external entity control not external");
                }
            }
            case "current-uuid","current-item","current-position","current-extra" -> rewrite(f.folder,A,changed(A,kind),200);
            case "fallback-invalid","superseded","mixed-terrain","second-saver" -> alter(f,kind);
            case "no-prior-missing-current" -> {alter(f,kind);try(var region=AnvilRegionFile.open(f.folder,0,0,true)){region.clear(A,200);}}
            case "mark" -> {var id=RescueJournalFrames.read(f.journal).header().id();Files.createFile(f.world.resolve("rescue-past-"+id+"-100"));}
            case "dimension-pin" -> pin(f,true);
            case "world-pin" -> pin(f,false);
            case "missing-level" -> Files.delete(f.world.resolve("level.dat"));
            case "unknown-current","changed-kept","lost-kept","changed-witness","missing-witness","changed-log","dim-pin-resume" -> {
                var p=preview(f);active=begin(f);
                switch(kind){
                    case "unknown-current" -> rewrite(f.folder,A,changed(A,"unknown-current"),200);
                    case "changed-kept","lost-kept" -> {
                        apply(f,active,p,null);Path kept=active.resolve("replaced").resolve(ENTITIES).resolve("r.0.0.mca");
                        if(kind.equals("lost-kept"))Files.move(kept,f.world.resolveSibling("kept.mca"));
                        else rewrite(kept.getParent(),A,changed(A,"unknown-current"),200);
                    }
                    case "changed-witness" -> {Path path=active.resolve("oversized-entities.bin");Files.writeString(path,Files.readString(path).replace(SavedWorldWritePlan.digest(f.slots.get(A).before),SavedWorldWritePlan.digest(f.slots.get(A).after)));}
                    case "missing-witness" -> Files.delete(active.resolve("oversized-entities.bin"));
                    case "changed-log" -> {byte[] bytes=f.journal.clone();bytes[bytes.length-1]^=1;Files.write(f.log,bytes);}
                    case "dim-pin-resume" -> pin(f,true);
                }
                split(f.logs,active);
            }
            case "raw-during","pin-during","pending-region-during","published-region-during" -> {
                var p=preview(f);active=begin(f);var attempt=active;
                reject(()->apply(f,attempt,p,target->{
                    if(target.equals(f.folder.resolve("r.0.0.mca"))){
                        if(kind.equals("raw-during"))rewrite(f.folder,A,changed(A,"unknown-current"),200);
                        else if(kind.equals("pin-during"))pin(f,true);
                        else if(kind.equals("pending-region-during"))rewrite(f.folder,B,changed(B,"unknown-current"),200);
                    }else if(target.equals(f.folder.resolve("r.1.0.mca"))&&kind.equals("published-region-during"))
                        rewrite(f.folder,A,changed(A,"unknown-current"),200);
                }));
                if(kind.equals("pending-region-during"))
                    check(Arrays.equals(f.slots.get(A).before,slot(f.folder,A)),"first source region changed despite pending region refusal");
                else check(Arrays.equals(f.slots.get(B).before,slot(f.folder,B)),"second source entity region changed despite refusal");
                split(f.logs,active);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();try(var walk=Files.walk(f.folder)){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path journal=active==null?f.log:active.resolve(LOG);byte[] original=Files.readAllBytes(journal);
        boolean levelPresent=Files.exists(f.world.resolve("level.dat"));
        if(active==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refused entity recovery created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(Files.exists(f.world.resolve("level.dat"))==levelPresent,"refusal wrote fallback level");
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed physical entity input");
        check(Arrays.equals(original,Files.readAllBytes(journal))&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"refusal changed journal or terrain");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported oversized entity cut admitted");}
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
}

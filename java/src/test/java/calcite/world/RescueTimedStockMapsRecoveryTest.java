package calcite.world;

import calcite.runtime.StockMapScaling;
import calcite.runtime.StockTimedMapFrameFixture;
import calcite.runtime.StockTimedMapBannerFixture;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Current existing canonical map-only saves, exact timed cold recovery. */
public final class RescueTimedStockMapsRecoveryTest {
    private static final String MAPS="data/minecraft/maps/",INDEX=MAPS+"last_id.dat",LOG="journal-1.bin";
    private static final List<Integer> IDS=List.of(7,8,9);
    private static final String BANNER_TERRAIN="dimensions/minecraft/the_end/region/r.0.0.mca";
    private static final String ENTITIES="dimensions/minecraft/overworld/entities/r.0.0.mca";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static String key(int id){return MAPS+id+".dat";}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,byte[] index,byte[] entities,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<String> older,List<String> writeOrder,byte[] terrain){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-map-recovery");
        try{
            direct(root.resolve("direct"));
            resumed(root.resolve("resume"),false);resumed(root.resolve("partial"),true);
            bannerDirect(root.resolve("banner-physical"));
            resumed(root.resolve("banner-resume"),false,true);resumed(root.resolve("banner-partial"),true,true);
            plainRaster(root.resolve("plain-overworld"),"minecraft:overworld",0,true,false,false);
            plainRaster(root.resolve("plain-nether"),"minecraft:the_nether",3,false,true,true);
            plainRaster(root.resolve("plain-end"),"minecraft:the_end",4,true,false,true);
            for(String kind:List.of("raster","dimension","unknown","banner","mark","duplicate-frame","frame-bound","rotation","unlocked-frame","noncanonical","pinned",
                    "journal-invalid","index","leading-zero","overflow","missing","empty","all","unknown-changed",
                    "unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),kind);
            bannerControls(root.resolve("banner-controls"));
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStockMapsRecoveryTest: two actual physical frame checkpoints across 3 maps, exact earlier/equal/later copy/cold, real partial publication resume, existing plain raster source shape 24 strict map integrity controls; actual locked literal banner-only map recovery, raw index/order and 9 banner refusals");
    }
    private static Fixture fixture(Path parent)throws Exception{return fixture(parent,false);}
    private static Fixture fixture(Path parent,boolean banners)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var index=world.resolve(INDEX);
        WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),new CompoundTag(Map.of("map",new IntTag(99))));
        byte[] indexBytes=Files.readAllBytes(index);
        Map<Integer,byte[]> cutFirst,cutLast;
        byte[] entities;
        if(banners){
            var cuts=StockTimedMapBannerFixture.produce(world,logs);cutFirst=cuts.first();cutLast=cuts.last();entities=null;
        }else{
            var cuts=StockTimedMapFrameFixture.produce(world,logs);cutFirst=cuts.first();cutLast=cuts.last();entities=cuts.entities();
        }
        check(Arrays.equals(indexBytes,Files.readAllBytes(index)),"physical map frame mutation touched allocation index");
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==6,"physical map-only saves not six frames: "+parsed.batches().stream().flatMap(b->b.records().stream()).map(RescueJournalFrames.Record::key).toList());
        var first=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        for(var batch:parsed.batches()){
            check(batch.records().size()==1,"map frame checkpoint not independent");
            var row=batch.records().getFirst();first.putIfAbsent(row.key(),row.payload());latest.put(row.key(),row.payload());
        }
        var old=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        for(int id:IDS){
            var key=key(id);var prior=cutFirst.get(id);var after=cutLast.get(id);
            check(Arrays.equals(prior,first.get(key))&&Arrays.equals(after,latest.get(key)),"actual map-only journal after-image differs");
            Files.write(world.resolve(key),prior);Files.setLastModifiedTime(world.resolve(key),FileTime.fromMillis(98_000+(id-7)*1000));
            old.put(key,prior);next.put(key,after);
        }
        check(latest.keySet().equals(old.keySet()),"map journal contains allocation/entity record");
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");
        Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,level,indexBytes,entities,old,next,List.of(key(9)),
                latest.keySet().stream().filter(k->!k.equals(key(9))).toList(),
                banners?Files.readAllBytes(world.resolve(BANNER_TERRAIN)):null);
    }
    private static CompoundTag mapData(byte[] bytes)throws IOException{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==f.old.size()-f.older.size()&&p.records()==0&&p.older().equals(f.older),"native actual file mtime selection differs");
        check(p.timedFiles().size()==f.old.size(),"map original file witnesses absent");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"map witness differs");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        var maps=owner.stockMapScaling();
        for(var key:f.old.keySet()){
            var expected=(f.older.contains(key)?f.old:f.next).get(key);
            check(Arrays.equals(expected,Files.readAllBytes(world.resolve(key))),"wrong raw map image "+key);
            int id=Integer.parseInt(key.substring(MAPS.length(),key.length()-4));
            var found=maps.snapshot(id);
            check(found!=null&&found.packedData().equals(mapData(expected)),"actual map owner cold projection differs "+id);
            check(found.contents().colors().value().length==16384,"raster length changed");
        }
        check(Arrays.equals(f.index,Files.readAllBytes(world.resolve(INDEX))),"map allocation index changed");
        if(f.entities!=null)check(Arrays.equals(f.entities,Files.readAllBytes(world.resolve(ENTITIES))),"physical frame sidecar changed");
        if(f.terrain!=null)check(Arrays.equals(f.terrain,Files.readAllBytes(world.resolve(BANNER_TERRAIN))),"physical banner terrain changed during map recovery");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
        try(var paths=Files.list(world.resolve(MAPS))){
            var expected=new HashSet<>(f.old.keySet());expected.add(INDEX);
            check(paths.map(p->MAPS+p.getFileName()).collect(java.util.stream.Collectors.toSet()).equals(expected),"new/removed map file");
        }
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var paths=Files.list(f.logs)){var found=paths.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"missing map rescue archive");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"archived map journal differs");
        String proof=Files.readString(archive.resolve("timed-past.bin"));
        check(proof.contains("maps-sha256="),"map witness checksum missing");
        for(var row:f.old.entrySet()){
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"map original before-image differs");
            check(proof.contains("map="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"map witness row missing");
        }
        check(Files.notExists(archive.resolve("replaced").resolve(INDEX))&&Files.notExists(archive.resolve("replaced").resolve(ENTITIES))&&
                Files.notExists(archive.resolve("replaced").resolve(BANNER_TERRAIN)),"map-only attempt touched allocation/entities/terrain");
        return archive;
    }
    private static void direct(Path parent)throws Exception{direct(parent,fixture(parent));}
    private static void bannerDirect(Path parent)throws Exception{direct(parent,fixture(parent,true));}
    private static void direct(Path parent,Fixture f)throws Exception{
        preview(f);Path copy=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==2,"map copy count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"map copy changed source");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"map copy changed journal");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"map timed attempt absent");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.equals(f.world.resolve(f.writeOrder.get(1))))throw new IOException("fixture interrupted before second map");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&report.older().equals(f.older),"map completed selection differs");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,boolean partial)throws Exception{resumed(parent,partial,false);}
    private static void resumed(Path parent,boolean partial,boolean banners)throws Exception{
        var f=fixture(parent,banners);var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,partial);
        var first=f.writeOrder.getFirst();
        if(partial){
            check(Arrays.equals(f.next.get(first),Files.readAllBytes(f.world.resolve(first))),"interrupted first map missing");
            var second=f.writeOrder.get(1);check(Arrays.equals(f.old.get(second),Files.readAllBytes(f.world.resolve(second))),"interrupted second map published");
        }else{
            Files.write(f.world.resolve(first),f.old.get(first));Files.setLastModifiedTime(f.world.resolve(first),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"map resume changed witness");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    /** Source-shaped ordinary raster with no markers, an existing physical
     * read-only map, not allocation and not a new live drawing authority. */
    private static void plainRaster(Path parent,String dimension,int scale,boolean tracking,boolean unlimited,boolean locked)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        byte[] raster=new byte[16384],changed=new byte[16384];for(int i=0;i<raster.length;i++){raster[i]=(byte)i;changed[i]=(byte)(i+1);}
        byte[] old=packed(new StockMapScaling.MapData(dimension,0,0,scale,tracking,unlimited,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(raster),null,null,null)).packedData());
        byte[] next=packed(new StockMapScaling.MapData(dimension,0,0,scale,tracking,unlimited,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(changed),null,null,null)).packedData());
        Files.createDirectories(world.resolve(MAPS));Files.write(world.resolve(key(7)),old);
        Files.setLastModifiedTime(world.resolve(key(7)),FileTime.fromMillis(98_000));
        var index=world.resolve(INDEX);WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),new CompoundTag(Map.of("map",new IntTag(99))));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        var log=logs.resolve(LOG);
        try(var journal=RescueJournalFile.create(log,new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"0011",SavedWorldWritePlan.digest(level),0))){
            journal.append(30,List.of(new RescueJournalFrames.Record(1,30,key(7),next)));
        }
        Path mark=world.resolve("rescue-past-0011-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var f=new Fixture(world,logs,log,mark,Files.readAllBytes(log),level,Files.readAllBytes(index),null,
                Map.of(key(7),old),Map.of(key(7),next),List.of(),List.of(key(7)),null);
        preview(f);start(f);archive(f);
    }
    private static void bannerControls(Path parent)throws Exception{
        var f=fixture(parent,true);
        var path=f.world.resolve(key(7));byte[] original=f.old.get(key(7));
        var base=new LinkedHashMap<>(mapData(original).children());
        for(String kind:List.of("duplicate","white","color","label","wide-label","unknown-field","pos","bound","unlocked")){
            var fields=new LinkedHashMap<>(base);
            var rows=new ArrayList<>(((ListTag)fields.get("banners")).elements());
            var first=new LinkedHashMap<>(((CompoundTag)rows.getFirst()).children());
            switch(kind){
                case "duplicate" -> rows.add(rows.getFirst());
                case "white" -> first.put("color",new StringTag("white"));
                case "color" -> first.put("color",new StringTag("foreign"));
                case "label" -> first.put("name",new CompoundTag(Map.of("text",new StringTag("styled"),"bold",new ByteTag((byte)1))));
                case "wide-label" -> first.put("name",new StringTag("x".repeat(16385)));
                case "unknown-field" -> first.put("unknown",new IntTag(1));
                case "pos" -> first.put("pos",new IntArrayTag(new int[]{1,2}));
                case "bound" -> {for(int i=0;i<11;i++)rows.add(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{i,64,5}))));}
                case "unlocked" -> fields.remove("locked");
                default -> throw new AssertionError(kind);
            }
            rows.set(0,new CompoundTag(first));fields.put("banners",new ListTag(10,rows));
            byte[] corrupt=packed(new CompoundTag(fields));
            Files.write(path,corrupt);Files.setLastModifiedTime(path,FileTime.fromMillis(98_000));
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
            check(Arrays.equals(corrupt,Files.readAllBytes(path))&&Arrays.equals(f.journal,Files.readAllBytes(f.log))
                    &&Arrays.equals(f.index,Files.readAllBytes(f.world.resolve(INDEX)))
                    &&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve(BANNER_TERRAIN))),"refused banner mutation changed storage");
            Files.write(path,original);Files.setLastModifiedTime(path,FileTime.fromMillis(98_000));
        }
        preview(f);start(f);archive(f);
    }
    private static byte[] changed(Fixture f,String kind)throws IOException{
        var fields=new LinkedHashMap<>(mapData(f.old.get(key(7))).children());
        switch(kind){
            case "raster" -> fields.put("colors",new ByteArrayTag(new byte[1]));
            case "dimension" -> fields.put("dimension",new StringTag("foreign:world"));
            case "unknown" -> fields.put("unknown",new StringTag("x"));
            case "banner" -> fields.put("banners",new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{0,64,0}))))));
            case "mark" -> fields.put("calcite:marks",new ListTag(10,List.of(new CompoundTag(Map.of()))));
            case "unlocked-frame" -> fields.remove("locked");
            case "noncanonical" -> fields.put("trackingPosition",new ByteTag((byte)1));
            case "frame-bound" -> {
                var rows=new ArrayList<Tag>();
                for(int i=0;i<8;i++)rows.add(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{i,64,4}),"rotation",new IntTag(90),"entity_id",new IntTag(i))));
                fields.put("frames",new ListTag(10,rows));
            }
            case "duplicate-frame","rotation","unknown-changed" -> {
                var frames=new ArrayList<>(((ListTag)fields.get("frames")).elements());
                if(kind.equals("duplicate-frame"))frames.add(frames.getFirst());
                else {var frame=new LinkedHashMap<>(((CompoundTag)frames.getFirst()).children());
                    if(kind.equals("rotation"))frame.put("rotation",new IntTag(12));else frame.put("entity_id",new IntTag(999));
                    frames.set(0,new CompoundTag(frame));}
                fields.put("frames",new ListTag(10,frames));
            }
            default -> throw new AssertionError(kind);
        }
        return packed(new CompoundTag(fields));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        String key=switch(kind){case "index"->INDEX;case "leading-zero"->MAPS+"07.dat";case "overflow"->MAPS+"2147483648.dat";default->key(7);};
        byte[] payload=kind.equals("journal-invalid")?changed(f,"rotation"):kind.equals("index")?f.index:f.next.get(key(7));
        rows.add(new RescueJournalFrames.Record(1,60,key,payload));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(60,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent);Path attempt=null;
        switch(kind){
            case "raster","dimension","unknown","banner","mark","duplicate-frame","frame-bound","rotation","unlocked-frame","noncanonical" -> Files.write(f.world.resolve(key(7)),changed(f,kind));
            case "journal-invalid","index","leading-zero","overflow" -> rewrite(f,kind);
            case "pinned" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),
                    "calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");
            case "missing" -> Files.delete(f.world.resolve(key(7)));
            case "empty" -> Files.write(f.world.resolve(key(7)),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "unknown-changed","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown-changed"))Files.write(f.world.resolve(key(7)),changed(f,kind));
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(key(9)),f.next.get(key(9)));
                else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");
                    Files.writeString(witness,Files.readString(witness).replace(SavedWorldWritePlan.digest(f.old.get(key(7))),SavedWorldWritePlan.digest(f.next.get(key(7)))));
                }else{
                    apply(f,p,attempt,false);Path kept=attempt.resolve("replaced").resolve(key(7));
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(key(7)));
                    else Files.write(f.world.resolve(key(7)),changed(f,"unknown-changed"));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var prior=new LinkedHashMap<String,byte[]>();for(var key:f.old.keySet())if(Files.exists(f.world.resolve(key)))prior.put(key,Files.readAllBytes(f.world.resolve(key)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("copy"),"world",120));
            check(Files.notExists(parent.resolve("copy")),"refused map recovery created copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var key:f.old.keySet()){
            check(prior.containsKey(key)==Files.exists(f.world.resolve(key)),"refused map presence changed");
            if(prior.containsKey(key))check(Arrays.equals(prior.get(key),Files.readAllBytes(f.world.resolve(key))),"refused map changed");
        }
        check(Arrays.equals(journal,Files.readAllBytes(log))&&Arrays.equals(f.index,Files.readAllBytes(f.world.resolve(INDEX)))&&
                Arrays.equals(f.entities,Files.readAllBytes(f.world.resolve(ENTITIES))),"refused map affected journal/index/entities");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed map state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}

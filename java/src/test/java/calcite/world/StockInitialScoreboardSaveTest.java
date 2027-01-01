package calcite.world;

import calcite.runtime.StockInitialScoreboardData;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual initial native dummy-score saved ordering; preserve the
 * existing immutable live scoreboard and any younger actual write. */
public final class StockInitialScoreboardSaveTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private record Fixture(Path world,Path logs){Path file(){return world.resolve(KEY);}}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Fixture setup(Path path)throws Exception{
        Path world=Files.createDirectories(path.resolve("world")),logs=Files.createDirectory(path.resolve("logs"));
        SavedWorldStartTest.setUp(world);return new Fixture(world,logs);
    }
    private static SavedWorldStart open(Fixture f)throws IOException{
        return SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
    }
    private static Optional<SavedWorldStart.StockInitialScoreboardSave> maybe(SavedWorldStart save,Fixture f)throws IOException{
        save.stockScoreboard(); // existing logical commands/resident source first
        save.enableTicketedBootstrap();
        var gen=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
        save.openStockChunkStorage("minecraft:overworld",gen,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.prepareOrdinaryInitialScoreboard();
    }
    private static SavedWorldStart.StockInitialScoreboardSave owner(SavedWorldStart save,Fixture f)throws IOException{return maybe(save,f).orElseThrow();}
    private static CompoundTag objective(String name,String display){
        return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(display)));
    }
    private static CompoundTag score(String holder,String objective,int value){
        var fields=new LinkedHashMap<String,Tag>();fields.put("Name",new StringTag(holder));fields.put("Objective",new StringTag(objective));
        if(value!=0)fields.put("Score",new IntTag(value));return new CompoundTag(fields);
    }
    public static CompoundTag positive(){
        var objs=List.<Tag>of(objective("zeta","Zeta"),objective("alpha","Árvore"),objective("beta","β"),objective("omega","Omega"),
                objective("delta","Delta"),objective("garden","Garden"));
        var scores=List.<Tag>of(score("#zeta","beta",5),score("#alpha","zeta",0),score("#delta","alpha",-7),
                score("#zeta","alpha",Integer.MAX_VALUE),score("#alpha","beta",2),score("#gamma","garden",8),
                score("#delta","omega",-100),score("#gamma","zeta",1),score("#alpha","garden",Integer.MIN_VALUE));
        return new CompoundTag(Map.of("Objectives",new ListTag(10,objs),"PlayerScores",new ListTag(10,scores)));
    }
    private static CompoundTag changed(CompoundTag input){
        var fields=new LinkedHashMap<>(input.children());var scores=new ArrayList<>(((ListTag)fields.get("PlayerScores")).elements());
        var first=(CompoundTag)scores.getFirst();var row=new LinkedHashMap<>(first.children());row.put("Score",new IntTag(12345));scores.set(0,new CompoundTag(row));
        fields.put("PlayerScores",new ListTag(10,scores));return new CompoundTag(fields);
    }
    private static void raw(Fixture f,CompoundTag data)throws IOException{
        var fields=new LinkedHashMap<String,Tag>();fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("data",data);
        Files.write(f.file(),NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
    }
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        var path=f.logs.resolve("journal-1.bin");
        if(!Files.exists(path))return List.of();
        var read=RescueJournalFrames.read(Files.readAllBytes(path));
        check(read.problem()==null&&read.torn()==0,"invalid initial scoreboard journal");return read.batches();
    }
    private static byte[] journal(Fixture f,long tick)throws IOException{
        var batch=batches(f).getLast();check(batch.tick()==tick&&batch.records().size()==1,"wrong initial score intent");
        var record=batch.records().getFirst();check(record.tick()==tick&&record.key().equals(KEY),"wrong exact scoreboard key");
        return record.payload();
    }
    private static CompoundTag read(Fixture f)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.file())).tag()).children().get("data");
    }
    private static void proof(Fixture f,Path out,String name)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.file(),out.resolve(name+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void publish(Fixture f,SavedWorldStart save,SavedWorldStart.StockInitialScoreboardSave owner,long tick,
            CompoundTag expected)throws IOException{
        save.rescueTick(tick);owner.checkpoint();
        check(read(f).equals(expected),"wrong actual native initial scoreboard image");
        check(Arrays.equals(journal(f,tick),Files.readAllBytes(f.file())),"physical exact scoreboard journal differs");
    }
    private static void fresh(Fixture f,Path out)throws Exception{
        try(var save=open(f)){
            var board=save.stockScoreboard();var before=board.data();var owner=owner(save,f);
            check(Files.notExists(f.file()),"initial scoreboard published during open");
            publish(f,save,owner,1,new CompoundTag(Map.of()));proof(f,out,"fresh");
            check(board.data()==before,"fresh initial write changed logical board");
            int count=batches(f).size();owner.checkpoint();check(batches(f).size()==count,"initial board published twice");
            check(save.checkpointDrainedRescue(),"fresh initial scoreboard did not retire");
        }
        try(var cold=open(f)){check(maybe(cold,f).isEmpty(),"loaded canonical empty board dirty");}
    }
    private static void positive(Fixture f,Path out)throws Exception{
        var input=positive();var packed=StockInitialScoreboardData.packed(input);
        check(!packed.equals(input)&&StockInitialScoreboardData.packed(packed).equals(packed),"fixture does not exercise stable native list order");
        raw(f,input);proof(f,out,"before");
        try(var save=open(f)){
            var board=save.stockScoreboard();var before=board.data();var owner=owner(save,f);
            publish(f,save,owner,20,packed);proof(f,out,"positive");
            var nativeRaw=AnvilCompression.GZIP.decompress(Files.readAllBytes(f.file()));
            check(nativeRaw.length==689&&SavedWorldWritePlan.digest(nativeRaw).equals("40a36dac85c52fa650424bcf75d72ea036a25240f60fe6d756037fd11e7f6464"),
                    "native frozen exact saved body changed");
            check(board.data()==before&&before.equals(input),"initial reorder altered actual immutable logical command snapshot");
            check(save.checkpointDrainedRescue(),"positive initial scoreboard did not retire");
        }
        var prior=Files.readAllBytes(f.file());var attrs=Files.readAttributes(f.file(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        try(var cold=open(f)){
            check(maybe(cold,f).isEmpty(),"native cold packed scoreboard was selected again");
            check(batches(f).isEmpty(),"canonical packed scoreboard produced another intent");
        }
        var after=Files.readAttributes(f.file(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        check(Arrays.equals(prior,Files.readAllBytes(f.file()))&&attrs.fileKey().equals(after.fileKey())&&attrs.lastModifiedTime().equals(after.lastModifiedTime()),"cold packed scoreboard touched");
    }
    private static void younger(Fixture f,boolean beforeInitial)throws Exception{
        var input=positive();raw(f,input);
        try(var save=open(f)){
            var board=save.stockScoreboard();var before=board.data();var owner=owner(save,f);
            if(!beforeInitial)publish(f,save,owner,20,StockInitialScoreboardData.packed(input));
            // Existing already-owned logical checkpoint accepts the
            // identical original logical snapshot, not the packed order.
            var next=changed(before);save.rescueTick(30);board.checkpoint(before,next);
            var bytes=Files.readAllBytes(f.file());int count=batches(f).size();
            owner.checkpoint();
            check(board.data().equals(next)&&read(f).equals(next)&&Arrays.equals(bytes,Files.readAllBytes(f.file()))
                    &&batches(f).size()==count,"initial owner overwrote younger existing scoreboard checkpoint");
        }
    }
    private static void refused(Fixture f,CompoundTag data)throws Exception{
        raw(f,data);var before=Files.readAllBytes(f.file());
        try(var save=open(f)){check(maybe(save,f).isEmpty(),"unsupported initial scoreboard selected");}
        check(batches(f).isEmpty()&&Arrays.equals(before,Files.readAllBytes(f.file())),"unsupported initial scoreboard changed");
    }
    private static void child(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);
            owner.observeStage(stages->{
                var stage=stages.getFirst();
                check(stage.target().equals(f.file())&&Arrays.equals(journal(f,20),Files.readAllBytes(stage.temporary())),"halt not after exact scoreboard intent");
                Runtime.getRuntime().halt(90);
            });
            save.rescueTick(20);owner.checkpoint();
        }
    }
    private static void interrupted(Fixture f,boolean replace)throws Exception{
        raw(f,positive());var before=Files.readAllBytes(f.file());
        if(replace){
            Path[] foreign={null};var save=open(f);
            try{
                var owner=owner(save,f);
                owner.observeStage(stages->{
                    foreign[0]=stages.getFirst().temporary();
                    var substitute=Files.createTempFile(foreign[0].getParent(),"score-foreign-", ".tmp");
                    Files.write(substitute,Files.readAllBytes(foreign[0]));
                    Files.move(substitute,foreign[0],StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                });
                save.rescueTick(20);
                try{owner.checkpoint();throw new AssertionError("foreign scoreboard stage accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.SCOREBOARD,"wrong scoreboard publication fence");}
                try{save.checkpointDrainedRescue();throw new AssertionError("foreign scoreboard stage retired intent");}catch(IOException expected){}
            }finally{try{save.close();throw new AssertionError("ambiguous scoreboard save closed healthy");}catch(IOException expected){}}
            check(Arrays.equals(journal(f,20),Files.readAllBytes(foreign[0])),"foreign scoreboard stage changed");
        }else{
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                    StockInitialScoreboardSaveTest.class.getName(),f.world.toString(),f.logs.toString()).inheritIO().start();
            check(p.waitFor(40,TimeUnit.SECONDS)&&p.exitValue()==90,"actual scoreboard interruption missing");
        }
        check(Arrays.equals(before,Files.readAllBytes(f.file())),"scoreboard old source changed");
        var expected=journal(f,20);
        try(var cold=open(f)){
            check(maybe(cold,f).isEmpty(),"cold exact packed bank selected again");
            check(Arrays.equals(expected,Files.readAllBytes(f.file())),"exact cold scoreboard replay failed");
        }
    }
    private static void captureOnly(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);var board=save.stockScoreboard();var before=board.data();save.rescueTick(2);
            List<Path> names;try(var files=Files.list(f.file().getParent())){names=files.sorted().toList();}
            var cut=owner.captureCheckpoint();var other=owner.captureCheckpoint();
            check(cut!=null&&other!=null&&cut.tick()==2&&cut.hasIntent(),"scoreboard exact capture");
            try(var files=Files.list(f.file().getParent())){
                check(files.sorted().toList().equals(names)&&batches(f).isEmpty()&&!Files.exists(f.file())&&board.data()==before,"scoreboard capture touched owner/disk");
            }
            owner.publishCheckpoint(cut);
            check(Arrays.equals(cut.exact(),Files.readAllBytes(f.file()))&&board.data()==before&&owner.captureCheckpoint()==null,"scoreboard exact capture acknowledgment");
            try{owner.publishCheckpoint(other);throw new AssertionError("scoreboard duplicate accepted");}catch(IOException expected){}
            check(batches(f).size()==1,"stale scoreboard cut journaled");
        }
        try(var cold=open(f)){check(maybe(cold,f).isEmpty(),"scoreboard accepted capture lost cold");}
        System.out.println("scoreboard capture: no stage/write/ack, logical snapshot unchanged, duplicate refused, cold clean");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==2){child(new Fixture(Path.of(args[0]),Path.of(args[1])));return;}
        var temp=Files.createTempDirectory("ordinary-initial-scoreboard");
        try{
            Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            var f=setup(temp.resolve("fresh"));
            if(WorldTimeFiles.OrdinaryInitialScoreSource.capture(f.world)==null){
                try(var save=open(f)){check(maybe(save,f).isEmpty(),"unsupported physical identity selected");}
                check(Files.notExists(f.file()),"unsupported initial scoreboard manufactured");return;
            }
            captureOnly(setup(temp.resolve("capture-only")));
            fresh(f,out);positive(setup(temp.resolve("positive")),out);
            younger(setup(temp.resolve("before")),true);younger(setup(temp.resolve("after")),false);
            var active=new CompoundTag(Map.of("Name",new StringTag("trigger"),"DisplayName",new StringTag("Trigger"),"CriteriaName",new StringTag("trigger")));
            refused(setup(temp.resolve("active")),new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(active)))));
            refused(setup(temp.resolve("player")),new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective("a","A"))),
                    "PlayerScores",new ListTag(10,List.of(score("RealPlayer","a",1))))));
            refused(setup(temp.resolve("display")),new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective("a","A"))),
                    "DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("a"))))));
            refused(setup(temp.resolve("duplicate")),new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective("a","A"))),
                    "PlayerScores",new ListTag(10,List.of(score("#x","a",1),score("#x","a",2))))));
            interrupted(setup(temp.resolve("halt")),false);interrupted(setup(temp.resolve("replace")),true);
            System.out.println("ordinary initial dummy scoreboard: native fresh+positive stable order, six objectives/nine scores, logical snapshot retained, two younger guards, four refusals, actual halt and same-byte stage, cold exact");
        }finally{try(var walk=Files.walk(temp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}

package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Physical native plaintext custom boss data, no viewers or commands. */
public final class StockPlainBossDataSaveTest {
    private static final String DIM="minecraft:overworld";
    private record Fixture(Path world,Path logs){
        Path file(){return world.resolve(StockPlainBossBarsData.KEY);}
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Fixture setup(Path root)throws Exception{
        var world=Files.createDirectories(root.resolve("world"));var logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);return new Fixture(world,logs);
    }
    private static SavedWorldStart open(Fixture f)throws IOException{
        return SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
    }
    private static Optional<SavedWorldStart.StockPlainBossSave> maybe(SavedWorldStart save,Fixture f)throws IOException{
        save.enableTicketedBootstrap();
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        save.openStockChunkStorage(DIM,(CompoundTag)root.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.prepareOrdinaryPlainBossData();
    }
    private static SavedWorldStart.StockPlainBossSave owner(SavedWorldStart save,Fixture f)throws IOException{return maybe(save,f).orElseThrow();}
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        var path=f.logs.resolve("journal-1.bin");
        if(!Files.exists(path))return List.of();
        var read=RescueJournalFrames.read(Files.readAllBytes(path));
        check(read.problem()==null&&read.torn()==0,"invalid plaintext boss source");return read.batches();
    }
    private static byte[] journal(Fixture f,long tick)throws IOException{
        var last=batches(f).getLast();check(last.tick()==tick&&last.records().size()==1,"wrong typed boss saved cut");
        var row=last.records().getFirst();check(row.tick()==tick&&row.key().equals(StockPlainBossBarsData.KEY),"wrong plaintext boss key");
        return row.payload();
    }
    private static void raw(Fixture f,CompoundTag body)throws IOException{
        var root=new LinkedHashMap<String,Tag>();
        // Deliberately not native hash traversal: the loaded bank needs
        // both its Identifier hash projection and fresh root encoding.
        root.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));root.put("data",body);
        Files.write(f.file(),NbtCodec.writeNamed(new Named("",new CompoundTag(root))));
    }
    private static CompoundTag bar(String name,Map<String,Tag> optional){
        var fields=new LinkedHashMap<String,Tag>(optional);fields.put("Name",new StringTag(name));return new CompoundTag(fields);
    }
    /** All six nondefault colors, all four nondefault notch forms, all
     * three saved flags, hidden/default and Unicode literals, no Players. */
    public static CompoundTag positive(){
        var rows=new LinkedHashMap<String,Tag>();var on=new ByteTag((byte)1);
        rows.put("test:zeta",bar("hidden",Map.of()));
        rows.put("minecraft:river/blue",bar("Água • 🦊",Map.of("Visible",on,"Value",new IntTag(3),"Max",new IntTag(5),"Color",new StringTag("blue"),"Overlay",new StringTag("notched_6"))));
        rows.put("test:aa",bar("red",Map.of("Visible",on,"Value",new IntTag(7),"Color",new StringTag("red"),"Overlay",new StringTag("notched_10"),"DarkenScreen",on)));
        rows.put("sample:x",bar("green",Map.of("Color",new StringTag("green"),"Overlay",new StringTag("notched_12"),"PlayBossMusic",on)));
        rows.put("test:bb",bar("yellow",Map.of("Value",new IntTag(Integer.MAX_VALUE),"Max",new IntTag(1),"Color",new StringTag("yellow"),"Overlay",new StringTag("notched_20"),"CreateWorldFog",on)));
        rows.put("minecraft:violet",bar("purple",Map.of("Visible",on,"Color",new StringTag("purple"))));
        rows.put("other:pink",bar("pink",Map.of("Color",new StringTag("pink"),"Visible",on)));
        rows.put("test:zero",bar("",Map.of("Visible",on,"DarkenScreen",on,"PlayBossMusic",on,"CreateWorldFog",on)));
        return new CompoundTag(rows);
    }
    private static void proof(Fixture f,Path out,String name)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.file(),out.resolve(name+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void cut(SavedWorldStart save,SavedWorldStart.StockPlainBossSave owner,Fixture f,CompoundTag expected,long tick)throws IOException{
        save.rescueTick(tick);owner.checkpoint();
        check(StockPlainBossBarsData.canonical(WorldTimeFiles.Image.capture(f.file())).pack().equals(expected),"wrong plaintext packed source");
        check(Arrays.equals(journal(f,tick),Files.readAllBytes(f.file())),"actual typed boss journal differs");
    }
    private static void fresh(Fixture f,Path out)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);check(Files.notExists(f.file()),"fresh boss bank published during construction");
            cut(save,owner,f,new CompoundTag(Map.of()),1);proof(f,out,"fresh");
            var count=batches(f).size();owner.checkpoint();check(batches(f).size()==count,"clean boss bank published twice");
            check(save.checkpointDrainedRescue(),"fresh bank retirement failed");
        }
        try(var save=open(f)){
            var owner=owner(save,f);var before=Files.readAllBytes(f.file());int count=batches(f).size();
            owner.checkpoint();check(batches(f).size()==count&&Arrays.equals(before,Files.readAllBytes(f.file())),"loaded empty bank dirty");
        }
    }
    private static void existing(Fixture f,Path out)throws Exception{
        var data=positive();raw(f,data);proof(f,out,"before");
        try(var save=open(f)){
            var owner=owner(save,f);cut(save,owner,f,data,20);proof(f,out,"first");
            var nativeRaw=AnvilCompression.GZIP.decompress(Files.readAllBytes(f.file()));
            check(nativeRaw.length==654&&SavedWorldWritePlan.digest(nativeRaw).equals("2230540f8103d422309cb34d9975efe47ab2fecd4a5d169c8c667608958f0cb1"),
                    "native frozen exact saved body changed");
            check((Files.readAllBytes(f.file())[0]&255)==31,"native positive loaded bank did not physically gzip");
            int count=batches(f).size();owner.checkpoint();check(batches(f).size()==count,"positive bank dirty twice");
        }
        try(var save=open(f)){
            var owner=owner(save,f);
            var before=Files.readAllBytes(f.file());var a=Files.readAttributes(f.file(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            cut(save,owner,f,data,40);proof(f,out,"cold");
            var b=Files.readAttributes(f.file(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            check(Arrays.equals(before,Files.readAllBytes(f.file()))&&a.fileKey().equals(b.fileKey())&&a.lastModifiedTime().equals(b.lastModifiedTime()),
                    "identical named physical bank was replaced");
            check(save.checkpointDrainedRescue(),"positive no-op journal retirement failed");
        }
    }
    private static void refused(Fixture f,CompoundTag data)throws Exception{
        raw(f,data);var before=Files.readAllBytes(f.file());
        try(var save=open(f)){check(maybe(save,f).isEmpty(),"unsupported plaintext boss owner acquired");}
        check(Arrays.equals(before,Files.readAllBytes(f.file()))&&batches(f).isEmpty(),"unsupported plaintext boss data changed");
    }
    private static void interrupted(Fixture f,boolean substituted)throws Exception{
        raw(f,positive());var before=Files.readAllBytes(f.file());
        if(substituted){
            Path[] foreign={null};var save=open(f);
            try{
                var owner=owner(save,f);
                owner.observeStage(stages->{
                    foreign[0]=stages.getFirst().temporary();var replacement=Files.createTempFile(foreign[0].getParent(),"boss-foreign-", ".tmp");
                    Files.write(replacement,Files.readAllBytes(foreign[0]));Files.move(replacement,foreign[0],StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                });
                save.rescueTick(20);
                try{owner.checkpoint();throw new AssertionError("foreign boss stage accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.PLAIN_BOSS_DATA,"wrong publication fence");}
                try{save.checkpointDrainedRescue();throw new AssertionError("foreign boss stage retired source");}catch(IOException expected){}
            }finally{try{save.close();throw new AssertionError("ambiguous boss checkpoint closed healthy");}catch(IOException expected){}}
            check(Arrays.equals(journal(f,20),Files.readAllBytes(foreign[0])),"foreign stage changed");
        }else{
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                    StockPlainBossDataSaveTest.class.getName(),f.world.toString(),f.logs.toString()).inheritIO().start();
            check(p.waitFor(40,TimeUnit.SECONDS)&&p.exitValue()==90,"actual boss save interruption missing");
        }
        check(Arrays.equals(before,Files.readAllBytes(f.file())),"old source changed before successful move");
        byte[] intended=journal(f,20);
        try(var cold=open(f)){owner(cold,f);check(Arrays.equals(intended,Files.readAllBytes(f.file())),"cold exact boss source differs");}
    }
    private static void child(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);
            owner.observeStage(stages->{
                var stage=stages.getFirst();check(stage.target().equals(f.file())
                        &&Arrays.equals(journal(f,20),Files.readAllBytes(stage.temporary())),"halt not after durable exact intent");
                Runtime.getRuntime().halt(90);
            });
            save.rescueTick(20);owner.checkpoint();
        }
    }
    private static void captureOnly(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);save.rescueTick(3);
            List<Path> names;try(var files=Files.list(f.file().getParent())){names=files.sorted().toList();}
            var cut=owner.captureCheckpoint();var other=owner.captureCheckpoint();
            check(cut!=null&&other!=null&&cut.tick()==3&&cut.hasIntent(),"boss exact capture");
            try(var files=Files.list(f.file().getParent())){
                check(files.sorted().toList().equals(names)&&batches(f).isEmpty()&&!Files.exists(f.file()),"boss capture touched disk");
            }
            save.rescueTick(4);
            try{owner.publishCheckpoint(cut);throw new AssertionError("boss old scalar tick accepted");}catch(IOException expected){}
            check(batches(f).isEmpty()&&!Files.exists(f.file()),"boss stale journal tick touched disk");
            var next=owner.captureCheckpoint();owner.publishCheckpoint(next);
            check(Arrays.equals(next.exact(),journal(f,4))&&Arrays.equals(next.exact(),Files.readAllBytes(f.file()))&&owner.captureCheckpoint()==null,"boss exact acknowledged capture");
            try{owner.publishCheckpoint(other);throw new AssertionError("boss duplicate accepted");}catch(IOException expected){}
            check(batches(f).size()==1,"stale boss cut journaled");
        }
        try(var cold=open(f)){check(owner(cold,f).captureCheckpoint()==null,"boss captured cold empty is dirty");}
        System.out.println("boss capture: no stage/write/ack, changed scalar tick and duplicate refused, cold clean");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==2){child(new Fixture(Path.of(args[0]),Path.of(args[1])));return;}
        var temp=Files.createTempDirectory("ordinary-plain-boss");
        try{
            Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            var probe=setup(temp.resolve("fresh"));
            if(WorldTimeFiles.OrdinaryPlainBossSource.capture(probe.world)==null){
                try(var save=open(probe)){check(maybe(save,probe).isEmpty(),"unsupported physical source selected");}
                check(Files.notExists(probe.file()),"unsupported boss source manufactured");return;
            }
            captureOnly(setup(temp.resolve("capture-only")));
            fresh(probe,out);existing(setup(temp.resolve("loaded")),out);
            refused(setup(temp.resolve("players")),new CompoundTag(Map.of("test:bar",bar("saved player",Map.of("Players",new ListTag(11,List.of(new IntArrayTag(new int[]{1,2,3,4}))))))));
            refused(setup(temp.resolve("component")),new CompoundTag(Map.of("test:bar",new CompoundTag(Map.of("Name",new CompoundTag(Map.of("text",new StringTag("styled"),"bold",new ByteTag((byte)1))))))));
            refused(setup(temp.resolve("default")),new CompoundTag(Map.of("test:bar",bar("noncanonical",Map.of("Visible",new ByteTag((byte)0))))));
            refused(setup(temp.resolve("unknown")),new CompoundTag(Map.of("test:bar",bar("unknown",Map.of("fixture:extra",new IntTag(1))))));
            var disabled=setup(temp.resolve("disabled"));raw(disabled,positive());var before=Files.readAllBytes(disabled.file());
            try(var save=open(disabled)){var owner=owner(save,disabled);owner.disable();owner.checkpoint();}
            check(Arrays.equals(before,Files.readAllBytes(disabled.file()))&&batches(disabled).isEmpty(),"retired boss bank published");
            interrupted(setup(temp.resolve("halt")),false);interrupted(setup(temp.resolve("substitution")),true);
            System.out.println("ordinary plaintext boss saved bank: native fresh/positive/no-op, eight canonical rows, no viewers or commands, four refusals, actual halt, foreign same-byte stage, intact cold retirement");
        }finally{try(var walk=Files.walk(temp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}

package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real dimension saved-data cuts, cold reload, native dirty cadence and
 * strict empty-map-only source ownership. */
public final class StockEmptyRaidsSaveTest {
    private static final String OW="minecraft:overworld",END="minecraft:the_end",NETHER="minecraft:the_nether";
    record Fixture(Path world,Path logs,String dim){
        Path file()throws IOException{return world.resolve(StockEmptyRaidsData.key(dim));}
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Fixture setup(Path temp,String dimension)throws Exception{
        Path world=Files.createDirectories(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var settings=WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"));
        var body=(CompoundTag)((CompoundTag)WorldTimeFiles.document(settings).tag()).children().get("data");
        var fields=new LinkedHashMap<>(body.children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dimensions.put(NETHER,dimensions.remove("fixture:deep"));
        fields.put("dimensions",new CompoundTag(dimensions));
        WorldTimeFiles.writeSavedData(settings,new CompoundTag(fields),ignored->{});
        return new Fixture(world,logs,dimension);
    }
    private static SavedWorldStart open(Fixture f)throws IOException{
        return SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
    }
    private static Optional<SavedWorldStart.StockEmptyRaidSave> maybe(SavedWorldStart save,Fixture f)throws IOException{
        save.enableTicketedBootstrap();
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        var gen=(CompoundTag)root.children().get("data");
        save.openStockChunkStorage(OW,gen,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        if(!f.dim.equals(OW))save.openStockChunkStorage(f.dim,gen,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.prepareOrdinaryEmptyRaids(f.dim);
    }
    private static SavedWorldStart.StockEmptyRaidSave owner(SavedWorldStart save,Fixture f)throws IOException{
        return maybe(save,f).orElseThrow();
    }
    private static void step(SavedWorldStart.StockEmptyRaidSave owner,int count,boolean runs)throws IOException{
        for(int i=0;i<count;i++)owner.tick(runs);
    }
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        Path path=f.logs.resolve("journal-1.bin");
        if(!Files.exists(path))return List.of();
        var read=RescueJournalFrames.read(Files.readAllBytes(path));
        check(read.problem()==null&&read.torn()==0,"invalid empty raids journal source");return read.batches();
    }
    private static byte[] journal(Fixture f,long tick)throws IOException{
        var last=batches(f).getLast();
        check(last.tick()==tick&&last.records().size()==1,"not one native dimension cut");
        var row=last.records().getFirst();
        check(row.tick()==tick&&row.key().equals(StockEmptyRaidsData.key(f.dim)),"wrong saved dimension key");
        return row.payload();
    }
    private static void write(Fixture f,CompoundTag data)throws IOException{
        Files.createDirectories(f.file().getParent());
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(f.file()),data,ignored->{});
    }
    private static void witness(Fixture f,Path out,String phase)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.file(),out.resolve(phase+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void cut(SavedWorldStart save,SavedWorldStart.StockEmptyRaidSave owner,Fixture f,
            Path out,String phase,long tick,int id,int turns)throws IOException{
        save.rescueTick(tick);owner.checkpoint();
        check(StockEmptyRaidsData.canonical(WorldTimeFiles.Image.capture(f.file())).equals(new StockEmptyRaidsData.Saved(id,turns)),
                "wrong actual raids saved state "+phase);
        check(Arrays.equals(journal(f,tick),Files.readAllBytes(f.file())),"actual dimension journal and target differ");
        witness(f,out,phase);
    }
    private static void fresh(Fixture f,Path out)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);
            check(Files.notExists(f.file()),"fresh raid data published during construction");
            step(owner,27,false);cut(save,owner,f,out,"fresh",0,1,0);
            step(owner,199,true);owner.checkpoint();check(batches(f).size()==1,"199 turns dirtied source");
            step(owner,18,true);cut(save,owner,f,out,"first",217,1,217);
            step(owner,100,true);owner.checkpoint();check(batches(f).size()==2,"partial 100 turns persisted");
        }
        try(var save=open(f)){
            var owner=owner(save,f);
            var before=Files.readAllBytes(f.file());int retained=batches(f).size();
            step(owner,182,true);owner.checkpoint();
            check(Arrays.equals(before,Files.readAllBytes(f.file()))&&batches(f).size()==retained,"cold retained a non-durable count");
            step(owner,1,true);cut(save,owner,f,out,"cold",400,1,400);
            check(save.checkpointDrainedRescue(),"healthy typed dimension bank did not retire");
        }
    }
    private static void existing(Fixture f,Path out,int id,int prior,int count,int expect)throws Exception{
        write(f,new StockEmptyRaidsData.Saved(id,prior).pack());witness(f,out,"before");
        try(var save=open(f)){
            var owner=owner(save,f);
            step(owner,50,false);owner.checkpoint();check(batches(f).isEmpty(),"paused level count changed");
            step(owner,count-1,true);owner.checkpoint();check(batches(f).isEmpty(),"existing dirty cadence premature");
            step(owner,3,true); // crossing then two extra turns must persist the current count
            cut(save,owner,f,out,"first",count+2,id,expect+2);
            check(save.checkpointDrainedRescue(),"existing canonical dimension bank did not retire");
        }
    }
    private static void refused(Fixture f,CompoundTag input)throws Exception{
        write(f,input);var before=Files.readAllBytes(f.file());
        try(var save=open(f)){check(maybe(save,f).isEmpty(),"unsupported raids source acquired owner");}
        check(Arrays.equals(before,Files.readAllBytes(f.file()))&&batches(f).isEmpty(),"unsupported raids source changed");
    }
    private static void interrupted(Fixture f,boolean replace)throws Exception{
        if(replace){
            Path[] foreign={null};var save=open(f);
            try{
                var owner=owner(save,f);
                owner.observeStage(stages->{
                    foreign[0]=stages.getFirst().temporary();
                    var substitute=Files.createTempFile(foreign[0].getParent(),"raid-foreign-", ".tmp");
                    Files.write(substitute,Files.readAllBytes(foreign[0]));Files.move(substitute,foreign[0],StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                });
                save.rescueTick(20);
                try{owner.checkpoint();throw new AssertionError("foreign raid stage accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.EMPTY_RAIDS,"wrong publication fence");}
                try{save.checkpointDrainedRescue();throw new AssertionError("foreign raid stage retired source");}catch(IOException expected){}
            }finally{try{save.close();throw new AssertionError("ambiguous raid checkpoint closed as healthy");}catch(IOException expected){}}
            check(Files.notExists(f.file())&&Arrays.equals(journal(f,20),Files.readAllBytes(foreign[0])),"foreign stage changed or raid target published");
        }else{
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                    StockEmptyRaidsSaveTest.class.getName(),f.world.toString(),f.logs.toString(),f.dim).inheritIO().start();
            check(p.waitFor(40,TimeUnit.SECONDS)&&p.exitValue()==90,"actual empty raid interruption missing");
            check(Files.notExists(f.file()),"raid target published before halt");
        }
        byte[] expected=journal(f,20);
        try(var cold=open(f)){
            owner(cold,f);
            check(Arrays.equals(expected,Files.readAllBytes(f.file())),"actual journal cold raid source differs");
        }
    }
    private static void child(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);
            owner.observeStage(stages->{
                var stage=stages.getFirst();
                check(stage.target().equals(f.file())&&Files.notExists(f.file())
                        &&Arrays.equals(journal(f,20),Files.readAllBytes(stage.temporary())),"halt not after exact intent");
                Runtime.getRuntime().halt(90);
            });
            step(owner,20,true);save.rescueTick(20);owner.checkpoint();
        }
    }
    private static void captureOnly(Fixture f)throws Exception{
        try(var save=open(f)){
            var owner=owner(save,f);step(owner,200,true);save.rescueTick(200);
            List<Path> before;try(var files=Files.list(f.file().getParent())){before=files.sorted().toList();}
            var first=owner.captureCheckpoint();var duplicate=owner.captureCheckpoint();
            check(first!=null&&first.tick()==200&&first.hasIntent(),"raid exact capture");
            try(var files=Files.list(f.file().getParent())){
                check(files.sorted().toList().equals(before)&&batches(f).isEmpty()&&!Files.exists(f.file()),"raid capture touched disk");
            }
            step(owner,200,true);owner.publishCheckpoint(first);
            check(Arrays.equals(first.exact(),journal(f,200))&&Arrays.equals(first.exact(),Files.readAllBytes(f.file()))&&
                    StockEmptyRaidsData.canonical(WorldTimeFiles.Image.capture(f.file())).ticks()==200,"raid older captured image drifted");
            try{owner.publishCheckpoint(duplicate);throw new AssertionError("raid duplicate accepted");}catch(IOException expected){}
            check(batches(f).size()==1,"stale raid cut journaled");
            save.rescueTick(400);var younger=owner.captureCheckpoint();check(younger!=null,"raid younger dirty epoch lost");
            step(owner,1,true);owner.publishCheckpoint(younger);
            check(Arrays.equals(younger.exact(),journal(f,400))&&StockEmptyRaidsData.canonical(WorldTimeFiles.Image.capture(f.file())).ticks()==400&&
                    owner.captureCheckpoint()==null,"raid non-dirty live turn dirtied accepted epoch");
        }
        try(var cold=open(f)){
            owner(cold,f);check(StockEmptyRaidsData.canonical(WorldTimeFiles.Image.capture(f.file())).ticks()==400,"raid captured latest not cold");
        }
        System.out.println("dimension raid capture: no stage/write/ack; younger dirty epoch retained, non-dirty running turn unchanged, cold latest");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==3){child(new Fixture(Path.of(args[0]),Path.of(args[1]),args[2]));return;}
        Path temp=Files.createTempDirectory("ordinary-empty-raids");
        try{
            Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            var probe=setup(temp.resolve("fresh"),OW);
            if(!Files.getFileStore(probe.world).supportsFileAttributeView("unix")){
                try(var save=open(probe)){check(maybe(save,probe).isEmpty(),"unsupported physical identity selected");}
                check(Files.notExists(probe.file()),"unsupported raid source manufactured");
                return;
            }
            captureOnly(setup(temp.resolve("capture-only"),NETHER));
            fresh(probe,out==null?null:out.resolve("overworld"));
            existing(setup(temp.resolve("end"),END),out==null?null:out.resolve("the_end"),7,199,1,200);
            existing(setup(temp.resolve("nether"),NETHER),out==null?null:out.resolve("the_nether"),22,Integer.MAX_VALUE-1,50,-2147483600);
            refused(setup(temp.resolve("active"),OW),new CompoundTag(Map.of("next_id",new IntTag(5),"tick",new IntTag(1),
                    "raids",new ListTag(10,List.of(new CompoundTag(Map.of("id",new IntTag(5))))))));
            refused(setup(temp.resolve("explicit-empty"),OW),new CompoundTag(Map.of("next_id",new IntTag(1),"tick",new IntTag(1),"raids",new ListTag(10,List.of()))));
            refused(setup(temp.resolve("unknown"),OW),new CompoundTag(Map.of("next_id",new IntTag(1),"tick",new IntTag(0),"fixture:unknown",new IntTag(1))));
            refused(setup(temp.resolve("malformed"),OW),new CompoundTag(Map.of("next_id",new IntTag(1),"tick",new LongTag(0))));
            var disabled=setup(temp.resolve("disabled"),OW);
            try(var save=open(disabled)){var owner=owner(save,disabled);step(owner,200,true);owner.disable();owner.checkpoint();}
            check(Files.notExists(disabled.file())&&batches(disabled).isEmpty(),"disabled owner retained a stale cut");
            interrupted(setup(temp.resolve("halt"),END),false);
            interrupted(setup(temp.resolve("substitution"),NETHER),true);
            System.out.println("ordinary empty raids: 3 dimensions, exact native first/periodic/cold envelopes; signed wrap, 4 source refusals, disabled owner, real halt and foreign stage identity, healthy retirement");
        }finally{try(var walk=Files.walk(temp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}

package calcite.world;

import calcite.runtime.StockLevelRandom;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** The actual ordinary saved-data owner, canonical peer-free native
 * countdown/delay/chance, durable source and real cold restart. */
public final class StockWanderingTraderSaveTest {
    private static final String KEY="data/minecraft/wandering_trader.dat",DIM="minecraft:overworld",LOG="journal-1.bin";
    private record Fixture(Path world,Path logs,Path file){}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Fixture prepare(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);return new Fixture(world,logs,world.resolve(KEY));
    }
    private static SavedWorldStart.StockWanderingTraderSave owner(SavedWorldStart save,Fixture f,long seed)throws IOException{
        save.enableTicketedBootstrap();
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        save.openStockChunkStorage(DIM,(CompoundTag)root.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.prepareOrdinaryWanderingTrader(seed).orElseThrow();
    }
    private static Optional<SavedWorldStart.StockWanderingTraderSave> maybe(SavedWorldStart save,Fixture f)throws IOException{
        save.enableTicketedBootstrap();
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        save.openStockChunkStorage(DIM,(CompoundTag)root.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.prepareOrdinaryWanderingTrader(22);
    }
    private static void step(SavedWorldStart.StockWanderingTraderSave owner,int count,boolean normal,boolean mobs,boolean traders)throws IOException{
        for(int i=0;i<count;i++)owner.tickEmpty(normal,mobs,traders);
    }
    private static void normal(SavedWorldStart.StockWanderingTraderSave owner,int count)throws IOException{step(owner,count,true,true,true);}
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        if(!Files.exists(f.logs.resolve(LOG)))return List.of();
        var source=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(source.problem()==null&&source.torn()==0,"incomplete ordinary trader source");
        return source.batches();
    }
    private static byte[] journal(Fixture f,long tick)throws IOException{
        var parsed=batches(f);check(!parsed.isEmpty(),"actual complete trader journal missing");
        var batch=parsed.getLast();check(batch.tick()==tick&&batch.records().size()==1,"wrong native trader frame");
        var row=batch.records().getFirst();check(row.key().equals(KEY)&&row.tick()==tick,"wrong typed trader source");
        return row.payload();
    }
    private static StockWanderingTraderData.Saved state(Fixture f)throws IOException{
        return StockWanderingTraderData.canonical(WorldTimeFiles.Image.capture(f.file));
    }
    private static void proof(Fixture f,Path out,String phase)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.file,out.resolve(phase+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void checkpoint(SavedWorldStart save,SavedWorldStart.StockWanderingTraderSave owner,Fixture f,Path out,String phase,
            long tick,int delay,int chance)throws IOException{
        save.rescueTick(tick);owner.checkpoint();
        check(state(f).equals(new StockWanderingTraderData.Saved(delay,chance)),"wrong actual saved delay/chance "+state(f));
        check(Arrays.equals(journal(f,tick),Files.readAllBytes(f.file)),"actual typed durable trader source differs");
        proof(f,out,phase);
    }
    private static void absence(Fixture f,Path out)throws Exception{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,5);
            step(owner,1200,false,true,true);step(owner,1200,true,false,true);step(owner,1200,true,true,false);
            normal(owner,1199);owner.checkpoint();
            check(!Files.exists(f.file)&&batches(f).isEmpty(),"gated or partial minute materialized data");
            normal(owner,1);checkpoint(save,owner,f,out,"first",1200,22800,25);
            normal(owner,1200*19);checkpoint(save,owner,f,out,"due",24000,24000,50);
            normal(owner,1200*20);checkpoint(save,owner,f,out,"again",48000,24000,75);
            normal(owner,600);owner.checkpoint();check(batches(f).size()==3,"partial minute dirtied source");
        }
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,22);var before=Files.readAllBytes(f.file);
            normal(owner,1199);owner.checkpoint();check(Arrays.equals(before,Files.readAllBytes(f.file)),"private restart clock reused");
            normal(owner,1);checkpoint(save,owner,f,out,"cold",49200,22800,75);
            check(save.checkpointDrainedRescue(),"healthy drained exact trader bank did not retire");
        }
    }
    private static void reset(Fixture f,Path out)throws Exception{
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(f.file),new StockWanderingTraderData.Saved(1200,25).pack(),ignored->{});
        proof(f,out,"before");
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,22);
            step(owner,1200,false,true,true);step(owner,1200,true,false,true);step(owner,1200,true,true,false);
            normal(owner,1199);owner.checkpoint();check(batches(f).isEmpty(),"partial minute changed existing trader source");
            normal(owner,1);checkpoint(save,owner,f,out,"first",1200,24000,25);
            normal(owner,600);owner.checkpoint();check(batches(f).size()==1,"private elapsed minute stored");
        }
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,22);normal(owner,1199);owner.checkpoint();normal(owner,1);
            checkpoint(save,owner,f,out,"cold",2400,22800,25);
        }
    }
    private static void refused(Fixture f,CompoundTag data)throws Exception{
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(f.file),data,ignored->{});
        var before=Files.readAllBytes(f.file);
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(maybe(save,f).isEmpty(),"unsupported trader state acquired owner");
        }
        check(Arrays.equals(before,Files.readAllBytes(f.file))&&batches(f).isEmpty(),"unsupported trader source changed");
    }
    private static void disabled(Fixture f)throws Exception{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,22);normal(owner,1200);owner.disable();normal(owner,1200);owner.checkpoint();
            check(!Files.exists(f.file)&&batches(f).isEmpty(),"retired peer-free source published stale data");
        }
    }
    private static void child(Path world,Path logs)throws Exception{
        var f=new Fixture(world,logs,world.resolve(KEY));
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var owner=owner(save,f,5);
            owner.observeStage(stages->{
                check(stages.size()==1&&stages.getFirst().target().equals(f.file)&&!Files.exists(f.file),"source published before journal");
                check(Arrays.equals(journal(f,1200),Files.readAllBytes(stages.getFirst().temporary())),"actual forced stage and native journal differ");
                Runtime.getRuntime().halt(90);
            });
            normal(owner,1200);save.rescueTick(1200);owner.checkpoint();
        }
    }
    private static void halted(Fixture f)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockWanderingTraderSaveTest.class.getName(),f.world.toString(),f.logs.toString()).inheritIO().start();
        check(p.waitFor(40,TimeUnit.SECONDS)&&p.exitValue()==90,"missing actual trader saved-data halt");
        var intended=journal(f,1200);check(!Files.exists(f.file),"trader file moved before halt");
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            owner(save,f,22);check(Arrays.equals(intended,Files.readAllBytes(f.file))&&state(f).delay()==22800,"cold actual trader replay");
        }
    }
    private static void substitutedStage(Fixture f)throws Exception{
        Path[] replacement={null};
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            var owner=owner(save,f,5);
            owner.observeStage(stages->{
                var staged=stages.getFirst();replacement[0]=staged.temporary();
                var substitute=Files.createTempFile(staged.temporary().getParent(),"trader-same-", ".tmp");
                Files.write(substitute,Files.readAllBytes(staged.temporary()));
                Files.move(substitute,staged.temporary(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            });
            normal(owner,1200);save.rescueTick(1200);
            try{owner.checkpoint();throw new AssertionError("foreign same-byte trader stage accepted");}
            catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.TRADER_DATA,"wrong trader identity fence");}
            try{save.checkpointDrainedRescue();throw new AssertionError("foreign trader stage retired source");}catch(IOException expected){}
        }finally{try{save.close();throw new AssertionError("failed trader owner closed healthy");}catch(IOException expected){}}
        byte[] intended=journal(f,1200);
        check(!Files.exists(f.file)&&Arrays.equals(intended,Files.readAllBytes(replacement[0])),"foreign private stage or old target altered");
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            owner(cold,f,22);check(Arrays.equals(intended,Files.readAllBytes(f.file)),"exact trader source after identity refusal");
        }
    }

    private static void captureOnly(Fixture f)throws Exception{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var owner=owner(save,f,22);normal(owner,1200);save.rescueTick(1200);
            List<Path> before;try(var files=Files.list(f.file.getParent())){before=files.sorted().toList();}
            var first=owner.captureCheckpoint();var duplicate=owner.captureCheckpoint();
            check(first!=null&&first.tick()==1200&&first.hasIntent()&&first.target().equals(f.file),"trader exact captured cut");
            byte[] exact=first.exact();var external=first.exact();external[0]^=1;
            try(var files=Files.list(f.file.getParent())){
                check(files.sorted().toList().equals(before)&&batches(f).isEmpty()&&!Files.exists(f.file),"trader capture touched disk");
            }
            normal(owner,1200);owner.publishCheckpoint(first);
            check(Arrays.equals(exact,Files.readAllBytes(f.file))&&Arrays.equals(exact,journal(f,1200))&&state(f).delay()==22800,"trader older captured image drifted");
            try{owner.publishCheckpoint(duplicate);throw new AssertionError("trader duplicate capture accepted");}catch(IOException expected){}
            check(batches(f).size()==1,"stale trader cut journaled");
            save.rescueTick(2400);var younger=owner.captureCheckpoint();check(younger!=null,"trader younger dirty epoch lost");
            owner.publishCheckpoint(younger);
            check(Arrays.equals(younger.exact(),Files.readAllBytes(f.file))&&state(f).delay()==21600&&owner.captureCheckpoint()==null,"trader younger cut not retired");
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            owner(cold,f,22);check(state(f).delay()==21600,"trader captured latest not cold");
        }
        System.out.println("trader capture: no stage/write/ack; exact older and younger receipts, duplicate refused, cold latest");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==2){child(Path.of(args[0]),Path.of(args[1]));return;}
        Path root=Files.createTempDirectory("stock-wandering-trader-save");
        try{
            var identityProbe=prepare(root.resolve("identity"));
            if(WorldTimeFiles.OrdinaryTraderSource.capture(identityProbe.world)==null){
                try(var save=SavedWorldStart.openWithRescueJournal(identityProbe.world,identityProbe.logs,"world",16L<<20)){
                    check(maybe(save,identityProbe).isEmpty(),"unsupported physical trader identity selected");
                }
                check(!Files.exists(identityProbe.file),"unsupported physical trader identity created data");
                System.out.println("physical identity unavailable: existing no-trader-source behavior preserved");
                return;
            }
            Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            if(out!=null)Files.writeString(out.resolve("seed.txt"),Long.toString(StockLevelRandom.dimensionSeed(47,"minecraft:wandering_trader")));
            captureOnly(prepare(root.resolve("capture-only")));
            absence(prepare(root.resolve("absence")),out==null?null:out.resolve("absence"));
            reset(prepare(root.resolve("reset")),out==null?null:out.resolve("reset"));
            refused(prepare(root.resolve("explicit-default")),new CompoundTag(Map.of("spawn_delay",new IntTag(24000))));
            refused(prepare(root.resolve("unknown")),new CompoundTag(Map.of("fixture:extra",new IntTag(3))));
            refused(prepare(root.resolve("bad")),new CompoundTag(Map.of("spawn_delay",new StringTag("1200"))));
            disabled(prepare(root.resolve("disabled")));halted(prepare(root.resolve("halted")));
            substitutedStage(prepare(root.resolve("substitute")));
            System.out.println("ordinary empty Overworld trader: six exact typed native saves, gated minute/independent RNG, fresh cold counter, dirty unsupported scope retired; actual journal-before-move halt, substituted stage refusal and cold restore");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

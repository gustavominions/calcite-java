package calcite.world;

import calcite.runtime.StockBorderCommands;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.StockTimedTicketFixture;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TicketedStockWorld;
import calcite.runtime.TicketedStockSimulation;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Actual retained-level isolated ordinary realm geometry cut, never a settings/authority change. */
public final class RescueTimedStockBorderMetadataRecoveryTest {
    private static final String LEVEL="level.dat",BACKUP="level.dat_old",CLOCK="data/minecraft/world_clocks.dat",
            WEATHER="data/minecraft/weather.dat",RULES="data/minecraft/game_rules.dat",WGS="data/minecraft/world_gen_settings.dat",LOG="journal-1.bin";
    private static final List<String> DIMS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final FileTime MARK=FileTime.fromMillis(99_000),BACKUP_TIME=FileTime.fromMillis(97_000),CLEAN_TIME=FileTime.fromMillis(95_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private record Fixture(Path world,Path logs,Path log,Path mark,String dim,String key,byte[] journal,
                           byte[] level,byte[] backup,byte[] prior,byte[] first,byte[] last,
                           Map<String,byte[]> untouched,List<String> older){}
    static String key(String dim){return "dimensions/"+dim.replace(':','/')+"/data/minecraft/world_border.dat";}
    private static final List<String> CONTROLS=List.of("level-earlier","level-equal","level-prior","level-missing","backup-missing","backup-unknown",
            "type-center","type-warning","type-lerp","nan","size-low","size-high","center-high","warning-negative","time-negative","target-static","target-moving",
            "settings","extra","missing-field","damage","safe-zone","empty","missing","journal-level-only","journal-border-only","journal-reversed",
            "journal-other-dim","journal-legacy-path","journal-custom-path","journal-mixed","journal-level-change","journal-damage",
            "all","pin","dim-pin","orphan","dim-type","unknown-current","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image",
            "witness","backup-resume","dim-pin-resume","backup-during-cut","level-during-cut","border-during-cut","dim-pin-during-cut","dim-pin-final-cut","border-final-cut");
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-border-metadata");
        try{
            int serial=0;
            for(String dim:DIMS)for(long time:List.of(98_000L,99_000L,100_000L))
                direct(fixture(root.resolve("case-"+(serial++)),dim,time,false));
            direct(fixture(root.resolve("single-header"),DIMS.getLast(),98_000,true));
            resumed(fixture(root.resolve("resume-current"),DIMS.get(1),98_000,false),false,false);
            resumed(fixture(root.resolve("resume-resurfaced"),DIMS.getFirst(),98_000,false),false,true);
            resumed(fixture(root.resolve("resume-partial"),DIMS.getLast(),98_000,false),true,false);
            var source=fixture(root.resolve("source"),DIMS.get(1),98_000,false);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStockBorderMetadataRecoveryTest: all three ordinary dimensions, actual grouped stock commands + moving/final geometry, nine earlier/equal/later pairs, one header prior, three resumed cuts, "+CONTROLS.size()+" exact integrity controls");
    }
    private static CompoundTag data(byte[] bytes)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static void rewriteDimension(Path world,String chosen,String replacement,boolean wrongType)throws IOException{
        var wgs=world.resolve(WGS);
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(wgs));
        var envelope=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());
        var settings=new LinkedHashMap<>(((CompoundTag)envelope.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)settings.get("dimensions")).children());
        var stem=(CompoundTag)dims.remove(chosen);
        if(replacement!=null){
            if(wrongType){
                var fields=new LinkedHashMap<>(stem.children());
                fields.put("type",new StringTag("minecraft:overworld"));stem=new CompoundTag(fields);
            }
            dims.put(replacement,stem);
        }
        settings.put("dimensions",new CompoundTag(dims));envelope.put("data",new CompoundTag(settings));
        Files.write(wgs,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(envelope)))));
    }
    private static Map<String,byte[]> untouched(Path world,String chosen)throws IOException{
        var out=new LinkedHashMap<String,byte[]>();
        for(String name:List.of(CLOCK,WEATHER,RULES,WGS,"data/minecraft/world_border.dat",
                "dimensions/minecraft/overworld/region/r.0.0.mca","dimensions/minecraft/the_nether/region/r.0.0.mca",
                "dimensions/minecraft/the_end/region/r.0.0.mca"))
            out.put(name,Files.readAllBytes(world.resolve(name)));
        for(String dim:DIMS)if(!dim.equals(chosen))out.put(key(dim),Files.readAllBytes(world.resolve(key(dim))));
        return out;
    }
    private static void warm(Path world)throws Exception{
        SavedWorldStartTest.setUp(world);
        rewriteDimension(world,"fixture:deep",DIMS.get(1),false);
        Files.move(world.resolve("dimensions/fixture/deep"),world.resolve("dimensions/minecraft/the_nether"));
        StockTimedTicketFixture.seedEnd(world);
        for(String dim:DIMS)Files.createDirectories(world.resolve(key(dim)).getParent());
        StockWeatherPersistence.capture(world.resolve(WEATHER),Map.of()).checkpoint(
                new SavedWorldWeather.Banks(new Weather(2,3,4,false,false,true),Map.of()),()->{});
        // Materialize all exact ordinary borders, clocks and game rules
        // under their real owner before the marked journal.
        try(var owner=SavedWorldStart.open(world)){
            var save=owner.prepareStockClockSave();var start=save.start();save.bindRules(owner.stockGameRules());
            save.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),25000,null,null,owner.borderSettings());
        }
        for(String name:List.of(CLOCK,WEATHER,RULES))Files.setLastModifiedTime(world.resolve(name),CLEAN_TIME);
        for(var dim:DIMS)Files.setLastModifiedTime(world.resolve(key(dim)),CLEAN_TIME);
    }
    private static TicketedStockWorld.MultiDimension live(Path world,SavedWorldStart owner)throws IOException{
        var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve(WGS))).tag();
        var settings=(CompoundTag)doc.children().get("data");
        var specs=DIMS.stream().map(d->new TicketedStockWorld.Spec(d,settings,SavedChunkTicks.stockOwner(),
                pos->{throw new AssertionError("border command requested chunks");},held->new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError();}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t){throw new AssertionError();}
                },2,2,d.equals(DIMS.getFirst()),1,1,()->false,t->{})).toList();
        return new TicketedStockWorld.MultiDimension(owner,specs);
    }
    private static PreparedCohortService.CommandAccess access(TicketedStockWorld.MultiDimension live,String dim){
        return new PreparedCohortService.CommandAccess(){
            public boolean give(List<UUID> peers,calcite.wire.ScalarItemStacks.Stack stack,int count){throw new AssertionError("unexpected item grant");}
            @Override public void publishBorderChanges()throws IOException{
                var packets=live.drainBorderUpdates();
                check(packets.keySet().equals(Set.of(dim))&&packets.get(dim).size()==1,"unrelated or missing geometry packet");
            }
        };
    }
    private static void cmd(TicketedStockWorld.MultiDimension live,PreparedCohortService.Player player,String command)throws IOException{
        check(StockBorderCommands.execute(command,2,false,player,live,access(live,player.dimension())).isPresent(),"actual border command refused");
    }
    private static Fixture fixture(Path parent,String dim,long modified,boolean single)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        warm(world);String key=key(dim);
        var untouched=untouched(world,dim);byte[] prior=Files.readAllBytes(world.resolve(LEVEL)),first=Files.readAllBytes(world.resolve(key)),last,level,backup;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var live=live(world,owner)){
            var save=owner.prepareStockClockSave();var start=save.start();var clean=start.clocks();
            save.bindRules(owner.stockGameRules());live.bindRules(owner.stockGameRules());
            var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
            var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false),
                    new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
            var player=new PreparedCohortService.Player(new UUID(3,4),"fixture",71,dim,motion,0,20,5,0,20);
            var border=live.border(dim);var original=border.settings();
            check(clean.overrides().isEmpty()&&!clean.global().dirty()&&!owner.stockGameRules().needsInitialSave(),"clean stock metadata missing");
            check(StockBorderCommands.execute("worldborder set 100",1,true,player,live,access(live,dim)).isEmpty()
                    &&border.settings().equals(original),"non-op geometry mutation admitted");
            cmd(live,player,"worldborder center 21.25 -36.5");
            cmd(live,player,"worldborder set 2000");
            cmd(live,player,"worldborder warning distance 14");
            cmd(live,player,"worldborder warning time 8s");
            var a=new PreparedWorldBorder.Settings(21.25,-36.5,original.damagePerBlock(),original.safeZone(),14,160,2000,0,2000);
            check(border.settings().equals(a),"physical source first stationary geometry differs: "+border.settings());
            if(!single){
                owner.rescueTick(11);save.checkpoint(start.metadata().time()+1,clean,30001,null,null,owner.borderSettings());
                first=Files.readAllBytes(world.resolve(key));check(data(first).equals(PreparedWorldBorder.pack(a)),"first physical board differs");
                cmd(live,player,"worldborder center -60.0 71.25");
                cmd(live,player,"worldborder set 1000 1s");
                border.tick();border.tick();border.tick(); // native progress 17/20, 1850 current size.
                cmd(live,player,"worldborder warning distance 4");
                var b=new PreparedWorldBorder.Settings(-60,71.25,original.damagePerBlock(),original.safeZone(),4,160,1850,17,1000);
                check(border.settings().equals(b),"physical source moving geometry differs: "+border.settings());
            }
            owner.rescueTick(21);save.checkpoint(start.metadata().time()+(single?1:2),clean,30002,null,null,owner.borderSettings());
            last=Files.readAllBytes(world.resolve(key));level=Files.readAllBytes(world.resolve(LEVEL));backup=Files.readAllBytes(world.resolve(BACKUP));
            check(data(last).equals(border.pack()),"actual latest physical border differs");
            check(!clean.global().dirty(),"border dirtied clock");
            for(var row:untouched.entrySet()){
                check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"isolated border changed "+row.getKey());
                if(cleanTimed(row.getKey()))check(Files.getLastModifiedTime(world.resolve(row.getKey())).equals(CLEAN_TIME),"clean file mtime changed");
            }
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==(single?1:2),"actual complete isolated border journal differs: "+parsed.batches());
        for(int i=0;i<parsed.batches().size();i++){
            var rows=parsed.batches().get(i).records();boolean finalRow=i==parsed.batches().size()-1;
            check(rows.size()==2&&rows.get(0).key().equals(LEVEL)&&rows.get(1).key().equals(key),"not an actual level-first isolated border checkpoint: "+rows);
            check(Arrays.equals(rows.get(0).payload(),finalRow?level:backup)&&Arrays.equals(rows.get(1).payload(),finalRow?last:first),"journal not exact physical pair");
        }
        check(parsed.header().levelHash().equals(SavedWorldWritePlan.digest(prior))&&(!single||Arrays.equals(backup,prior)),"prior level identity absent");
        Files.write(world.resolve(key),first);Files.setLastModifiedTime(world.resolve(key),FileTime.fromMillis(modified));
        Files.setLastModifiedTime(world.resolve(LEVEL),FileTime.fromMillis(100_000));
        Files.setLastModifiedTime(world.resolve(BACKUP),BACKUP_TIME);
        var mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,dim,key,journal,level,backup,prior,first,last,untouched,
                modified>MARK.toMillis()?List.of(LEVEL,key):List.of(LEVEL));
    }
    private static boolean cleanTimed(String key){return key.equals(CLOCK)||key.equals(WEATHER)||key.equals(RULES)||DIMS.stream().anyMatch(d->key.equals(key(d)));}
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==(f.older.contains(f.key)?0:1)&&p.records()==0&&p.older().equals(f.older),"retained level/border choice differs");
        check(p.timedFiles().equals(Map.of(LEVEL,SavedWorldWritePlan.digest(f.level),BACKUP,SavedWorldWritePlan.digest(f.backup),
                f.key,SavedWorldWritePlan.digest(f.first))),"border-level exact witness differs");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        byte[] expected=f.older.contains(f.key)?f.first:f.last;
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve(LEVEL))),"border cut rewrote level body");
        check(Arrays.equals(f.backup,Files.readAllBytes(world.resolve(BACKUP)))&&
                (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(BACKUP)).equals(BACKUP_TIME)),"border cut rewrote prior backup");
        check(Arrays.equals(expected,Files.readAllBytes(world.resolve(f.key))),"cold border body differs");
        var border=owner.liveBorder(f.dim);
        check(border.pack().equals(data(expected))&&border.drainUpdates().isEmpty(),"cold actual border state differs");
        // Reading moving geometry was not a new turn or authority change.
        var saved=border.settings();check(saved.pvp()==null&&saved.spawning()==null&&saved.difficulty()==null,"geometry recovery gained override");
        if(!f.older.contains(f.key)&&saved.lerpTime()>0){
            check(saved.lerpTime()==17&&saved.size()==1850&&saved.target()==1000,"moving state not exact after cold reopen");
        }
        check(!owner.stockClockStart().clocks().global().dirty()&&!owner.stockWeatherStart().shared().dirty()&&!owner.stockGameRules().needsInitialSave(),"border recovery dirtied unrelated owners");
        for(var row:f.untouched.entrySet()){
            check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"unrelated physical metadata/region changed");
            if(world.equals(f.world)&&cleanTimed(row.getKey()))check(Files.getLastModifiedTime(world.resolve(row.getKey())).equals(CLEAN_TIME),"unrelated mtime changed");
        }
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"journal changed");
        var witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("clock-metadata-sha256=")&&witness.contains("world-borders-sha256="),"border and retained metadata witness missing");
        for(var row:Map.of(LEVEL,f.level,BACKUP,f.backup).entrySet())
            check(witness.contains("clock="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"level witness row differs");
        check(witness.contains("border="+SavedWorldWritePlan.digest(f.first)+" "+f.key+"\n"),"border raw witness differs");
        for(var row:Map.of(LEVEL,f.level,f.key,f.first).entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"exact original before-image differs");
        check(Files.notExists(archive.resolve("replaced").resolve(BACKUP)),"backup is not a target");
        return archive;
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);var copy=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==(f.older.contains(f.key)?0:1),"private border count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.first,Files.readAllBytes(f.world.resolve(f.key)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private recovery changed source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"border attempt absent");return attempt;
        }
    }
    private static void keep(Fixture f,Path attempt,Path target)throws IOException{
        try{
            var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);
            method.invoke(null,f.world,attempt.resolve("replaced"),target);
        }catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.equals(f.world.resolve(LEVEL)))throw new IOException("fixture interrupted after actual border publication");
                    keep(f,attempt,target);
                },selection);
                check(!interrupt&&report.older().equals(f.older),"completed selection differs");
            }catch(IOException e){if(!interrupt||!e.getMessage().contains("fixture interrupted"))throw e;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Fixture f,boolean interrupt,boolean resurfaced)throws Exception{
        var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,interrupt);
        check(Arrays.equals(f.last,Files.readAllBytes(f.world.resolve(f.key))),"actual border missing after publication");
        if(resurfaced){Files.write(f.world.resolve(f.key),f.first);Files.setLastModifiedTime(f.world.resolve(f.key),FileTime.fromMillis(200_000));}
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed witness changed");
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.dim,f.key,f.journal,
                f.level,f.backup,f.prior,f.first,f.last,f.untouched,f.older);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){
            for(var p:walk.sorted().toList()){
                Path at=to.resolve(from.relativize(p));
                if(Files.isDirectory(p))Files.createDirectories(at);
                else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }
    private static byte[] changed(Fixture f,String kind)throws IOException{
        var fields=new LinkedHashMap<>(data(f.first).children());
        switch(kind){
            case "type-center" -> fields.put("center_x",new FloatTag(1));
            case "type-warning" -> fields.put("warning_time",new LongTag(1));
            case "type-lerp" -> fields.put("lerp_time",new IntTag(0));
            case "nan" -> fields.put("center_z",new DoubleTag(Double.NaN));
            case "size-low" -> fields.put("size",new DoubleTag(.5));
            case "size-high" -> fields.put("size",new DoubleTag(PreparedWorldBorder.MAX_SIZE+1));
            case "center-high" -> fields.put("center_x",new DoubleTag(PreparedWorldBorder.MAX_CENTER+1));
            case "warning-negative" -> fields.put("warning_blocks",new IntTag(-1));
            case "time-negative" -> fields.put("lerp_time",new LongTag(-1));
            case "target-static" -> fields.put("lerp_target",new DoubleTag(1234));
            case "target-moving" -> fields.put("lerp_time",new LongTag(3));
            case "settings" -> fields.put("calcite:world_settings",new CompoundTag(Map.of("pvp",new ByteTag((byte)0))));
            case "extra" -> fields.put("unknown",new IntTag(1));
            case "missing-field" -> fields.remove("safe_zone");
            case "damage","journal-damage","border-during-cut","border-final-cut" -> fields.put("damage_per_block",new DoubleTag(3));
            case "safe-zone" -> fields.put("safe_zone",new DoubleTag(14));
            case "unknown-current","unknown-retained","unknown-after-apply" -> fields.put("warning_blocks",new IntTag(101));
            default -> throw new AssertionError(kind);
        }
        return packed(new CompoundTag(fields));
    }
    private static byte[] changedLevel(byte[] original)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(original),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
        fields.put("LevelName",new StringTag("Foreign immutable world"));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var frame:parsed.batches()){
                var rows=new ArrayList<>(frame.records());
                switch(kind){
                    case "journal-level-only" -> rows.removeIf(row->row.key().equals(f.key));
                    case "journal-border-only" -> rows.removeIf(row->row.key().equals(LEVEL));
                    case "journal-reversed" -> Collections.swap(rows,0,1);
                    case "journal-other-dim" -> {if(frame.sequence()==2)rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),key(DIMS.getFirst()),f.last));}
                    case "journal-legacy-path" -> rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),"data/minecraft/world_border.dat",f.last));
                    case "journal-custom-path" -> rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),"dimensions/fixture/deep/data/minecraft/world_border.dat",f.last));
                    case "journal-mixed" -> rows.add(new RescueJournalFrames.Record(1,frame.tick(),CLOCK,f.untouched.get(CLOCK)));
                    case "journal-damage" -> {if(frame.sequence()==2)rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),f.key,changed(f,kind)));}
                    case "journal-level-change" -> {if(frame.sequence()==2){
                        byte[] altered=changedLevel(f.level);
                        rows.set(0,new RescueJournalFrames.Record(1,frame.tick(),LEVEL,altered));Files.write(f.world.resolve(LEVEL),altered);
                        Files.setLastModifiedTime(f.world.resolve(LEVEL),FileTime.fromMillis(100_000));
                    }}
                    default -> throw new AssertionError(kind);
                }
                out.append(frame.tick(),rows);
            }
        }
    }
    private static void pin(Fixture f,boolean dim)throws IOException{
        Path folder=dim?f.world.resolve("dimensions/"+f.dim.replace(':','/')+"/storage"):f.world.resolve("storage");
        Files.writeString(Files.createDirectories(folder).resolve("pin.txt"),PIN);
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null,level=f.world.resolve(LEVEL),backup=f.world.resolve(BACKUP),border=f.world.resolve(f.key);
        switch(kind){
            case "level-earlier" -> Files.setLastModifiedTime(level,FileTime.fromMillis(98_000));
            case "level-equal" -> Files.setLastModifiedTime(level,MARK);
            case "level-prior" -> {Files.write(level,f.backup);Files.setLastModifiedTime(level,FileTime.fromMillis(100_000));}
            case "level-missing" -> Files.delete(level);
            case "backup-missing" -> Files.delete(backup);
            case "backup-unknown" -> Files.write(backup,changedLevel(f.backup));
            case "type-center","type-warning","type-lerp","nan","size-low","size-high","center-high","warning-negative","time-negative","target-static","target-moving",
                    "settings","extra","missing-field","damage","safe-zone" -> Files.write(border,changed(f,kind));
            case "empty" -> Files.write(border,new byte[0]);
            case "missing" -> Files.delete(border);
            case "journal-level-only","journal-border-only","journal-reversed","journal-other-dim","journal-legacy-path","journal-custom-path","journal-mixed","journal-level-change","journal-damage" -> rewrite(f,kind);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pin" -> pin(f,false);
            case "dim-pin" -> pin(f,true);
            case "orphan" -> rewriteDimension(f.world,f.dim,null,false);
            case "dim-type" -> rewriteDimension(f.world,f.dim,f.dim,true);
            case "unknown-current","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness","backup-resume","dim-pin-resume" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown-current")||kind.equals("unknown-retained")){
                    Files.write(border,changed(f,kind));
                    if(kind.equals("unknown-retained"))Files.setLastModifiedTime(border,FileTime.fromMillis(100_000));
                }else if(kind.equals("backup-resume"))Files.write(backup,f.prior);
                else if(kind.equals("dim-pin-resume"))pin(f,true);
                else if(kind.equals("witness")){
                    var path=attempt.resolve("timed-past.bin");
                    Files.writeString(path,Files.readString(path).replace(SavedWorldWritePlan.digest(f.first),SavedWorldWritePlan.digest(f.last)));
                }else{
                    apply(f,p,attempt,false);
                    var kept=attempt.resolve("replaced").resolve(f.key);
                    if(kind.equals("lost-before-image"))Files.move(kept,f.world.resolveSibling("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.last);
                    else Files.write(border,changed(f,kind));
                }
                split(f,attempt);
            }
            case "backup-during-cut","level-during-cut","border-during-cut","dim-pin-during-cut","dim-pin-final-cut","border-final-cut" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;
                try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
                    var selected=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
                    reject(()->StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                        keep(f,active,target);
                        if(kind.equals("dim-pin-final-cut")||kind.equals("border-final-cut")){
                            if(target.equals(level)){
                                if(kind.equals("dim-pin-final-cut"))pin(f,true);else Files.write(border,changed(f,kind));
                            }
                            return;
                        }
                        if(!target.equals(border))throw new AssertionError("unexpected differing level/backup publication");
                        switch(kind){
                            case "backup-during-cut" -> Files.write(backup,f.prior);
                            case "level-during-cut" -> Files.write(level,f.backup);
                            case "border-during-cut" -> Files.write(border,changed(f,kind));
                            case "dim-pin-during-cut" -> pin(f,true);
                            default -> throw new AssertionError();
                        }
                    },selected));
                }
                byte[] expected=(kind.equals("border-during-cut")||kind.equals("border-final-cut"))?changed(f,kind):kind.equals("dim-pin-final-cut")?f.last:f.first;
                check(Arrays.equals(expected,Files.readAllBytes(border)),"border overwritten after concurrent protected state changed");
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var current=new LinkedHashMap<String,byte[]>();
        for(String path:List.of(LEVEL,BACKUP,f.key,WGS))if(Files.exists(f.world.resolve(path)))current.put(path,Files.readAllBytes(f.world.resolve(path)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",120));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal made private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(String path:List.of(LEVEL,BACKUP,f.key,WGS)){
            var file=f.world.resolve(path);check(current.containsKey(path)==Files.exists(file),"refusal changed presence");
            if(current.containsKey(path))check(Arrays.equals(current.get(path),Files.readAllBytes(file)),"refusal changed physical bytes "+path);
        }
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refusal changed journal");
        for(var row:f.untouched.entrySet())if(!row.getKey().equals(WGS))
            check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"refusal changed unrelated physical files");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed border cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}

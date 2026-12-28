package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual native list and clock stage under the private managed FORCED owner. */
public final class ManagedPrivateRosterClockTest {
    private static final String NAME="local:roster",TYPE="minecraft:the_end",GEN="minecraft:end";
    private static final ChunkPos CENTER=new ChunkPos(100,100);
    private static final CompoundTag DESCRIPTOR=new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));
    private static final ListTag ZERO=new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0)));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Map<String,Tag> shared(String type,int id,double x,double z){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",new IntArrayTag(new int[]{1,2,3,id}));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(200),new DoubleTag(z))));
        f.put("Motion",ZERO);f.put("NoGravity",new ByteTag((byte)1));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        return f;
    }
    private static List<CompoundTag> roster(){
        var rows=new ArrayList<CompoundTag>();
        var item=shared("item",1,1602.5,1602.5);
        item.put("Age",new ShortTag((short)100));item.put("PickupDelay",new ShortTag((short)80));item.put("Health",new ShortTag((short)5));
        item.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(3))));rows.add(new CompoundTag(item));
        var orb=shared("experience_orb",2,1606.5,1602.5);
        orb.put("Age",new ShortTag((short)200));orb.put("Health",new ShortTag((short)5));orb.put("Value",new ShortTag((short)3));orb.put("Count",new IntTag(1));rows.add(new CompoundTag(orb));
        int i=3;for(String kind:List.of("cow","pig","sheep")){
            var mob=shared(kind,i,1602.5+4*(i-3),1608.5);
            mob.put("NoAI",new ByteTag((byte)1));mob.put("PersistenceRequired",new ByteTag((byte)1));
            mob.put("Health",new FloatTag(kind.equals("sheep")?8:10));mob.put("Age",new IntTag(-200-i));
            rows.add(new CompoundTag(mob));i++;
        }
        return List.copyOf(rows);
    }
    private static Path folder(Path root){return root.resolve("dimensions/local/roster");}
    private static ItemEntityAnvil store(Path root){return new ItemEntityAnvil(folder(root).resolve("entities"));}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static SavedWorldClocks initialClock(){
        return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(
                "minecraft:overworld",new CompoundTag(Map.of("total_ticks",new LongTag(500),"rate",new FloatTag(.5f))),
                "minecraft:the_end",new CompoundTag(Map.of("total_ticks",new LongTag(700),"partial_tick",new FloatTag(.25f),"rate",new FloatTag(1.5f)))))));
    }
    private static void clockFixture(Path root)throws Exception{
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",initialClock().pack(),"pvp",new ByteTag((byte)0),"spawning",new ByteTag((byte)0))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static void exactRows(Path root,int ticks)throws IOException{
        var rows=store(root).read(CENTER).entities();check(rows.size()==5,"resident roster changed");
        var expected=roster();
        for(int i=0;i<5;i++){
            var f=rows.get(i).children();int slot=i;
            var prior=expected.stream().filter(e->e.children().get("UUID").equals(f.get("UUID"))).findFirst().orElseThrow();
            check(prior.children().get("Pos").equals(f.get("Pos")),"resident position changed");
            check(prior.children().get("id").equals(f.get("id")),"resident type changed");
            var type=((StringTag)f.get("id")).value();
            if(type.equals("minecraft:item")){
                check(new ShortTag((short)(100+ticks)).equals(f.get("Age"))&&new ShortTag((short)(80-ticks)).equals(f.get("PickupDelay")),"item age/pickup");
                check(prior.children().get("Item").equals(f.get("Item")),"item stack changed");
            }else if(type.equals("minecraft:experience_orb"))check(new ShortTag((short)(200+ticks)).equals(f.get("Age")),"orb age");
            else{
                int initial=((IntTag)prior.children().get("Age")).value();
                check(new IntTag(initial+ticks).equals(f.get("Age")),"animal age "+type+" "+f.get("Age"));
                check(prior.children().get("Health").equals(f.get("Health")),"animal health changed");
            }
        }
        var local=ManagedResidentBank.local(Files.readAllBytes(clock(root)));
        var expectedClock=initialClock();for(int i=0;i<ticks;i++)expectedClock=expectedClock.tick(true,true);
        check(expectedClock.clocks().equals(local.clocks().clocks()),"wrong native local clock progression");
        var flags=((CompoundTag)local.data().children().get("calcite:world_settings")).children();
        check(new ByteTag((byte)0).equals(flags.get("pvp"))&&new ByteTag((byte)0).equals(flags.get("spawning")),"local settings changed");
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generator=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generator,SavedChunkTicks.stockOwner(),
                unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"entity listing wait exceeded");world.tick();Thread.sleep(2);}
    }
    private static byte[] encoded(List<CompoundTag> rows)throws IOException{
        return calcite.wire.NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(CENTER,rows)));
    }
    private static CompoundTag reverse(CompoundTag tag){
        var out=new LinkedHashMap<String,Tag>();
        var names=new ArrayList<>(tag.children().keySet());Collections.reverse(names);
        for(String name:names){
            Tag child=tag.children().get(name);
            out.put(name,child instanceof CompoundTag nested?reverse(nested):child);
        }
        return new CompoundTag(out);
    }
    private static void identityOnly()throws Exception{
        var rows=roster();
        var original=ManagedResidentBank.roster(encoded(rows),CENTER);
        var reordered=new ArrayList<>(rows.stream().map(ManagedPrivateRosterClockTest::reverse).toList());
        Collections.reverse(reordered);
        var same=ManagedResidentBank.roster(encoded(reordered),CENTER);
        check(original.identity().equals(same.identity()),"private roster identity depends on map or row iteration order");
        ManagedResidentBank.forward(original,same);
        var item=ManagedResidentBank.roster(encoded(List.of(rows.getFirst())),CENTER);
        check(!item.legacyItemIdentities().isEmpty(),"previous single-item receipt identity missing");
        var data=new CompoundTag(Map.of("clocks",initialClock().pack(),"pvp",new ByteTag((byte)0)));
        check(ManagedResidentBank.digest(data).equals(ManagedResidentBank.digest(reverse(data))),"clock identity depends on compound order");
    }
    public static void main(String[] args)throws Exception{
        identityOnly();
        if(args.length==1&&args[0].equals("--identity-only")){System.out.println("private resident canonical roster and clock identity, v19 legacy receipt");return;}
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-roster-clock"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESCRIPTOR,assets);}
            check(store(root).initializeIfAbsent(CENTER,roster(),1,()->{}),"fixture physical roster");
            clockFixture(root);exactRows(root,0);
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),NAME,TYPE,GEN,"5",assets.toString(),"100","100",journal.toString(),"5"})==0,"actual 5 resident turns");
            exactRows(root,5);
            // Hold exact combined journal checkpoint; both physical files
            // continue to represent the prior 5 actual turns until recovery.
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal,true);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                await(world,handle);
                for(int i=0;i<3;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled roster+clock journal cut");});
            }catch(IOException expected){check(expected.toString().contains("controlled roster+clock")||expected.toString().contains("retained"),expected.toString());}
            exactRows(root,5);
            var pending=OfflineWorldRecovery.journals(journal);
            int batches=0;
            for(var image:pending.values())for(var batch:RescueJournalFrames.read(image).batches()){
                check(batch.records().size()==2,"private checkpoint must be one entity+clock native batch");
                check(batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.100.100.chunk"))&&
                        batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"invalid compound record scope");
                batches++;
            }
            check(batches==1,"actual compound journal cut absent");
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal,true);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                exactRows(root,8);await(world,handle);handle.residentTick();
            }
            exactRows(root,9);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root world metadata changed");}
            // Reintroduce the now-older batch in this disposable journal only;
            // neither physical file may regress.
            for(var old:OfflineWorldRecovery.journals(journal).keySet())Files.delete(journal.resolve(old));
            for(var image:pending.entrySet())Files.write(journal.resolve(image.getKey()),image.getValue());
            try(var save=SavedWorldStart.open(root)){
                try(var ignored=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal,true)){
                    throw new AssertionError("older roster+clock batch admitted");
                }catch(IOException expected){check(expected.getMessage().contains("stale")||expected.getMessage().contains("private"),expected.toString());}
            }
            exactRows(root,9);
            System.out.println("managed private roster: 5 native known residents, 9 actual turns, native fractional independent End/Overworld clocks, one atomic entity+clock journal cut, cold recovery and stale batch refusal");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

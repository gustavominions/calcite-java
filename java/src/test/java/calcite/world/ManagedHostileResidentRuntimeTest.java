package calcite.world;

import calcite.runtime.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual local difficulty and existing stock hostile body owners in a
 * private managed world with no clients, players, spawn or guest authority. */
public final class ManagedHostileResidentRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(100,100);
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag("minecraft:the_end"),"generator",new StringTag("minecraft:end")));
    private static final String ACTIVE="local:active",PEACEFUL="local:peaceful";
    private static final IntArrayTag SLIME=new IntArrayTag(new int[]{1,2,3,10}),ZOMBIE=new IntArrayTag(new int[]{1,2,3,11}),BLAZE=new IntArrayTag(new int[]{1,2,3,12}),COW=new IntArrayTag(new int[]{1,2,3,13});
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static double axis(Tag t,int i){return ((DoubleTag)((ListTag)t).elements().get(i)).value();}
    private static CompoundTag body(String id,IntArrayTag uuid,double x,double z,float health,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(id));f.put("UUID",uuid);f.put("Pos",vector(x,200,z));
        f.put("Motion",vector(0,0,0));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(health));f.put("Invulnerable",new ByteTag((byte)1));
        if(noAi)f.put("NoAI",new ByteTag((byte)1));
        if(id.equals("minecraft:slime")){f.put("Size",new IntTag(2));f.put("wasOnGround",new ByteTag((byte)0));}
        if(id.equals("minecraft:cow"))f.put("Age",new IntTag(0));
        return new CompoundTag(f);
    }
    private static Path folder(Path root,String name){return root.resolve("dimensions/local/"+name.substring(6));}
    private static Path clock(Path root,String name){return folder(root,name).resolve("data/minecraft/world_border.dat");}
    private static ItemEntityAnvil store(Path root,String name){return new ItemEntityAnvil(folder(root,name).resolve("entities"));}
    private static SavedWorldClocks initial(){return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of("minecraft:the_end",new CompoundTag(Map.of("total_ticks",new LongTag(120),"rate",new FloatTag(1.5f)))))));}
    private static void create(Path root,Path assets,String name,int difficulty,List<CompoundTag> rows)throws Exception{
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",name,DESC,assets);}
        check(store(root,name).initializeIfAbsent(AT,rows,1,()->{}),"actual initial entity sidecar");
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",initial().pack(),"difficulty",new ByteTag((byte)difficulty),"spawning",new ByteTag((byte)0),"pvp",new ByteTag((byte)0))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root,name)),new CompoundTag(fields),unused->{});
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(240);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"actual resident owner timeout");world.tick();Thread.sleep(2);}
    }
    private static void checkClock(Path root,String world,int turns)throws Exception{
        var wanted=initial();for(int i=0;i<turns;i++)wanted=wanted.tick(true,true);
        check(ManagedResidentBank.local(Files.readAllBytes(clock(root,world))).clocks().clocks().equals(wanted.clocks()),"local clock not exact");
    }
    private static void fullHalo(Path root,String name)throws Exception{
        var halo=new LinkedHashSet<ChunkPos>();for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++)halo.add(new ChunkPos(AT.x()+dx,AT.z()+dz));
        var actual=ManagedRuntimeLease.physicalRows(folder(root,name).resolve("region"),AT,halo);
        check(actual.keySet().equals(halo),"actual managed FULL dependencies missing");
        for(var raw:actual.values())check(ChunkNbtDocument.read(raw).status().orElseThrow().equals("minecraft:full"),"non-FULL private resident input");
    }
    private static void activeState(Path root,int turns)throws Exception{
        var rows=store(root,ACTIVE).read(AT).entities();check(rows.size()==1,"active stock cube lost");var row=rows.getFirst().children();
        check(SLIME.equals(row.get("UUID"))&&new IntTag(2).equals(row.get("Size"))&&new FloatTag(9).equals(row.get("Health")),"stock cube identity/size/health changed");
        double y=200,vy=0;for(int i=0;i<turns;i++){if(Math.abs(vy)<.003)vy=0;y+=vy;vy=(vy-.08)*(double).98F;}
        check(Double.doubleToRawLongBits(axis(row.get("Pos"),1))==Double.doubleToRawLongBits(y)&&Double.doubleToRawLongBits(axis(row.get("Motion"),1))==Double.doubleToRawLongBits(vy),"active native cube air travel differs at "+turns+": "+row);
        if(turns>0)check(axis(row.get("Pos"),0)!=1608||axis(row.get("Pos"),2)!=1608,"active cube did not actually travel horizontally");
        checkClock(root,ACTIVE,turns);
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-hostile-runtime"),root=tmp.resolve("world"),activeJournal=tmp.resolve("active-journal"),peaceJournal=tmp.resolve("peace-journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            create(root,assets,ACTIVE,1,List.of(body("minecraft:slime",SLIME,1608,1608,9,false)));
            var old=store(root,ACTIVE).read(AT).digest();
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",ACTIVE,DESC,assets,AT,activeJournal,true,Set.of(AT));
                    var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);check(lease.slimeMode(),"stock cube source missing");
                for(int i=0;i<4;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled real stock cube checkpoint cut");});
            }catch(IOException failure){check(failure.toString().contains("controlled real stock cube")||failure.toString().contains("retained"),failure.toString());}
            check(store(root,ACTIVE).read(AT).digest().equals(old),"active source changed before journal recovery");activeState(root,0);
            int checkpoints=0;byte[] exactEntity=null,exactClock=null;
            for(var raw:OfflineWorldRecovery.journals(activeJournal).values())for(var batch:RescueJournalFrames.read(raw).batches()){
                var entity=batch.records().stream().filter(r->r.key().contains("/entities/c.")).findFirst();
                if(entity.isEmpty())continue;
                checkpoints++;check(batch.records().size()==2,"cube/local clock not one actual journal batch");
                byte[] compressed=entity.orElseThrow().payload();exactEntity=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(compressed,5,compressed.length));
                exactClock=batch.records().stream().filter(r->r.key().endsWith("/data/minecraft/world_border.dat")).findFirst().orElseThrow().payload();
            }
            check(checkpoints==1&&exactEntity!=null&&exactClock!=null,"active cube checkpoint absent");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",ACTIVE,DESC,assets,AT,activeJournal,true,Set.of(AT));
                    var world=world(save,assets);var handle=world.openManaged(lease)){
                check(Arrays.equals(exactEntity,ManagedRuntimeLease.physicalRows(folder(root,ACTIVE).resolve("entities"),AT,Set.of(AT)).get(AT))&&
                        Arrays.equals(exactClock,Files.readAllBytes(clock(root,ACTIVE))),"cold actual cube and local clock bytes differ from durable batch");
                activeState(root,4);await(world,handle);for(int i=0;i<2;i++)handle.residentTick();
            }
            activeState(root,6);fullHalo(root,ACTIVE);
            // Independent native local difficulty controls actual owner
            // discard; the globally Normal root remains unchanged.
            create(root,assets,PEACEFUL,0,List.of(body("minecraft:zombie",ZOMBIE,1603,1603,20,true),body("minecraft:blaze",BLAZE,1613,1603,20,true),body("minecraft:cow",COW,1608,1611,10,false)));
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",PEACEFUL,DESC,assets,AT,peaceJournal,true,Set.of(AT));
                    var world=world(save,assets);var handle=world.openManaged(lease)){
                check(save.metadata().difficulty().name().equals("normal"),"global difficulty did not start Normal");
                await(world,handle);for(int i=0;i<5;i++)handle.residentTick();
            }
            var remaining=store(root,PEACEFUL).read(AT).entities();check(remaining.size()==1&&COW.equals(remaining.getFirst().children().get("UUID")),"local Peaceful did not remove actual loaded hostiles");
            check(axis(remaining.getFirst().children().get("Pos"),1)<200,"actual passive cow did not move");checkClock(root,PEACEFUL,5);fullHalo(root,PEACEFUL);
            // Every real physical owner and retained root remains isolated.
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0&&save.metadata().difficulty().name().equals("normal"),"root altered");}
            activeState(root,6);
            System.out.println("managed hostile ordinary owner: active isolated size3 cube 6 exact air turns / actual constructor and interrupted local-clock batch, local peaceful removes actual zombie and blaze while passive cow travels; 50 FULL and independent physical reopens, root unchanged");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Multi-column actual ordinary item movement/despawn and passive body tick,
 * with durable exact checkpoint intent guarding a cleared source slot. */
public final class ManagedOrdinaryResidentRuntimeTest {
    private static final String NAME="local:ordinary",TYPE="minecraft:the_end",GEN="minecraft:end";
    private static final ChunkPos A=new ChunkPos(100,100),B=new ChunkPos(101,100);
    private static final Set<ChunkPos> CENTERS=Set.of(A,B);
    private static boolean movingBorder=true;
    private static final CompoundTag DESCRIPTOR=new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));
    private static final IntArrayTag MOVING=new IntArrayTag(new int[]{1,2,3,1}),EXPIRES=new IntArrayTag(new int[]{1,2,3,2}),COW=new IntArrayTag(new int[]{1,2,3,3});
    private static final CompoundTag STACK=new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(3)));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item(IntArrayTag uuid,double x,double z,double vx,int age){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",uuid,"Pos",vec(x,200,z),"Motion",vec(vx,0,0),
                "NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)age),"PickupDelay",new ShortTag((short)80),
                "Health",new ShortTag((short)5),"Item",STACK));
    }
    private static CompoundTag cow(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",COW,"Pos",vec(1624,200,1611),"Motion",vec(0,0,0),
                "NoGravity",new ByteTag((byte)1),"NoAI",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1),
                "Age",new IntTag(-300),"Health",new FloatTag(10)));
    }
    private static Path folder(Path root){return root.resolve("dimensions/local/ordinary");}
    private static ItemEntityAnvil store(Path root){return new ItemEntityAnvil(folder(root).resolve("entities"));}
    private static Path clock(Path root){return folder(root).resolve("data/minecraft/world_border.dat");}
    private static SavedWorldClocks initial(){
        return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of("minecraft:the_end",
                new CompoundTag(Map.of("total_ticks",new LongTag(300),"rate",new FloatTag(1.5f)))))));
    }
    private static void clockFixture(Path root)throws Exception{
        var shape=movingBorder?new PreparedWorldBorder.Settings(1620,1610,.2,5,5,300,1000,7,800):PreparedWorldBorder.Settings.defaults();
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(shape).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",initial().pack(),"pvp",new ByteTag((byte)0),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(clock(root)),new CompoundTag(fields),unused->{});
    }
    private static void state(Path root,int ticks)throws IOException{
        var a=store(root).read(A);var b=store(root).read(B);
        if(ticks==0){check(a.entities().size()==2&&b.entities().size()==1,"initial sidecar cut");}
        else{
            check(a.entities().isEmpty()&&a.digest().isEmpty(),"source entity slot not cleared by move/despawn");
            check(b.entities().size()==2,"destination roster state");
            var moving=b.entities().stream().filter(e->MOVING.equals(e.children().get("UUID"))).findFirst().orElseThrow().children();
            var cow=b.entities().stream().filter(e->COW.equals(e.children().get("UUID"))).findFirst().orElseThrow().children();
            check(new ShortTag((short)(100+ticks)).equals(moving.get("Age"))&&new ShortTag((short)(80-ticks)).equals(moving.get("PickupDelay")),"moving item age/pickup");
            check(STACK.equals(moving.get("Item")),"moving stack changed");
            double x=((DoubleTag)((ListTag)moving.get("Pos")).elements().getFirst()).value();
            check(x>1616&&x<1632,"actual moving item did not cross the column: "+x);
            check(new IntTag(-300+ticks).equals(cow.get("Age")),"passive body growth");
            check(new FloatTag(10).equals(cow.get("Health")),"passive body health changed");
        }
        var local=ManagedResidentBank.local(Files.readAllBytes(clock(root)));var actual=local.clocks();
        var expected=initial();for(int i=0;i<ticks;i++)expected=expected.tick(true,true);
        check(actual.clocks().equals(expected.clocks()),"ordinary managed local clock differs");
        var border=local.border();
        check(!border.pvp(true)&&!border.spawning(true)&&border.settings().difficulty()==calcite.wire.PlayJoinPackets.Difficulty.EASY,"native private local rule overrides lost");
        if(movingBorder){
            int left=Math.max(0,7-ticks);double size=left==0?800:1000+((7.0-left)/7.0)*(800-1000);
            check(border.lerpTime()==left&&Double.doubleToRawLongBits(border.size())==Double.doubleToRawLongBits(size)&&border.target()==800,
                    "private moving border differs at turn "+ticks+": "+border.settings());
            check(border.settings().x()==1620&&border.settings().z()==1610&&border.settings().damagePerBlock()==.2&&border.settings().safeZone()==5&&border.settings().warningBlocks()==5&&border.settings().warningTime()==300,"native static border changed");
        }
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generator=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generator,SavedChunkTicks.stockOwner(),
                unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(240);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"ordinary entity holder wait exceeded");world.tick();Thread.sleep(2);}
    }
    public static void main(String[] args)throws Exception{
        movingBorder=args.length==0||!args[0].equals("static-border");
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-ordinary-runtime"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESCRIPTOR,assets);}
            check(store(root).initializeIfAbsent(A,List.of(item(MOVING,1615.8,1604,.4,100),item(EXPIRES,1605,1611,0,5998)),1,()->{}),"first source sidecar");
            check(store(root).initializeIfAbsent(B,List.of(cow()),1,()->{}),"second source sidecar");
            clockFixture(root);state(root,0);
            // First real 30-FULL dependency graph and two actual entity holders,
            // then a fault after the exact multi-column+clock batch is forced.
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,A,journal,true,CENTERS);
                var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);state(root,0); // paused FULL settlement never advances local geometry/time
                for(int i=0;i<5;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled ordinary clear+move journal cut");});
            }catch(IOException expected){check(expected.toString().contains("controlled ordinary")||expected.toString().contains("retained"),expected.toString());}
            state(root,0);
            var logs=OfflineWorldRecovery.journals(journal);int batches=0;
            for(var raw:logs.values())for(var batch:RescueJournalFrames.read(raw).batches()){
                if(batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.100.100.chunk"))){
                    batches++;
                    check(batch.records().size()==3&&batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.100.100.chunk")&&r.payload().length==0)&&
                        batch.records().stream().anyMatch(r->r.key().endsWith("/entities/c.101.100.chunk"))&&
                        batch.records().stream().anyMatch(r->r.key().endsWith("/data/minecraft/world_border.dat")),"ordinary atomic clear/move/clock batch");
                }
            }
            check(batches==1,"ordinary entity checkpoint absent");
            // At an actual physical partial-publication cut, destination
            // can contain the moved UUID while its original still exists.
            // Materialize only the exact already-journaled destination and
            // clock in this disposable fixture; recovery must accept the
            // known mixed images and clear the original, not reject the
            // temporary duplicate as an unrelated new entity.
            for(var raw:logs.values())for(var batch:RescueJournalFrames.read(raw).batches())for(var record:batch.records()){
                if(record.key().endsWith("/entities/c.101.100.chunk")){
                    byte[] compressed=Arrays.copyOfRange(record.payload(),5,record.payload().length);
                    try(var file=AnvilRegionFile.open(folder(root).resolve("entities"),3,3,true)){
                        file.writePreflightCompressed(B,compressed,AnvilCompression.DEFLATE,2);file.force();
                    }
                }
                if(record.key().endsWith("/data/minecraft/world_border.dat"))Files.write(clock(root),record.payload());
            }
            check(store(root).read(A).entities().size()==2&&store(root).read(B).entities().size()==2,"fixture actual mixed sidecar cut");
            try(var file=AnvilRegionFile.openReadOnly(folder(root).resolve("region"),3,3)){
                for(int z=98;z<=102;z++)for(int x=98;x<=103;x++)
                    check(ChunkNbtDocument.read(file.read(new ChunkPos(x,z)).orElseThrow()).status().orElseThrow().equals("minecraft:full"),"missing actual FULL halo");
            }
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,A,journal,true,CENTERS);
                var world=world(save,assets);var handle=world.openManaged(lease)){
                state(root,5);await(world,handle);for(int i=0;i<3;i++)handle.residentTick();
            }
            state(root,8);
            // Exact prior archived intent is not a replay authority anymore.
            for(var old:OfflineWorldRecovery.journals(journal).keySet())Files.delete(journal.resolve(old));
            for(var raw:logs.entrySet())Files.write(journal.resolve(raw.getKey()),raw.getValue());
            try(var save=SavedWorldStart.open(root)){
                try(var ignored=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,A,journal,true,CENTERS)){
                    throw new AssertionError("stale ordinary journal admitted");
                }catch(IOException expected){check(expected.getMessage().contains("stale")||expected.getMessage().contains("ordinary"),expected.toString());}
            }
            state(root,8);
            for(var name:logs.keySet())Files.delete(journal.resolve(name)); // disposable fixture removes stale copies
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),NAME,TYPE,GEN,"5",assets.toString(),"100","100",journal.toString(),"1","ordinary=0:0,1:0"})==0,"ordinary actual CLI reopen");
            state(root,9);
            if(movingBorder){
                var file=clock(root);byte[] exact=Files.readAllBytes(file);
                var local=ManagedResidentBank.local(exact);var changed=new LinkedHashMap<>(local.data().children());
                changed.put("lerp_target",new DoubleTag(799));
                WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),new CompoundTag(changed),unused->{});
                try(var save=SavedWorldStart.open(root)){
                    try(var ignored=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,A,journal,true,CENTERS)){
                        throw new AssertionError("changed native moving target admitted");
                    }catch(IOException expected){check(expected.getMessage().contains("identity")||expected.getMessage().contains("differs")||expected.getMessage().contains("noncanonical"),expected.toString());}
                }
                Files.write(file,exact);state(root,9);
            }
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root changed");}
            System.out.println("ordinary managed residents: two actual entity holders / 30 FULL halo; moving item crossed sidecar, second item naturally expired and cleared original slot, passive cow growth, 9 turns, 3-record atomic journal cut, cold recover and stale replay refusal; "+(movingBorder?"native moving border 1000→800 and local difficulty/pvp/spawn restored":"static local border"));
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

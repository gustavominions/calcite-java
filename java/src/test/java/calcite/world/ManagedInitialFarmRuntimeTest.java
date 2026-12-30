package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Existing explicit local PREGEN source, actual native per-world selection and paired cold publication. */
public final class ManagedInitialFarmRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String A="local:seed_twelve",B="local:seed_five",HOME="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    // Native stock_generation_farm retry fixture, same source plan and actual normal terrain seed12 at 2,2.
    private static final List<String> NATIVE=List.of(
            "4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false",
            "4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false",
            "4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false",
            "4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false");
    private static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(HOME),"generator",new StringTag(HOME)));}
    private static Path folder(Path root,String name){return root.resolve("dimensions/local/"+name.substring(6));}
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(HOME,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
        while(!handle.ready()){require(System.nanoTime()-deadline<0,"actual managed initial-farm FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static Path mca(Path root,String name,String storage){return folder(root,name).resolve(storage+"/r.0.0.mca");}
    private static byte[] raw(Path root,String name,String storage)throws IOException{
        if(!Files.exists(mca(root,name,storage)))return null;
        try(var region=AnvilRegionFile.openReadOnly(folder(root,name).resolve(storage),0,0)){return region.read(AT).orElse(null);}
    }
    private static byte[] decompress(RescueJournalFrames.Record row)throws IOException{
        var p=row.payload();return AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(p,5,p.length));
    }
    private static void rows(byte[] bytes)throws Exception{
        var tag=(CompoundTag)NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS).tag();
        var list=EntityChunkData.readCurrent(AT,tag).entities();require(list.size()==4,"native four positive sheep: "+list.size());
        var ids=new HashSet<UUID>();var values=new ArrayList<String>();int[] heights={71,72,72,72};
        for(int i=0;i<list.size();i++){
            var f=list.get(i).children();require(new StringTag("minecraft:sheep").equals(f.get("id")),"native sheep type");
            require(ids.add(Objects.requireNonNull(calcite.game.EntityUuids.read(f.get("UUID")))),"unique precise body IDs");
            var pos=((ListTag)f.get("Pos")).elements();double x=((DoubleTag)pos.get(0)).value(),y=((DoubleTag)pos.get(1)).value(),z=((DoubleTag)pos.get(2)).value();
            require(y==heights[i],"actual native surface heights "+y);
            float yaw=((FloatTag)((ListTag)f.get("Rotation")).elements().getFirst()).value();
            int color=((ByteTag)f.getOrDefault("Color",new ByteTag((byte)0))).value();
            boolean baby=((IntTag)f.getOrDefault("Age",new IntTag(0))).value()<0,left=((ByteTag)f.getOrDefault("LeftHanded",new ByteTag((byte)0))).value()!=0;
            var attributes=((ListTag)f.get("attributes")).elements();double follow=Double.NaN;
            for(var entry:attributes){var a=((CompoundTag)entry).children();if(new StringTag("minecraft:follow_range").equals(a.get("id")))
                for(var m:((ListTag)a.get("modifiers")).elements()){var row=((CompoundTag)m).children();if(new StringTag("minecraft:random_spawn_bonus").equals(row.get("id")))follow=((DoubleTag)row.get("amount")).value();}}
            values.add(Long.toUnsignedString(Double.doubleToRawLongBits(x))+","+Long.toUnsignedString(Double.doubleToRawLongBits(z))+","+
                    Integer.toUnsignedString(Float.floatToRawIntBits(yaw))+","+color+","+baby+","+Long.toUnsignedString(Double.doubleToRawLongBits(follow))+","+left);
        }
        require(values.equals(NATIVE),"native physical initial farm traits "+values);
    }
    private static void query(SavedWorldStart save,TicketedStockWorld.MultiDimension.ManagedHeadless handle,long seed)throws Exception{
        var reply=handle.query("seed");var nativePacket=StockPlayerCommands.execute("seed",List.of(),1,true,4,
                new StockPlayerCommands.World(seed,"normal"),0,HOME,Optional.empty()).orElseThrow().getFirst();
        require(handle.seed()==seed&&reply.result().orElseThrow()==(int)seed&&Arrays.equals(reply.packet(),nativePacket),"local native seed command");
        require(handle.slimeChunk()==WorldgenRandom.slimeChunk(seed,AT.x(),AT.z()),"local seed slime classification");
        require(save.commandSeed()==77&&save.metadata().time()==0,"root seed/time unchanged");
        try{handle.residentTick();throw new AssertionError("initial farm PREGEN activated residents");}catch(IOException wanted){require(wanted.getMessage().contains("resident holder"),wanted.toString());}
    }
    public static void main(String[] args)throws Exception{
        var input=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(input==null)StandaloneSkip.missing("verified stock play assets");Path assets=Path.of(input);
        int[] nativeBits={1065300744,1016920416,1020109024};long[] seeds={5,12,77};
        for(int i=0;i<seeds.length;i++){var r=WorldgenRandom.legacy(0);r.setDecorationSeed(seeds[i],32,32);
            require(Float.floatToRawIntBits(r.nextFloat())==nativeBits[i],"native independent initial farm RNG");}
        require(StockSpawnSettings.zeroInitialFarmRoll(5,AT)&&!StockSpawnSettings.zeroInitialFarmRoll(12,AT)&&!StockSpawnSettings.zeroInitialFarmRoll(77,AT),"native contrasting seed rolls");
        Path tmp=Files.createTempDirectory("managed-initial-farm"),root=tmp.resolve("world"),ja=tmp.resolve("journal-a"),jb=tmp.resolve("journal-b");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){
                save.createManagedRealm("local",A,descriptor(12),assets);save.createManagedRealm("local",B,descriptor(5),assets);
                try(var ignored=save.openManagedRuntime("local",A,descriptor(12),assets,AT,tmp.resolve("refused-journal"))){throw new AssertionError("old negative only source broadened");}
                catch(IOException wanted){require(wanted.getMessage().contains("zero first roll"),wanted.toString());}
            }
            require(!Files.exists(ManagedRuntimeLease.receiptPath(root,A)),"negative-only refusal wrote receipt");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedFarmRuntime("local",A,descriptor(12),assets,AT,ja);var world=world(save,assets);var handle=world.openManaged(lease)){
                lease.witness(()->{throw new IOException("controlled paired initial farm cut");});
                await(world,handle);throw new AssertionError("expected durable journal interruption");
            }catch(IOException|UncheckedIOException expected){require(expected.toString().contains("controlled paired initial farm")||expected.toString().contains("retained"),expected.toString());}
            require(raw(root,A,"region")==null&&raw(root,A,"entities")==null,"physical rows written before controlled journal cut");
            byte[] terrain=null,entities=null;int batches=0;
            for(var image:OfflineWorldRecovery.journals(ja).values())for(var batch:RescueJournalFrames.read(image).batches()){
                require(batch.records().size()==2,"one paired native publication");batches++;
                for(var r:batch.records())if(r.key().endsWith("/region/c.2.2.chunk"))terrain=decompress(r);else if(r.key().endsWith("/entities/c.2.2.chunk"))entities=decompress(r);else throw new AssertionError("foreign farm journal record");
            }
            require(batches==1&&terrain!=null&&entities!=null,"missing paired durable initial farm images");rows(entities);
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedFarmRuntime("local",A,descriptor(12),assets,AT,ja);var world=world(save,assets);var handle=world.openManaged(lease)){
                require(Arrays.equals(terrain,raw(root,A,"region"))&&Arrays.equals(entities,raw(root,A,"entities")),"actual paired cold interruption recovery");
                await(world,handle);query(save,handle,12);
                require(lease.farmPregen()&&!lease.residentMode(),"immutable paused owner");
                var loaded=lease.load(AT).orElseThrow();var body=new FreshStockLighting.Generated(loaded,loaded.document(),EntityChunkData.readCurrent(AT,(CompoundTag)NbtCodec.readNamed(entities,NbtCodec.DEFAULT_LIMITS).tag()).entities(),Map.of());
                try{lease.publishForTicket(AT,body,new AtomicBoolean(true),unused->{});throw new AssertionError("direct farm publish without proof");}
                catch(IOException wanted){require(wanted.getMessage().contains("source proof"),wanted.toString());}
            }
            require(Arrays.equals(terrain,raw(root,A,"region"))&&Arrays.equals(entities,raw(root,A,"entities")),"cold drain redrew constructors or edited terrain");
            require(ServerMain.run(new String[]{"--run-managed-world",root.toString(),B,HOME,HOME,"5",assets.toString(),"2","2",jb.toString(),"farm=true","query=seed,slime"})==0,"actual local farm option seed5 zero");
            byte[] other=raw(root,B,"region");require(other!=null&&!Arrays.equals(other,terrain)&&raw(root,B,"entities")==null,"seed5 zero versus seed12 positive actual bodies");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedFarmRuntime("local",B,descriptor(5),assets,AT,jb);var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);query(save,handle,5);
            }
            require(Arrays.equals(other,raw(root,B,"region"))&&raw(root,B,"entities")==null,"seed5 reopen changed bodies");
            // Completed receipt verifies the *entire* positive physical pair, not only a source seed or entity count.
            try(var region=AnvilRegionFile.open(folder(root,A).resolve("entities"),0,0,true)){
                region.write(AT,NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(AT,List.of()))),AnvilCompression.DEFLATE,0);
            }
            try(var save=SavedWorldStart.open(root);var ignored=save.openManagedFarmRuntime("local",A,descriptor(12),assets,AT,ja)){
                throw new AssertionError("changed positive physical pair accepted");
            }catch(IOException wanted){require(wanted.getMessage().contains("physical receipt differs"),wanted.toString());}
            try(var region=AnvilRegionFile.open(folder(root,A).resolve("entities"),0,0,true)){region.write(AT,entities,AnvilCompression.DEFLATE,0);}
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedFarmRuntime("local",A,descriptor(12),assets,AT,ja)){
                require(lease.load(AT).isPresent()&&lease.farmStore().read(AT).entities().size()==4,"exact restored physical farm pair");
            }
            require(Arrays.equals(terrain,raw(root,A,"region"))&&Arrays.equals(entities,raw(root,A,"entities")),"no duplicate publication or cold rewrite");
            System.out.println("native initial farm managed own seeds 5/12 vs root77: two real FULL owners, native 4 sheep, exact paired one-frame interruption/cold recovery, zero source control, exact local queries, no live admission; "+terrain.length+"/"+entities.length+" positive raw bytes");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

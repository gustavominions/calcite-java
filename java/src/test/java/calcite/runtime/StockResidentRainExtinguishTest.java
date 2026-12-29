package calcite.runtime;

import calcite.config.OrderedProperties;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual saved constructor and body owner: non-damaging short Fire, native
 * rain extinction, transient cooldown/visual flag and exact body draws. */
public final class StockResidentRainExtinguishTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID ID=new UUID(1785,621);
    private static final Vec3 AT=new Vec3(8.5,75,8.5),ZERO=new Vec3(0,0,0);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final Map<String,String[]> NATIVE=new HashMap<>();
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(String species,int fire,boolean silent,Vec3 motion){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(AT));f.put("Motion",vec(motion));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(species.equals("sheep")?8:10));f.put("Fire",new ShortTag((short)fire));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("Air",new ShortTag((short)300));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private record Cut(LiveItemEntities owner,LiveBlockPublications pubs,StockWeatherCycle weather){}
    private static Cut owner(TicketedStockLevel level,ItemEntityAnvil disk,List<ChunkPos> all,StockSpawnSettings climate,
                             boolean raining,boolean stockFacts)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var bodyOwner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        bodyOwner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
        var pubs=new LiveBlockPublications();var soundSeeds=pubs.soundSeeds(DIM);
        bodyOwner.bindResidentIdleAmbient(s->pubs.residentIdleAmbient(DIM,s,soundSeeds.getAsLong()));
        var weather=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                new PreparedOverworldEnvironment.Weather(0,30,30,raining,false,false),Map.of(),Set.of(DIM),false),
                Map.of(DIM,new Random(1)));
        java.util.function.BooleanSupplier rains=()->weather.levels(DIM).orElseThrow().raining();
        bodyOwner.residentRain(at->rains.getAsBoolean()&&level.light(at,true)==15&&level.skyExposed(at)
                &&level.biome(at).map(b->climate.rains(b,at.x(),at.y(),at.z(),63)).orElse(false));
        if(stockFacts)bodyOwner.nativeSlimeRainFacts(rains,climate,63);
        for(var at:all)bodyOwner.activate(at);
        return new Cut(bodyOwner,pubs,weather);
    }
    // Read only the actual owner's transient state, which must not persist.
    private static int transientInt(LiveItemEntities owner,String field)throws Exception{
        var m=LiveItemEntities.class.getDeclaredField("mobs");m.setAccessible(true);
        var live=m.get(owner);var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        var body=((Map<?,?>)rows.get(live)).get(ID);var f=body.getClass().getDeclaredField(field);f.setAccessible(true);
        return f.getInt(body);
    }
    private static int scene(Path path,TicketedStockLevel level,List<ChunkPos> all,StockSpawnSettings climate,
                             String species,int mode,int initial,boolean silent,boolean raining)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(species,initial,silent,ZERO)),0,()->{});
        var cut=owner(level,disk,all,climate,raining,true);var o=cut.owner();
        int sounds=0;var before=o.loadedColumns();
        for(int t=1;t<=22;t++){
            if(mode==1&&t==3){
                cut.weather().pluginWeather(DIM,StockWeatherCommands.Kind.RAIN,200);
                for(int k=0;k<120;k++)cut.weather().advance(DIM,true);
                eq(cut.weather().levels(DIM).orElseThrow().raining(),true,"actual delayed rain");
            }
            level.clearResidentReadSlots();o.tick(List.of(C),t,2);
            var why=mode+"/"+initial+"/"+silent+"/"+species+"/"+t;
            var r=NATIVE.get(mode+":"+initial+":"+silent+":"+t);
            int fire=Integer.parseInt(r[4]);
            eq(transientInt(o,"fireTicks"),fire,why+" native Fire");
            var body=o.mobViews().getFirst();
            eq((body.sharedFlags()&1)!=0,Boolean.parseBoolean(r[5]),why+" native base shared fire flag");
            eq(transientInt(o,"extinguishCooldown"),Integer.parseInt(r[6]),why+" native cooldown");
            eq(o.savedResidentAmbientRandomState(ID).orElseThrow().seed(),Long.parseLong(r[7]),why+" native body RNG");
            eq(body.health(),species.equals("sheep")?8F:10F,why+" no damage");eq(body.position(),AT,why+" still");
            eq(o.loadedColumns(),before,why+" no new holder");
            var packets=cut.pubs().drain();
            if(r[8].equals("-"))eq(packets.size(),0,why+" no fictitious sound");
            else{
                sounds++;eq(packets.size(),1,why+" actual published hiss");
                var packet=packets.getFirst();eq(packet.effect(),AT,why+" positional audience");
                var decoded=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
                eq(decoded.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:"+r[8])),why+" registered native sound");
                eq(decoded.source().ordinal(),Integer.parseInt(r[9]),why+" native source");
                eq(Float.floatToRawIntBits(decoded.volume()),Integer.parseUnsignedInt(r[10]),why+" native volume");
                eq(Float.floatToRawIntBits(decoded.pitch()),Integer.parseUnsignedInt(r[11]),why+" native pitch");
                eq(Arrays.equals(packet.body(),decoded.encode()),true,why+" native packet roundtrip");
            }
            if(t==1||t==3||t==22){o.flush(t,()->{});var f=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(f.get("Fire"),new ShortTag((short)fire),why+" physical Fire");
                eq(f.containsKey("extinguish_cooldown"),false,why+" no persisted transient cooldown");
                eq(f.get("Pos"),vec(AT),why+" cold pose");}
        }
        // Genuine cold re-admission of the same physical primary with no
        // synthetic transient flags/cooldown or repeat hiss.
        o.unload(C);var cold=owner(level,new ItemEntityAnvil(path),all,climate,true,true);
        eq(transientInt(cold.owner(),"extinguishCooldown"),0,"new constructor transient cooldown");
        eq((cold.owner().mobViews().getFirst().sharedFlags()&1),0,"no stale visual fire on reopen");
        cold.owner().tick(List.of(C),23,2);eq(cold.pubs().drain().size(),0,"cold no duplicate hiss");
        return sounds;
    }
    private static void negative(Path path,TicketedStockLevel level,List<ChunkPos> all,StockSpawnSettings climate,
                                 int fire,Vec3 motion,boolean stock)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row("cow",fire,false,motion)),0,()->{});
        var cut=owner(level,disk,all,climate,true,stock);
        eq(cut.owner().savedResidentAmbientRandomState(ID),Optional.empty(),"negative source did not acquire native receipt");
        if(fire<20){cut.owner().tick(List.of(C),1,2);eq(transientInt(cut.owner(),"fireTicks"),fire-1,"negative source no douse");eq(cut.pubs().drain().size(),0,"negative source no hiss");}
    }
    private static int world(Path tmp,Path assets,StockSpawnSettings climate,String biome,boolean roof,int profile)throws Exception{
        Path root=tmp.resolve("world-"+profile);var p=new OrderedProperties();
        p.set("level-seed","155");p.set("level-type","minecraft:flat");p.set("generate-structures","false");
        p.set("generator-settings","{\"biome\":\""+biome+"\",\"layers\":[{\"height\":128,\"block\":\"minecraft:stone\"}"
                +(roof?",{\"height\":16,\"block\":\"minecraft:air\"},{\"height\":1,\"block\":\"minecraft:stone\"}":"")+"],\"structure_overrides\":[]}");
        StockWorldInitializer.createFromProperties(root,assets,p,false,VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")));
        var all=new ArrayList<ChunkPos>();for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)all.add(new ChunkPos(x,z));
        var folder=root.resolve("dimensions/minecraft/overworld/region");var raw=new LinkedHashMap<ChunkPos,byte[]>();
        try(var world=SavedWorldStart.open(root)){
            var g=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
            for(var at:all){var c=g.begin(at);while(c.advance()){}
                var doc=FreshStockLighting.finish(at,c.take().orElseThrow(),true,TICKS,0).document();
                try(var out=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(out,AnvilCompression.DEFLATE,1);}
                raw.put(at,raw(folder,at));}
        }
        int sounds=0,caseNo=0;
        try(var world=SavedWorldStart.open(root)){
            var g=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
            var disk=world.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(4,1,disk,g,new Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
                level.restoreTickets(all.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var at:all)StockLocalBlockCommandOwnerTest.load(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();
                var at=new BlockPos(8,75,8);eq(level.light(at,true)==15&&level.skyExposed(at),!roof,"actual roof");
                if(!roof)eq(climate.rains(level.biome(at).orElseThrow(),8,75,8,63),profile!=1,"actual local rain vs snow");
                String[] species={"cow","pig","sheep","mooshroom"};
                if(profile==0){
                    for(int mode:new int[]{0,1})for(int fire:new int[]{2,19,1})for(boolean silent:new boolean[]{false,true})
                        sounds+=scene(tmp.resolve("entity-"+profile+"-"+caseNo),level,all,climate,species[caseNo++%4],mode,fire,silent,mode==0);
                    negative(tmp.resolve("no-stock"),level,all,climate,2,ZERO,false);
                    negative(tmp.resolve("fire-pulse"),level,all,climate,20,ZERO,true);
                    negative(tmp.resolve("movement"),level,all,climate,2,new Vec3(.01,0,0),true);
                }else{
                    for(int fire:new int[]{2,19,1})for(boolean silent:new boolean[]{false,true})
                        sounds+=scene(tmp.resolve("entity-"+profile+"-"+caseNo),level,all,climate,species[caseNo++%4],2,fire,silent,true);
                }
                for(var before:raw.entrySet())eq(Arrays.equals(before.getValue(),raw(folder,before.getKey())),true,"unchanged physical terrain");
            }
        }
        return sounds;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        try(var in=Objects.requireNonNull(StockResidentRainExtinguishTest.class.getResourceAsStream("stock-resident-rain-extinguish-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var row=line.split(":");NATIVE.put(String.join(":",Arrays.copyOf(row,4)),row);
            }
        }
        eq(NATIVE.size(),396,"native row count");var tmp=Files.createTempDirectory("stock-resident-rain-extinguish");
        try{
            int sounds=world(tmp,assets,climate,"minecraft:plains",false,0)
                    +world(tmp,assets,climate,"minecraft:snowy_plains",false,1)
                    +world(tmp,assets,climate,"minecraft:plains",true,2);
            eq(sounds,3,"actual audible extinctions (short-duration before delayed rain expires)");
            System.out.println("528 exact native short-Fire turns, "+sounds+" real extinguish sounds, Silent/clear/snow/roof controls, 24 physical cold owners, unchanged terrain");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}

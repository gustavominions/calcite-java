package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Exclude the withdrawn but not yet unloaded stock resident column from natural caps. */
public final class NaturalAccessiblePopulationTest {
    private static final ChunkPos CURRENT=new ChunkPos(0,0),OTHER=new ChunkPos(7,0);
    private static final UUID PLAYER=new UUID(1806,1000);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag mob(UUID who,String type,ChunkPos col,float health){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(who),
                "Pos",vec(col.x()*16+8.5,64,8.5),"Motion",vec(0,0,0),
                "Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),
                "NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),
                "Health",new FloatTag(health),"PersistenceRequired",new ByteTag((byte)0)));
    }
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        final LiveItemPhysics live;
        final List<calcite.game.BlockPos> biomes=new ArrayList<>();
        int origins;
        Terrain(TicketedStockLevel level)throws Exception{live=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);}
        public boolean available(ChunkPos p){return live.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("count must not move resident");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return live.fluid(p);}
        public double groundFriction(Vec3 p){return live.groundFriction(p);}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return live.blocks(a);}
        public OptionalInt surface(int x,int z){origins++;return live.surface(x,z);}
        public boolean spawnOriginOpen(calcite.game.BlockPos at){return false;}
        public Optional<String> biome(calcite.game.BlockPos at){biomes.add(at);return live.biome(at);}
    }
    private static void follow(LiveItemEntities owner){
        // Both current and other column centers belong to this same native
        // local player cap, but the other holder can be independently released.
        var p=new Vec3(8.5,100,8.5);
        owner.followSnowballs(PLAYER,900,new Snapshot(new Physics(p,ZERO,false,false,false,false,null,false),
                new Angles(0,0),Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false));
    }
    private static void install(TicketedStockLevel level,ChunkPos p)throws Exception{
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        do{
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);level.promoteWaitingBodies();
            if(level.fullResident(p))return;
            Thread.sleep(1);
        }while(System.nanoTime()<until);
        throw new AssertionError("fixture FULL not installed: "+p);
    }
    private static void phase(TicketedStockLevel level,LiveItemEntities owner,Terrain terrain,int tracked,
                              boolean otherHeld,int expectedReads,int expectedOrigins,boolean old)throws Exception{
        follow(owner);terrain.biomes.clear();terrain.origins=0;
        var inhabited=new ArrayList<ChunkPos>();
        var listing=new LinkedHashMap<ChunkPos,Long>();listing.put(CURRENT,1L);if(otherHeld)listing.put(OTHER,2L);
        var candidate=new TicketedStockLevel.SpawnCandidates(tracked,List.of(CURRENT));
        if(old)owner.tickOwnedNatural(candidate,List.of(CURRENT),listing,400,1,new WorldgenRandom.Legacy(1806),inhabited::add);
        else owner.tickOwnedNatural(candidate,List.of(CURRENT),listing,400,1,new WorldgenRandom.Legacy(1806),
                inhabited::add,TicketedStockWorld.publishedFullEntityCut(level));
        eq(terrain.biomes.size(),expectedReads);eq(terrain.origins,expectedOrigins);eq(inhabited,List.of(CURRENT));
        eq(terrain.biomes.stream().filter(p->p.x()>>4==OTHER.x()).count(),otherHeld&&expectedReads==10?1L:0L);
    }
    private static void run(Path root,StockSpawnSettings settings,boolean opaque,int tracked,boolean old)throws Exception{
        Files.createDirectory(root);var disk=new ItemEntityAnvil(root);var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<9;i++)rows.add(mob(new UUID(1806,10+i),"cow",CURRENT,10));
        var outside=List.of(mob(new UUID(1806,100),opaque?"horse":"cow",OTHER,opaque?10:0));
        disk.initializeIfAbsent(CURRENT,rows,0,()->{});disk.initializeIfAbsent(OTHER,outside,0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var current=level.holdSpawn(CURRENT)){
            var other=level.holdSpawn(OTHER);
            try{
                install(level,CURRENT);install(level,OTHER);
                var terrain=new Terrain(level);var owner=new LiveItemEntities(terrain,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                owner.spawnSettings(settings);owner.spawnRules(()->true,()->false);
                owner.naturalSpawn(event->{throw new AssertionError("closed origin admitted");});
                owner.activate(CURRENT);owner.activate(OTHER);
                if(!old)check(TicketedStockWorld.publishedFullEntityCut(level).containsAll(List.of(CURRENT,OTHER)),"both owners must be published");
                phase(level,owner,terrain,tracked,true,opaque?9:10,0,old);
                other.close();level.settleBetweenTicks();
                check(!level.fullDemand().contains(OTHER)&&level.fullDemand().contains(CURRENT),"actual other demand not withdrawn");
                eq(owner.loadedColumns(),Set.of(CURRENT,OTHER)); // held entity owner persists until its ordinary late flush
                var before=disk.read(OTHER);
                phase(level,owner,terrain,tracked,false,9,1,old);
                eq(owner.loadedColumns(),Set.of(CURRENT,OTHER));eq(owner.pendingTransfers(),false);
                eq(disk.read(OTHER),before); // count did not flush/unload any physical row
                if(old)return;
            }finally{other.close();}
        }
        // Physical owner reopen, both on a newly admitted FULL cut.
        try(var level=ResidentWaterFallTest.level(0);var current=level.holdSpawn(CURRENT);var other=level.holdSpawn(OTHER)){
            install(level,CURRENT);install(level,OTHER);
            var terrain=new Terrain(level);var owner=new LiveItemEntities(terrain,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            owner.spawnSettings(settings);owner.spawnRules(()->true,()->false);
            owner.activate(CURRENT);owner.activate(OTHER);
            phase(level,owner,terrain,tracked,true,opaque?9:10,0,false);
            eq(disk.read(OTHER).entities(),outside);
        }
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        eq(settings.category("minecraft:horse"),"creature");
        boolean old=Arrays.equals(args,new String[]{"--old-owner-probe"});
        var tmp=Files.createTempDirectory("natural-accessible-pop");
        try{
            run(tmp.resolve("known-global"),settings,false,289,old);
            if(!old){
                run(tmp.resolve("known-local"),settings,false,578,false);
                run(tmp.resolve("opaque-global"),settings,true,289,false);
            }
        }finally{try(var p=Files.walk(tmp)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("NaturalAccessiblePopulationTest: real published FULL cut withdrawal/reopen, global/local dying cow cap and retained opaque root; exact cost read and physical no-write/no-unload");
    }
}

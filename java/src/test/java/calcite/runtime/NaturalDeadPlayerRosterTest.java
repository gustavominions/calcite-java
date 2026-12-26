package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

/** Native natural nearest/local roster includes dead, non-spectating players until removed. */
public final class NaturalDeadPlayerRosterTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID DEAD=new UUID(1806,1),LIVE=new UUID(1806,2);
    private static final Vec3 ZERO=new Vec3(0,0,0),ORIGIN=new Vec3(8.5,64,8.5);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Snapshot player(Vec3 at,Mode mode,boolean alive,boolean loaded,boolean changing){
        var body=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,changing),body);
        return new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),profile,at,at,ZERO,0,0,0,false,0,loaded,false);
    }
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        final LiveItemPhysics held;
        int origins,biomes;
        Terrain(LiveItemPhysics held){this.held=held;}
        public boolean available(ChunkPos p){return held==null?p.equals(COL):held.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("no resident motion needed");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return held==null?63:-64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return held==null?List.of():held.blocks(a);}
        public OptionalInt surface(int x,int z){origins++;return held==null?OptionalInt.of(64):held.surface(x,z);}
        public boolean spawnOriginOpen(calcite.game.BlockPos at){return held==null;}
        // Closed spawner selection sink: observe a reached biome read
        // without constructing a body or relying on any random type.
        public Optional<String> biome(calcite.game.BlockPos at){biomes++;return Optional.empty();}
    }
    private static final class Tape implements RandomGenerator {
        public long nextLong(){throw new AssertionError("unexpected RNG");}
        public int nextInt(int n){return switch(n){case 16->8;case 2->1;case 6->0;default->throw new AssertionError("bound "+n);};}
        public float nextFloat(){return .25F;}
    }
    private static void pack(LiveNaturalSpawning owner,Terrain t,LiveResidentMobs mobs,int biomes)throws Exception{
        t.biomes=0;
        var roster=mobs.playerPositions();
        eq(owner.attempt(COL,"creature",roster,Set.of(COL),15,1,new Tape(),at->{},new int[roster.size()]),0);
        eq(t.biomes,biomes);
    }
    private static void roster(StockSpawnSettings settings,boolean baseline)throws Exception{
        var t=new Terrain(null);var ids=new AtomicInteger();
        var mobs=new LiveResidentMobs(t,ids::incrementAndGet,UUID::randomUUID,new HashSet<>());
        var spawning=new LiveNaturalSpawning(t,mobs,settings);
        Vec3 far=new Vec3(40.5,64,8.5),edge=new Vec3(32.5,64,8.5);
        mobs.follow(LIVE,10,player(far,Mode.SURVIVAL,true,true,false));
        mobs.follow(DEAD,11,player(edge,Mode.SURVIVAL,false,true,false));
        // Native nearest short-circuit uses d <= 576 even when !Alive.
        eq(mobs.playerPositions(),List.of(far,edge));
        eq(new SpawnPlayerIndex(mobs.playerPositions()).spawnBand(ORIGIN),SpawnPlayerIndex.SpawnBand.BLOCKED);
        pack(spawning,t,mobs,0);
        if(baseline)return;
        check(!mobs.overlapsSpawn(edge,.2,.2),"dead natural observer was passed to collision/AI roster");
        var beyond=new Vec3(Math.nextUp(edge.x()),64,8.5);
        mobs.follow(DEAD,11,player(beyond,Mode.SURVIVAL,false,true,false));
        eq(new SpawnPlayerIndex(mobs.playerPositions()).spawnBand(ORIGIN),SpawnPlayerIndex.SpawnBand.WITHIN);
        pack(spawning,t,mobs,3);
        // Both non-spectators are charged locally, but the dead observer
        // can still permit spawning on a shared chunk if its own cap has room.
        Vec3 left=new Vec3(-100,64,8),right=new Vec3(100,64,8);
        mobs.follow(LIVE,10,player(left,Mode.CREATIVE,true,true,false));
        mobs.follow(DEAD,11,player(right,Mode.SURVIVAL,false,true,false));
        var index=new SpawnPlayerIndex(mobs.playerPositions());var counts=new int[2];
        for(int i=0;i<10;i++)index.charge(counts,new ChunkPos(-7,0));
        eq(Arrays.stream(counts).boxed().toList(),List.of(10,0));check(index.allowed(COL,counts,10),"dead local cap observer omitted");
        // Spectator, unloading, changing realm and leave are removals.
        mobs.follow(DEAD,11,player(right,Mode.SPECTATOR,false,true,false));
        eq(mobs.playerPositions(),List.of(left));
        mobs.follow(DEAD,11,player(right,Mode.SURVIVAL,false,false,false));
        eq(mobs.playerPositions(),List.of(left));
        mobs.follow(DEAD,11,player(right,Mode.SURVIVAL,false,true,true));
        eq(mobs.playerPositions(),List.of(left));
        mobs.follow(DEAD,11,player(right,Mode.SURVIVAL,false,true,false));mobs.forgetPlayer(11);
        eq(mobs.playerPositions(),List.of(left));
        // A retired session can continue to publish a loaded, dead motion
        // observation. Its actual ticketPlaced/entityInLevel false wins.
        mobs.follow(DEAD,11,player(right,Mode.SURVIVAL,false,true,false),-1,-1,ResidentHostileSight.PLAIN,"Dead",false);
        eq(mobs.playerPositions(),List.of(left));
        // Respawn same UUID, new runtime identity: old leave cannot
        // erase the newly observed player.
        mobs.follow(DEAD,12,player(ORIGIN,Mode.SURVIVAL,true,true,false));mobs.forgetPlayer(11);
        eq(mobs.playerPositions(),List.of(left,ORIGIN));
        check(mobs.overlapsSpawn(ORIGIN,.2,.2),"live respawn not observed for collision");
        mobs.forgetPlayer(12);eq(mobs.playerPositions(),List.of(left));
        mobs.tick(List.of(),List.of(),at->{},2,null);eq(mobs.playerPositions(),List.of());
    }
    private static void phase(LiveItemEntities o,Terrain t,int count)throws Exception{
        t.origins=0;var inhabited=new ArrayList<ChunkPos>();
        o.tickOwnedNatural(new TicketedStockLevel.SpawnCandidates(289,List.of(COL)),List.of(COL),Map.of(COL,1L),
                400,1,new WorldgenRandom.Legacy(1806),inhabited::add);
        eq(t.origins,count);eq(inhabited,List.of(COL));
    }
    private static void physical(Path root,StockSpawnSettings settings)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var t=new Terrain(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320));
            var o=new LiveItemEntities(t,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            o.spawnSettings(settings);o.spawnRules(()->true,()->false);
            o.naturalSpawn(event->{throw new AssertionError("closed origin spawned");});
            o.activate(COL);
            var far=new Vec3(40.5,64,8.5);
            o.followSnowballs(DEAD,11,player(far,Mode.SURVIVAL,false,true,false));phase(o,t,1);
            o.followSnowballs(DEAD,11,player(far,Mode.SPECTATOR,false,true,false));phase(o,t,0);
            o.followSnowballs(DEAD,11,player(far,Mode.CREATIVE,false,true,false));phase(o,t,1);
            o.followSnowballs(DEAD,11,player(far,Mode.CREATIVE,false,true,true));phase(o,t,0);
            o.followSnowballs(DEAD,11,player(far,Mode.SURVIVAL,false,false,false));phase(o,t,0);
            o.followSnowballs(DEAD,11,player(far,Mode.SURVIVAL,false,true,false));phase(o,t,1);
            o.forgetPlayer(11);phase(o,t,0);
            o.followSnowballs(DEAD,11,player(far,Mode.SURVIVAL,false,true,false),-1,-1,ResidentHostileSight.PLAIN,null,"Dead",false);
            phase(o,t,0); // still loaded, but actual session already retired from the level
            o.followSnowballs(DEAD,12,player(far,Mode.SURVIVAL,true,true,false),-1,-1,ResidentHostileSight.PLAIN,null,"Dead",true);
            phase(o,t,1);
            o.tickAfterNatural(List.of(COL),Map.of(COL,1L),400,1);phase(o,t,0);
            o.flush(1,()->{});eq(disk.read(COL).entities(),List.of());
        }
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        boolean old=Arrays.equals(args,new String[]{"--old-owner-probe"});
        roster(settings,old);
        if(!old){
            Path tmp=Files.createTempDirectory("natural-dead-player");
            try{physical(tmp,settings);}
            finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        }
        System.out.println("NaturalDeadPlayerRosterTest: exact dead 24-block exclusion, 3 open pack reads, local cap, separate Alive roster, actual FULL phase and observer teardown");
    }
}

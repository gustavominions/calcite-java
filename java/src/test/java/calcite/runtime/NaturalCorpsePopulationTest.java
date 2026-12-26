package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual owned natural phase: dead bodies remain counted until resident retirement. */
public final class NaturalCorpsePopulationTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID CORPSE=new UUID(1806,1),PLAYER=new UUID(1806,1000);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final calcite.game.BlockPos CORPSE_AT=new calcite.game.BlockPos(8,64,8);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(UUID who,String species,float hp,int death,double x,double z,boolean persistent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(who));
        f.put("Pos",vec(x,64,z));f.put("Motion",vec(0,0,0));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        f.put("Health",new FloatTag(hp));f.put("DeathTime",new ShortTag((short)death));
        f.put("PersistenceRequired",new ByteTag((byte)(persistent?1:0)));
        return new CompoundTag(f);
    }
    /** Instrument the existing held terrain reads. Stop at the closed
     * origin regardless of the legacy phase's random x/z so that no
     * constructor or new body can contaminate the count witness. */
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        final LiveItemPhysics live;
        final List<calcite.game.BlockPos> biomeReads=new ArrayList<>();
        int origins;
        Terrain(TicketedStockLevel level)throws Exception{live=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);}
        public boolean available(ChunkPos c){return live.available(c);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return live.move(p,v);}
        public LiveItemEntities.Move moveBody(Vec3 p,Vec3 v,double w,double h){return live.moveBody(p,v,w,h);}
        public LiveItemEntities.Move simpleDryFloor(Vec3 p,double w,double h,Vec3 v,boolean ground){return live.simpleDryFloor(p,w,h,v,ground);}
        public LiveItemEntities.Move simpleDryAir(Vec3 p,double w,double h,Vec3 v){return live.simpleDryAir(p,w,h,v);}
        public LiveItemEntities.Move corpseGroundTravel(Vec3 p,Vec3 v,double w,double h){return live.corpseGroundTravel(p,v,w,h);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return live.fluid(p);}
        public List<BodyKinematics.Contact> blocks(Aabb b){return live.blocks(b);}
        public double groundFriction(Vec3 p){return live.groundFriction(p);}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){origins++;return live.surface(x,z);}
        public boolean spawnOriginOpen(calcite.game.BlockPos at){return false;}
        public boolean mobDrops(){return false;}
        public Optional<String> biome(calcite.game.BlockPos pos){biomeReads.add(pos);return live.biome(pos);}
    }
    private static void follow(LiveItemEntities owner){
        var at=new Vec3(48.5,64,8.5);
        owner.followSnowballs(PLAYER,900,new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),
                new Angles(0,0),Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false));
    }
    private static void phase(LiveItemEntities owner,Terrain t,String species,int tracked,int expectedCount,boolean corpse,
                              int expectedOrigins)throws Exception{
        follow(owner);t.biomeReads.clear();t.origins=0;var inhabited=new ArrayList<ChunkPos>();
        var random=new WorldgenRandom.Legacy(1806);
        long time=species.equals("cow")?400:401;
        owner.tickOwnedNatural(new TicketedStockLevel.SpawnCandidates(tracked,List.of(COL)),List.of(COL),
                Map.of(COL,1L),time,2,random,inhabited::add);
        var expected=new ArrayList<calcite.game.BlockPos>();
        if(corpse)expected.add(CORPSE_AT);
        for(int i=0;i<expectedCount-(corpse?1:0);i++)
            expected.add(new calcite.game.BlockPos(2+i%6,64,2+i/6%6));
        eq(t.biomeReads,expected);
        eq(t.origins,expectedOrigins);eq(inhabited,List.of(COL));
    }
    private static void run(Path root,StockSpawnSettings settings,String species,int tracked,boolean liveDeath,boolean old)throws Exception{
        Files.createDirectory(root);var disk=new ItemEntityAnvil(root);
        boolean creature=species.equals("cow");int cap=creature?10:70;float hp=creature?10F:20F;
        var rows=new ArrayList<CompoundTag>();
        rows.add(row(CORPSE,species,liveDeath?hp:0,liveDeath?0:19,8.5,8.5,false));
        for(int i=0;i<cap-1;i++)
            rows.add(row(new UUID(1806,10+i),species,hp,0,2.5+i%6,2.5+i/6%6,false));
        // Both persistent controls are excluded, before and after the dead body's removal.
        rows.add(row(new UUID(1806,200),species,hp,0,12.5,12.5,true));
        rows.add(row(new UUID(1806,201),species,0,19,13.5,13.5,true));
        disk.initializeIfAbsent(COL,rows,0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var blocks=level.editable(COL).orElseThrow().world();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                blocks.setBlock(x,62,z,stone);blocks.setBlock(x,63,z,stone);
            }
            var t=new Terrain(level);var owner=new LiveItemEntities(t,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            owner.spawnSettings(settings);owner.spawnRules(()->true,()->!creature);
            owner.naturalSpawn(event->{throw new AssertionError("closed origin spawned an entity");});
            owner.activate(COL);
            if(liveDeath){
                phase(owner,t,species,tracked,cap,true,0);
                var body=owner.mobViews().stream().filter(m->m.uuid().equals(CORPSE)).findFirst().orElseThrow();
                var strike=Objects.requireNonNull(owner.prepareMobStrike(owner.mobTarget(body.entity()).orElseThrow(),100,body.position()));
                strike.run();
                eq(owner.mobTarget(body.entity()).isEmpty(),true); // Alive query, intentionally different
            }
            phase(owner,t,species,tracked,cap,true,0);
            if(old)return;
            // The natural phase runs before body retirement. Every live
            // dying turn owns the slot, even after a physical checkpoint.
            int ticks=liveDeath?20:1;
            for(int i=1;i<ticks;i++){
                owner.tickAfterNatural(List.of(COL),Map.of(COL,1L),i,2);
                phase(owner,t,species,tracked,cap,true,0);
            }
            owner.flush(40,()->{});
            var before=disk.read(COL).entities().stream().filter(r->CORPSE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
            eq(before.children().get("Health"),new FloatTag(0));
            eq(((Number)calcite.game.EntityNumbers.shortOr(before.children().get("DeathTime"),0)).intValue(),19);
            owner.tickAfterNatural(List.of(COL),Map.of(COL,1L),ticks,2);
            phase(owner,t,species,tracked,cap-1,false,1);
            owner.flush(41,()->{});
            check(disk.read(COL).entities().stream().noneMatch(r->CORPSE.equals(LiveItemEntities.uuid(r.children().get("UUID")))),"dead mob remains in physical owner");
            // Reopen retains the released cap; no lifecycle event or cached
            // projection can recreate the corpse's count.
            owner.unload(COL);owner.activate(COL);
            phase(owner,t,species,tracked,cap-1,false,1);
        }
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        boolean old=Arrays.equals(args,new String[]{"--old-owner-probe"});
        Path tmp=Files.createTempDirectory("natural-corpse-cap");
        try{
            run(tmp.resolve("global"),settings,"cow",289,false,old);
            if(!old){
                run(tmp.resolve("local"),settings,"cow",578,true,false);
                run(tmp.resolve("monster-global"),settings,"zombie",289,false,false);
                run(tmp.resolve("monster-local"),settings,"zombie",578,false,false);
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("NaturalCorpsePopulationTest: real phase global/local cow/zombie cap, 20 death turns, spawn-cost read order, exact Anvil retirement/reopen and persistent exclusion");
    }
}

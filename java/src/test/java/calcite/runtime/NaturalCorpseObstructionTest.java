package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

/** Native blocksBuilding survives death until actual resident removal. */
public final class NaturalCorpseObstructionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 CENTER=new Vec3(8.5,-63,8.5),ZERO=new Vec3(0,0,0);
    private static final UUID BODY=new UUID(1806,1);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag corpse(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(BODY),
                "Pos",vec(CENTER.x(),CENTER.y(),CENTER.z()),"Motion",vec(0,0,0),
                "NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)1),
                "Health",new FloatTag(0),"DeathTime",new ShortTag((short)19),
                "Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0)))));
    }
    private static final class Terrain implements LiveItemEntities.World{
        final LiveItemPhysics live;
        Terrain(TicketedStockLevel level)throws Exception{live=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);}
        public boolean available(ChunkPos p){return live.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return live.move(p,v);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return live.fluid(p);}
        public double groundFriction(Vec3 p){return live.groundFriction(p);}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){return live.surface(x,z);}
        public boolean spawnOriginOpen(calcite.game.BlockPos at){return live.spawnOriginOpen(at);}
        public boolean spawnPosition(String type,calcite.game.BlockPos at){return live.spawnPosition(type,at);}
        public boolean canSpawnBody(calcite.game.BlockPos at,double w,double h){return live.canSpawnBody(at,w,h);}
        public boolean spawnFluidFree(Vec3 p,double w,double h){return live.spawnFluidFree(p,w,h);}
        public boolean myceliumBelow(calcite.game.BlockPos at){return live.myceliumBelow(at);}
        public Optional<String> biome(calcite.game.BlockPos at){return Optional.of("minecraft:mushroom_fields");}
        public Optional<List<String>> structureReferences(calcite.game.BlockPos at){return Optional.of(List.of());}
        public int light(calcite.game.BlockPos at,boolean sky){return sky?15:0;}
    }
    private static final class Tape implements RandomGenerator{
        int doubles,floats;
        public long nextLong(){throw new AssertionError("unexpected random");}
        public int nextInt(int n){if(n<=0)throw new AssertionError("bound "+n);return switch(n){case 16->8;case 2->1;default->0;};}
        public float nextFloat(){floats++;return .25F;}
        public double nextDouble(){doubles++;return .5;}
    }
    private static Snapshot player(Vec3 at,Mode mode,boolean alive){
        var body=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,false),body);
        return new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),profile,at,at,ZERO,0,0,0,false,0,true,false);
    }
    private static LiveResidentMobs owner(Terrain terrain,AtomicInteger ids){
        var m=new LiveResidentMobs(terrain,ids::incrementAndGet,()->new UUID(1806,100+ids.get()),new HashSet<>());
        m.bindBodySeeds(i->123000L+i);return m;
    }
    private static LiveNaturalSpawning natural(Terrain terrain,LiveResidentMobs mobs,StockSpawnSettings settings){
        var n=new LiveNaturalSpawning(terrain,mobs,settings);
        n.gate(event->{eq(event.type(),"minecraft:mooshroom");return true;});
        return n;
    }
    private static int attempt(LiveNaturalSpawning n,Tape tape)throws Exception{
        return n.attempt(COL,"creature",List.of(new Vec3(64,-63,8.5)),Set.of(COL),15,1,tape,at->{},new int[1]);
    }
    private static void install(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        var blocks=level.editable(COL).orElseThrow().world();
        int state=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:mycelium"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)blocks.setBlock(x,-64,z,state);
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        boolean old=Arrays.equals(args,new String[]{"--old-owner-probe"});
        var tmp=Files.createTempDirectory("natural-corpse-obstruction");
        try{
            var disk=new ItemEntityAnvil(tmp);disk.initializeIfAbsent(COL,List.of(corpse()),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                install(level);
                var terrain=new Terrain(level);var ids=new AtomicInteger();var mobs=owner(terrain,ids);
                var before=disk.read(COL);check(mobs.load(before.entities().getFirst(),COL),"corpse not admitted");
                var n=natural(terrain,mobs,settings);var tape=new Tape();
                int attempted=ids.get();int made=attempt(n,tape);
                eq(made,0); // same held spot: no new mob before corpse removal
                int bodies=ids.get()-attempted;
                var entries=settings.entries("minecraft:mushroom_fields","creature");
                eq(entries.size(),1);eq(entries.getFirst().type(),"minecraft:mooshroom");
                int pack=entries.getFirst().sample(new Tape());
                eq(bodies,3*pack);eq(tape.doubles,0);eq(tape.floats,3+bodies); // pack floats + yaw only
                System.out.println("Blocked constructors/yaw="+bodies+", pack floats=3, finalization doubles=0");
                eq(mobs.views().size(),1);eq(mobs.views().getFirst().health(),0F);
                if(args.length>0&&old)return;
                check(mobs.overlapsSpawn(CENTER,.25,.25),"corpse not spawn blocking");
                var edge=new Vec3(CENTER.x()+(double).9F/2+.125,CENTER.y(),CENTER.z());
                check(!mobs.overlapsSpawn(edge,.25,.25),"strict face contact should not block");
                check(!mobs.overlapsSpawn(CENTER,.25,.25,Set.of()),"withdrawn known corpse used outside the full cut");
                eq(disk.read(COL),before); // obstruction did not change the physical row
                mobs.tick(List.of(COL),List.of(),at->{},2,null);
                eq(mobs.views(),List.of());
                check(!mobs.overlapsSpawn(CENTER,.25,.25),"removed corpse still blocks");
                disk.write(Map.of(COL,before),Map.of(COL,mobs.save(COL)),1,()->{});
                eq(disk.read(COL).entities(),List.of());
            }
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                install(level);
                var terrain=new Terrain(level);var ids=new AtomicInteger();var mobs=owner(terrain,ids);
                var empty=disk.read(COL);eq(empty.entities(),List.of());
                var dead=new UUID(1806,2);
                mobs.follow(dead,90,player(CENTER,Mode.SURVIVAL,false));
                check(mobs.overlapsSpawn(CENTER,.25,.25),"present dead player must block spawn room");
                mobs.follow(dead,90,player(CENTER,Mode.SPECTATOR,false));
                check(!mobs.overlapsSpawn(CENTER,.25,.25),"spectating dead player incorrectly blocks");
                mobs.follow(dead,90,player(CENTER,Mode.SURVIVAL,false),-1,-1,ResidentHostileSight.PLAIN,"D",false);
                check(!mobs.overlapsSpawn(CENTER,.25,.25),"removed loaded player blocks");
                var tape=new Tape();int admitted=attempt(natural(terrain,mobs,settings),tape);
                eq(admitted,1);eq(tape.doubles,2);eq(mobs.views().size(),1);
                eq(mobs.views().getFirst().type(),"minecraft:mooshroom");
                disk.write(Map.of(COL,empty),Map.of(COL,mobs.save(COL)),2,()->{});
                eq(disk.read(COL).entities().size(),1);
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("NaturalCorpseObstructionTest: physical held spawn constructor/yaw then corpse refusal, no finalize RNG, strict contact, removed/dead player, retirement and reopened admission");
    }
}

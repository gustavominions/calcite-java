package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentSpawnRowsTest {
    private static final Vec3 STILL=new Vec3(0,0,0);
    private static final UUID ID=new UUID(3,4);
    private static final ChunkPos HOME=new ChunkPos(-1,0), NEXT=new ChunkPos(0,0);
    private static final class World implements LiveItemEntities.World {
        Vec3 next;
        public boolean available(ChunkPos column){return true;}
        public LiveItemEntities.Move move(Vec3 at,Vec3 speed){return new LiveItemEntities.Move(next==null?at:next,STILL,true);}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static Snapshot player(Mode mode,Vec3 pos){
        var p=new Physics(pos,STILL,true,false,false,false,null,false);
        return new Snapshot(p,new Angles(0,0),new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                pos,pos,STILL,0,0,0,false,0,true,false);
    }
    public static void main(String[] args)throws Exception{
        var world=new World();
        var ids=new AtomicInteger();
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->ID,new HashSet<>());
        var cow=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(ID),
                "Pos",new IntArrayTag(new int[]{-2,64,2}),"Age",new IntTag(-1)));
        check(mobs.load(cow,HOME));
        Aabb calf=mobs.ownerBox(ID);
        check(mobs.ownerBox(ID)==calf);
        var aboveCalf=new Vec3(-2,65,2);
        check(!mobs.overlapsSpawn(aboveCalf,.1,.1));
        mobs.tick(List.of(HOME),List.of(),at->{},2,null);
        var adult=mobs.ownerBox(ID);
        check(adult.maxY()>calf.maxY()&&mobs.overlapsSpawn(aboveCalf,.1,.1));
        check(mobs.ownerBox(ID)==adult);
        world.next=new Vec3(1,64,2);
        mobs.tick(List.of(HOME,NEXT),List.of(),at->{},2,null);
        check(!mobs.overlapsSpawn(aboveCalf,.1,.1));
        check(mobs.overlapsSpawn(world.next,.1,.1));
        mobs.unload(HOME);
        check(mobs.ownerBox(ID)!=null);
        mobs.unload(NEXT);
        check(mobs.ownerBox(ID)==null);

        var anchored=new java.util.HashMap<String,Tag>(cow.children());
        anchored.put("NoAI",new ByteTag((byte)1));
        anchored.put("Motion",new ListTag(6,List.of(new DoubleTag(.1),new DoubleTag(-.002),new DoubleTag(.003))));
        check(mobs.load(new CompoundTag(anchored),HOME));
        mobs.tick(List.of(HOME,NEXT),List.of(),at->{},2,null);
        var stayed=mobs.views().getFirst();
        check(stayed.position().equals(new Vec3(-2,64,2))&&!stayed.baby());
        check(stayed.velocity().equals(new Vec3(.1,0,.003)));
        mobs.unload(HOME);

        var id=new UUID(5,6);
        var observer=new Vec3(8,64,8);
        mobs.follow(id,12,player(Mode.SURVIVAL,observer));
        check(mobs.playerPositions().equals(List.of(observer))&&mobs.overlapsSpawn(observer,.1,.1));
        mobs.follow(id,12,player(Mode.SPECTATOR,observer));
        check(mobs.playerPositions().isEmpty()&&!mobs.overlapsSpawn(observer,.1,.1));
        mobs.follow(id,12,player(Mode.CREATIVE,observer));
        check(mobs.playerPositions().equals(List.of(observer)));
        mobs.forgetPlayer(12);
        check(!mobs.overlapsSpawn(observer,.1,.1));
    }
}

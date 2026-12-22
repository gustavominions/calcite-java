package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentPlayerTurnTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID PLAYER=new UUID(2,100);
    private static final Angles LOOK=new Angles(0,0);
    private static final Vec3 NEAR=new Vec3(2,64,2),FAR=new Vec3(2,260,2);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World,MovementCollisionWorld.Geometry {
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("noai travel");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb area,MovementCollisionWorld.Query q){return List.of();}
        public boolean isAir(Snapshot s,BlockPos pos){return true;}
    }
    private static CompoundTag zombie(int x,boolean persistent){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:zombie"),"UUID",LiveItemEntities.uuidTag(new UUID(1,x)),
                "Pos",new IntArrayTag(new int[]{x,64,2}),"Motion",new IntArrayTag(new int[3]),"NoAI",new ByteTag((byte)1),
                "PersistenceRequired",new ByteTag((byte)(persistent?1:0))));
    }
    private enum Change { NEAR_TO_FAR,FAR_TO_NEAR,FORGET,SPECTATE,JOIN }
    private static void check(int count,Change change)throws Exception{
        var dir=Files.createTempDirectory("resident-player-turn");
        try{
            var store=new ItemEntityAnvil(dir);
            boolean startsNear=change!=Change.FAR_TO_NEAR&&change!=Change.JOIN;
            store.initializeIfAbsent(COLUMN,List.of(zombie(2,!startsNear),zombie(3,false)),0,()->{});
            var world=new World();
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(world,store,ids::incrementAndGet,UUID::randomUUID);
            owner.activate(COLUMN);
            var movement=PreparedWorldPlay.residentMovement(world,s->{
                if(!s.awaitingTeleport())throw new AssertionError("position must be visible before client ack");
                owner.followSnowballs(PLAYER,100,s);
            });
            var player=new AuthoritativeMovement(movement,startsNear?NEAR:FAR,LOOK);
            player.markLoaded();
            if(change!=Change.JOIN)owner.followSnowballs(PLAYER,100,player.snapshot());
            for(int i=1;i<count;i++){
                var other=new AuthoritativeMovement(movement,new Vec3(300+i,64,2),LOOK);
                other.markLoaded();
                owner.followSnowballs(new UUID(2,100+i),100+i,other.snapshot());
            }
            var calls=new ArrayList<Integer>();
            owner.sunlight(at->{
                calls.add(at.x());
                if(at.x()==2)switch(change){
                    case NEAR_TO_FAR -> player.teleport(FAR,LOOK);
                    case FAR_TO_NEAR,JOIN -> player.teleport(NEAR,LOOK);
                    case FORGET -> owner.forgetPlayer(100);
                    case SPECTATE -> {
                        var old=player.snapshot().profile();
                        player.profile(new Profile(Mode.SPECTATOR,old.abilities(),old.posture(),old.body()));
                        owner.followSnowballs(PLAYER,100,player.snapshot());
                    }
                }
                return 0;
            });
            owner.tick(List.of(COLUMN),1,2);
            boolean endNear=change==Change.FAR_TO_NEAR||change==Change.JOIN;
            List<Integer> expected=endNear?List.of(2,3):List.of(2);
            var live=owner.mobViews().stream().map(m->(int)m.position().x()).toList();
            if(!calls.equals(expected)||!live.equals(expected))
                throw new AssertionError(change+" count="+count+" turns="+calls+" live="+live+" wanted="+expected);
            owner.flush(1,()->{});
            var saved=store.read(COLUMN).entities().stream().map(r->LiveItemEntities.uuid(r.children().get("UUID"))).toList();
            if(!saved.equals(expected.stream().map(i->new UUID(1,i)).toList()))throw new AssertionError(saved);
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void sameLevelOnly(){
        var updates=new ArrayList<Vec3>();
        var collision=PreparedWorldPlay.residentMovement(new World(),s->updates.add(s.position()));
        new AuthoritativeMovement(collision,FAR,LOOK).teleport(NEAR,LOOK);
        var crossing=new AuthoritativeMovement(collision,FAR,LOOK);
        crossing.markLoaded();
        crossing.changeRealm(collision,NEAR,LOOK);
        if(!updates.isEmpty())throw new AssertionError("initial and realm-change teleports aren't resident updates");
        var loaded=new AuthoritativeMovement(collision,FAR,LOOK);
        loaded.markLoaded();
        loaded.teleport(NEAR,LOOK);
        if(!updates.equals(List.of(NEAR)))throw new AssertionError(updates);
    }
    public static void main(String[] args)throws Exception{
        sameLevelOnly();
        var failures=new ArrayList<String>();
        for(int count:new int[]{12,13,14})for(var change:Change.values()){
            try{check(count,change);}catch(AssertionError failure){failures.add(failure.getMessage());}
        }
        if(!failures.isEmpty())throw new AssertionError(failures);
    }
}

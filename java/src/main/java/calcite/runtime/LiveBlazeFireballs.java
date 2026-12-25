package calcite.runtime;

import calcite.game.EntityNumbers;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Small fireballs fired by resident blazes, owned and saved with their current columns. */
final class LiveBlazeFireballs {
    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,float pitch) {}
    record Shot(long serial,Vec3 position,byte[] sound) {}
    private static final class Ball {
        final int id;
        final UUID uuid,owner;
        final CompoundTag original;
        final double power;
        Vec3 pos,velocity;
        float yaw,pitch;
        boolean leftOwner;
        Ball(int id,UUID uuid,UUID owner,CompoundTag original,Vec3 pos,Vec3 velocity,double power){
            this.id=id;this.uuid=uuid;this.owner=owner;this.original=original;
            this.pos=pos;this.velocity=velocity;this.power=power;
            leftOwner=EntityNumbers.byteOr(original.children().get("LeftOwner"),0)!=0;
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(id,uuid,pos,velocity,yaw,pitch);}
        CompoundTag save(){
            var fields=new LinkedHashMap<String,Tag>(original.children());
            fields.put("id",new StringTag("minecraft:small_fireball"));
            fields.put("UUID",LiveItemEntities.uuidTag(uuid));
            if(owner!=null)fields.put("Owner",LiveItemEntities.uuidTag(owner));
            if(leftOwner)fields.put("LeftOwner",new ByteTag((byte)1));else fields.remove("LeftOwner");
            fields.put("HasBeenShot",new ByteTag((byte)1));
            fields.put("Pos",vector(pos));fields.put("Motion",vector(velocity));
            fields.put("Rotation",new ResidentRotation(yaw,pitch).save());
            fields.put("acceleration_power",new DoubleTag(power));
            return new CompoundTag(fields);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    private final LiveResidentMobs mobs;
    private final Map<UUID,Ball> balls=new LinkedHashMap<>();
    private final ResidentTurns<Ball> turns=new ResidentTurns<>();
    private final ArrayDeque<Shot> shots=new ArrayDeque<>();
    private long shotSerial;
    LiveBlazeFireballs(LiveItemEntities.World world,IntSupplier ids,Supplier<UUID> uuids,
                       Set<ChunkPos> dirty,LiveResidentMobs mobs){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.mobs=mobs;
    }
    boolean load(CompoundTag root,ChunkPos column)throws IOException{
        var f=root.children();
        if(!new StringTag("minecraft:small_fireball").equals(f.get("id")))return false;
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));
        var velocity=LiveItemEntities.savedMotion(f.get("Motion"));
        var rotation=ResidentRotation.load(f.get("Rotation"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        double power=f.get("acceleration_power") instanceof DoubleTag d?d.value():.1;
        if(pos==null||velocity==null||rotation==null||uuid==null||!Double.isFinite(power)
                ||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        int id=ids.getAsInt();
        if(id<0||balls.containsKey(uuid))throw new IOException("duplicate small fireball identity");
        var ball=new Ball(id,uuid,LiveItemEntities.uuid(f.get("Owner")),root,pos,velocity,power);
        ball.yaw=rotation.yaw();ball.pitch=rotation.pitch();balls.put(uuid,ball);return true;
    }
    void launch(int attacker,UUID owner,Vec3 pos,Vec3 direction,float yaw,float pitch,boolean audible)throws IOException{
        double length=Math.sqrt(direction.x()*direction.x()+direction.y()*direction.y()+direction.z()*direction.z());
        var velocity=length<1e-5?new Vec3(0,0,0):
                new Vec3(direction.x()/length*.1,direction.y()/length*.1,direction.z()/length*.1);
        UUID uuid=uuids.get();int id=ids.getAsInt();
        if(uuid==null||id<0||balls.containsKey(uuid))throw new IOException("invalid small fireball identity");
        var ball=new Ball(id,uuid,owner,new CompoundTag(Map.of()),pos,velocity,.1);
        ball.yaw=yaw;ball.pitch=pitch;balls.put(uuid,ball);dirty.add(ball.column());
        if(audible){
            var sound=new PlaySoundPackets.At(new PlaySoundPackets.Direct("minecraft:entity.blaze.shoot",Optional.empty()),
                    PlaySoundPackets.Source.HOSTILE,PlaySoundPackets.Position.fromBlocks(pos.x(),pos.y(),pos.z()),
                    1,1,++shotSerial).encode();
            shots.addLast(new Shot(shotSerial,pos,sound));
            while(shots.size()>4096)shots.removeFirst();
        }
    }
    void tick(Set<ChunkPos> ticking,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate,
              Map<UUID,LiveResidentMobs.Player> players,LiveItemEntities owner)throws IOException{
        for(var ball:turns.snapshot(balls,relisted,Ball::column,b->ResidentTurns.section(b.pos.y()))){
            var from=ball.column();if(!ticking.contains(from))continue;
            var old=ball.velocity;
            double length=Math.sqrt(old.x()*old.x()+old.y()*old.y()+old.z()*old.z());
            double inertia=world.fluid(ball.pos)==LiveItemEntities.Fluid.WATER?.8:.95;
            double scale=(length<1e-5?1:1+ball.power/length)*inertia;
            var velocity=new Vec3(old.x()*scale,old.y()*scale,old.z()*scale);
            var end=new Vec3(ball.pos.x()+velocity.x(),ball.pos.y()+velocity.y(),ball.pos.z()+velocity.z());
            var block=world.traceProjectile(ball.pos,end);
            double nearest=block==null||block.missed()?Double.POSITIVE_INFINITY:fraction(ball.pos,end,block.point());
            UUID playerHit=null;var shooter=ball.leftOwner?null:ball.owner;
            var mob=mobs.trace(ball.pos,end,shooter);
            if(mob!=null&&mob.fraction()<nearest){nearest=mob.fraction();}
            else mob=null;
            for(var entry:players.entrySet()){
                if(!ball.leftOwner&&entry.getKey().equals(ball.owner))continue;
                double t=LiveSnowballs.fraction(ball.pos,end,entry.getValue().box().inflate(.3,.3,.3));
                if(t>=0&&t<nearest){nearest=t;playerHit=entry.getKey();mob=null;}
            }
            if(nearest!=Double.POSITIVE_INFINITY){
                if(playerHit!=null){
                    int attacker=mobs.entityId(ball.owner);
                    mobs.fireballPlayerHit(attacker>=0?attacker:ball.id,ball.id,playerHit,ball.pos);
                }else if(mob!=null)mobs.fireballHit(mob.uuid(),ball.pos,owner);
                else if(block!=null&&!block.missed()&&!block.border())world.ignite(block.block(),block.face());
                dirty.add(from);balls.remove(ball.uuid);continue;
            }
            var to=ChunkPos.containing(end.x(),end.z());
            if(!world.available(to)||end.y()<world.minY()-64){
                dirty.add(from);balls.remove(ball.uuid);continue;
            }
            if(!from.equals(to))activate.at(to);
            ball.pos=end;ball.velocity=velocity;
            double horizontal=Math.hypot(velocity.x(),velocity.z());
            if(length>1e-5){
                ball.yaw=turn(ball.yaw,(float)Math.toDegrees(Math.atan2(velocity.x(),velocity.z())));
                ball.pitch=turn(ball.pitch,(float)Math.toDegrees(Math.atan2(velocity.y(),horizontal)));
            }
            if(!ball.leftOwner){
                var ownerBox=mobs.ownerBox(ball.owner);
                ball.leftOwner=ownerBox==null||!ownerBox.intersects(new calcite.game.Aabb(
                        end.x()-1,end.y()-1,end.z()-1,end.x()+1,end.y()+1,end.z()+1));
            }
            dirty.add(from);dirty.add(to);
        }
    }
    private static double fraction(Vec3 a,Vec3 b,Vec3 p){
        double x=b.x()-a.x(),y=b.y()-a.y(),z=b.z()-a.z(),n=x*x+y*y+z*z;
        return n==0?0:Math.max(0,Math.min(1,((p.x()-a.x())*x+(p.y()-a.y())*y+(p.z()-a.z())*z)/n));
    }
    private static float turn(float old,float target){
        while(target-old< -180)old-=360;
        while(target-old>=180)old+=360;
        return old+.2f*(target-old);
    }
    List<View> views(){return balls.values().stream().map(Ball::view).toList();}
    List<Shot> shots(){return List.copyOf(shots);}
    DirtyEntityRows indexedSave(java.util.Set<ChunkPos> columns) {
        return DirtyEntityRows.group(balls.values(),columns,Ball::column,Ball::save);
    }
    List<CompoundTag> save(ChunkPos pos){
        return balls.values().stream().filter(b->b.column().equals(pos)).map(Ball::save).toList();
    }
    void unload(ChunkPos pos){balls.values().removeIf(b->b.column().equals(pos));}
    private static ListTag vector(Vec3 p){
        return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));
    }
}

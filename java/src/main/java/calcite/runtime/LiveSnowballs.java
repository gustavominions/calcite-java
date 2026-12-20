package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.EntityNumbers;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Saved snowballs, advanced by the same dimension turn as loose items. */
final class LiveSnowballs {
    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,Stack stack,float yaw,float pitch,boolean noGravity) {}
    record Burst(long serial,int entity,Vec3 position,boolean impact,float pitch) {}
    private static final class Ball {
        final int id;final UUID uuid,owner;final CompoundTag original;final Stack stack;
        final boolean noGravity;
        Vec3 pos,velocity;float yaw,pitch;int age;
        boolean inWater;
        Ball(int id,UUID uuid,UUID owner,CompoundTag original,Stack stack,Vec3 pos,Vec3 velocity,int age){
            this.id=id;this.uuid=uuid;this.owner=owner;this.original=original;this.stack=stack;
            this.pos=pos;this.velocity=velocity;this.age=age;
            noGravity=EntityNumbers.byteOr(original.children().get("NoGravity"),0)!=0;
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(id,uuid,pos,velocity,stack,yaw,pitch,noGravity);}
        CompoundTag save()throws IOException{
            var f=new LinkedHashMap<String,Tag>(original.children());
            f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
            if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
            f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
            f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
            f.put("Item",StockItemData.toSavedPlay(stack));f.put("life",new IntTag(age));
            if(noGravity)f.put("NoGravity",new ByteTag((byte)1));else f.remove("NoGravity");
            return new CompoundTag(f);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Ball> balls=new LinkedHashMap<>();
    private final ResidentTurns<Ball> turns=new ResidentTurns<>();
    private record Player(int entity,Aabb box,boolean creative) {}
    private final Map<UUID,Player> players=new LinkedHashMap<>();
    private final LiveResidentMobs mobs;
    private java.util.function.Predicate<LiveItemEntities.ProjectileImpact> impactGate=ignored->true;
    private final ArrayDeque<Burst> bursts=new ArrayDeque<>();
    private long serial;
    LiveSnowballs(LiveItemEntities.World world,IntSupplier ids,Supplier<UUID> uuids,Set<ChunkPos> dirty,LiveResidentMobs mobs){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.mobs=mobs;
    }
    void impactGate(java.util.function.Predicate<LiveItemEntities.ProjectileImpact> gate){impactGate=Objects.requireNonNull(gate);}
    boolean load(CompoundTag root,ChunkPos column)throws IOException{
        var f=root.children();
        if(!new StringTag("minecraft:snowball").equals(f.get("id"))||!(f.get("Item") instanceof CompoundTag item))return false;
        var stack=StockItemData.fromSavedPlay(item).stack();
        var pos=LiveItemEntities.vector(f.get("Pos"));var vel=LiveItemEntities.vector(f.get("Motion"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(stack==null||!StockItemData.name(stack.item()).equals("minecraft:snowball")||pos==null||vel==null
                ||uuid==null||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        int id=ids.getAsInt();if(id<0||balls.containsKey(uuid))throw new IOException("duplicate snowball identity");
        var ball=new Ball(id,uuid,LiveItemEntities.uuid(f.get("Owner")),root,stack,pos,vel,
                f.get("life") instanceof IntTag n?n.value():0);
        if(f.get("Rotation") instanceof ListTag r&&r.elements().size()==2&&r.elements().get(0) instanceof FloatTag y
                &&r.elements().get(1) instanceof FloatTag p){ball.yaw=y.value();ball.pitch=p.value();}
        balls.put(uuid,ball);return true;
    }
    boolean launch(UUID owner,Stack held,AuthoritativeMovement.Snapshot player,java.util.random.RandomGenerator random)throws IOException{
        var p=player.position();var b=player.profile().body();
        var at=new Vec3(p.x(),p.y()+b.pose().eyeHeight(b.scale())-.1,p.z());
        var column=ChunkPos.containing(at.x(),at.z());
        if(!world.available(column)||!StockItemData.name(held.item()).equals("minecraft:snowball"))return false;
        var stack=new Stack(held.item(),1,held.patch());
        if(StockItemData.toSavedPlay(stack)==null)return false;
        double yaw=Math.toRadians(player.facing().yaw()),pitch=Math.toRadians(player.facing().pitch());
        double x=-Math.sin(yaw)*Math.cos(pitch)+random.nextGaussian()*.0075;
        double y=-Math.sin(pitch)+random.nextGaussian()*.0075;
        double z=Math.cos(yaw)*Math.cos(pitch)+random.nextGaussian()*.0075;
        double scale=1.5/Math.sqrt(x*x+y*y+z*z);
        var inherited=player.physics().velocity();
        var velocity=new Vec3(x*scale+inherited.x(),y*scale+(player.physics().onGround()?0:inherited.y()),z*scale+inherited.z());
        UUID uuid=uuids.get();int id=ids.getAsInt();
        if(id<0||uuid==null||balls.containsKey(uuid))throw new IOException("invalid snowball identity");
        var ball=new Ball(id,uuid,owner,new CompoundTag(Map.of()),stack,at,velocity,0);
        ball.yaw=player.facing().yaw();ball.pitch=player.facing().pitch();
        balls.put(uuid,ball);dirty.add(column);
        event(id,at,false,0.4f/(random.nextFloat()*.4f+.8f));
        return true;
    }
    void follow(UUID id,int entity,AuthoritativeMovement.Snapshot player){
        if(player.loaded()&&player.profile().body().alive())
            players.put(id,new Player(entity,player.box().inflate(.3,.3,.3),
                    player.profile().mode()==AuthoritativeMovement.Mode.CREATIVE));
    }
    void forgetPlayer(int entity){players.values().removeIf(player->player.entity()==entity);}
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate)throws IOException{
        var ticking=Set.copyOf(active);
        for(var ball:turns.snapshot(balls,relisted,Ball::column,body->ResidentTurns.section(body.pos.y()))){
            var from=ball.column();if(!ticking.contains(from))continue;
            double inertia=ball.inWater?.8F:.99F;
            var previous=ball.velocity;
            var v=new Vec3(previous.x()*inertia,(previous.y()-(ball.noGravity?0:.03))*inertia,previous.z()*inertia);
            var end=new Vec3(ball.pos.x()+v.x(),ball.pos.y()+v.y(),ball.pos.z()+v.z());
            var block=world.traceProjectile(ball.pos,end);
            double nearest=block!=null&&!block.missed()?fractionAlong(ball.pos,end,block.point()):Double.POSITIVE_INFINITY;
            Integer entity=null;UUID mobId=null;calcite.game.BlockPos blockPos=nearest==Double.POSITIVE_INFINITY?null:block.block();
            for(var player:players.entrySet()){
                if(ball.age<5&&player.getKey().equals(ball.owner))continue;
                double t=fraction(ball.pos,end,player.getValue().box());
                if(t>=0&&t<nearest){nearest=t;entity=player.getValue().entity();mobId=null;blockPos=null;}
            }
            var mob=mobs.trace(ball.pos,end);
            if(mob!=null&&mob.fraction()<nearest){
                nearest=mob.fraction();entity=mob.entity();mobId=mob.uuid();blockPos=null;
            }
            boolean hit=nearest!=Double.POSITIVE_INFINITY;
            if(hit){
                var event=new LiveItemEntities.ProjectileImpact(ball.id,ball.uuid,entity,blockPos);
                if(impactGate.test(event)){
                    ball.pos=new Vec3(ball.pos.x()+v.x()*nearest,ball.pos.y()+v.y()*nearest,ball.pos.z()+v.z()*nearest);
                    var shooter=players.get(ball.owner);
                    if(mobId!=null)mobs.snowball(mobId,shooter!=null&&shooter.creative());
                    impact(ball,from);continue;
                }
            }
            var to=ChunkPos.containing(end.x(),end.z());
            if(!world.available(to)){impact(ball,from);continue;}
            if(!from.equals(to))activate.at(to);
            ball.pos=end;
            ball.velocity=v;
            ball.inWater=world.fluid(ball.pos)==LiveItemEntities.Fluid.WATER;
            double horizontal=Math.hypot(v.x(),v.z());
            ball.yaw=turn(ball.yaw,(float)Math.toDegrees(Math.atan2(v.x(),v.z())));
            ball.pitch=turn(ball.pitch,(float)Math.toDegrees(Math.atan2(v.y(),horizontal)));
            ball.age++;dirty.add(from);dirty.add(to);
            if(ball.pos.y()<world.minY()-64)impact(ball,from);
        }
        players.clear();
    }
    private void impact(Ball ball,ChunkPos from){
        dirty.add(from);balls.remove(ball.uuid);event(ball.id,ball.pos,true,1);
    }
    private void event(int id,Vec3 pos,boolean impact,float pitch){
        bursts.addLast(new Burst(++serial,id,pos,impact,pitch));
        while(bursts.size()>4096)bursts.removeFirst();
    }
    static double fraction(Vec3 a,Vec3 b,Aabb box){
        double[] start={a.x(),a.y(),a.z()},delta={b.x()-a.x(),b.y()-a.y(),b.z()-a.z()};
        double[] lo={box.minX(),box.minY(),box.minZ()},hi={box.maxX(),box.maxY(),box.maxZ()};
        double enter=0,exit=1;
        for(int i=0;i<3;i++){
            if(Math.abs(delta[i])<1e-9){if(start[i]<lo[i]||start[i]>hi[i])return -1;continue;}
            double x=(lo[i]-start[i])/delta[i],y=(hi[i]-start[i])/delta[i];
            enter=Math.max(enter,Math.min(x,y));exit=Math.min(exit,Math.max(x,y));
            if(enter>exit)return -1;
        }
        return enter;
    }
    private static double fractionAlong(Vec3 a,Vec3 b,Vec3 p){
        double x=b.x()-a.x(),y=b.y()-a.y(),z=b.z()-a.z(),length=x*x+y*y+z*z;
        return length==0?0:Math.max(0,Math.min(1,((p.x()-a.x())*x+(p.y()-a.y())*y+(p.z()-a.z())*z)/length));
    }
    private static float turn(float old,float target){
        float delta=(target-old)%360;if(delta>=180)delta-=360;if(delta< -180)delta+=360;return old+delta*.2f;
    }
    List<View> views(){return balls.values().stream().map(Ball::view).toList();}
    List<Burst> bursts(){return List.copyOf(bursts);}
    List<CompoundTag> save(ChunkPos pos)throws IOException{
        var out=new ArrayList<CompoundTag>();
        for(var ball:balls.values())if(ball.column().equals(pos))out.add(ball.save());
        return out;
    }
    void unload(ChunkPos pos){balls.values().removeIf(b->b.column().equals(pos));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

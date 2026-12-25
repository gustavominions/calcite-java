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
        boolean inWater,leftOwner;
        Ball(int id,UUID uuid,UUID owner,CompoundTag original,Stack stack,Vec3 pos,Vec3 velocity,int age){
            this.id=id;this.uuid=uuid;this.owner=owner;this.original=original;this.stack=stack;
            this.pos=pos;this.velocity=velocity;this.age=age;
            noGravity=EntityNumbers.byteOr(original.children().get("NoGravity"),0)!=0;
            leftOwner=EntityNumbers.byteOr(original.children().get("LeftOwner"),0)!=0;
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(id,uuid,pos,velocity,stack,yaw,pitch,noGravity);}
        CompoundTag save()throws IOException{
            var f=new LinkedHashMap<String,Tag>(original.children());
            f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
            if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
            if(leftOwner)f.put("LeftOwner",new ByteTag((byte)1));else f.remove("LeftOwner");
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
    private record Player(int entity,Aabb box,boolean creative,boolean riding) {}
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
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));var vel=LiveItemEntities.savedMotion(f.get("Motion"));
        var rotation=ResidentRotation.load(f.get("Rotation"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(stack==null||!StockItemData.name(stack.item()).equals("minecraft:snowball")||pos==null||vel==null
                ||rotation==null||uuid==null||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        int id=ids.getAsInt();if(id<0||balls.containsKey(uuid))throw new IOException("duplicate snowball identity");
        var ball=new Ball(id,uuid,LiveItemEntities.uuid(f.get("Owner")),root,stack,pos,vel,
                f.get("life") instanceof IntTag n?n.value():0);
        ball.yaw=rotation.yaw();ball.pitch=rotation.pitch();
        balls.put(uuid,ball);return true;
    }
    boolean launch(UUID owner,Stack held,AuthoritativeMovement.Snapshot player,java.util.random.RandomGenerator random)throws IOException{
        var p=player.position();var b=player.profile().body();
        var at=new Vec3(p.x(),p.y()+b.pose().eyeHeight(b.scale())-.1F,p.z());
        var column=ChunkPos.containing(at.x(),at.z());
        if(!world.available(column)||!StockItemData.name(held.item()).equals("minecraft:snowball"))return false;
        var stack=new Stack(held.item(),1,held.patch());
        if(StockItemData.toSavedPlay(stack)==null)return false;
        float soundPitch=.4F/(random.nextFloat()*.4F+.8F);
        float yaw=player.facing().yaw()*.017453292F, pitch=player.facing().pitch()*.017453292F;
        float across=tableCos(pitch);
        double x=-tableSin(yaw)*across,y=-tableSin(pitch),z=tableCos(yaw)*across;
        double length=Math.sqrt(x*x+y*y+z*z);
        if(length<1e-5)x=y=z=0;
        else{x/=length;y/=length;z/=length;}
        x=(x+spread(random))*1.5;
        y=(y+spread(random))*1.5;
        z=(z+spread(random))*1.5;
        var inherited=player.knownMovement();
        var velocity=new Vec3(x+inherited.x(),y+(player.physics().onGround()?0:inherited.y()),z+inherited.z());
        UUID uuid=uuids.get();int id=ids.getAsInt();
        if(id<0||uuid==null||balls.containsKey(uuid))throw new IOException("invalid snowball identity");
        var ball=new Ball(id,uuid,owner,new CompoundTag(Map.of()),stack,at,velocity,0);
        ball.yaw=launchAngle(x,z);ball.pitch=launchAngle(y,Math.sqrt(x*x+z*z));
        balls.put(uuid,ball);dirty.add(column);
        event(id,p,false,soundPitch);
        return true;
    }
    private static final double SINE_SCALE=10430.378350470453,FRAC_BIAS=0x1.0p44;
    private static double spread(java.util.random.RandomGenerator random){
        return .0172275*(random.nextDouble()-random.nextDouble());
    }
    private static float tableSin(double angle){
        float value=sinStep((long)(Math.abs(angle)*SINE_SCALE+.5));
        return angle>=0?value:-value;
    }
    private static float tableCos(double angle){return sinStep((long)(Math.abs(angle)*SINE_SCALE+16384+.5));}
    private static float sinStep(long index){
        int step=(int)index&65535;
        return switch(step){case 0,32768->0F;case 16384->1F;case 49152->-1F;default->(float)StrictMath.sin(step/SINE_SCALE);};
    }
    private static float launchAngle(double y,double x){
        double length2=x*x+y*y;
        if(Double.isNaN(length2))return Float.NaN;
        boolean nx=x<0,ny=y<0;
        if(nx)x=-x;
        if(ny)y=-y;
        boolean steep=y>x;
        if(steep){double swap=x;x=y;y=swap;}
        double q=Double.longBitsToDouble(6910469410427058090L-(Double.doubleToRawLongBits(length2)>>1));
        double inverse=q*(1.5-.5*length2*q*q);
        x*=inverse;y*=inverse;
        double yp=FRAC_BIAS+y;
        int step=(int)Double.doubleToRawLongBits(yp);
        if(step<0||step>256)return 0;
        double phi=StrictMath.asin(step/256.0);
        double delta=y*StrictMath.cos(phi)-x*(yp-FRAC_BIAS);
        double angle=phi+(6+delta*delta)*delta*(1.0/6.0);
        if(steep)angle=Math.PI/2-angle;
        if(nx)angle=Math.PI-angle;
        return (float)((ny?-angle:angle)*57.2957763671875);
    }
    void follow(UUID id,int entity,AuthoritativeMovement.Snapshot player){
        var mode=player.profile().mode();
        if(player.loaded()&&player.profile().body().alive()&&mode!=AuthoritativeMovement.Mode.SPECTATOR)
            players.put(id,new Player(entity,player.box(),mode==AuthoritativeMovement.Mode.CREATIVE,
                    player.profile().posture().riding()));
        else players.remove(id);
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
            var shooter=players.get(ball.owner);
            for(var player:players.entrySet()){
                var target=player.getValue();
                if(!ball.leftOwner&&player.getKey().equals(ball.owner)&&(!target.riding()||ball.age<5))continue;
                double t=fraction(ball.pos,end,target.box().inflate(.3,.3,.3));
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
            double horizontal=Math.sqrt(v.x()*v.x()+v.z()*v.z());
            ball.pitch=turn(ball.pitch,launchAngle(v.y(),horizontal));
            ball.yaw=turn(ball.yaw,launchAngle(v.x(),v.z()));
            if(!ball.leftOwner&&(shooter==null||!shooter.riding()&&!ownerReach(end,v).intersects(shooter.box())))
                ball.leftOwner=true;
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
    private static Aabb ownerReach(Vec3 pos,Vec3 velocity){
        return new Aabb(pos.x()-.125,pos.y(),pos.z()-.125,pos.x()+.125,pos.y()+.25,pos.z()+.125)
                .sweep(velocity.x(),velocity.y(),velocity.z()).inflate(1,1,1);
    }
    private static float turn(float old,float target){
        while(target-old< -180F)old-=360F;
        while(target-old>=180F)old+=360F;
        return old+.2F*(target-old);
    }
    List<View> views(){return balls.values().stream().map(Ball::view).toList();}
    List<Burst> bursts(){return List.copyOf(bursts);}
    DirtyEntityRows indexedSave(java.util.Set<ChunkPos> columns) {
        return DirtyEntityRows.group(balls.values(),columns,Ball::column,Ball::save);
    }
    List<CompoundTag> save(ChunkPos pos)throws IOException{
        var out=new ArrayList<CompoundTag>();
        for(var ball:balls.values())if(ball.column().equals(pos))out.add(ball.save());
        return out;
    }
    void unload(ChunkPos pos){balls.values().removeIf(b->b.column().equals(pos));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

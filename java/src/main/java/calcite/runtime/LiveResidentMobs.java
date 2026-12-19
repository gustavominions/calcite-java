package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;

/** Supported saved living residents. Unknown types stay in the entity sidecar untouched. */
final class LiveResidentMobs {
    record Type(double width,double height,float health,boolean flying) {}
    private static final Map<String,Type> TYPES=Map.of(
            "minecraft:cow",new Type(.9,1.4,10,false),
            "minecraft:pig",new Type(.9,.9,10,false),
            "minecraft:sheep",new Type(.9,1.3,8,false),
            "minecraft:chicken",new Type(.4,.7,4,false),
            "minecraft:zombie",new Type(.6,1.95,20,false),
            "minecraft:blaze",new Type(.6,1.8,20,true));
    record View(int entity,UUID uuid,String type,Vec3 position,Vec3 velocity,float yaw,boolean ground,
                float health,int color) {}
    record Hit(int entity,UUID uuid,double fraction) {}
    record Target(int entity,UUID uuid,String type,Vec3 position,Aabb box,float health,int color,boolean sheared) {}
    record Attack(long serial,int attacker,UUID target,Vec3 position,float damage) {}
    record Spawn(int entity,UUID uuid,String type,Vec3 position,float yaw,int color) {}
    private record Player(int entity,Vec3 position,Aabb box) {}
    private static final class Mob {
        final int id;final UUID uuid;final String name;final Type type;final CompoundTag original;final int color;
        Vec3 pos,velocity;float yaw,health;boolean ground;int age,death,wander,noAction;
        double dx,dz;
        UUID target;
        int repath,attackDelay;
        ArrayDeque<calcite.game.BlockPos> path=new ArrayDeque<>();
        Mob(int id,UUID uuid,String name,Type type,CompoundTag original,Vec3 pos,Vec3 velocity,float health,int color){
            this.id=id;this.uuid=uuid;this.name=name;this.type=type;this.original=original;
            this.pos=pos;this.velocity=velocity;this.health=health;this.color=color;
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        boolean hostile(){return name.equals("minecraft:zombie")||name.equals("minecraft:blaze");}
        boolean persistent(){
            var f=original.children();
            return f.get("PersistenceRequired") instanceof ByteTag p&&p.value()!=0
                    ||f.containsKey("Leash")||f.containsKey("leash")||f.containsKey("Vehicle");
        }
        Aabb box(){double w=type.width()/2;return new Aabb(pos.x()-w,pos.y(),pos.z()-w,pos.x()+w,pos.y()+type.height(),pos.z()+w);}
        View view(){return new View(id,uuid,name,pos,velocity,yaw,ground,health,color);}
        CompoundTag save(){
            var f=new LinkedHashMap<String,Tag>(original.children());
            f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
            f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))));
            f.put("Health",new FloatTag(health));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
            f.put("DeathTime",new ShortTag((short)death));
            return new CompoundTag(f);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final java.util.function.Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Mob> mobs=new LinkedHashMap<>();
    private final ArrayDeque<Integer> deaths=new ArrayDeque<>();
    private final Map<UUID,Player> players=new LinkedHashMap<>();
    private final Map<UUID,Player> nearbyPlayers=new LinkedHashMap<>();
    private final ArrayDeque<Attack> attacks=new ArrayDeque<>();
    private final LiveMobNavigation navigation;
    private long serial;
    LiveResidentMobs(LiveItemEntities.World world,IntSupplier ids,java.util.function.Supplier<UUID> uuids,Set<ChunkPos> dirty){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.navigation=new LiveMobNavigation(world);
    }
    static Type type(String name){return TYPES.get(name);}
    Spawn reserve(String name,Vec3 pos,float yaw,int color)throws IOException{
        if(type(name)==null)return null;
        UUID uuid=uuids.get();int id=ids.getAsInt();
        if(uuid==null||id<0||mobs.containsKey(uuid))throw new IOException("invalid spawned mob identity");
        return new Spawn(id,uuid,name,pos,yaw,color);
    }
    boolean spawn(Spawn spawn){
        String name=spawn.type();Vec3 pos=spawn.position();float yaw=spawn.yaw();int color=spawn.color();
        UUID uuid=spawn.uuid();int id=spawn.entity();var type=type(name);
        if(type==null||mobs.containsKey(uuid))throw new IllegalStateException("reserved mob changed");
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag(name));fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",vector(pos));fields.put("Motion",vector(new Vec3(0,0,0)));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))));
        fields.put("Health",new FloatTag(type.health()));fields.put("PersistenceRequired",new ByteTag((byte)0));
        fields.put("OnGround",new ByteTag((byte)1));fields.put("Age",new IntTag(0));
        if(name.equals("minecraft:sheep"))fields.put("Color",new ByteTag((byte)color));
        var m=new Mob(id,uuid,name,type,new CompoundTag(fields),pos,new Vec3(0,0,0),type.health(),color);
        m.yaw=yaw;m.ground=true;mobs.put(uuid,m);dirty.add(m.column());return true;
    }
    List<Vec3> playerPositions(){return nearbyPlayers.values().stream().map(Player::position).toList();}
    long count(String category,StockSpawnSettings settings){
        return mobs.values().stream().filter(m->m.health>0&&category.equals(settings.category(m.name))
                &&!m.persistent()).count();
    }
    boolean load(CompoundTag root,ChunkPos column)throws IOException{
        var f=root.children();
        if(!(f.get("id") instanceof StringTag name))return false;
        Type type=TYPES.get(name.value());
        if(type==null||f.get("Age") instanceof IntTag a&&a.value()<0
                ||f.get("IsBaby") instanceof ByteTag baby&&baby.value()!=0)return false;
        var pos=LiveItemEntities.vector(f.get("Pos"));var vel=LiveItemEntities.vector(f.get("Motion"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(pos==null||vel==null||uuid==null||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        float health=f.get("Health") instanceof FloatTag n?n.value():type.health();
        if(!Float.isFinite(health)||health<=0)return false;
        int id=ids.getAsInt();if(id<0||mobs.containsKey(uuid))throw new IOException("duplicate resident mob");
        int color=f.get("Color") instanceof ByteTag c?Byte.toUnsignedInt(c.value())&15:0;
        var mob=new Mob(id,uuid,name.value(),type,root,pos,vel,health,color);
        if(f.get("Rotation") instanceof ListTag r&&!r.elements().isEmpty()&&r.elements().getFirst() instanceof FloatTag yaw)mob.yaw=yaw.value();
        mob.ground=f.get("OnGround") instanceof ByteTag g&&g.value()!=0;
        mobs.put(uuid,mob);return true;
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player){
        var mode=player.profile().mode();
        if(player.loaded()&&!player.awaitingTeleport()&&player.profile().body().alive()
                &&mode!=calcite.game.AuthoritativeMovement.Mode.SPECTATOR)
            nearbyPlayers.put(id,new Player(entity,player.position(),player.box()));
        if(player.loaded()&&!player.awaitingTeleport()&&player.profile().body().alive()
                &&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE
                &&mode!=calcite.game.AuthoritativeMovement.Mode.SPECTATOR)
            players.put(id,new Player(entity,player.position(),player.box()));
    }
    List<Attack> attacks(){return List.copyOf(attacks);}
    void tick(Collection<ChunkPos> active,LiveExperienceOrbs.Activate activate,int difficulty)throws IOException{
        var ticking=Set.copyOf(active);
        for(var m:List.copyOf(mobs.values())){
            var from=m.column();if(!ticking.contains(from))continue;
            if(m.health<=0){
                dirty.add(from);
                if(++m.death>=20){mobs.remove(m.uuid);deaths.addLast(m.id);while(deaths.size()>4096)deaths.removeFirst();}
                continue;
            }
            if(despawn(m,difficulty)){
                mobs.remove(m.uuid);dirty.add(from);continue;
            }
            boolean pursuing=m.name.equals("minecraft:zombie")&&difficulty>0&&pursue(m);
            if(!pursuing&&m.wander--<=0){
                long seed=m.uuid.getLeastSignificantBits()^((long)m.age*0x9e3779b97f4a7c15L);
                var random=new Random(seed);
                m.wander=40+random.nextInt(100);
                double angle=random.nextDouble()*Math.PI*2;
                double speed=random.nextInt(3)==0?0:.07;
                m.dx=Math.cos(angle)*speed;m.dz=Math.sin(angle)*speed;
                if(speed>0)m.yaw=(float)Math.toDegrees(Math.atan2(-m.dx,m.dz));
            }
            var v=m.velocity;
            double vy=m.type.flying()?Math.max(-.12,Math.min(.08,v.y()*.8+.015*Math.sin(m.age*.1))):v.y()-.08;
            if(pursuing&&m.ground&&!m.path.isEmpty()&&m.path.getFirst().y()>Math.floor(m.pos.y()+.01))vy=.42;
            var ask=new Vec3(v.x()*.5+m.dx,vy,v.z()*.5+m.dz);
            var moved=world.moveBody(m.pos,ask,m.type.width(),m.type.height());
            var to=ChunkPos.containing(moved.position().x(),moved.position().z());
            if(!world.available(to)){m.velocity=new Vec3(0,0,0);continue;}
            if(!from.equals(to))activate.at(to);
            m.pos=moved.position();m.ground=moved.onGround();
            var mv=moved.velocity();
            m.velocity=new Vec3(mv.x()*.91,m.ground?0:mv.y()*.98,mv.z()*.91);
            m.age++;dirty.add(from);dirty.add(to);
            if(m.pos.y()<world.minY()-64){mobs.remove(m.uuid);deaths.addLast(m.id);}
        }
        players.clear();nearbyPlayers.clear();
    }
    private boolean despawn(Mob mob,int difficulty){
        if(difficulty==0&&mob.hostile())return true;
        if(mob.noAction<Integer.MAX_VALUE)mob.noAction++;
        double nearest=Double.POSITIVE_INFINITY;
        for(var player:nearbyPlayers.values()){
            var p=player.position();
            double dx=p.x()-mob.pos.x(),dy=p.y()-mob.pos.y(),dz=p.z()-mob.pos.z();
            nearest=Math.min(nearest,dx*dx+dy*dy+dz*dz);
        }
        if(!Double.isFinite(nearest))return false;
        if(nearest<32*32)mob.noAction=0;
        if(!mob.hostile()||mob.persistent())return false;
        if(nearest>128*128)return true;
        return mob.noAction>600&&nearest>32*32
                &&java.util.concurrent.ThreadLocalRandom.current().nextInt(800)==0;
    }
    private boolean pursue(Mob mob){
        if(mob.attackDelay>0)mob.attackDelay--;
        Player target=players.get(mob.target);
        if(target!=null&&distance(mob.pos,target.position())>24)target=null;
        if(target==null){
            mob.target=null;
            double best=16;
            for(var entry:players.entrySet()){
                var p=entry.getValue();double d=distance(mob.pos,p.position());
                if(d<best&&canSee(mob,p)){best=d;target=p;mob.target=entry.getKey();}
            }
        }
        if(target==null){if(mob.target!=null)mob.dx=mob.dz=0;mob.target=null;mob.path.clear();return false;}
        double dx=target.position().x()-mob.pos.x(),dz=target.position().z()-mob.pos.z();
        if(mob.box().inflate(1.0,.3,1.0).intersects(target.box())&&canSee(mob,target)){
            mob.dx=mob.dz=0;mob.path.clear();
            mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            if(mob.attackDelay<=0){
                mob.attackDelay=20;
                attacks.addLast(new Attack(++serial,mob.id,mob.target,mob.pos,3));
                while(attacks.size()>4096)attacks.removeFirst();
            }
            return true;
        }
        if(mob.repath--<=0||mob.path.isEmpty()){
            mob.path=navigation.path(mob.pos,target.position(),mob.type.width(),mob.type.height());
            mob.repath=10;
        }
        while(!mob.path.isEmpty()){
            var next=mob.path.getFirst();double nx=next.x()+.5-mob.pos.x(),nz=next.z()+.5-mob.pos.z();
            if(nx*nx+nz*nz>.18)break;
            mob.path.removeFirst();
        }
        if(mob.path.isEmpty()){mob.dx=mob.dz=0;return true;}
        var next=mob.path.getFirst();dx=next.x()+.5-mob.pos.x();dz=next.z()+.5-mob.pos.z();
        double length=Math.hypot(dx,dz);
        mob.dx=length<1e-6?0:dx/length*.115;mob.dz=length<1e-6?0:dz/length*.115;
        mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        return true;
    }
    private boolean canSee(Mob mob,Player player){
        var from=new Vec3(mob.pos.x(),mob.pos.y()+1.7,mob.pos.z());
        var to=new Vec3(player.position().x(),player.position().y()+1.5,player.position().z());
        var hit=world.traceProjectile(from,to);
        return hit==null||hit.missed();
    }
    private static double distance(Vec3 a,Vec3 b){
        return Math.sqrt((a.x()-b.x())*(a.x()-b.x())+(a.y()-b.y())*(a.y()-b.y())+(a.z()-b.z())*(a.z()-b.z()));
    }
    Hit trace(Vec3 a,Vec3 b){
        Hit nearest=null;
        for(var m:mobs.values()){
            if(m.health<=0)continue;
            double t=LiveSnowballs.fraction(a,b,m.box().inflate(.125,.125,.125));
            if(t>=0&&(nearest==null||t<nearest.fraction()))nearest=new Hit(m.id,m.uuid,t);
        }
        return nearest;
    }
    void snowball(UUID uuid){
        var m=mobs.get(uuid);if(m==null||m.health<=0)return;
        if(m.name.equals("minecraft:blaze")){m.health=Math.max(0,m.health-3);dirty.add(m.column());}
    }
    Optional<Target> target(int id){
        for(var m:mobs.values())if(m.id==id&&m.health>0)
            return Optional.of(new Target(id,m.uuid,m.name,m.pos,m.box(),m.health,m.color,
                    m.original.children().get("Sheared") instanceof ByteTag s&&s.value()!=0));
        return Optional.empty();
    }
    float damage(Target target,float amount,Vec3 source){
        var m=mobs.get(target.uuid());
        if(m==null||m.health<=0||m.health!=target.health())throw new IllegalStateException("resident target changed");
        // Zombie has two points of armor.
        if(m.name.equals("minecraft:zombie"))amount=calcite.game.CombatRules.afterArmor(amount,2,0);
        m.health=Math.max(0,m.health-amount);
        double dx=m.pos.x()-source.x(),dz=m.pos.z()-source.z(),length=Math.hypot(dx,dz);
        if(length>1e-5)m.velocity=new Vec3(m.velocity.x()+dx/length*.4,Math.max(m.velocity.y(),.4),
                m.velocity.z()+dz/length*.4);
        dirty.add(m.column());return m.health;
    }
    float afterArmor(Target target,float amount){
        return target.type().equals("minecraft:zombie")?calcite.game.CombatRules.afterArmor(amount,2,0):amount;
    }
    List<View> views(){return mobs.values().stream().map(Mob::view).toList();}
    List<CompoundTag> save(ChunkPos pos){
        return mobs.values().stream().filter(m->m.column().equals(pos)).map(Mob::save).toList();
    }
    void unload(ChunkPos pos){mobs.values().removeIf(m->m.column().equals(pos));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

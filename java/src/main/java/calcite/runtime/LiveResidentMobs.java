package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AnimalGrowth;
import calcite.game.BlockPos;
import calcite.game.CombatRules;
import calcite.game.EntityNumbers;
import calcite.game.SheepGrazing;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemLabel;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;

/** Supported saved living residents. Unknown types stay in the entity sidecar untouched. */
final class LiveResidentMobs {
    record Type(double width,double height,float health,boolean flying,double babyWidth,double babyHeight) {
        Type(double width,double height,float health,boolean flying) {
            this(width,height,health,flying,width,height);
        }
    }
    private static final Map<String,Type> TYPES=Map.of(
            "minecraft:cow",new Type(.9f,1.4f,10,false,.45f,.7f),
            "minecraft:pig",new Type(.9f,.9f,10,false,.45f,.45f),
            "minecraft:sheep",new Type(.9f,1.3f,8,false,.45f,.65f),
            "minecraft:chicken",new Type(.4f,.7f,4,false,.3f,.4f),
            "minecraft:zombie",new Type(.6,1.95,20,false),
            "minecraft:blaze",new Type(.6,1.8,20,true));
    record View(int entity,UUID uuid,String type,Vec3 position,Vec3 velocity,float yaw,float pitch,boolean ground,
                float health,boolean noGravity,byte flags,byte sharedFlags,int color,boolean sheared,boolean ageLocked,boolean baby,long hearts,long grazing,
                long growthSequence,List<AnimalGrowth.Particle> growthParticles,
                long eggSequence,LiveItemEntities.ResidentSound eggSound,long hurtSequence,
                Appearance appearance,Presentation presentation) {}
    record Presentation(Tag name,boolean visible,boolean silent,boolean glowing,boolean visualFire) {
        static Presentation load(Map<String,Tag> fields) {
            return new Presentation(savedName(fields.get("CustomName")),EntityNumbers.byteOr(fields.get("CustomNameVisible"),0)!=0,
                    EntityNumbers.byteOr(fields.get("Silent"),0)!=0,EntityNumbers.byteOr(fields.get("Glowing"),0)!=0,
                    EntityNumbers.byteOr(fields.get("HasVisualFire"),0)!=0);
        }
        private static Tag savedName(Tag name) {
            if(name instanceof CompoundTag compound&&compound.children().size()==1
                    &&compound.children().get("text") instanceof StringTag text)name=text;
            if(name instanceof StringTag text)return text.value().length()<=16384?text:null;
            var styled=StockItemLabel.project(name);
            return styled!=null&&styled.error()==null?styled.tag():null;
        }
        void save(Map<String,Tag> fields) {
            if(name!=null)fields.put("CustomName",name);
            flag(fields,"CustomNameVisible",visible);
            flag(fields,"Silent",silent);
            flag(fields,"Glowing",glowing);
            flag(fields,"HasVisualFire",visualFire);
        }
        private static void flag(Map<String,Tag> fields,String key,boolean enabled) {
            if(enabled)fields.put(key,new ByteTag((byte)1));else fields.remove(key);
        }
    }
    record Appearance(String family,String variant,String sound) {
        static Appearance load(String species,Map<String,Tag> fields){
            String extraSound=switch(species){
                case "minecraft:chicken" -> "minecraft:picky";
                case "minecraft:cow" -> "minecraft:moody";
                case "minecraft:pig" -> "minecraft:mini";
                default -> null;
            };
            if(extraSound==null)return null;
            String variant=key(fields.get("variant"),"minecraft:temperate");
            if(!variant.equals("minecraft:warm")&&!variant.equals("minecraft:cold"))variant="minecraft:temperate";
            String family=species.substring("minecraft:".length());
            String sound=key(fields.get("sound_variant"),"minecraft:classic");
            if(!sound.equals(extraSound)&&!(family.equals("pig")&&sound.equals("minecraft:big")))sound="minecraft:classic";
            return new Appearance(family,variant,sound);
        }
        private static String key(Tag tag,String fallback){
            if(!(tag instanceof StringTag name)||name.value().isEmpty())return fallback;
            String value=name.value();
            return value.startsWith(":")?"minecraft"+value:value.contains(":")?value:"minecraft:"+value;
        }
        String egg(){
            if(!family.equals("chicken"))return null;
            return switch(variant){
                case "minecraft:warm" -> "minecraft:brown_egg";
                case "minecraft:cold" -> "minecraft:blue_egg";
                default -> "minecraft:egg";
            };
        }
    }
    record Hit(int entity,UUID uuid,double fraction) {}
    record Target(int entity,UUID uuid,String type,Vec3 position,Aabb box,float health,int color,boolean sheared,
                  boolean baby) {}
    record Strike(Target target,float incoming,float dealt,CombatRules.HitResult timing) {}
    record Attack(long serial,int attacker,UUID target,Vec3 position,float damage) {}
    record Death(int entity,UUID uuid) {}
    record Spawn(int entity,UUID uuid,String type,Vec3 position,float yaw,int color,boolean baby,String variant,boolean ground) {}
    private record Player(int entity,Vec3 position,Aabb box) {}
    private static final class Mob {
        final int id;final UUID uuid;final String name;final Type type;final CompoundTag original;
        int color;boolean sheared;
        final AnimalGrowth growth;
        final Random growthRandom;
        final SheepGrazing grazing;
        final Appearance appearance;
        Presentation presentation;
        boolean namedPersistent,visualFireShown;
        final String chickenEgg;
        final boolean jockey,noGravity,invulnerable;
        final byte flags;
        WorldgenRandom.Legacy sheepRandom;
        Vec3 pos,velocity;float yaw,pitch,health;boolean ground;int age,death,hurtTime,invulnerableTime,wander,noAction,mateTicks,eggTime;
        int damageCooldown;
        float lastHurt;
        long hearts,grazes,growthSequence,eggSequence,hurtSequence;UUID mate;
        List<AnimalGrowth.Particle> growthParticles=List.of();
        LiveItemEntities.ResidentSound eggSound;
        double dx,dz;
        UUID target;
        int repath,attackDelay;
        ArrayDeque<calcite.game.BlockPos> path=new ArrayDeque<>();
        Mob(int id,UUID uuid,String name,Type type,CompoundTag original,Vec3 pos,Vec3 velocity,float health,int color){
            this.id=id;this.uuid=uuid;this.name=name;this.type=type;this.original=original;
            this.pos=pos;this.velocity=velocity;this.health=health;this.color=color;
            growth=AnimalGrowth.readFields(original).orElse(null);
            growthRandom=growth==null?null:new Random(uuid.getMostSignificantBits());
            grazing=name.equals("minecraft:sheep")?new SheepGrazing():null;
            if(grazing!=null)sheepRandom=new WorldgenRandom.Legacy(uuid.getLeastSignificantBits());
            sheared=grazing!=null&&EntityNumbers.byteOr(original.children().get("Sheared"),0)!=0;
            var fields=original.children();
            flags=(byte)((EntityNumbers.byteOr(fields.get("NoAI"),0)!=0?1:0)
                    |(EntityNumbers.byteOr(fields.get("LeftHanded"),0)!=0?2:0));
            hurtTime=EntityNumbers.shortOr(fields.get("HurtTime"),0);
            noGravity=EntityNumbers.byteOr(fields.get("NoGravity"),0)!=0;
            invulnerable=EntityNumbers.byteOr(fields.get("Invulnerable"),0)!=0;
            invulnerableTime=EntityNumbers.intOr(fields.get("invulnerable_time"),0);
            appearance=Appearance.load(name,fields);
            chickenEgg=appearance==null?null:appearance.egg();
            jockey=chickenEgg!=null&&EntityNumbers.byteOr(fields.get("IsChickenJockey"),0)!=0;
            presentation=Presentation.load(fields);
            if(chickenEgg!=null)eggTime=EntityNumbers.intOr(fields.get("EggLayTime"),6000+growthRandom.nextInt(6000));
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        boolean hostile(){return name.equals("minecraft:zombie")||name.equals("minecraft:blaze");}
        boolean noAi(){return (flags&1)!=0;}
        boolean protectsFromOrdinaryDamage(){return invulnerable||invulnerableTime>0;}
        boolean baby(){return growth!=null&&growth.baby();}
        boolean canBreed(){return health>0&&growth!=null&&growth.age()==0&&growth.inLove()>0;}
        double width(){return baby()?type.babyWidth():type.width();}
        double height(){return baby()?type.babyHeight():type.height();}
        boolean persistent(){
            var f=original.children();
            return namedPersistent||(growth!=null?growth.persistent():EntityNumbers.byteOr(f.get("PersistenceRequired"),0)!=0)
                    ||f.containsKey("Leash")||f.containsKey("leash")||f.containsKey("Vehicle");
        }
        Aabb box(){double w=width()/2;return new Aabb(pos.x()-w,pos.y(),pos.z()-w,pos.x()+w,pos.y()+height(),pos.z()+w);}
        View view(){return new View(id,uuid,name,pos,velocity,yaw,pitch,ground,health,noGravity,flags,
                (byte)((presentation.glowing()?64:0)|(visualFireShown?1:0)),color,sheared,
                growth!=null&&growth.locked(),baby(),hearts,grazes,growthSequence,growthParticles,eggSequence,eggSound,
                hurtSequence,appearance,presentation);}
        CompoundTag save(){
            var f=new LinkedHashMap<String,Tag>(original.children());
            f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
            f.put("Rotation",new ResidentRotation(yaw,pitch).save());
            f.put("Health",new FloatTag(health));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
            f.put("DeathTime",new ShortTag((short)death));f.put("HurtTime",new ShortTag((short)hurtTime));
            if(noAi())f.put("NoAI",new ByteTag((byte)1));else f.remove("NoAI");
            if(noGravity)f.put("NoGravity",new ByteTag((byte)1));else f.remove("NoGravity");
            f.put("Invulnerable",new ByteTag((byte)(invulnerable?1:0)));
            if(invulnerableTime>0)f.put("invulnerable_time",new IntTag(invulnerableTime));else f.remove("invulnerable_time");
            if(name.equals("minecraft:sheep")){
                f.put("Sheared",new ByteTag((byte)(sheared?1:0)));f.put("Color",new ByteTag((byte)color));
            }
            if(growth!=null)growth.saveFields(f);
            if(namedPersistent)f.put("PersistenceRequired",new ByteTag((byte)1));
            presentation.save(f);
            if(appearance!=null){
                f.put("variant",new StringTag(appearance.variant()));
                f.put("sound_variant",new StringTag(appearance.sound()));
            }
            if(chickenEgg!=null){
                f.put("IsChickenJockey",new ByteTag((byte)(jockey?1:0)));
                f.put("EggLayTime",new IntTag(eggTime));
            }
            return new CompoundTag(f);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final java.util.function.Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Mob> mobs=new LinkedHashMap<>();
    private final ResidentTurns<Mob> turns=new ResidentTurns<>();
    private final ArrayDeque<Death> deaths=new ArrayDeque<>();
    private final Map<UUID,Player> players=new LinkedHashMap<>();
    private final Map<UUID,Player> nearbyPlayers=new LinkedHashMap<>();
    private final ArrayDeque<Attack> attacks=new ArrayDeque<>();
    private final LiveMobNavigation navigation;
    private java.util.function.Predicate<LiveItemEntities.NaturalSpawn> breedingGate=ignored->true;
    private long serial;
    LiveResidentMobs(LiveItemEntities.World world,IntSupplier ids,java.util.function.Supplier<UUID> uuids,Set<ChunkPos> dirty){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.navigation=new LiveMobNavigation(world);
    }
    static Type type(String name){return TYPES.get(name);}
    Spawn reserve(String name,Vec3 pos,float yaw,int color)throws IOException{
        return reserve(name,pos,yaw,color,false);
    }
    Spawn reserve(String name,Vec3 pos,float yaw,int color,boolean baby)throws IOException{
        return reserve(name,pos,yaw,color,baby,null,true);
    }
    private Spawn reserve(String name,Vec3 pos,float yaw,int color,boolean baby,String variant,boolean ground)throws IOException{
        if(type(name)==null)return null;
        UUID uuid=uuids.get();int id=ids.getAsInt();
        if(uuid==null||id<0||mobs.containsKey(uuid))throw new IOException("invalid spawned mob identity");
        return new Spawn(id,uuid,name,pos,yaw,color,baby,variant,ground);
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
        fields.put("OnGround",new ByteTag((byte)(spawn.ground()?1:0)));fields.put("Age",new IntTag(spawn.baby()?-24000:0));
        if(name.equals("minecraft:sheep"))fields.put("Color",new ByteTag((byte)color));
        if(spawn.variant()!=null)fields.put("variant",new StringTag(spawn.variant()));
        var m=new Mob(id,uuid,name,type,new CompoundTag(fields),pos,new Vec3(0,0,0),type.health(),color);
        m.yaw=yaw;m.ground=spawn.ground();
        mobs.put(uuid,m);dirty.add(m.column());return true;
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
        if(type==null||(name.value().equals("minecraft:zombie")||name.value().equals("minecraft:blaze"))
                &&f.get("IsBaby") instanceof ByteTag baby&&baby.value()!=0)return false;
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));var vel=LiveItemEntities.savedMotion(f.get("Motion"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(pos==null||vel==null||uuid==null||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        float health=f.get("Health") instanceof FloatTag n?n.value():type.health();
        if(!Float.isFinite(health)||health<=0&&!plainLifecycle(f))return false;
        if(health<0)health=0;
        var rotation=ResidentRotation.load(f.get("Rotation"));
        if(rotation==null)return false;
        int id=ids.getAsInt();if(id<0||mobs.containsKey(uuid))throw new IOException("duplicate resident mob");
        int color=(byte)EntityNumbers.intOr(f.get("Color"),0);
        if(color<0||color>=16)color=0;
        var mob=new Mob(id,uuid,name.value(),type,root,pos,vel,health,color);
        mob.yaw=rotation.yaw();mob.pitch=rotation.pitch();
        mob.ground=f.get("OnGround") instanceof ByteTag g&&g.value()!=0;
        mob.death=EntityNumbers.shortOr(f.get("DeathTime"),0);
        mobs.put(uuid,mob);return true;
    }
    private static boolean plainLifecycle(Map<String,Tag> fields){
        if(fields.containsKey("Passengers")||fields.containsKey("Vehicle")||fields.containsKey("Leash")
                ||fields.containsKey("leash")||fields.containsKey("sleeping_pos"))return false;
        return !fields.containsKey("active_effects")
                ||fields.get("active_effects") instanceof ListTag effects&&effects.elements().isEmpty();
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
    void forgetPlayer(int entity){
        players.values().removeIf(player->player.entity()==entity);
        nearbyPlayers.values().removeIf(player->player.entity()==entity);
    }
    List<Attack> attacks(){return List.copyOf(attacks);}
    List<Death> deaths(){return List.copyOf(deaths);}
    void breedingSpawn(java.util.function.Predicate<LiveItemEntities.NaturalSpawn> gate){
        breedingGate=Objects.requireNonNull(gate);
    }
    boolean name(Target target,StringTag name){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.health<=0)return false;
        var old=mob.presentation;
        mob.presentation=new Presentation(name,old.visible(),old.silent(),old.glowing(),old.visualFire());
        mob.namedPersistent=true;dirty.add(mob.column());return true;
    }
    AnimalGrowth.Feeding feed(Target target,int item,UUID player){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.growth==null)return AnimalGrowth.Feeding.PASS;
        var fed=mob.growth.feed(mob.health>0,food(mob.name,item),true,player);
        if(fed==AnimalGrowth.Feeding.STARTED_LOVE)mob.hearts++;
        if(fed!=AnimalGrowth.Feeding.PASS)dirty.add(mob.column());
        return fed;
    }
    AnimalGrowth.Lock useGoldenDandelion(Target target){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.growth==null)return AnimalGrowth.Lock.PASS;
        var lock=mob.growth.useGoldenDandelion(mob.health>0,false);
        if(lock!=AnimalGrowth.Lock.PASS)dirty.add(mob.column());
        return lock;
    }
    boolean dye(Target target,int color){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||!mob.name.equals("minecraft:sheep")||mob.health<=0
                ||mob.sheared||mob.color==color)return false;
        mob.color=color;dirty.add(mob.column());return true;
    }
    Optional<WorldgenRandom.Legacy> shearingRandom(Target target){
        var mob=shearable(target);
        if(mob==null)return Optional.empty();
        return Optional.of(WorldgenRandom.Legacy.fromRaw(mob.sheepRandom.rawSeed()));
    }
    void shear(Target target,WorldgenRandom.Legacy random){
        var mob=shearable(target);
        if(mob==null)throw new IllegalStateException("reserved sheep is no longer shearable");
        mob.sheepRandom=random;mob.sheared=true;dirty.add(mob.column());
    }
    private Mob shearable(Target target){
        var mob=mobs.get(target.uuid());
        return mob!=null&&mob.id==target.entity()&&mob.name.equals("minecraft:sheep")&&mob.health>0
                &&!mob.baby()&&!mob.sheared?mob:null;
    }
    private static boolean food(String type,int item){
        String name=calcite.world.StockItemData.name(item);
        return switch(type){
            case "minecraft:cow","minecraft:sheep" -> name.equals("minecraft:wheat");
            case "minecraft:pig" -> name.equals("minecraft:carrot")||name.equals("minecraft:potato")
                    ||name.equals("minecraft:beetroot");
            case "minecraft:chicken" -> Set.of("minecraft:wheat_seeds","minecraft:beetroot_seeds",
                    "minecraft:melon_seeds","minecraft:pumpkin_seeds","minecraft:torchflower_seeds",
                    "minecraft:pitcher_pod").contains(name);
            default -> false;
        };
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate,int difficulty,
              LiveItemEntities owner)throws IOException{
        var ticking=Set.copyOf(active);
        for(var m:turns.snapshot(mobs,relisted,Mob::column,body->ResidentTurns.section(body.pos.y()))){
            m.growthParticles=List.of();
            m.eggSound=null;
            var from=m.column();if(!ticking.contains(from))continue;
            m.visualFireShown=m.presentation.visualFire();
            if(m.invulnerableTime>0)m.invulnerableTime--;
            if(m.hurtTime>0)m.hurtTime--;
            if(m.damageCooldown>0)m.damageCooldown--;
            if(m.health<=0){
                dirty.add(from);
                if(++m.death>=20){
                    mobs.remove(m.uuid);deaths.addLast(new Death(m.id,m.uuid));
                    if(deaths.size()>4096)deaths.removeFirst();
                }
                continue;
            }
            if(despawn(m,difficulty)){
                mobs.remove(m.uuid);dirty.add(from);continue;
            }
            if(m.noAi()){
                var v=m.velocity;
                m.velocity=new Vec3(clampIdle(v.x()),clampIdle(v.y()),clampIdle(v.z()));
                tickAnimal(m,owner);m.age++;dirty.add(from);
                continue;
            }
            if(m.growth!=null&&m.noAction<Integer.MAX_VALUE)m.noAction++;
            boolean pursuing=m.name.equals("minecraft:zombie")&&difficulty>0&&pursue(m);
            if(m.growth!=null)pursuing=breedMovement(m,ticking,activate,owner);
            boolean eating=grazing(m,pursuing);
            if(!pursuing&&!eating&&m.wander--<=0){
                long seed=m.uuid.getLeastSignificantBits()^((long)m.age*0x9e3779b97f4a7c15L);
                var random=new Random(seed);
                m.wander=40+random.nextInt(100);
                double angle=random.nextDouble()*Math.PI*2;
                double speed=random.nextInt(3)==0?0:.07;
                m.dx=Math.cos(angle)*speed;m.dz=Math.sin(angle)*speed;
                if(speed>0)m.yaw=(float)Math.toDegrees(Math.atan2(-m.dx,m.dz));
            }
            var v=m.velocity;
            double vy=m.type.flying()?Math.max(-.12,Math.min(.08,v.y()*.8+.015*Math.sin(m.age*.1))):v.y()-(m.noGravity?0:.08);
            if(pursuing&&m.ground&&!m.path.isEmpty()&&m.path.getFirst().y()>Math.floor(m.pos.y()+.01))vy=.42;
            var ask=new Vec3(v.x()*.5+m.dx,vy,v.z()*.5+m.dz);
            var moved=world.moveBody(m.pos,ask,m.width(),m.height());
            var to=ChunkPos.containing(moved.position().x(),moved.position().z());
            if(!world.available(to)){m.velocity=new Vec3(0,0,0);tickAnimal(m,owner);m.age++;dirty.add(from);continue;}
            if(!from.equals(to))activate.at(to);
            m.pos=moved.position();m.ground=moved.onGround();
            var mv=moved.velocity();
            m.velocity=new Vec3(mv.x()*.91,m.ground?0:mv.y()*.98,mv.z()*.91);
            tickAnimal(m,owner);
            m.age++;dirty.add(from);dirty.add(to);
            if(m.pos.y()<world.minY()-64)mobs.remove(m.uuid);
        }
        players.clear();nearbyPlayers.clear();
    }
    private static double clampIdle(double v){return Math.abs(v)<.003?0:v;}

    private void tickAnimal(Mob mob,LiveItemEntities owner)throws IOException{
        if(mob.growth==null)return;
        var tick=mob.growth.tick(true,mob.pos,(float)mob.width(),(float)mob.height(),mob.growthRandom);
        mob.growthParticles=tick.particles();
        if(!mob.growthParticles.isEmpty())mob.growthSequence++;
        if(mob.mate!=null&&!mob.canBreed())clearMate(mob);
        if(mob.chickenEgg==null)return;
        var v=mob.velocity;
        if(!mob.ground&&v.y()<0)mob.velocity=new Vec3(v.x(),v.y()*.6,v.z());
        if(mob.baby()||mob.jockey)return;
        if(mob.eggTime>0&&--mob.eggTime>0)return;
        if(!owner.layEgg(mob.pos,mob.chickenEgg))return;
        float pitch=(mob.growthRandom.nextFloat()-mob.growthRandom.nextFloat())*.2f+1;
        if(!mob.presentation.silent()){mob.eggSound=owner.eggSound(mob.pos,pitch);mob.eggSequence++;}
        mob.eggTime=6000+mob.growthRandom.nextInt(6000);
    }
    private boolean grazing(Mob mob,boolean breeding)throws IOException{
        var goal=mob.grazing;if(goal==null)return false;
        if(breeding){goal.stop();return false;}
        if(!runsOrdinaryGoals(mob))return goal.continuing();
        var feet=mob.pos;var at=new BlockPos((int)Math.floor(feet.x()),(int)Math.floor(feet.y()),(int)Math.floor(feet.z()));
        if(!goal.continuing()){
            if(!goal.canStart(at,world,mob.baby(),mob.sheepRandom::nextInt))return false;
            goal.start();mob.grazes++;mob.path.clear();mob.dx=mob.dz=0;mob.wander=0;
        }
        byte wool=(byte)(mob.color|(mob.sheared?16:0));
        var meal=goal.tick(at,feet,world,world.mobGriefing(),wool,mob.growth);
        if(meal!=null){
            mob.sheared=(meal.wool()&16)!=0;
            dirty.add(mob.column());
            world.graze(meal.change(),meal.food());
        }
        return true;
    }
    private static boolean runsOrdinaryGoals(Mob mob){
        int ticks=mob.age+1;
        return ticks<=1||((ticks+mob.id)&1)==0;
    }
    private void clearMate(Mob mob){
        mob.mate=null;mob.mateTicks=0;mob.path.clear();mob.dx=mob.dz=0;mob.wander=0;
    }
    private boolean breedMovement(Mob mob,Set<ChunkPos> ticking,LiveExperienceOrbs.Activate activate,
                                  LiveItemEntities owner)throws IOException{
        if(!mob.canBreed()){if(mob.mate!=null)clearMate(mob);return false;}
        if(!runsOrdinaryGoals(mob))return mob.mate!=null;
        Mob other=mobs.get(mob.mate);
        if(other==null||!other.canBreed()||!ticking.contains(other.column())
                ||!mob.box().inflate(16,16,16).intersects(other.box())||mob.mateTicks>=60){
            if(mob.mate!=null)clearMate(mob);
            other=null;double best=Double.POSITIVE_INFINITY;
            var search=mob.box().inflate(8,8,8);
            for(var candidate:mobs.values()){
                if(candidate==mob||!candidate.canBreed()
                        ||!candidate.name.equals(mob.name)||!ticking.contains(candidate.column())
                        ||!search.intersects(candidate.box()))continue;
                double d=distanceSquared(mob.pos,candidate.pos);
                if(d<=64&&d<best){best=d;other=candidate;}
            }
            if(other==null)return false;
            mob.mate=other.uuid;
        }
        if(++mob.mateTicks>=30&&distanceSquared(mob.pos,other.pos)<9){
            // Pick the parent's coat before the experience roll; the child keeps its default voice.
            String variant=mob.appearance==null?null:
                    (mob.growthRandom.nextBoolean()?mob.appearance:other.appearance).variant();
            int amount=world.mobDrops()?1+mob.growthRandom.nextInt(7):0;
            int color=mob.name.equals("minecraft:sheep")?offspringColor(mob.color,other.color):mob.color;
            var child=reserve(mob.name,mob.pos,0,color,true,variant,false);
            boolean accepted=child!=null&&breedingGate.test(new LiveItemEntities.NaturalSpawn(
                    child.entity(),child.uuid(),child.type(),child.position(),child.yaw(),mob.type.health(),true));
            if(accepted){
                Runnable xp=amount>0?owner.prepareExperience(mob.pos,amount):()->{};
                activate.at(mob.column());
                mob.hearts++;xp.run();spawn(child);
            }
            mob.growth.finishBreeding();other.growth.finishBreeding();
            dirty.add(mob.column());dirty.add(other.column());
            if(other.mate!=null)clearMate(other);
            clearMate(mob);return false;
        }
        double dx=other.pos.x()-mob.pos.x(),dz=other.pos.z()-mob.pos.z(),length=Math.hypot(dx,dz);
        if(length<1e-6){mob.dx=mob.dz=0;return true;}
        if(mob.repath--<=0||mob.path.isEmpty()){
            mob.path=navigation.path(mob.pos,other.pos,mob.width(),mob.height());mob.repath=10;
        }
        while(!mob.path.isEmpty()){
            var next=mob.path.getFirst();double nx=next.x()+.5-mob.pos.x(),nz=next.z()+.5-mob.pos.z();
            if(nx*nx+nz*nz>.18)break;
            mob.path.removeFirst();
        }
        if(!mob.path.isEmpty()){
            var next=mob.path.getFirst();dx=next.x()+.5-mob.pos.x();dz=next.z()+.5-mob.pos.z();
            length=Math.hypot(dx,dz);
        }
        mob.dx=length<1e-6?0:dx/length*.1;mob.dz=length<1e-6?0:dz/length*.1;
        mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));return true;
    }
    private static int offspringColor(int a,int b){
        if(a==b)return a;
        int lo=Math.min(a,b),hi=Math.max(a,b);
        // Vanilla two-dye recipes for common sheep colors.
        if(lo==0){
            int mixed=switch(hi){case 7->8;case 11->3;case 13->5;case 14->6;case 15->7;default->-1;};
            if(mixed>=0)return mixed;
        }
        if(lo==4&&hi==14)return 1;
        if(lo==11&&hi==14)return 10;
        if(lo==6&&hi==10)return 2;
        if(lo==11&&hi==13)return 9;
        return java.util.concurrent.ThreadLocalRandom.current().nextBoolean()?a:b;
    }
    private boolean despawn(Mob mob,int difficulty){
        if(difficulty==0&&mob.hostile())return true;
        if(mob.growth==null&&mob.noAction<Integer.MAX_VALUE)mob.noAction++;
        double nearest=Double.POSITIVE_INFINITY;
        for(var player:nearbyPlayers.values()){
            var p=player.position();
            double dx=p.x()-mob.pos.x(),dy=p.y()-mob.pos.y(),dz=p.z()-mob.pos.z();
            nearest=Math.min(nearest,dx*dx+dy*dy+dz*dz);
        }
        if(!Double.isFinite(nearest))return false;
        if(mob.growth!=null){
            boolean stays=mob.persistent()||!plainLifecycle(mob.original.children());
            if(!stays&&mob.jockey&&nearest>128*128)return true;
            // The idle roll comes before the distance and species checks, even for ordinary animals.
            boolean rolled=!stays&&mob.noAction>600&&mob.growthRandom.nextInt(800)==0;
            if(nearest<32*32)mob.noAction=0;
            return rolled&&mob.jockey&&nearest>32*32;
        }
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
    private static double distance(Vec3 a,Vec3 b){return Math.sqrt(distanceSquared(a,b));}
    private static double distanceSquared(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();
        return x*x+y*y+z*z;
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
    void snowball(UUID uuid,boolean creative){
        var m=mobs.get(uuid);if(m==null||m.health<=0||m.protectsFromOrdinaryDamage()&&!creative)return;
        if(m.name.equals("minecraft:blaze")){
            float incoming=3;
            var timing=CombatRules.cooldown(incoming,m.lastHurt,m.damageCooldown,false);
            if(timing.hit()==CombatRules.Hit.IGNORE)return;
            recordDamage(m,incoming,timing.hit()==CombatRules.Hit.EXCESS?incoming-m.lastHurt:incoming,timing);
            dirty.add(m.column());
        }
    }
    Strike planStrike(Target target,float amount){
        var m=mobs.get(target.uuid());
        if(m==null||m.id!=target.entity()||m.health<=0||m.health!=target.health()||m.protectsFromOrdinaryDamage()
                ||!Float.isFinite(amount)||amount<=0)return null;
        var timing=CombatRules.cooldown(amount,m.lastHurt,m.damageCooldown,false);
        if(timing.hit()==CombatRules.Hit.IGNORE)return null;
        float dealt=timing.hit()==CombatRules.Hit.EXCESS?amount-m.lastHurt:amount;
        if(m.name.equals("minecraft:zombie"))dealt=CombatRules.afterArmor(dealt,2,0);
        return new Strike(target,amount,dealt,timing);
    }
    Optional<Target> target(int id){
        for(var m:mobs.values())if(m.id==id&&m.health>0)
            return Optional.of(new Target(id,m.uuid,m.name,m.pos,m.box(),m.health,m.color,
                    m.sheared,m.baby()));
        return Optional.empty();
    }
    float damage(Strike strike,Vec3 source){
        if(!strike.equals(planStrike(strike.target(),strike.incoming())))
            throw new IllegalStateException("resident strike changed");
        var m=mobs.get(strike.target().uuid());
        recordDamage(m,strike.incoming(),strike.dealt(),strike.timing());
        if(strike.timing().hit()==CombatRules.Hit.FULL){
            double dx=source.x()-m.pos.x(),dz=source.z()-m.pos.z();
            if(Math.hypot(dx,dz)>1e-5)m.velocity=CombatRules.knockMotion(
                    new CombatRules.Knock(CombatRules.Kind.HURT,.4F,0,new Vec3(dx,0,dz)),
                    m.velocity,m.ground).orElse(m.velocity);
        }
        dirty.add(m.column());return m.health;
    }
    private static void recordDamage(Mob mob,float incoming,float dealt,CombatRules.HitResult timing){
        mob.health=Math.max(0,mob.health-dealt);
        mob.lastHurt=incoming;
        if(timing.hit()==CombatRules.Hit.FULL){
            mob.damageCooldown=timing.cooldown();
            mob.hurtTime=10;mob.hurtSequence++;
        }
    }
    List<View> views(){return mobs.values().stream().map(Mob::view).toList();}
    List<CompoundTag> save(ChunkPos pos){
        return mobs.values().stream().filter(m->m.column().equals(pos)).map(Mob::save).toList();
    }
    void unload(ChunkPos pos){mobs.values().removeIf(m->m.column().equals(pos));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

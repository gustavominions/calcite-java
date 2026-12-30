package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.EntityNumbers;
import calcite.game.AuthoritativeMovement;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Fireworks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.world.WorldgenRandom.Legacy;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/** Dimension-owned, saved free-flying firework rockets. Sidecar writes share the item owner. */
final class LiveFireworks {
    private java.util.function.Consumer<java.util.UUID> destroyed=ignored->{};
    void bindDestroyedBodies(java.util.function.Consumer<java.util.UUID> sink){destroyed=java.util.Objects.requireNonNull(sink);}

    record View(int entity, UUID uuid, Vec3 position, Vec3 velocity, Stack stack, float yaw, float pitch, Integer attached,
                UUID owner,boolean nativeLaunch) {
        View(int entity,UUID uuid,Vec3 position,Vec3 velocity,Stack stack,float yaw,float pitch,Integer attached){
            this(entity,uuid,position,velocity,stack,yaw,pitch,attached,null,false);
        }
    }
    record Event(long serial, int entity, Vec3 position, boolean burst, int explosions,boolean honey,Long stockSoundSeed,boolean nativeRocket) {
        Event(long serial,int entity,Vec3 position,boolean burst,int explosions){this(serial,entity,position,burst,explosions,false,null,false);}
        Event(long serial,int entity,Vec3 position,boolean burst,int explosions,boolean honey){this(serial,entity,position,burst,explosions,honey,null,false);}
    }
    record ResponsibleSource(int entity,UUID uuid,UUID owner,UUID responsible) {}
    private record GoneSource(ResponsibleSource source,long at) {}
    private static final long GONE_SOURCE_TICKS=100;
    private final List<GoneSource> goneSources=new ArrayList<>();
    static final class Rocket {
        final int id;
        final UUID uuid,owner;
        final CompoundTag original;
        final Stack stack;
        final Legacy bodyRandom;
        final StockSelectorTags selectorTags;
        int life, lifetime,portalCooldown,unhurt;
        double fallDistance,pendingLidDy;
        boolean nativePushCandidate,pendingLidMove,ground,pushObserved,shot,horizontalCollision,nativeRayCandidate,nativeRayObserved;
        boolean nativeFluidCandidate,privateSplashSeed,inWater,firstFluidTick=true;
        boolean nativeLaunch,nativeLaunchRngKnown,leftOwner;float wetMovementDistance;
        long pushAdmission,tickOrder,pistonTime=Long.MIN_VALUE;
        Vec3 pistonDeltas=new Vec3(0,0,0);
        Integer attached;
        Vec3 position, velocity;
        float yaw, pitch;
        Rocket(int id, UUID uuid, CompoundTag original, Stack stack, Vec3 position, Vec3 velocity, int life, int lifetime, Legacy bodyRandom) {
            this.bodyRandom=bodyRandom;this.id=id;this.uuid=uuid;this.original=original;this.stack=stack;this.position=position;
            this.owner=calcite.game.EntityUuids.read(original.children().get("Owner"));
            this.velocity=velocity;this.life=life;this.lifetime=lifetime;
            portalCooldown=ResidentBodyTimers.portal(original);unhurt=ResidentBodyTimers.unhurt(original);
            selectorTags=StockSelectorTags.read(original);ground=EntityNumbers.byteOr(original.children().get("OnGround"),0)!=0;
            shot=EntityNumbers.byteOr(original.children().get("HasBeenShot"),0)!=0;
            leftOwner=EntityNumbers.byteOr(original.children().get("LeftOwner"),0)!=0;
            fallDistance=switch(original.children().get("fall_distance")){
                case DoubleTag n->n.value();case FloatTag n->n.value();case LongTag n->n.value();
                case null,default->EntityNumbers.intOr(original.children().get("fall_distance"),0);
            };
        }
        ChunkPos column(){return ChunkPos.containing(position.x(),position.z());}
        CompoundTag save() throws IOException {
            if(nativeLaunch){
                // Exact ordinary ThrownItem.saved root, including the whole
                // initial carried stack, native flags and hash-map ordering.
                var f=new java.util.HashMap<String,Tag>();
                f.put("id",new StringTag("minecraft:firework_rocket"));f.put("Pos",vector(position));f.put("Motion",vector(velocity));
                f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
                f.put("fall_distance",new DoubleTag(fallDistance));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
                f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(portalCooldown));
                if(unhurt>0)f.put("invulnerable_time",new IntTag(unhurt));
                f.put("UUID",LiveItemEntities.uuidTag(uuid));f.put("Owner",LiveItemEntities.uuidTag(owner));
                if(leftOwner)f.put("LeftOwner",new ByteTag((byte)1));
                f.put("HasBeenShot",new ByteTag((byte)(shot?1:0)));f.put("Life",new IntTag(life));f.put("LifeTime",new IntTag(lifetime));
                f.put("FireworksItem",StockItemData.toSavedPlay(stack));f.put("ShotAtAngle",new ByteTag((byte)0));
                return new CompoundTag(f);
            }
            var fields=new LinkedHashMap<String,Tag>(original.children());
            fields.put("id",new StringTag("minecraft:firework_rocket"));
            fields.put("UUID",LiveItemEntities.uuidTag(uuid));
            fields.put("Pos",vector(position));fields.put("Motion",vector(velocity));
            fields.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
            fields.put("Life",new IntTag(life));fields.put("LifeTime",new IntTag(lifetime));
            fields.put("HasBeenShot",new ByteTag((byte)(shot?1:0)));
            if(nativeRayObserved)fields.put("LeftOwner",new ByteTag((byte)1));
            fields.put("fall_distance",new DoubleTag(fallDistance));
            if(pushObserved||nativePushCandidate&&original.children().containsKey("OnGround"))fields.put("OnGround",new ByteTag((byte)(ground?1:0)));
            fields.put("FireworksItem",StockItemData.toSavedPlay(stack));
            ResidentBodyTimers.save(fields,portalCooldown,unhurt);
            return new CompoundTag(fields);
        }
        View view(){return new View(id,uuid,position,velocity,stack,yaw,pitch,attached,owner,nativeLaunch);}
    }
    private final LiveItemEntities.World world;
    private final ResidentProjectilePlayers projectilePlayers;
    private java.util.function.LongSupplier stockLaunchSoundSeeds;
    void stockLaunchSoundSeeds(java.util.function.LongSupplier source){if(stockLaunchSoundSeeds!=null)throw new IllegalStateException("rocket sound owner already bound");stockLaunchSoundSeeds=java.util.Objects.requireNonNull(source);}
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private java.util.function.IntToLongFunction bodySeeds;
    private java.util.function.IntFunction<java.util.OptionalLong> savedSplashSeeds;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Rocket> rockets=new LinkedHashMap<>();
    private final ResidentTurns<Rocket> turns=new ResidentTurns<>();
    private final Map<Integer,AuthoritativeMovement.Snapshot> followers=new LinkedHashMap<>();
    private final ArrayDeque<Event> events=new ArrayDeque<>();
    private long serial,localPushAdmission;
    private java.util.function.LongSupplier pushAdmission=()->++localPushAdmission;
    void bindPushAdmission(java.util.function.LongSupplier source){pushAdmission=java.util.Objects.requireNonNull(source);}
    private void relocatePush(Rocket r,Vec3 at){
        var before=r.position;
        if((((int)Math.floor(before.x()))>>4)!=(((int)Math.floor(at.x()))>>4)
                ||(((int)Math.floor(before.z()))>>4)!=(((int)Math.floor(at.z()))>>4)
                ||ResidentTurns.section(before.y())!=ResidentTurns.section(at.y()))r.pushAdmission=pushAdmission.getAsLong();
        r.position=at;
    }
    private void admit(Rocket r){r.pushAdmission=pushAdmission.getAsLong();r.tickOrder=r.pushAdmission;rockets.put(r.uuid,r);}
    private java.util.function.BiPredicate<Vec3,Vec3> ordinaryRayGate=(a,b)->false;
    void bindOrdinaryRayGate(java.util.function.BiPredicate<Vec3,Vec3> gate){ordinaryRayGate=java.util.Objects.requireNonNull(gate);}
    private static boolean ordinaryRayRoot(Rocket r,CompoundTag item)throws IOException{
        return r.attached==null&&r.owner==null&&r.life>0&&r.life<r.lifetime&&r.stack.count()==1&&explosions(r)>0
                &&r.stack.patch().size()==1&&r.stack.patch().getFirst().component()==Component.FIREWORKS
                &&StockSavedProjectileFluid.common(r.original,Set.of("Life","LifeTime","FireworksItem","ShotAtAngle"),false)
                &&StockSavedProjectileFluid.def(r.original,"ShotAtAngle",new ByteTag((byte)0))
                &&item.equals(StockItemData.toSavedPlay(r.stack));
    }
    private static boolean ordinaryPushRoot(Rocket r){
        var f=r.original.children();
        if(r.attached!=null||r.owner!=null||r.life<=0||r.life>=r.lifetime||explosions(r)!=0
                ||!Double.isFinite(r.fallDistance)||r.fallDistance<0)return false;
        var fields=Set.of("id","UUID","Pos","Motion","Rotation","Life","LifeTime","FireworksItem","fall_distance",
                "Fire","Air","OnGround","Invulnerable","PortalCooldown","Silent","ShotAtAngle","HasBeenShot");
        if(!fields.containsAll(f.keySet()))return false;
        return EntityNumbers.intOr(f.get("Fire"),0)<=0&&EntityNumbers.intOr(f.get("Air"),300)==300
                &&EntityNumbers.intOr(f.get("Invulnerable"),0)==0&&EntityNumbers.intOr(f.get("PortalCooldown"),0)==0
                &&LiveItemEntities.boundedDryCarry(r.velocity);
    }
    LiveFireworks(LiveItemEntities.World world,IntSupplier ids,Supplier<UUID> uuids,Set<ChunkPos> dirty,ResidentProjectilePlayers projectilePlayers){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.projectilePlayers=projectilePlayers;
    }
    void bindBodySeeds(java.util.function.IntToLongFunction seeds){
        if(bodySeeds!=null||!rockets.isEmpty())throw new IllegalStateException("rocket body seed source already in use");
        bodySeeds=java.util.Objects.requireNonNull(seeds);
    }
    void bindSavedSplashSeeds(java.util.function.IntFunction<java.util.OptionalLong> seeds){
        if(savedSplashSeeds!=null||bodySeeds!=null||!rockets.isEmpty())throw new IllegalStateException("rocket saved splash source already in use");
        savedSplashSeeds=java.util.Objects.requireNonNull(seeds);
    }
    Optional<Legacy.State> bodyRandomState(UUID uuid){
        var rocket=rockets.get(uuid);return rocket==null||rocket.bodyRandom==null||rocket.privateSplashSeed&&!rocket.nativeFluidCandidate||rocket.nativeLaunch&&!rocket.nativeLaunchRngKnown?Optional.empty():Optional.of(rocket.bodyRandom.snapshot());
    }
    private Legacy madeBody(int id){return bodySeeds==null?null:new Legacy(bodySeeds.applyAsLong(id));}
    boolean load(CompoundTag tag,ChunkPos column)throws IOException {
        var f=tag.children();
        if(!new StringTag("minecraft:firework_rocket").equals(f.get("id")) || f.containsKey("AttachedToEntity")
                ||f.get("ShotAtAngle") instanceof ByteTag angle&&angle.value()!=0
                || !(f.get("FireworksItem") instanceof CompoundTag item))return false;
        var stack=StockItemData.fromSavedPlay(item).stack();
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));var velocity=LiveItemEntities.strictSavedVector(f.get("Motion"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(stack==null||!StockItemData.name(stack.item()).equals("minecraft:firework_rocket")||pos==null||velocity==null
                ||uuid==null||Math.hypot(Math.hypot(velocity.x(),velocity.z()),velocity.y())>16
                ||!ChunkPos.containing(pos.x(),pos.z()).equals(column)
                ||!(f.get("Life") instanceof IntTag life)||!(f.get("LifeTime") instanceof IntTag time))return false;
        var rotation=ResidentRotation.load(f.get("Rotation"));
        if(rotation==null)return false;
        int id=ids.getAsInt();
        if(id<0||rockets.containsKey(uuid))throw new IOException("duplicate or invalid firework entity");
        var body=madeBody(id);
        boolean splash=life.value()>0&&life.value()<time.value()&&stack.count()==1&&stack.patch().isEmpty()
                &&StockSavedProjectileFluid.common(tag,Set.of("Life","LifeTime","FireworksItem","ShotAtAngle"),false)
                &&StockSavedProjectileFluid.def(tag,"ShotAtAngle",new ByteTag((byte)0))
                &&item.equals(StockItemData.toSavedPlay(stack));
        boolean selected=false;
        if(body==null&&splash&&savedSplashSeeds!=null){var seed=savedSplashSeeds.apply(id);
            if(seed.isPresent()){body=new Legacy(seed.getAsLong());selected=true;}}
        if(body!=null)ResidentBodyRandom.uuid(body); // loaded_rocket calls made, not rocket_made
        var rocket=new Rocket(id,uuid,tag,stack,pos,velocity,life.value(),time.value(),body);
        rocket.yaw=rotation.yaw();
        rocket.pitch=rotation.pitch();
        rocket.nativePushCandidate=ordinaryPushRoot(rocket);
        rocket.nativeRayCandidate=ordinaryRayRoot(rocket,item);
        rocket.nativeFluidCandidate=splash&&body!=null&&rocket.nativePushCandidate;rocket.privateSplashSeed=selected;
        admit(rocket);
        return true;
    }
    /** The current owner checked the actual ordinary held source and
     * reserved this exact constructor. Native RocketItem passes its whole stack. */
    View launchStock(UUID owner,Stack stack,Vec3 pos,java.util.function.IntFunction<java.util.OptionalLong> seed,
                     java.util.function.Predicate<UUID> identity)throws IOException{
        int flight=StockGroundRocket.flight(stack);var column=ChunkPos.containing(pos.x(),pos.z());
        if(flight<0||stockLaunchSoundSeeds==null||!world.available(column)||StockItemData.toSavedPlay(stack)==null)return null;
        int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock rocket ID");
        var reserved=seed.apply(id);if(reserved.isEmpty())throw new IOException("precise stock rocket constructor lost");
        var random=new Legacy(reserved.getAsLong());var uuid=ResidentBodyRandom.uuid(random);
        if(rockets.containsKey(uuid)||!identity.test(uuid))throw new IOException("duplicate stock rocket UUID");
        double x=0.0+.002297*(random.nextDouble()-random.nextDouble());
        double z=0.0+.002297*(random.nextDouble()-random.nextDouble());
        int a=random.nextInt(6),b=random.nextInt(7);
        var original=new CompoundTag(Map.of("Owner",LiveItemEntities.uuidTag(owner),"ShotAtAngle",new ByteTag((byte)0)));
        var r=new Rocket(id,uuid,original,stack,pos,new Vec3(x,.05,z),0,10*(1+flight)+a+b,random);
        r.nativeLaunch=true;r.nativeLaunchRngKnown=true;admit(r);dirty.add(column);return r.view();
    }
    boolean launch(Stack stack,Vec3 pos,RandomGenerator random)throws IOException {
        return launch(stack,pos,random,null);
    }
    boolean launch(Stack stack,Vec3 pos,RandomGenerator random,Integer attached)throws IOException {
        return launch(stack,pos,random,attached,null);
    }
    boolean launch(Stack stack,Vec3 pos,RandomGenerator random,Integer attached,UUID owner)throws IOException {
        var column=ChunkPos.containing(pos.x(),pos.z());
        if(!world.available(column)||!StockItemData.name(stack.item()).equals("minecraft:firework_rocket"))return false;
        var single=new Stack(stack.item(),1,stack.patch());
        if(StockItemData.toSavedPlay(single)==null)return false;
        int flight=ScalarItemStacks.builtin().effective(single,Component.FIREWORKS) instanceof Fireworks fw?fw.flight():1;
        int id=ids.getAsInt();
        if(id<0)throw new IOException("invalid firework identity");
        var body=madeBody(id);var uuid=body==null?uuids.get():ResidentBodyRandom.uuid(body);
        if(uuid==null||rockets.containsKey(uuid))throw new IOException("invalid firework identity");
        var draws=body==null?random:body;
        var velocity=new Vec3((draws.nextDouble()-draws.nextDouble())*.002297,.05,
                (draws.nextDouble()-draws.nextDouble())*.002297);
        var original=new CompoundTag(owner==null?Map.of():Map.of("Owner",LiveItemEntities.uuidTag(owner)));
        var rocket=new Rocket(id,uuid,original,single,pos,velocity,0,10*(1+flight)+draws.nextInt(6)+draws.nextInt(7),body);
        rocket.attached=attached;
        admit(rocket);dirty.add(column);return true;
    }
    void follow(int entity,AuthoritativeMovement.Snapshot player){followers.put(entity,player);}
    void forgetPlayer(int entity){followers.remove(entity);}
    int attachedCount(int entity){return (int)rockets.values().stream().filter(r->r.attached!=null&&r.attached==entity).count();}
    private static Aabb box(Rocket r){var p=r.position;return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);}
    record PushCandidate(int entity,long order,Vec3 feet,boolean eligible){}
    List<PushCandidate> nativePushCandidates(Aabb area){
        var out=new ArrayList<PushCandidate>();
        for(var r:rockets.values())if(box(r).intersects(area))out.add(new PushCandidate(r.id,r.pushAdmission,r.position,r.nativePushCandidate&&r.attached==null));
        return out;
    }
    private Rocket nativePushRocket(int entity){
        for(var r:rockets.values())if(r.id==entity&&r.nativePushCandidate&&r.attached==null)return r;
        return null;
    }
    boolean pushNativeLid(LiveItemEntities owner,BlockPos source,int entity,Vec3 wanted){
        var r=nativePushRocket(entity);if(r==null||!owner.simpleCarryResidents(box(r),wanted))return false;
        var old=r.position;var from=r.column();var moved=world.moveItemByLid(source,old,r.velocity,wanted);
        if(moved==null||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        relocatePush(r,moved.position());r.velocity=moved.velocity();r.ground=moved.onGround();r.horizontalCollision=moved.horizontalCollision();
        r.pendingLidDy+=r.position.y()-old.y();r.pendingLidMove=true;r.pushObserved=true;dirty.add(from);return true;
    }
    boolean pushNativePiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape piston,List<Aabb> faces,int entity,int axis,int sign,long now){
        var r=nativePushRocket(entity);if(r==null)return false;
        var body=box(r);double delta=0;
        for(var face:faces)if(face.intersects(body))delta=Math.max(delta,sign>0?face.hi(axis)-body.lo(axis):body.hi(axis)-face.lo(axis));
        if(delta<=0)return false;
        double amount=sign*(Math.min(delta,.5)+.01);
        var prior=r.pistonTime==now?r.pistonDeltas:new Vec3(0,0,0);
        double had=axis==0?prior.x():axis==1?prior.y():prior.z();
        double most=Math.clamp(had+amount,-.51,.51),limited=most-had;
        var next=axis==0?new Vec3(most,prior.y(),prior.z()):axis==1?new Vec3(prior.x(),most,prior.z()):new Vec3(prior.x(),prior.y(),most);
        var asked=axis==0?new Vec3(limited,0,0):axis==1?new Vec3(0,limited,0):new Vec3(0,0,limited);
        if(!owner.simpleCarryResidents(body,asked))return false;
        var old=r.position;var from=r.column();var moved=world.moveItemByPiston(source,piston,old,r.velocity,asked);
        if(moved==null||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        r.pistonTime=now;r.pistonDeltas=next;
        boolean noMove=Math.abs(limited)<=(double)1e-5F;
        if(!noMove){relocatePush(r,moved.position());r.velocity=moved.velocity();r.ground=moved.onGround();r.horizontalCollision=moved.horizontalCollision();r.pushObserved=true;}
        settleFall(r,old,asked,r.position,r.ground,false);world.finishNativeHitGround();dirty.add(from);return true;
    }
    private void settleFall(Rocket r,Vec3 old,Vec3 asked,Vec3 feet,boolean grounded,boolean own){
        var delta=new Vec3(feet.x()-old.x(),feet.y()-old.y(),feet.z()-old.z());
        boolean queued=own&&r.pendingLidMove;
        if(r.fallDistance!=0||delta.y()<0||queued){
            var body=new Aabb(old.x()-.125,old.y(),old.z()-.125,old.x()+.125,old.y()+.25,old.z()+.125);
            var fall=queued?world.itemFallWithLid(body,asked,delta,r.fallDistance,grounded,r.pendingLidDy,true):
                    world.residentFall(body,asked,delta,r.fallDistance,grounded);
            if(queued){r.pendingLidMove=false;r.pendingLidDy=0;}
            r.fallDistance=fall.pendingDistance();
            if(fall.landedDistance().isPresent()){
                if(r.nativePushCandidate)world.askNativeHitGround(r.uuid,body.move(delta.x(),delta.y(),delta.z()),feet,delta,.25F,true);
                if(world.rocketLanded(feet,delta,EntityNumbers.intOr(r.original.children().get("Silent"),0)!=0))
                    event(r,feet,false,true);
            }
        }
    }
    Collection<Rocket> residents(){return rockets.values();}
    boolean mixedOrderKnown(){
        if(!followers.isEmpty())return false;
        for(var r:rockets.values())if(!r.nativePushCandidate||!r.shot||r.attached!=null||r.owner!=null)return false;
        return true;
    }
    List<Rocket> captureTurns(List<ChunkPos> relisted){
        return turns.snapshot(rockets,relisted,Rocket::column,body->ResidentTurns.section(body.position.y()));
    }
    final class BodyTurn{
        final Set<ChunkPos> ticking;
        final LiveExperienceOrbs.Activate activate;
        final long gameTime;
        // Do not turn a multi-rocket wave into a new isolated receipt
        // just because an earlier legacy rocket retired this same turn.
        final boolean isolatedRound=rockets.size()==1;
        BodyTurn(Set<ChunkPos> ticking,LiveExperienceOrbs.Activate activate,long gameTime){
            this.ticking=ticking;this.activate=activate;this.gameTime=gameTime;
        }
        void tick(Rocket r)throws IOException{
            var from=r.column();if(!ticking.contains(from))return;
            // Native rocket_start runs commonTick and baseTick before moving.
            if(r.unhurt>0)r.unhurt--;if(r.portalCooldown>0)r.portalCooldown--;
            if(!r.shot){
                r.shot=true;
                // Native rocket_start calls Projectile.tick at entry,
                // before its own acceleration, move and flight sound.
                if(r.attached==null)world.askNativeProjectileShoot(r.owner,r.position,.25F,.25F);
            }
            if(r.nativeLaunch&&!r.leftOwner){
                var shooter=projectilePlayers.get(r.owner);
                if(shooter==null)r.leftOwner=true;
                else if(!shooter.riding()&&shooter.pickable())r.leftOwner=!box(r).sweep(r.velocity.x(),r.velocity.y(),r.velocity.z())
                        .inflate(1,1,1).intersects(shooter.box());
                else r.nativeLaunchRngKnown=false;
            }
            if(r.attached!=null){
                if(r.life==0)event(r,false);
                var player=followers.get(r.attached);
                if(player!=null){
                    var p=player.position();
                    var to=ChunkPos.containing(p.x(),p.z());
                    if(world.available(to)){
                        if(!from.equals(to))activate.at(to);
                        relocatePush(r,p);r.velocity=player.physics().velocity();dirty.add(to);
                    }
                }
                dirty.add(from);r.life++;
                if(r.life>r.lifetime){event(r,true);remove(r,gameTime);}
                return;
            }
            var v=r.velocity;
            if(r.nativeFluidCandidate){
                if(r.pushObserved||r.pendingLidMove)r.nativeFluidCandidate=false;
                else{
                    // Rocket.tick_end is at entry, unlike the snowball
                    // or fireball endpoint. Its water current feeds this
                    // very turn's 1.15/+0.04 acceleration.
                    var fluid=world.nativeProjectileFluid(r.uuid,r.position,v,.25F,.25F,.2125F,r.inWater,r.firstFluidTick,
                            EntityNumbers.byteOr(r.original.children().get("Silent"),0)!=0,r.bodyRandom);
                    if(fluid==null)r.nativeFluidCandidate=false;
                    else{r.inWater=fluid.wet();r.velocity=v=fluid.velocity();if(r.inWater)r.fallDistance=0;}
                }
            }
            r.firstFluidTick=false;
            // Body.horizontalCollision belongs to the last movement, not
            // the preserved requested rocket motion. Native load resets it.
            double acceleration=r.horizontalCollision?1.0:1.15;
            var next=new Vec3(v.x()*acceleration+0.0,v.y()+.04,v.z()*acceleration+0.0);
            // Bound collision scans for unusually long flight durations or edited saves.
            double speed=Math.hypot(Math.hypot(next.x(),next.z()),next.y());
            if(speed>16){double scale=16/speed;next=new Vec3(next.x()*scale,next.y()*scale,next.z()*scale);}
            if(r.nativeLaunchRngKnown){
                if(!isolatedRound||r.pendingLidMove||r.pushObserved||!ordinaryRayGate.test(r.position,next))
                    r.nativeLaunchRngKnown=false;
                else{
                    var end=new Vec3(r.position.x()+next.x(),r.position.y()+next.y(),r.position.z()+next.z());
                    var ray=new ResidentProjectileRay(r.position,end,r.life+1);
                    projectilePlayers.trace(ray,r.leftOwner?null:r.owner);
                    if(ray.hit()!=null||!world.noSlimeReceivers(r.position)||!world.noSlimeReceivers(end))
                        r.nativeLaunchRngKnown=false;
                    else{
                        var proof=world.simpleDryAir(r.position,.25,.25,next);
                        if(proof==null)proof=world.simpleDryFloor(r.position,.25,.25,next,r.ground);
                        if(proof==null||proof.onGround()||!proof.velocity().equals(next))r.nativeLaunchRngKnown=false;
                    }
                }
            }
            var move=world.move(r.position,next);
            if(r.nativeLaunchRngKnown&&(speed>16||move.onGround()||!move.velocity().equals(next)||
                    !move.position().equals(new Vec3(r.position.x()+next.x(),r.position.y()+next.y(),r.position.z()+next.z()))))
                r.nativeLaunchRngKnown=false;
            var to=ChunkPos.containing(move.position().x(),move.position().z());
            boolean accepted=world.available(to);
            if(!accepted){r.nativeLaunchRngKnown=false;move=new LiveItemEntities.Move(r.position,new Vec3(0,0,0),true);to=from;}
            if(!from.equals(to))activate.at(to);
            // Legacy unsupported lanes keep their original behavior.
            boolean hit=Math.abs(move.position().y()-r.position.y()-next.y())>1e-7
                    ||Math.abs(move.position().x()-r.position.x()-next.x())>1e-7
                    ||Math.abs(move.position().z()-r.position.z()-next.z())>1e-7;
            if(r.nativeRayCandidate){
                // Body clipping and projectile hit are different operations.
                // The native rocket traces before its move, then resolves
                // the hit at its actual moved position. A wall may touch
                // the .25-wide body while its center ray still misses.
                var ray=isolatedRound&&accepted&&!r.ground&&!r.pendingLidMove&&!r.pushObserved&&r.life<r.lifetime
                        &&ordinaryRayGate.test(r.position,next)?world.nativeFreeRocketRay(r.position,next,move):Optional.<Boolean>empty();
                if(ray.isPresent()){hit=ray.orElseThrow();r.nativeRayObserved=true;}
                else r.nativeRayCandidate=false;
            }
            // CAL-3046: the free rocket has a 0.25-by-0.25 body. `rocket_move`
            // applies block effects (including Body.land) after the actual self
            // move, then restores its requested motion. The unavailable-owner
            // fallback above is not a physical landing.
            if(accepted)settleFall(r,r.position,next,move.position(),move.onGround(),true);
            if(r.nativeFluidCandidate&&!world.finishNativeRocketTravel(r.position,next,move))r.nativeFluidCandidate=false;
            relocatePush(r,move.position());r.velocity=next;
            if(accepted){
                r.ground=move.onGround();
                // Actual clipping, before position rounding and restoration
                // of the requested motion, as in Body.collide_move.
                r.horizontalCollision=move.horizontalCollision();
            }
            else{r.nativePushCandidate=false;r.horizontalCollision=false;}
            if(r.nativeFluidCandidate){
                r.wetMovementDistance+=(float)(Math.sqrt(next.x()*next.x()+next.z()*next.z())*(double).6F);
                // A later native rocket step/swim can draw on this same
                // private body stream. Its unported emission is not a
                // reason to reuse an RNG state beyond that boundary.
                if(hit||!accepted||speed>16||r.wetMovementDistance>1F)r.nativeFluidCandidate=false;
            }
            double across=Math.sqrt(next.x()*next.x()+next.z()*next.z());
            r.yaw=turn(r.yaw,ResidentRotation.direction(next.x(),next.z()));
            r.pitch=turn(r.pitch,ResidentRotation.direction(next.y(),across));
            // Native rocket_end hears the first free flight after rocket_move's
            // block effects, at the new position, never where Silent is set.
            if(r.life==0&&EntityNumbers.intOr(r.original.children().get("Silent"),0)==0)event(r,false);
            dirty.add(from);dirty.add(to);r.life++;
            boolean colored=explosions(r)>0;
            if(r.life>r.lifetime||hit&&colored){event(r,true);remove(r,gameTime);}
            world.finishNativeHitGround();
        }
        void finish(){followers.clear();}
    }
    BodyTurn prepareBodyTurn(Set<ChunkPos> active,LiveExperienceOrbs.Activate activate,long time){
        return new BodyTurn(active,activate,time);
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate,long gameTime)throws IOException {
        var turn=prepareBodyTurn(Set.copyOf(active),activate,gameTime);
        for(var r:captureTurns(relisted))turn.tick(r);
        turn.finish();
    }
    private static ResponsibleSource source(Rocket r){return new ResponsibleSource(r.id,r.uuid,r.owner,r.owner);}
    private void remove(Rocket r,long gameTime){
        if(r.owner!=null){
            if(!goneSources.isEmpty()&&goneSources.getLast().at()!=gameTime)
                goneSources.removeIf(gone->gameTime-gone.at()>=GONE_SOURCE_TICKS);
            goneSources.add(new GoneSource(source(r),gameTime));
        }
        destroyed.accept(r.uuid);rockets.remove(r.uuid);
    }
    /** Current stock rockets, then recently removed ones; ownership is resolved
     * against the current player roster, including players in other levels. */
    List<ResponsibleSource> responsibleSources(long gameTime,Set<UUID> online){
        java.util.Objects.requireNonNull(online);
        if(rockets.isEmpty()&&(goneSources.isEmpty()||gameTime-goneSources.getLast().at()>=GONE_SOURCE_TICKS))
            return List.of();
        var out=new ArrayList<ResponsibleSource>();
        for(var r:rockets.values())if(r.owner!=null&&online.contains(r.owner))out.add(source(r));
        for(var gone:goneSources)if(gameTime-gone.at()<GONE_SOURCE_TICKS&&online.contains(gone.source().owner()))
            out.add(gone.source());
        return List.copyOf(out);
    }
    private static float turn(float old,float target){
        // Native lerp_rotation brings the prior angle (not delta) into
        // the target's half-turn before performing the f32 interpolation.
        while(target-old< -180F)old-=360F;
        while(target-old>=180F)old+=360F;
        return old+.2F*(target-old);
    }
    private static int explosions(Rocket r){
        return ScalarItemStacks.builtin().effective(r.stack,Component.FIREWORKS) instanceof Fireworks fw?fw.explosions().size():0;
    }
    private void event(Rocket r,boolean burst){event(r,r.position,burst,false);}
    private void event(Rocket r,Vec3 at,boolean burst,boolean honey){
        Long stockSeed=r.nativeLaunch&&!burst&&!honey?stockLaunchSoundSeeds.getAsLong():null;
        events.addLast(new Event(++serial,r.id,at,burst,honey?0:explosions(r),honey,stockSeed,r.nativeLaunch));
        while(events.size()>4096)events.removeFirst();
    }
    private static LiveItemEntities.EntityState pluginState(Rocket r){
        return new LiveItemEntities.EntityState(r.id,r.uuid,"minecraft:firework_rocket",r.position,r.velocity,r.yaw,r.pitch,0,0);
    }
    LiveItemEntities.EntityState pluginState(int id){
        for(var r:rockets.values())if(r.id==id)return pluginState(r);
        return null;
    }
    void pluginStates(java.util.function.Predicate<Vec3> inside,List<LiveItemEntities.EntityState> out){
        for(var r:rockets.values())if(inside.test(r.position))out.add(pluginState(r));
    }
    CompoundTag pluginSave(int id,UUID expected)throws IOException{
        var r=rockets.get(expected);
        return r==null||r.id!=id?null:r.save();
    }
    java.util.OptionalLong selectorCount(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        long count=0;
        for(var body:rockets.values()){
            if(!accessible.contains(body.column()))continue;
            var p=body.position;
            if(area!=null&&!area.matches(p,new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125)))continue;
            int match=tests.match(body.selectorTags,body.uuid);if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }
    List<View> views(){return rockets.values().stream().map(Rocket::view).toList();}
    List<Event> events(){return List.copyOf(events);}
    List<CompoundTag> save(ChunkPos column)throws IOException {
        var out=new ArrayList<CompoundTag>();
        for(var r:rockets.values())if(r.column().equals(column))out.add(r.save());
        return out;
    }
    void unload(ChunkPos column){rockets.values().removeIf(r->r.column().equals(column));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

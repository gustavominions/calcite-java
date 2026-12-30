package calcite.runtime;

import calcite.game.EntityNumbers;
import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom.Legacy;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Small fireballs fired by resident blazes, owned and saved with their current columns. */
final class LiveBlazeFireballs {
    private java.util.function.Consumer<java.util.UUID> destroyed=ignored->{};
    void bindDestroyedBodies(java.util.function.Consumer<java.util.UUID> sink){destroyed=java.util.Objects.requireNonNull(sink);}

    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,float pitch,boolean onFire) {
        View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,float pitch){this(entity,uuid,position,velocity,yaw,pitch,true);}
    }
    record Shot(long serial,Vec3 position,byte[] sound) {}
    record ResponsibleSource(int entity,UUID uuid,UUID owner,UUID responsible) {}
    private record GoneSource(ResponsibleSource source,long at,Vec3 impactAt,boolean entityContact) {}
    private static final long GONE_SOURCE_TICKS=100;
    private final List<GoneSource> goneSources=new ArrayList<>();
    static final class Ball {
        int age,portalCooldown,unhurt;
        final int id;
        final UUID uuid,owner;
        final CompoundTag original;
        final StockSelectorTags selectorTags;
        final double power;
        final Legacy bodyRandom;
        Vec3 pos,velocity;
        float yaw,pitch;
        boolean leftOwner,inWater,shot,nativeFluidCandidate,privateSplashSeed;
        boolean nativeRainCandidate,dryObserved,fireShown=true;
        boolean nativePushCandidate,pushObserved,ground,pendingLidMove;
        double fallDistance,pendingLidDy;
        long pushAdmission,tickOrder,pistonTime=Long.MIN_VALUE;
        double pistonDy;
        Ball(int id,UUID uuid,UUID owner,CompoundTag original,Vec3 pos,Vec3 velocity,double power,Legacy bodyRandom){
            this.id=id;this.uuid=uuid;this.owner=owner;this.original=original;
            this.pos=pos;this.velocity=velocity;this.power=power;this.bodyRandom=bodyRandom;
            selectorTags=StockSelectorTags.read(original);
            portalCooldown=ResidentBodyTimers.portal(original);unhurt=ResidentBodyTimers.unhurt(original);
            leftOwner=EntityNumbers.byteOr(original.children().get("LeftOwner"),0)!=0;
            shot=EntityNumbers.byteOr(original.children().get("HasBeenShot"),0)!=0;
            ground=EntityNumbers.byteOr(original.children().get("OnGround"),0)!=0;
            fallDistance=original.children().get("fall_distance") instanceof DoubleTag f?f.value():0;
        }
        void tickTimers(){if(unhurt>0)unhurt--;if(portalCooldown>0)portalCooldown--;}
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(id,uuid,pos,velocity,yaw,pitch,fireShown);}
        CompoundTag save(){
            var fields=new LinkedHashMap<String,Tag>(original.children());
            fields.put("id",new StringTag("minecraft:small_fireball"));
            fields.put("UUID",LiveItemEntities.uuidTag(uuid));
            if(owner!=null)fields.put("Owner",LiveItemEntities.uuidTag(owner));else fields.remove("Owner");
            if(leftOwner)fields.put("LeftOwner",new ByteTag((byte)1));else fields.remove("LeftOwner");
            fields.put("HasBeenShot",new ByteTag((byte)(shot?1:0)));
            fields.put("Pos",vector(pos));fields.put("Motion",vector(velocity));
            fields.put("Rotation",new ResidentRotation(yaw,pitch).save());
            fields.put("acceleration_power",new DoubleTag(power));
            if(pushObserved||dryObserved){fields.put("fall_distance",new DoubleTag(fallDistance));fields.put("OnGround",new ByteTag((byte)(ground?1:0)));}
            ResidentBodyTimers.save(fields,portalCooldown,unhurt);
            return new CompoundTag(fields);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    private final LiveResidentMobs mobs;
    private record PendingPhysicalLand(Ball ball,ChunkPos column,long time,Vec3 at,boolean entityContact,LiveItemEntities.OrderedProjectileLand post){}
    private PendingPhysicalLand pendingPhysicalLand;
    private final Map<UUID,Ball> balls=new LinkedHashMap<>();
    private final ResidentTurns<Ball> turns=new ResidentTurns<>();
    private final ArrayDeque<Shot> shots=new ArrayDeque<>();
    private long shotSerial;
    private java.util.function.IntToLongFunction bodySeeds;
    private java.util.function.IntFunction<java.util.OptionalLong> savedSplashSeeds;
    private long localPushAdmission;
    private java.util.function.LongSupplier pushAdmission=()->++localPushAdmission;
    void bindPushAdmission(java.util.function.LongSupplier source){pushAdmission=Objects.requireNonNull(source);}
    private void admit(Ball b){b.pushAdmission=pushAdmission.getAsLong();b.tickOrder=b.pushAdmission;balls.put(b.uuid,b);}
    private void relocate(Ball b,Vec3 at){
        if(!b.column().equals(ChunkPos.containing(at.x(),at.z()))||ResidentTurns.section(b.pos.y())!=ResidentTurns.section(at.y()))
            b.pushAdmission=pushAdmission.getAsLong();
        b.pos=at;
    }
    private static Aabb box(Vec3 feet){return new Aabb(feet.x()-.15625,feet.y(),feet.z()-.15625,feet.x()+.15625,feet.y()+.3125,feet.z()+.15625);}
    private static boolean zero(Vec3 v){return v.x()==0&&v.y()==0&&v.z()==0;}
    private static boolean canonical(CompoundTag row,double power)throws IOException{
        var f=row.children();
        if(power!=.1||!new ShortTag((short)20).equals(f.get("Fire"))
                ||!StockSavedProjectileFluid.common(row,Set.of("acceleration_power","Item"),true))return false;
        if(!f.containsKey("Item"))return true;
        var charge=new calcite.wire.ScalarItemStacks.Stack(calcite.world.StockItemData.id("minecraft:fire_charge"),1,List.of());
        return f.get("Item").equals(calcite.world.StockItemData.toSavedPlay(charge));
    }
    private static boolean canonicalAirHistory(CompoundTag row,double power)throws IOException{
        // A persisted positive native Body.land accumulator is an ordinary
        // saved airborne body, not an extra launch or fluid permission.
        if(!(row.children().get("fall_distance") instanceof DoubleTag fall)
                ||!Double.isFinite(fall.value())||fall.value()<=0)return false;
        var normalized=new LinkedHashMap<>(row.children());normalized.put("fall_distance",new DoubleTag(0));
        return canonical(new CompoundTag(normalized),power);
    }
    private static boolean canonicalPush(CompoundTag row,double power,Vec3 motion)throws IOException{
        var f=row.children();
        if(f.containsKey("Owner")||f.containsKey("NoGravity")||!zero(motion)
                ||!(f.get("fall_distance") instanceof DoubleTag fall)||!Double.isFinite(fall.value())||fall.value()<0
                ||!(f.get("OnGround") instanceof ByteTag ground)||(ground.value()!=0&&ground.value()!=1))return false;
        var normalized=new LinkedHashMap<>(f);normalized.put("fall_distance",new DoubleTag(0));normalized.put("OnGround",new ByteTag((byte)0));
        return canonical(new CompoundTag(normalized),power);
    }
    record PushCandidate(int entity,long order,Vec3 feet,boolean eligible){}
    List<PushCandidate> nativePushCandidates(Aabb area){
        var out=new ArrayList<PushCandidate>();
        for(var b:balls.values())if(box(b.pos).intersects(area))out.add(new PushCandidate(b.id,b.pushAdmission,b.pos,b.nativePushCandidate));
        return out;
    }
    private Ball pushBall(int id){for(var b:balls.values())if(b.id==id&&b.nativePushCandidate)return b;return null;}
    private void applyPush(Ball b,LiveItemEntities.Move moved){
        relocate(b,moved.position());b.velocity=moved.velocity();b.ground=moved.onGround();b.pushObserved=true;
        // A new geometric body cut cannot continue a saved uninterrupted rain/splash receipt.
        b.nativeFluidCandidate=false;b.nativeRainCandidate=false;dirty.add(b.column());
    }
    boolean pushNativeLid(LiveItemEntities owner,BlockPos source,int id,Vec3 wanted){
        var b=pushBall(id);if(b==null||wanted.x()!=0||wanted.z()!=0||wanted.y()>=0||!owner.simpleCarryResidents(box(b.pos),wanted))return false;
        var old=b.pos;var from=b.column();var moved=world.moveResidentByLid(source,old,b.velocity,wanted,.3125,.3125);
        if(moved==null||!moved.onGround()||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z()))
                ||!world.nativeSmallFireballGrounded(moved.position(),source))return false;
        applyPush(b,moved);b.pendingLidDy+=b.pos.y()-old.y();b.pendingLidMove=true;dirty.add(from);return true;
    }
    boolean pushNativePiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape piston,List<Aabb> faces,int id,int axis,int sign,long now){
        var b=pushBall(id);if(b==null||axis!=1||sign!=-1||b.pendingLidMove)return false;
        var body=box(b.pos);double delta=0;
        for(var face:faces)if(face.intersects(body))delta=Math.max(delta,body.maxY()-face.minY());
        if(delta<=0)return false;
        double amount=-Math.min(delta,.5)-.01,prior=b.pistonTime==now?b.pistonDy:0;
        double most=Math.clamp(prior+amount,-.51,.51),limited=most-prior;
        if(Math.abs(limited)<=(double)1e-5F){b.pistonTime=now;b.pistonDy=most;return false;}
        var wanted=new Vec3(0,limited,0);var old=b.pos;var from=b.column();
        if(!owner.simpleCarryResidents(body,wanted))return false;
        var moved=world.moveResidentByPiston(source,piston,old,b.velocity,wanted,.3125,.3125);
        if(moved==null||!moved.onGround()||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z()))
                ||!world.nativeSmallFireballGrounded(moved.position(),source))return false;
        b.pistonTime=now;b.pistonDy=most;applyPush(b,moved);
        settlePushFall(b,old,wanted,false);world.finishNativeHitGround();dirty.add(from);return true;
    }
    private void settlePushFall(Ball b,Vec3 old,Vec3 wanted,boolean own){
        var delta=new Vec3(b.pos.x()-old.x(),b.pos.y()-old.y(),b.pos.z()-old.z());
        boolean queued=own&&b.pendingLidMove;
        if(b.fallDistance==0&&delta.y()>=0&&!queued)return;
        var body=box(old);
        var fall=queued?world.itemFallWithLid(body,wanted,delta,b.fallDistance,b.ground,b.pendingLidDy,true)
                :world.residentFall(body,wanted,delta,b.fallDistance,b.ground);
        if(queued){b.pendingLidMove=false;b.pendingLidDy=0;}
        b.fallDistance=fall.pendingDistance();b.pushObserved=true;
        if(fall.landedDistance().isPresent()){
            world.askNativeHitGround(b.uuid,box(b.pos),b.pos,delta,.3125F,true);
            world.smallFireballLanded(box(b.pos),b.pos,delta);
        }
    }

    void bindBodySeeds(java.util.function.IntToLongFunction seeds){
        if(bodySeeds!=null||!balls.isEmpty())throw new IllegalStateException("fireball body seed source already in use");
        bodySeeds=Objects.requireNonNull(seeds);
    }
    void bindSavedSplashSeeds(java.util.function.IntFunction<java.util.OptionalLong> seeds){
        if(savedSplashSeeds!=null||bodySeeds!=null||!balls.isEmpty())throw new IllegalStateException("fireball saved splash source already in use");
        savedSplashSeeds=Objects.requireNonNull(seeds);
    }
    Optional<Legacy.State> bodyRandomState(UUID uuid){
        var ball=balls.get(uuid);return ball==null||ball.bodyRandom==null||ball.privateSplashSeed&&!ball.nativeFluidCandidate&&!(ball.nativeRainCandidate&&ball.dryObserved)?Optional.empty():Optional.of(ball.bodyRandom.snapshot());
    }
    private Legacy madeBody(int id){return bodySeeds==null?null:new Legacy(bodySeeds.applyAsLong(id));}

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
        var body=madeBody(id);
        boolean splash=canonical(root,power),push=canonicalPush(root,power,velocity);
        boolean airHistory=canonicalAirHistory(root,power)&&world.headlessFrameAudienceFree()&&world.stockSlimeRainSupported();
        boolean selected=false;
        if(body==null&&(splash||airHistory)&&savedSplashSeeds!=null){var seed=savedSplashSeeds.apply(id);
            if(seed.isPresent()){body=new Legacy(seed.getAsLong());selected=true;}}
        if(body!=null)ResidentBodyRandom.uuid(body);
        var ball=new Ball(id,uuid,calcite.game.EntityUuids.read(f.get("Owner")),root,pos,velocity,power,body);
        ball.nativeFluidCandidate=splash&&body!=null;ball.privateSplashSeed=selected;
        ball.nativePushCandidate=push;
        // The existing private native saved constructor owns the complete
        // positive Fire=20 row; no player/blaze launch source is added.
        ball.nativeRainCandidate=body!=null&&(splash||airHistory)&&!f.containsKey("Owner")
                &&world.headlessFrameAudienceFree()&&world.stockSlimeRainSupported();
        if(ball.nativeRainCandidate)ball.fireShown=false; // native load_onto has not yet set the shared fire flag
        ball.yaw=rotation.yaw();ball.pitch=rotation.pitch();admit(ball);return true;
    }
    void launch(int attacker,UUID owner,Vec3 pos,Vec3 direction,float yaw,float pitch,boolean audible)throws IOException{
        var unit=unit(unit(direction));
        var velocity=new Vec3(unit.x()*.1,unit.y()*.1,unit.z()*.1);
        UUID uuid=bodySeeds==null?uuids.get():null;int id=ids.getAsInt();
        if(id<0)throw new IOException("invalid small fireball identity");
        var body=madeBody(id);if(body!=null)uuid=ResidentBodyRandom.uuid(body);
        if(uuid==null||balls.containsKey(uuid))throw new IOException("invalid small fireball identity");
        var ball=new Ball(id,uuid,owner,new CompoundTag(Map.of()),pos,velocity,.1,body);
        ball.yaw=yaw;ball.pitch=pitch;admit(ball);dirty.add(ball.column());
        if(audible){
            var sound=new PlaySoundPackets.At(new PlaySoundPackets.Direct("minecraft:entity.blaze.shoot",Optional.empty()),
                    PlaySoundPackets.Source.HOSTILE,PlaySoundPackets.Position.fromBlocks(pos.x(),pos.y(),pos.z()),
                    1,1,++shotSerial).encode();
            shots.addLast(new Shot(shotSerial,pos,sound));
            while(shots.size()>4096)shots.removeFirst();
        }
    }
    Collection<Ball> residents(){return balls.values();}
    boolean mixedOrderKnown(){
        if(pendingPhysicalLand!=null)return false;
        for(var b:balls.values())if(!b.nativePushCandidate||!b.ground||!b.shot||!b.leftOwner||b.owner!=null||!zero(b.velocity))return false;
        return true;
    }
    List<Ball> captureTurns(List<ChunkPos> relisted){
        return turns.snapshot(balls,relisted,Ball::column,b->ResidentTurns.section(b.pos.y()));
    }
    final class BodyTurn{
        final Set<ChunkPos> ticking;
        final LiveExperienceOrbs.Activate activate;
        final LiveItemEntities owner;
        final long gameTime;
        BodyTurn(Set<ChunkPos> ticking,LiveExperienceOrbs.Activate activate,LiveItemEntities owner,long gameTime){
            this.ticking=ticking;this.activate=activate;this.owner=owner;this.gameTime=gameTime;
        }
        void tick(Ball ball)throws IOException{
            var from=ball.column();if(!ticking.contains(from))return;
            // CAL-1521: small fireballs discard before the ray, movement,
            // Projectile.tick, burn or impact. No physical hit is attributed.
            if(world.smallFireballTooHigh(ball.pos)){finishImpact(ball,from,gameTime,null,false);return;}
            var before=ball.pos;var old=ball.velocity;
            var unit=unit(old);
            double inertia=ball.inWater?.8F:.95F;
            var velocity=new Vec3((old.x()+unit.x()*ball.power)*inertia,
                    (old.y()+unit.y()*ball.power)*inertia,(old.z()+unit.z()*ball.power)*inertia);
            var end=new Vec3(ball.pos.x()+velocity.x(),ball.pos.y()+velocity.y(),ball.pos.z()+velocity.z());
            var block=world.traceSmallFireball(ball.pos,end);
            boolean solid=block!=null&&!block.missed();
            var ray=new ResidentProjectileRay(ball.pos,solid?block.point():end,++ball.age);
            mobs.trace(ray,ball.leftOwner?null:ball.owner);
            var shooter=owner.projectilePlayers.get(ball.owner);
            owner.projectilePlayers.trace(ray,ball.leftOwner?null:ball.owner);
            var hit=ray.hit();
            // A grounded zero-motion fireball's own Go has no ray
            // displacement. Piston effects were consumed in the callback;
            // lid movement (or its positive cold fall row) belongs here.
            boolean groundReceipt=ball.nativePushCandidate&&ball.ground&&zero(velocity)&&hit==null&&!solid
                    &&owner.simpleCarryResidents(box(ball.pos),velocity)&&world.nativeSmallFireballGrounded(ball.pos,null);
            if(ball.pendingLidMove&&!groundReceipt){ball.age--;return;}
            if(hit!=null||solid){
                // Actual accepted native impact pose precedes Projectile.tick
                // and the later damage/ignite effect in this owner.
                var start=ball.pos;boolean alreadyShot=ball.shot;
                var bodyWitness=alreadyShot&&hit!=null?owner.harmlessProjectileLandWitness(hit,start,solid?block.point():end,ball.age,ball.owner,true):null;
                var damageWitness=alreadyShot&&hit!=null&&bodyWitness==null?
                        owner.damagingFireballLandWitness(hit,start,solid?block.point():end,ball.age,ball.owner):null;
                ball.tickTimers();
                relocate(ball,hit==null?block.point():hit.point());
                firstShot(ball);
                world.finishNativeHitGround();
                if(hit!=null&&hit.player()){
                    int attacker=shooter==null?mobs.entityId(ball.owner):shooter.entity();
                    mobs.fireballPlayerHit(attacker>=0?attacker:ball.id,ball.id,hit.uuid(),hit.point(),
                            shooter==null&&attacker>=0?ball.owner:null,velocity);
                }else if(hit!=null)owner.smallFireballHit(hit.entity(),velocity,ball.owner);
                else if(!block.border())world.ignite(block.block(),block.face());
                if(damageWitness!=null&&owner.confirmedFireballDamage(damageWitness)){
                    var ordered=world.prepareDamagingFireballLand(hit,start,damageWitness.position(),ball.uuid,ball.owner,damageWitness.uuid(),gameTime);
                    if(ordered!=null){
                        pendingPhysicalLand=new PendingPhysicalLand(ball,from,gameTime,hit.point(),true,ordered);
                        finishPendingPhysicalLand();return;
                    }
                }
                if(bodyWitness!=null&&bodyWitness.equals(owner.harmlessProjectileLandWitness(hit,start,solid?block.point():end,ball.age,ball.owner,true))){
                    var post=world.prepareEntityProjectileLand(hit,start,ball.uuid,ball.owner,gameTime);
                    if(post!=null){
                        pendingPhysicalLand=new PendingPhysicalLand(ball,from,gameTime,hit.point(),true,new LiveItemEntities.OrderedProjectileLand(post,null));
                        finishPendingPhysicalLand();return;
                    }
                }
                if(hit==null&&alreadyShot){
                    var post=world.prepareStoneProjectileLand(block,start,end,ball.uuid,ball.owner,gameTime);
                    if(post!=null){
                        var at=block.block();pendingPhysicalLand=new PendingPhysicalLand(ball,from,gameTime,new Vec3(at.x()+.5,at.y()+.5,at.z()+.5),false,new LiveItemEntities.OrderedProjectileLand(post,null));
                        finishPendingPhysicalLand();return;
                    }
                }
                finishImpact(ball,from,gameTime,null,false);return;
            }
            var to=ChunkPos.containing(end.x(),end.z());
            if(!world.available(to)||end.y()<world.minY()-64){
                dirty.add(from);if(end.y()<world.minY()-64)destroyed.accept(ball.uuid);balls.remove(ball.uuid);return;
            }
            if(!from.equals(to))activate.at(to);
            ball.tickTimers();
            relocate(ball,end);ball.velocity=velocity;
            if(groundReceipt)settlePushFall(ball,before,velocity,true);
            else if(!zero(velocity))ball.nativePushCandidate=false;
            double vx=velocity.x(),vy=velocity.y(),vz=velocity.z();
            if(vx*vx+vy*vy+vz*vz!=0){
                double horizontal=Math.sqrt(vx*vx+vz*vz);
                float yTo=ResidentRotation.direction(vz,vx)+90F;
                float xTo=pitch(ResidentRotation.direction(horizontal,vy)-90F);
                ball.yaw=turn(ball.yaw,yTo);
                ball.pitch=pitch(turn(ball.pitch,xTo));
            }
            // The already-admitted ownerless dry body has a complete
            // source tick receipt: clip, Go/inside, Body.land, rain and
            // Projectile.tick_end's fluid peeks. Land accumulates distance
            // even while not grounded; positive native history survives cold.
            java.util.Optional<Boolean> dry=java.util.Optional.empty();
            if(ball.nativeRainCandidate&&owner.simpleCarryResidents(box(before),velocity))
                dry=world.nativeSmallFireballDryTick(before,end,block);
            if(dry.isPresent()){
                double dy=end.y()-before.y();
                if(dy<0)ball.fallDistance-=dy;
                if(ball.inWater)ball.fallDistance=0; // native fall_distance_multiplier
                ball.dryObserved=true;
                ball.fireShown=!dry.orElseThrow();
            }else{ball.nativeRainCandidate=false;ball.fireShown=true;}
            firstShot(ball);
            if(dry.isPresent()){
                // The exact dry receipt already owns tick_end's no-fluid
                // reads. No duplicate read, splash, draw or current.
                ball.inWater=false;
            }else{
                var immersed=ball.nativeFluidCandidate?world.nativeProjectileFluid(ball.uuid,end,ball.velocity,.3125F,.3125F,.3125F*.85F,
                        ball.inWater,ball.age==1,EntityNumbers.byteOr(ball.original.children().get("Silent"),0)!=0,ball.bodyRandom):null;
                if(immersed!=null){ball.inWater=immersed.wet();ball.velocity=immersed.velocity();
                    if(ball.inWater&&ball.dryObserved)ball.fallDistance=0; // same native water receipt
                }
                else{ball.inWater=world.fluid(end)==LiveItemEntities.Fluid.WATER;ball.nativeFluidCandidate=false;}
            }
            if(!ball.leftOwner){
                var ownerBox=shooter==null?mobs.ownerBox(ball.owner):shooter.box();
                var reach=new calcite.game.Aabb(end.x()-.15625,end.y(),end.z()-.15625,end.x()+.15625,end.y()+.3125,end.z()+.15625)
                        .sweep(velocity.x(),velocity.y(),velocity.z()).inflate(1,1,1);
                ball.leftOwner=(shooter==null||!shooter.riding())&&(ownerBox==null||!ownerBox.intersects(reach));
            }
            dirty.add(from);dirty.add(to);
            world.finishNativeHitGround();
        }
    }
    BodyTurn prepareBodyTurn(Set<ChunkPos> active,LiveExperienceOrbs.Activate activate,LiveItemEntities owner,long gameTime)throws IOException{
        finishPendingPhysicalLand();
        return new BodyTurn(active,activate,owner,gameTime);
    }
    void tick(Set<ChunkPos> ticking,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate,
              LiveItemEntities owner,long gameTime)throws IOException{
        var turn=prepareBodyTurn(ticking,activate,owner,gameTime);
        for(var b:captureTurns(relisted))turn.tick(b);
    }
    private void firstShot(Ball ball){
        if(ball.shot)return;
        ball.shot=true;
        world.askNativeProjectileShoot(ball.owner,ball.pos,.3125F,.3125F);
    }
    int count(){return balls.size();}
    private static ResponsibleSource source(Ball ball){return new ResponsibleSource(ball.id,ball.uuid,ball.owner,ball.owner);}
    boolean pendingPhysicalLandAt(ChunkPos col){return pendingPhysicalLand!=null&&pendingPhysicalLand.column.equals(col);}
    void finishPendingPhysicalLand()throws IOException{
        var pending=pendingPhysicalLand;if(pending==null)return;
        if(balls.get(pending.ball.uuid)!=pending.ball||!pending.post.commit(world))
            throw new IOException("pending small fireball physical-land source lost its checked listener");
        pendingPhysicalLand=null;finishImpact(pending.ball,pending.column,pending.time,pending.at,pending.entityContact);
    }
    boolean physicalGoneContact(UUID source,UUID owner,Vec3 point,long now,boolean entityOnly){
        for(var gone:goneSources)if(now-gone.at()>=0&&now-gone.at()<GONE_SOURCE_TICKS&&gone.impactAt!=null&&(!entityOnly||gone.entityContact)
                &&gone.source.uuid().equals(source)&&gone.source.owner().equals(owner)&&(point==null||gone.impactAt.equals(point)))return true;
        return false;
    }
    private void finishImpact(Ball ball,ChunkPos from,long gameTime,Vec3 impactAt,boolean entityContact){
        dirty.add(from);rememberImpact(ball,gameTime,impactAt,entityContact);destroyed.accept(ball.uuid);balls.remove(ball.uuid);
    }
    private void rememberImpact(Ball ball,long gameTime,Vec3 impactAt,boolean entityContact){
        if(ball.owner==null)return;
        if(!goneSources.isEmpty()&&goneSources.getLast().at()!=gameTime)
            goneSources.removeIf(gone->gameTime-gone.at()>=GONE_SOURCE_TICKS);
        goneSources.add(new GoneSource(source(ball),gameTime,impactAt,entityContact));
    }
    /** The owned stock projectile subset, resolved against the caller's current online roster. */
    List<ResponsibleSource> responsibleSources(long gameTime,Set<UUID> online){
        Objects.requireNonNull(online);
        if(balls.isEmpty()&&(goneSources.isEmpty()||gameTime-goneSources.getLast().at()>=GONE_SOURCE_TICKS))
            return List.of();
        var out=new ArrayList<ResponsibleSource>();
        for(var b:balls.values())if(b.owner!=null&&online.contains(b.owner))out.add(source(b));
        for(var gone:goneSources)if(gameTime-gone.at()<GONE_SOURCE_TICKS&&online.contains(gone.source().owner()))
            out.add(gone.source());
        return List.copyOf(out);
    }
    private static Vec3 unit(Vec3 v){
        double length=Math.sqrt(v.x()*v.x()+v.y()*v.y()+v.z()*v.z());
        return length<1e-5F?new Vec3(0,0,0):new Vec3(v.x()/length,v.y()/length,v.z()/length);
    }
    private static float pitch(float angle){return Math.clamp(angle%360F,-90F,90F);}
    private static float turn(float old,float target){
        while(target-old< -180)old-=360;
        while(target-old>=180)old+=360;
        return old+.2f*(target-old);
    }
    private static LiveItemEntities.EntityState pluginState(Ball r){
        return new LiveItemEntities.EntityState(r.id,r.uuid,"minecraft:small_fireball",r.pos,r.velocity,r.yaw,r.pitch,0,0);
    }
    LiveItemEntities.EntityState pluginState(int id){
        for(var r:balls.values())if(r.id==id)return pluginState(r);
        return null;
    }
    void pluginStates(java.util.function.Predicate<Vec3> inside,List<LiveItemEntities.EntityState> out){
        for(var r:balls.values())if(inside.test(r.pos))out.add(pluginState(r));
    }
    CompoundTag pluginSave(int id,UUID expected){
        var r=balls.get(expected);
        return r==null||r.id!=id?null:r.save();
    }
    java.util.OptionalLong selectorCount(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        long count=0;
        for(var ball:balls.values()){
            if(!accessible.contains(ball.column()))continue;
            var p=ball.pos;
            if(area!=null&&!area.matches(p,new calcite.game.Aabb(p.x()-.15625,p.y(),p.z()-.15625,p.x()+.15625,p.y()+.3125,p.z()+.15625)))continue;
            int match=tests.match(ball.selectorTags,ball.uuid);if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }
    List<View> views(){return balls.values().stream().map(Ball::view).toList();}
    List<Shot> shots(){return List.copyOf(shots);}
    List<CompoundTag> save(ChunkPos pos){
        return balls.values().stream().filter(b->b.column().equals(pos)).map(Ball::save).toList();
    }
    void unload(ChunkPos pos){if(pendingPhysicalLandAt(pos))throw new IllegalStateException("pending physical projectile land");balls.values().removeIf(b->b.column().equals(pos));}
    private static ListTag vector(Vec3 p){
        return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));
    }
}

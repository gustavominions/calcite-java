package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.EntityNumbers;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.world.WorldgenRandom.Legacy;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Saved snowballs, advanced by the same dimension turn as loose items. */
final class LiveSnowballs {
    private java.util.function.Consumer<java.util.UUID> destroyed=ignored->{};
    void bindDestroyedBodies(java.util.function.Consumer<java.util.UUID> sink){destroyed=java.util.Objects.requireNonNull(sink);}

    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,Stack stack,float yaw,float pitch,boolean noGravity,int frozenTicks,
                UUID owner,boolean nativeLaunch) {
        View(int entity,UUID uuid,Vec3 position,Vec3 velocity,Stack stack,float yaw,float pitch,boolean noGravity,int frozenTicks){
            this(entity,uuid,position,velocity,stack,yaw,pitch,noGravity,frozenTicks,null,false);
        }
        View(int entity,UUID uuid,Vec3 position,Vec3 velocity,Stack stack,float yaw,float pitch,boolean noGravity){
            this(entity,uuid,position,velocity,stack,yaw,pitch,noGravity,0);
        }
    }
    record Burst(long serial,int entity,Vec3 position,boolean impact,float pitch) {}
    /** The snowball subset of EventSource, with its owner admitted from the current player roster. */
    record ResponsibleSource(int entity,UUID uuid,UUID owner,UUID responsible) {}
    private record GoneSource(ResponsibleSource source,long at,Vec3 impactAt,boolean entityContact) {}
    private static final long GONE_SOURCE_TICKS=100;
    private final List<GoneSource> goneSources=new ArrayList<>();

    static final class Ball {
        final int id;final UUID uuid,owner;final CompoundTag original;final Stack stack;
        final boolean noGravity;
        final int frozenTicks;
        final Legacy bodyRandom;
        final StockSelectorTags selectorTags;
        Vec3 pos,velocity;float yaw,pitch;int age,portalCooldown,unhurt;
        boolean inWater,leftOwner,shot,nativeFluidCandidate,privateSplashSeed,nativeReadCandidate;
        boolean nativePushCandidate,pendingLidMove,ground,pushObserved,nativeLaunch;
        double fallDistance,pendingLidDy;
        long pushAdmission,tickOrder,pistonTime=Long.MIN_VALUE;
        Vec3 pistonDeltas=new Vec3(0,0,0);
        Ball(int id,UUID uuid,UUID owner,CompoundTag original,Stack stack,Vec3 pos,Vec3 velocity,Legacy bodyRandom){
            this.bodyRandom=bodyRandom;this.id=id;this.uuid=uuid;this.owner=owner;this.original=original;this.stack=stack;
            this.pos=pos;this.velocity=velocity;
            selectorTags=StockSelectorTags.read(original);
            portalCooldown=ResidentBodyTimers.portal(original);unhurt=ResidentBodyTimers.unhurt(original);
            noGravity=EntityNumbers.byteOr(original.children().get("NoGravity"),0)!=0;
            // ThrownItem.load_onto keeps the synced raw int; Body.load_from saves only positives.
            frozenTicks=EntityNumbers.intOr(original.children().get("TicksFrozen"),0);
            leftOwner=EntityNumbers.byteOr(original.children().get("LeftOwner"),0)!=0;
            shot=EntityNumbers.byteOr(original.children().get("HasBeenShot"),0)!=0;
            ground=EntityNumbers.byteOr(original.children().get("OnGround"),0)!=0;
            fallDistance=original.children().get("fall_distance") instanceof DoubleTag f?f.value():0;
        }
        void tickTimers(){if(unhurt>0)unhurt--;if(portalCooldown>0)portalCooldown--;}
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(id,uuid,pos,velocity,stack,yaw,pitch,noGravity,frozenTicks,owner,nativeLaunch);}
        CompoundTag save()throws IOException{
            if(nativeLaunch){
                // Fresh ThrownItem.saved uses the complete native root in
                // JavaHashMap order, not an invented seed or compact tag.
                var f=new HashMap<String,Tag>();
                f.put("id",new StringTag("minecraft:snowball"));f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
                f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
                f.put("fall_distance",new DoubleTag(fallDistance));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
                f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(portalCooldown));
                if(unhurt>0)f.put("invulnerable_time",new IntTag(unhurt));
                f.put("UUID",LiveItemEntities.uuidTag(uuid));
                f.put("Owner",LiveItemEntities.uuidTag(owner));
                if(leftOwner)f.put("LeftOwner",new ByteTag((byte)1));
                f.put("HasBeenShot",new ByteTag((byte)(shot?1:0)));f.put("Item",StockItemData.toSavedPlay(stack));
                return new CompoundTag(f);
            }
            var f=new LinkedHashMap<String,Tag>(original.children());
            f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
            if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));else f.remove("Owner");
            if(leftOwner)f.put("LeftOwner",new ByteTag((byte)1));else f.remove("LeftOwner");
            f.put("HasBeenShot",new ByteTag((byte)(shot?1:0)));
            f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
            f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
            f.put("Item",StockItemData.toSavedPlay(stack));f.remove("life");
            if(noGravity)f.put("NoGravity",new ByteTag((byte)1));else f.remove("NoGravity");
            if(frozenTicks>0)f.put("TicksFrozen",new IntTag(frozenTicks));else f.remove("TicksFrozen");
            if(pushObserved){f.put("fall_distance",new DoubleTag(fallDistance));f.put("OnGround",new ByteTag((byte)(ground?1:0)));}
            ResidentBodyTimers.save(f,portalCooldown,unhurt);
            return new CompoundTag(f);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private java.util.function.IntToLongFunction bodySeeds;
    private java.util.function.IntFunction<java.util.OptionalLong> savedSplashSeeds;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Ball> balls=new LinkedHashMap<>();
    private final ResidentTurns<Ball> turns=new ResidentTurns<>();
    private long localPushAdmission;
    private java.util.function.LongSupplier pushAdmission=()->++localPushAdmission;
    void bindPushAdmission(java.util.function.LongSupplier source){pushAdmission=Objects.requireNonNull(source);}
    private void relocate(Ball ball,Vec3 next){
        if(!ball.column().equals(ChunkPos.containing(next.x(),next.z()))||ResidentTurns.section(ball.pos.y())!=ResidentTurns.section(next.y()))
            ball.pushAdmission=pushAdmission.getAsLong();
        ball.pos=next;cachedViews=null;
    }
    private void admit(Ball ball){ball.pushAdmission=pushAdmission.getAsLong();ball.tickOrder=ball.pushAdmission;balls.put(ball.uuid,ball);cachedViews=null;}
    private static Aabb box(Ball b){var p=b.pos;return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);}
    private static boolean zero(Vec3 v){return v.x()==0&&v.y()==0&&v.z()==0;}
    private static boolean canonicalSavedPush(CompoundTag tag,Stack stack,Vec3 motion)throws IOException{
        var f=tag.children();
        if(f.containsKey("Owner")||f.containsKey("NoGravity")||!zero(motion)
                ||!(f.get("fall_distance") instanceof DoubleTag fall)||!Double.isFinite(fall.value())||fall.value()<0
                ||!(f.get("OnGround") instanceof ByteTag ground)||(ground.value()!=0&&ground.value()!=1))return false;
        var normalized=new LinkedHashMap<>(f);normalized.put("fall_distance",new DoubleTag(0));normalized.put("OnGround",new ByteTag((byte)0));
        return canonicalSavedSplash(new CompoundTag(normalized),stack);
    }
    record PushCandidate(int entity,long order,Vec3 feet,boolean eligible){}
    List<PushCandidate> nativePushCandidates(Aabb area){
        var out=new ArrayList<PushCandidate>();
        for(var ball:balls.values())if(box(ball).intersects(area))out.add(new PushCandidate(ball.id,ball.pushAdmission,ball.pos,ball.nativePushCandidate));
        return out;
    }
    private Ball nativePushBall(int id){for(var b:balls.values())if(b.id==id&&b.nativePushCandidate)return b;return null;}
    private void applyPush(Ball b,LiveItemEntities.Move moved){
        relocate(b,moved.position());b.velocity=moved.velocity();b.ground=moved.onGround();b.pushObserved=true;
        // New physical geometry invalidates the old uninterrupted splash receipt.
        b.nativeFluidCandidate=false;b.nativeReadCandidate=false;dirty.add(b.column());
    }
    boolean pushNativeLid(LiveItemEntities owner,BlockPos source,int id,Vec3 wanted){
        var b=nativePushBall(id);if(b==null||wanted.x()!=0||wanted.z()!=0||wanted.y()>=0||!owner.simpleCarryResidents(box(b),wanted))return false;
        var old=b.pos;var from=b.column();var moved=world.moveItemByLid(source,old,b.velocity,wanted);
        if(moved==null||!moved.onGround()||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        // Admit the direct native downward-to-support family only. Its
        // recorded displacement belongs exclusively to the next Thrown.go.
        applyPush(b,moved);b.pendingLidDy+=b.pos.y()-old.y();b.pendingLidMove=true;dirty.add(from);return true;
    }
    boolean pushNativePiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape piston,List<Aabb> faces,int id,int axis,int sign,long now){
        var b=nativePushBall(id);if(b==null||axis!=1||sign!=-1||b.pendingLidMove)return false;
        var body=box(b);double delta=0;
        for(var face:faces)if(face.intersects(body))delta=Math.max(delta,body.maxY()-face.minY());
        if(delta<=0)return false;
        double amount=-Math.min(delta,.5)-.01;
        var prior=b.pistonTime==now?b.pistonDeltas:new Vec3(0,0,0);
        double most=Math.clamp(prior.y()+amount,-.51,.51),limited=most-prior.y();
        var wanted=new Vec3(0,limited,0);var old=b.pos;var from=b.column();
        if(!owner.simpleCarryResidents(body,wanted))return false;
        var moved=world.moveItemByPiston(source,piston,old,b.velocity,wanted);
        if(moved==null||!moved.onGround()||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        b.pistonTime=now;b.pistonDeltas=new Vec3(0,most,0);
        boolean noMove=Math.abs(limited)<=(double)1e-5F;
        if(!noMove)applyPush(b,moved);
        settlePushFall(b,old,noMove?new Vec3(0,0,0):wanted,b.pos,b.ground,false);
        world.finishNativeHitGround();dirty.add(from);return true;
    }
    private void settlePushFall(Ball b,Vec3 old,Vec3 wanted,Vec3 at,boolean ground,boolean own){
        var delta=new Vec3(at.x()-old.x(),at.y()-old.y(),at.z()-old.z());
        boolean queued=own&&b.pendingLidMove;
        if(b.fallDistance!=0||delta.y()<0||queued){
            var body=new Aabb(old.x()-.125,old.y(),old.z()-.125,old.x()+.125,old.y()+.25,old.z()+.125);
            var fall=queued?world.itemFallWithLid(body,wanted,delta,b.fallDistance,ground,b.pendingLidDy,true)
                    :world.residentFall(body,wanted,delta,b.fallDistance,ground);
            if(queued){b.pendingLidMove=false;b.pendingLidDy=0;}
            b.fallDistance=fall.pendingDistance();b.pushObserved=true;
            if(fall.landedDistance().isPresent()){
                world.askNativeHitGround(b.uuid,body.move(delta.x(),delta.y(),delta.z()),at,delta,.25F,true);
                // Ordinary stone/soil support only: nonliving farmland draws
                // the real dimension float, never tramples (CAL-3046).
                world.itemLanded(at,delta,EntityNumbers.intOr(b.original.children().get("Silent"),0)!=0);
            }
        }
    }

    private final ResidentProjectilePlayers players;
    private final LiveResidentMobs mobs;
    private java.util.function.Predicate<LiveItemEntities.ProjectileImpact> impactGate=ignored->true;
    private final ArrayDeque<Burst> bursts=new ArrayDeque<>();
    private record PendingDripleaf(Ball ball,ChunkPos column,long time,LiveItemEntities.DripleafLandPost post){}
    private PendingDripleaf pendingDripleaf;
    private record PendingPhysicalLand(Ball ball,ChunkPos column,long time,Vec3 at,boolean entityContact,LiveItemEntities.ArrowLandPost post){}
    private PendingPhysicalLand pendingPhysicalLand;
    private long serial;
    // Immutable owner-thread observations, shared by viewers until the next physical mutation.
    private List<View> cachedViews;
    private List<Burst> cachedBursts;
    LiveSnowballs(LiveItemEntities.World world,IntSupplier ids,Supplier<UUID> uuids,Set<ChunkPos> dirty,LiveResidentMobs mobs,ResidentProjectilePlayers players){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.mobs=mobs;this.players=players;
    }
    void bindBodySeeds(java.util.function.IntToLongFunction seeds){
        if(bodySeeds!=null||!balls.isEmpty())throw new IllegalStateException("snowball body seed source already in use");
        bodySeeds=Objects.requireNonNull(seeds);
    }
    void bindSavedSplashSeeds(java.util.function.IntFunction<java.util.OptionalLong> seeds){
        if(savedSplashSeeds!=null||!balls.isEmpty()||bodySeeds!=null)throw new IllegalStateException("snowball saved source already in use");
        savedSplashSeeds=Objects.requireNonNull(seeds);
    }
    Optional<Legacy.State> bodyRandomState(UUID uuid){
        var ball=balls.get(uuid);return ball==null||ball.bodyRandom==null||ball.privateSplashSeed&&!ball.nativeFluidCandidate?Optional.empty():Optional.of(ball.bodyRandom.snapshot());
    }
    private static boolean canonicalSavedSplash(CompoundTag root,Stack stack)throws IOException{
        return StockSavedProjectileFluid.common(root,Set.of("Item"),false)&&stack.count()==1&&stack.patch().isEmpty()
                &&root.children().get("Item").equals(StockItemData.toSavedPlay(stack));
    }
    private static boolean canonicalSavedRead(CompoundTag root,Stack stack)throws IOException{
        var f=root.children();
        // Native Body.load can restore accumulated airborne fall. The
        // separate seeded splash lane keeps its original zero-fall gate.
        if(!(f.get("fall_distance") instanceof DoubleTag fall)||!Double.isFinite(fall.value())||fall.value()<0
                ||Double.doubleToRawLongBits(fall.value())==Long.MIN_VALUE||!new ByteTag((byte)0).equals(f.get("OnGround"))
                ||!new ShortTag((short)0).equals(f.get("Fire"))||!new ShortTag((short)300).equals(f.get("Air"))
                ||!(f.get("Rotation") instanceof ListTag angles)||angles.elementType()!=5||angles.elements().size()!=2
                ||!(angles.elements().get(0) instanceof FloatTag yaw)||!(angles.elements().get(1) instanceof FloatTag pitch)
                ||!Float.isFinite(yaw.value())||!Float.isFinite(pitch.value()))return false;
        var normalized=new LinkedHashMap<>(f);normalized.put("fall_distance",new DoubleTag(0));
        return canonicalSavedSplash(new CompoundTag(normalized),stack);
    }
    private Legacy madeBody(int id){
        return bodySeeds==null?null:new Legacy(bodySeeds.applyAsLong(id));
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
        var body=madeBody(id);
        boolean splash=canonicalSavedSplash(root,stack),selected=false;
        if(body==null&&splash&&savedSplashSeeds!=null){
            var seed=savedSplashSeeds.apply(id);if(seed.isPresent()){body=new Legacy(seed.getAsLong());selected=true;}
        }
        if(body!=null)ResidentBodyRandom.uuid(body); // load replaces the constructor UUID
        var ball=new Ball(id,uuid,calcite.game.EntityUuids.read(f.get("Owner")),root,stack,pos,vel,body);
        ball.yaw=rotation.yaw();ball.pitch=rotation.pitch();
        ball.nativeFluidCandidate=splash&&body!=null;ball.privateSplashSeed=selected;
        ball.nativeReadCandidate=canonicalSavedRead(root,stack);
        ball.nativePushCandidate=canonicalSavedPush(root,stack,vel);admit(ball);return true;
    }
    boolean launch(UUID owner,Stack held,AuthoritativeMovement.Snapshot player,java.util.random.RandomGenerator random)throws IOException{
        return launchOwned(owner,held,player,random,null,null,null)!=null;
    }
    /** Only the ordinary held canonical launch receives a selected constructor
     * from its existing current-world owner, not a generic seed binding. */
    View launchStock(UUID owner,Stack held,AuthoritativeMovement.Snapshot player,java.util.random.RandomGenerator levelRandom,
                     java.util.function.IntFunction<java.util.OptionalLong> selected,java.util.function.Predicate<UUID> identity,
                     java.util.function.Consumer<Float> pitch)throws IOException{
        return launchOwned(owner,held,player,levelRandom,java.util.Objects.requireNonNull(selected),
                java.util.Objects.requireNonNull(identity),java.util.Objects.requireNonNull(pitch));
    }
    private View launchOwned(UUID owner,Stack held,AuthoritativeMovement.Snapshot player,java.util.random.RandomGenerator random,
                             java.util.function.IntFunction<java.util.OptionalLong> selected,java.util.function.Predicate<UUID> identity,
                             java.util.function.Consumer<Float> pitchSound)throws IOException{
        var p=player.position();var b=player.profile().body();
        var at=new Vec3(p.x(),p.y()+b.pose().eyeHeight(b.scale())-.1F,p.z());
        var column=ChunkPos.containing(at.x(),at.z());
        if(!world.available(column)||!StockItemData.name(held.item()).equals("minecraft:snowball"))return null;
        var stack=new Stack(held.item(),1,held.patch());
        if(StockItemData.toSavedPlay(stack)==null)return null;
        float soundPitch=.4F/(random.nextFloat()*.4F+.8F);
        // Native throw_snowball sends the sound before the constructor.
        if(pitchSound!=null)pitchSound.accept(soundPitch);
        int id=-1;UUID uuid=null;Legacy body=null;
        if(selected!=null){
            id=ids.getAsInt();if(id<0)throw new IOException("invalid stock snowball identity");
            var seed=selected.apply(id);
            if(seed.isEmpty())throw new IOException("stock snowball lost selected constructor");
            body=new Legacy(seed.getAsLong());uuid=ResidentBodyRandom.uuid(body);
            if(!identity.test(uuid))throw new IOException("duplicate or unproved stock snowball UUID");
        }else if(bodySeeds!=null){
            id=ids.getAsInt();if(id<0)throw new IOException("invalid snowball identity");
            body=madeBody(id);uuid=ResidentBodyRandom.uuid(body);
        }
        // Native shoot_body uses the projectile stream, not the level's throw-sound stream.
        var spreadRandom=body==null?random:body;
        float yaw=player.facing().yaw()*.017453292F, pitch=player.facing().pitch()*.017453292F;
        float across=tableCos(pitch);
        double x=-tableSin(yaw)*across,y=-tableSin(pitch),z=tableCos(yaw)*across;
        double length=Math.sqrt(x*x+y*y+z*z);
        if(length<1e-5)x=y=z=0;
        else{x/=length;y/=length;z/=length;}
        x=(x+spread(spreadRandom))*1.5;
        y=(y+spread(spreadRandom))*1.5;
        z=(z+spread(spreadRandom))*1.5;
        var inherited=player.knownMovement();
        var velocity=new Vec3(x+inherited.x(),y+(player.physics().onGround()?0:inherited.y()),z+inherited.z());
        if(body==null){uuid=uuids.get();id=ids.getAsInt();}
        if(id<0||uuid==null||balls.containsKey(uuid))throw new IOException("invalid snowball identity");
        var ball=new Ball(id,uuid,owner,new CompoundTag(Map.of()),stack,at,velocity,body);
        ball.nativeLaunch=selected!=null;
        ball.yaw=ResidentRotation.direction(x,z);ball.pitch=ResidentRotation.direction(y,Math.sqrt(x*x+z*z));
        admit(ball);dirty.add(column);
        if(pitchSound==null)event(id,p,false,soundPitch);
        return ball.view();
    }
    private static final double SINE_SCALE=10430.378350470453;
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
    Collection<Ball> residents(){return balls.values();}
    boolean mixedOrderKnown(){
        if(pendingDripleaf!=null||pendingPhysicalLand!=null||!players.empty())return false;
        for(var b:balls.values())if(!b.nativePushCandidate||!b.ground||!b.shot||!b.leftOwner||b.owner!=null||!zero(b.velocity))return false;
        return true;
    }
    List<Ball> captureTurns(List<ChunkPos> relisted){
        return turns.snapshot(balls,relisted,Ball::column,body->ResidentTurns.section(body.pos.y()));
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
            double inertia=ball.inWater?.8F:.99F;
            var previous=ball.velocity;
            if(ball.age==0){
                // ThrowableProjectile handles bubble columns in its constructor box before gravity.
                double up=world.snowballBubbleY(ball.pos,ball.pos,previous.y(),true);
                if(up!=previous.y()){previous=new Vec3(previous.x(),up,previous.z());ball.nativeFluidCandidate=false;ball.nativeReadCandidate=false;}
            }
            var v=new Vec3(previous.x()*inertia,(previous.y()-(ball.noGravity?0:.03))*inertia,previous.z()*inertia);
            var end=new Vec3(ball.pos.x()+v.x(),ball.pos.y()+v.y(),ball.pos.z()+v.z());
            var block=world.traceProjectile(ball.pos,end);
            boolean solid=block!=null&&!block.missed();
            var ray=new ResidentProjectileRay(ball.pos,solid?block.point():end,++ball.age);
            var shooter=players.get(ball.owner);
            mobs.trace(ray,ball.leftOwner?null:ball.owner);
            players.trace(ray,ball.leftOwner?null:ball.owner);
            var hit=ray.hit();
            // After real lid moves Native Thrown.go finishes those moves
            // before Projectile.tick and the block hit. Ground/fall can
            // also arrive cold as a saved physically landed row. Only a
            // real neutral floor ray and complete held body cut qualify.
            boolean deferred=ball.nativePushCandidate&&(ball.pendingLidMove||ball.ground);
            boolean groundReceipt=deferred&&ball.ground&&hit==null&&solid&&owner.simpleCarryResidents(box(ball),v)
                    &&world.nativeSnowballGroundImpact(ball.pos,v,block);
            if(ball.pendingLidMove&&!groundReceipt){ball.age--;return;}
            if(hit!=null||solid){
                var event=new LiveItemEntities.ProjectileImpact(ball.id,ball.uuid,hit==null?null:hit.entity(),hit==null?block.block():null);
                boolean ownerless=hit==null&&ball.owner==null&&!ball.original.children().containsKey("Owner");
                boolean bell=ownerless&&world.bellProjectileCandidate(block);
                var dripleaf=ownerless?world.prepareSnowballDripleaf(block,ball.pos,end,gameTime):null;
                if(dripleaf!=null&&!owner.isolatedDripleafProjectile(block.block()))dripleaf=null;
                if(impactGate.test(event)){
                    cachedViews=null;var start=ball.pos;boolean alreadyShot=ball.shot;
                    var bodyWitness=alreadyShot&&hit!=null?owner.harmlessProjectileLandWitness(hit,start,solid?block.point():end,ball.age,ball.owner,false):null;
                    if(groundReceipt&&!world.nativeSnowballGroundImpact(start,v,block)){ball.age--;return;}
                    ball.tickTimers();
                    relocate(ball,hit==null?block.point():hit.point());
                    if(groundReceipt)settlePushFall(ball,start,v,ball.pos,true,true);
                    firstShot(ball);
                    world.finishNativeHitGround();
                    if(hit!=null&&!hit.player())owner.snowballHit(hit.entity(),v,ball.owner);
                    if(dripleaf!=null&&owner.isolatedDripleafProjectile(block.block())&&
                            dripleaf.equals(world.prepareSnowballDripleaf(block,start,end,gameTime))){
                        pendingDripleaf=new PendingDripleaf(ball,from,gameTime,new LiveItemEntities.DripleafLandPost(dripleaf));
                        finishPendingDripleaf();return;
                    }
                    if(hit==null)world.snowballBlockHit(block,bell&&owner.isolatedBellProjectile(block.block()),start,end);
                    if(bodyWitness!=null&&bodyWitness.equals(owner.harmlessProjectileLandWitness(hit,start,solid?block.point():end,ball.age,ball.owner,false))){
                        var post=world.prepareEntityProjectileLand(hit,start,ball.uuid,ball.owner,gameTime);
                        if(post!=null){
                            pendingPhysicalLand=new PendingPhysicalLand(ball,from,gameTime,hit.point(),true,post);
                            finishPendingPhysicalLand();return;
                        }
                    }
                    if(hit==null&&alreadyShot){
                        var post=world.prepareStoneProjectileLand(block,start,end,ball.uuid,ball.owner,gameTime);
                        if(post!=null){
                            var at=block.block();pendingPhysicalLand=new PendingPhysicalLand(ball,from,gameTime,new Vec3(at.x()+.5,at.y()+.5,at.z()+.5),false,post);
                            finishPendingPhysicalLand();return;
                        }
                    }
                    impact(ball,from,gameTime);return;
                }
                // Native Projectile.tick is reached even where a later
                // hit callback cancels. That temporary native hit pose
                // is not represented by this Java cancellation path.
                if(ball.pendingLidMove){ball.age--;return;}
                ball.shot=true;ball.nativeFluidCandidate=false;ball.nativeReadCandidate=false;
            }
            var to=ChunkPos.containing(end.x(),end.z());
            if(!world.available(to)){impact(ball,from,gameTime);return;}
            if(!from.equals(to))activate.at(to);
            cachedViews=null;
            var old=ball.pos;
            ball.tickTimers();
            relocate(ball,end);ball.nativePushCandidate=false;
            double pushed=world.snowballBubbleY(old,end,v.y(),false);
            ball.velocity=pushed==v.y()?v:new Vec3(v.x(),pushed,v.z());
            if(pushed!=v.y()){ball.nativeFluidCandidate=false;ball.nativeReadCandidate=false;}
            // Native Thrown.go precedes tick_end; shoot starts at the
            // actual accepted endpoint, before the base fluid read.
            firstShot(ball);
            var dryReads=LiveItemEntities.NativeSnowballReads.NONE;
            if(ball.nativeReadCandidate&&!ball.inWater&&!ball.ground&&!ball.pendingLidMove&&from.equals(to)&&hit==null&&!solid
                    &&ball.shot&&ball.owner==null&&owner.isolatedSnowballDryReads(new Aabb(old.x()-.125,old.y(),old.z()-.125,
                            old.x()+.125,old.y()+.25,old.z()+.125),v))
                dryReads=world.acceptNativeSnowballDryReads(old,end,block,ball.age==1);
            if(dryReads!=LiveItemEntities.NativeSnowballReads.NONE){
                // Body.land accumulates the actual dry airborne direct
                // motion. No support, damage, splash or receiver exists.
                ball.fallDistance=calcite.game.BodyKinematics.fall(ball.fallDistance,end.y()-old.y(),false,false,false).pendingDistance();
                ball.pushObserved=true;ball.inWater=false;
                ball.nativeFluidCandidate&=dryReads==LiveItemEntities.NativeSnowballReads.DRY_FLUID_CONTINUITY;
            }else{
                ball.nativeReadCandidate=false;
                var immersed=ball.nativeFluidCandidate?world.nativeProjectileFluid(ball.uuid,ball.pos,ball.velocity,.25F,.25F,.2125F,ball.inWater,ball.age==1,
                        EntityNumbers.byteOr(ball.original.children().get("Silent"),0)!=0,ball.bodyRandom):null;
                if(immersed!=null){
                    ball.inWater=immersed.wet();ball.velocity=immersed.velocity();
                    // The existing accepted nonliving base-water owner
                    // resets fall, including a previously written dry fall.
                    if(ball.inWater&&ball.pushObserved)ball.fallDistance=0;
                }
                else{ball.inWater=world.fluid(ball.pos)==LiveItemEntities.Fluid.WATER;ball.nativeFluidCandidate=false;}
            }
            double horizontal=Math.sqrt(v.x()*v.x()+v.z()*v.z());
            ball.pitch=turn(ball.pitch,ResidentRotation.direction(v.y(),horizontal));
            ball.yaw=turn(ball.yaw,ResidentRotation.direction(v.x(),v.z()));
            cachedViews=null; // fluid lookup may have observed the interim position and old rotation
            if(!ball.leftOwner){
                var bounds=shooter==null?mobs.ownerBox(ball.owner):shooter.box();
                ball.leftOwner=(shooter==null||!shooter.riding())&&(bounds==null||!ownerReach(end,ball.velocity).intersects(bounds));
            }
            dirty.add(from);dirty.add(to);
            world.finishNativeHitGround();
            if(ball.pos.y()<world.minY()-64)impact(ball,from,gameTime);
        }
    }
    BodyTurn prepareBodyTurn(Set<ChunkPos> active,LiveExperienceOrbs.Activate activate,LiveItemEntities owner,long gameTime)throws IOException{
        finishPendingDripleaf();finishPendingPhysicalLand();
        return new BodyTurn(active,activate,owner,gameTime);
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,LiveExperienceOrbs.Activate activate,LiveItemEntities owner,long gameTime)throws IOException{
        var turn=prepareBodyTurn(Set.copyOf(active),activate,owner,gameTime);
        for(var b:captureTurns(relisted))turn.tick(b);
    }
    private void firstShot(Ball ball){
        if(ball.shot)return;
        ball.shot=true;
        world.askNativeProjectileShoot(ball.owner,ball.pos,.25F,.25F);
    }
    boolean pendingDripleafAt(ChunkPos col){return pendingDripleaf!=null&&pendingDripleaf.column.equals(col);}
    void finishPendingDripleaf()throws IOException{
        var pending=pendingDripleaf;if(pending==null)return;
        if(balls.get(pending.ball.uuid)!=pending.ball)throw new IOException("pending projectile dripleaf source lost its owner");
        // Failed terrain writes retain the original physical hit and feedback;
        // the ball cannot move, publish an impact or unload before retry.
        world.commitSnowballDripleaf(pending.post);
        pendingDripleaf=null;impact(pending.ball,pending.column,pending.time);
    }
    boolean pendingPhysicalLandAt(ChunkPos col){return pendingPhysicalLand!=null&&pendingPhysicalLand.column.equals(col);}
    void finishPendingPhysicalLand()throws IOException{
        var pending=pendingPhysicalLand;if(pending==null)return;
        if(balls.get(pending.ball.uuid)!=pending.ball||!world.commitArrowLand(pending.post))
            throw new IOException("pending snowball physical-land source lost its checked listener");
        pendingPhysicalLand=null;impact(pending.ball,pending.column,pending.time,pending.at,pending.entityContact);
    }
    boolean physicalGoneContact(UUID source,UUID owner,Vec3 point,long now,boolean entityOnly){
        for(var gone:goneSources)if(now-gone.at()>=0&&now-gone.at()<GONE_SOURCE_TICKS&&gone.impactAt!=null&&(!entityOnly||gone.entityContact)
                &&gone.source.uuid().equals(source)&&gone.source.owner().equals(owner)&&(point==null||gone.impactAt.equals(point)))return true;
        return false;
    }
    private void impact(Ball ball,ChunkPos from,long gameTime){impact(ball,from,gameTime,null,false);}
    private void impact(Ball ball,ChunkPos from,long gameTime,Vec3 impactAt,boolean entityContact){
        // Entities.remove remembers the source before removal, including when
        // the owner is not online now; a normal chunk unload does not.
        if(ball.owner!=null){
            if(!goneSources.isEmpty()&&goneSources.getLast().at()!=gameTime)
                goneSources.removeIf(gone->gameTime-gone.at()>=GONE_SOURCE_TICKS);
            goneSources.add(new GoneSource(source(ball),gameTime,impactAt,entityContact));
        }
        dirty.add(from);destroyed.accept(ball.uuid);balls.remove(ball.uuid);cachedViews=null;event(ball.id,ball.pos,true,1);
    }
    int count(){return balls.size();}
    private static ResponsibleSource source(Ball ball){
        return new ResponsibleSource(ball.id,ball.uuid,ball.owner,ball.owner);
    }
    /** Current snowballs first, then recently removed ones in removal order.
     * Roster is from the caller's current all-dimension player observation,
     * not from the saved entity or the projectile collision target list.
     */
    List<ResponsibleSource> responsibleSources(long gameTime,Set<UUID> online){
        Objects.requireNonNull(online);
        if(balls.isEmpty()&&(goneSources.isEmpty()||gameTime-goneSources.getLast().at()>=GONE_SOURCE_TICKS))
            return List.of();
        var out=new ArrayList<ResponsibleSource>();
        for(var ball:balls.values())if(ball.owner!=null&&online.contains(ball.owner))out.add(source(ball));
        for(var gone:goneSources)if(gameTime-gone.at()<GONE_SOURCE_TICKS&&online.contains(gone.source().owner()))
            out.add(gone.source());
        return List.copyOf(out);
    }
    private void event(int id,Vec3 pos,boolean impact,float pitch){
        cachedBursts=null;
        bursts.addLast(new Burst(++serial,id,pos,impact,pitch));
        while(bursts.size()>4096)bursts.removeFirst();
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
    private static LiveItemEntities.EntityState pluginState(Ball r){
        return new LiveItemEntities.EntityState(r.id,r.uuid,"minecraft:snowball",r.pos,r.velocity,r.yaw,r.pitch,0,0);
    }
    LiveItemEntities.EntityState pluginState(int id){
        for(var r:balls.values())if(r.id==id)return pluginState(r);
        return null;
    }
    void pluginStates(java.util.function.Predicate<Vec3> inside,List<LiveItemEntities.EntityState> out){
        for(var r:balls.values())if(inside.test(r.pos))out.add(pluginState(r));
    }
    CompoundTag pluginSave(int id,UUID expected)throws IOException{
        var r=balls.get(expected);
        return r==null||r.id!=id?null:r.save();
    }
    java.util.OptionalLong selectorCount(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        long count=0;
        for(var body:balls.values()){
            if(!accessible.contains(body.column()))continue;
            var p=body.pos;
            if(area!=null&&!area.matches(p,new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125)))continue;
            int match=tests.match(body.selectorTags,body.uuid);if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }
    List<View> views(){
        if(cachedViews==null)cachedViews=balls.values().stream().map(Ball::view).toList();
        return cachedViews;
    }
    List<Burst> bursts(){
        if(cachedBursts==null)cachedBursts=List.copyOf(bursts);
        return cachedBursts;
    }
    List<CompoundTag> save(ChunkPos pos)throws IOException{
        var out=new ArrayList<CompoundTag>();
        for(var ball:balls.values())if(ball.column().equals(pos))out.add(ball.save());
        return out;
    }
    void unload(ChunkPos pos){if(pendingDripleafAt(pos)||pendingPhysicalLandAt(pos))throw new IllegalStateException("pending projectile contact");if(balls.values().removeIf(b->b.column().equals(pos)))cachedViews=null;}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

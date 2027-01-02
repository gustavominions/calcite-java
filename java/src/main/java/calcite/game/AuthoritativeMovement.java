package calcite.game;

import java.util.Objects;

/** Player-owned, on-foot movement acceptance from the pinned Calcite server/network.calx. */
public final class AuthoritativeMovement {
    public static final String INVALID_MOVEMENT = "multiplayer.disconnect.invalid_player_movement";
    public static final String FLOATING = "multiplayer.disconnect.flying";
    public static final int REL_X = 1, REL_Y = 2, REL_Z = 4, REL_YAW = 8, REL_PITCH = 16,
            DELTA_X = 32, DELTA_Y = 64, DELTA_Z = 128, ROTATE_DELTA = 256;
    private static final Vec3 ZERO = new Vec3(0, 0, 0);

    public enum Mode { SURVIVAL, CREATIVE, ADVENTURE, SPECTATOR }
    public enum Cancel { NONE, MOVE, MOVE_BLOCK }
    public enum Outcome {
        ACCEPTED, TURN_ONLY, NOT_LOADED, CREDITS, SLEEPING, AWAITING_TELEPORT,
        STALE_TELEPORT, TOO_QUICK, BLOCKED, CANCELLED_MOVE, CANCELLED_BLOCK, DISCONNECTED
    }

    public record Angles(float yaw, float pitch) {}
    /** Position and angles are independently absent in some serverbound packet forms. */
    public record Packet(Vec3 position, Angles angles, int flags) {
        public boolean ground() { return (flags & 1) != 0; }
        public boolean horizontalCollision() { return (flags & 2) != 0; }
    }
    public record Rules(boolean worldMovementCheck, boolean elytraMovementCheck, boolean allowFlight) {
        public static final Rules DEFAULT = new Rules(true, true, false);
    }
    public record Abilities(boolean flying, boolean mayFly, float flyingSpeed) {
        public static final Abilities SURVIVAL = new Abilities(false, false, .05F);
    }
    public record Posture(boolean credits, boolean waitingForRespawn, boolean riding, boolean sleeping,
                          boolean changingDimension) {
        public static final Posture ON_FOOT = new Posture(false, false, false, false, false);

        private Posture completedDimensionChange() {
            return new Posture(credits, waitingForRespawn, riding, sleeping, false);
        }
    }
    public record Body(PlayerPose pose, float scale, float stepHeight, boolean noPhysics,
                       boolean gliding, boolean spinning, boolean levitation, int impulseGrace,
                       double gravity, boolean alive) {
        public static final Body PLAYER = new Body(PlayerPose.STANDING, 1, .6F, false, false, false, false, 0, .08, true);
        public Body { Objects.requireNonNull(pose); }
        public Body withImpulseGrace(int ticks) {
            return new Body(pose,scale,stepHeight,noPhysics,gliding,spinning,levitation,ticks,gravity,alive);
        }
    }
    public record Profile(Mode mode, Abilities abilities, Posture posture, Body body) {
        public static final Profile SURVIVAL = new Profile(Mode.SURVIVAL, Abilities.SURVIVAL, Posture.ON_FOOT, Body.PLAYER);
        public Profile {
            Objects.requireNonNull(mode); Objects.requireNonNull(abilities);
            Objects.requireNonNull(posture); Objects.requireNonNull(body);
        }
    }
    public record Physics(Vec3 position, Vec3 velocity, boolean onGround, boolean horizontalCollision,
                          boolean verticalCollision, boolean verticalBelow, BlockPos supportingBlock, boolean blockless) {
        public Physics { Objects.requireNonNull(position); Objects.requireNonNull(velocity); }
    }
    public record Snapshot(Physics physics, Angles facing, Profile profile, Vec3 firstGood, Vec3 lastGood,
                           Vec3 knownMovement, int tick, int movePackets, int knownPackets, boolean floating,
                           int floatingTicks, boolean loaded, boolean awaitingTeleport) {
        public Vec3 position() { return physics.position(); }
        public Aabb box() { return profile.body().pose().box(position(), profile.body().scale()); }
    }
    /** Full correction fields for a position packet. Wire encoders own packet IDs and representation. */
    public record Teleport(int id, Vec3 position, Vec3 velocity, Angles angles, int relatives) {}
    public record Result(Outcome outcome, Snapshot state, Teleport correction, String disconnectKey,
                         boolean movedWrongly, boolean acted) {
        public boolean disconnects() { return disconnectKey != null; }
    }
    public record Proposed(Snapshot original, Snapshot simulated, Vec3 destination, Angles facing,
                           boolean reportsPosition, boolean crossesBlock, boolean changesView) {}

    /** Owner-bound plugin gate for client movement. */
    public interface MoveGate {
        boolean listensForMove();
        boolean listensForMoveBlock();
        Cancel cancel(Proposed plan);
    }

    /**
     * Integration seam for authoritative entity physics, pre-move collision context, block support,
     * and ordered plugin callbacks. Every method runs on the owner thread.
     */
    public interface World {
        Physics simulate(Snapshot original, Vec3 requestedDelta, boolean clientGround);
        boolean boxFree(Snapshot simulated, Aabb oldBox);
        boolean collidesWithAnythingNew(Snapshot simulated, Aabb oldBox, Vec3 destination);
        boolean noBlocksAround(Snapshot snapped);
        default boolean listensForMove() { return false; }
        default boolean listensForMoveBlock() { return false; }
        default Cancel cancel(Proposed plan) { return Cancel.NONE; }
        default Vec3 playerKnownMovement(Snapshot player) { return player.knownMovement(); }
        default void updateChunkView(Snapshot player, Vec3 previousPosition) {}
        default void teleported(Snapshot player, Vec3 previousPosition, Teleport correction) {}
        default void playerMoved(Snapshot player, Vec3 previousPosition, boolean clientGround, boolean accepted, boolean movedUp) {}
        default void resolveImpulse(Snapshot player, boolean clientGround, boolean glidingOrSpinning) {}
        default void finishedWalk(Snapshot player) {}
    }

    private World world;
    private MoveGate moveGate;
    public void moveGate(MoveGate gate) { moveGate = Objects.requireNonNull(gate); }
    private Physics physics;
    private Profile profile;
    private Angles facing;
    private Vec3 firstGood, lastGood;
    private Vec3 knownMovement = ZERO;
    private boolean positionThisClientTick, movedThisClientTick;
    private int tick, movePackets, knownPackets;
    private int loadTimer = 60, teleportId, awaitingTime;
    private Vec3 awaitingPosition;
    private boolean floating;
    private int floatingTicks;
    private String disconnected;

    public AuthoritativeMovement(World world, Vec3 position, Angles facing) {
        this(world, new Physics(position, ZERO, false, false, false, false, null, false), facing, Profile.SURVIVAL);
    }

    public AuthoritativeMovement(World world, Physics state, Angles facing, Profile profile) {
        this.world = Objects.requireNonNull(world);
        this.physics = Objects.requireNonNull(state);
        this.facing = Objects.requireNonNull(facing);
        this.profile = Objects.requireNonNull(profile);
    }

    public void profile(Profile next) { profile = Objects.requireNonNull(next); }
    /** Enter the ordinary death screen while retaining the authoritative position. */
    public void die() {
        if((profile.mode()!=Mode.SURVIVAL&&profile.mode()!=Mode.ADVENTURE)||!profile.body().alive())
            throw new IllegalStateException("not a living vulnerable player");
        var b=profile.body();
        profile=new Profile(profile.mode(),profile.abilities(),new Posture(false,true,false,false,false),
                new Body(b.pose(),b.scale(),b.stepHeight(),b.noPhysics(),false,false,false,0,b.gravity(),false));
        knownMovement=ZERO;floating=false;floatingTicks=0;
    }
    public void updatePhysics(Physics state) { physics = Objects.requireNonNull(state); }
    public void applyPluginVelocity(Vec3 v) {
        physics=new Physics(physics.position(),v,physics.onGround(),physics.horizontalCollision(),
                physics.verticalCollision(),physics.verticalBelow(),physics.supportingBlock(),physics.blockless());
        var body=profile.body();
        if(body.impulseGrace()<10)profile=new Profile(profile.mode(),profile.abilities(),profile.posture(),body.withImpulseGrace(10));
    }
    /** Change the fall-flying flag and corresponding player dimensions after owner validation. */
    public void gliding(boolean enabled) {
        var body=profile.body();
        if(body.gliding()==enabled)return;
        var pose=enabled?PlayerPose.FALL_FLYING:PlayerPose.STANDING;
        if(!enabled&&!fitsOnFoot(snapshot(),pose))pose=PlayerPose.CROUCHING;
        profile=new Profile(profile.mode(),profile.abilities(),profile.posture(),new Body(pose,body.scale(),
                body.stepHeight(),body.noPhysics(),enabled,body.spinning(),body.levitation(),body.impulseGrace(),body.gravity(),body.alive()));
    }
    public void markLoaded() { loadTimer = 0; }
    public void resetClientLoadTimer() { loadTimer = 60; }

    public Snapshot snapshot() {
        return new Snapshot(physics, facing, profile, firstGood, lastGood, knownMovement, tick, movePackets,
                knownPackets, floating, floatingTicks, clientLoaded(), awaitingPosition != null);
    }

    public void beginServerTick() {
        firstGood = physics.position();
        lastGood = physics.position();
    }

    // Native Living.move_dist/fly_dist/next_step for the continuous known
    // stock server body. An unowned client or earlier unknown turn cannot
    // supply these transient counters from a save or packet position.
    private float dryMoveDistance,dryFlyDistance,dryNextStep=1F;
    private boolean dryEmissionKnown=true,stockSprintSeen,stockSprintRequested,stockSwimPose,stockShift;
    private long stockSprintRevision,stockSprintFlagRevision;
    /** The already accepted loaded player_command action owns the requested
     * flag and modifier revision. A command is not itself a collision or
     * proof of a preceding water body. */
    public void observeStockSprintCommand(boolean active){
        stockSprintSeen=true;
        if(active||stockSprintRequested)stockSprintRevision++;
        if(active!=stockSprintRequested)stockSprintFlagRevision++;
        stockSprintRequested=active;
    }
    void observeStockShift(boolean active){stockShift=active;}
    public boolean stockSprintSeen(){return stockSprintSeen;}
    public boolean stockSprintRequested(){return stockSprintRequested;}
    public long stockSprintRevision(){return stockSprintRevision;}
    public long stockSprintFlagRevision(){return stockSprintFlagRevision;}
    public boolean stockSwimPose(){return stockSwimPose;}
    public boolean stockShift(){return stockShift;}
    /** Apply the native update_pose result only after a settled body loan
     * proved both the desired and swimming boxes at its temporary feet. */
    private void finishStockWaterPose(boolean swimming){
        var body=profile.body();
        var prior=stockSwimPose?PlayerPose.SWIMMING:PlayerPose.STANDING;
        if(body.pose()!=prior)throw new IllegalStateException("stock water pose changed outside owner");
        stockSwimPose=swimming;
        var pose=swimming?PlayerPose.SWIMMING:PlayerPose.STANDING;
        if(body.pose()!=pose)profile=new Profile(profile.mode(),profile.abilities(),profile.posture(),
                new Body(pose,body.scale(),body.stepHeight(),body.noPhysics(),body.gliding(),body.spinning(),
                        body.levitation(),body.impulseGrace(),body.gravity(),body.alive()));
    }
    /** When the exact source retires, return to the preexisting standing
     * fallback, not a synthetic successful swim continuing outside it. */
    public void retireStockWaterPose(){
        if(!stockSwimPose)return;
        // Restore the former ordinary standing fallback; do not consult
        // an unproved collision world to admit a shorter crouch/swim box.
        if(profile.body().pose()==PlayerPose.SWIMMING)finishStockWaterPose(false);
        else stockSwimPose=false;
    }
    public void retireDryServerEmission(){dryEmissionKnown=false;}
    /** An unrepresented prior body/packet move cannot supply an exact
     * future movement-emission RNG history for a stochastic travel lane. */
    public boolean knownDryServerEmission(){return dryEmissionKnown;}

    /** Native player body_of/travel/body_back, narrowly for an owner-verified
     * held clear air, an ordinary verified full-cube floor or free water travel. Not packet input, a
     * teleport, or authority to move arbitrarily. */
    public final class DryServerTravel implements AutoCloseable {
        private final Thread owner=Thread.currentThread();
        private final Physics source;
        private Physics travelled;
        private final Profile entryProfile;
        private Profile settledProfile;
        private final float distance,fly,nextStep;
        private final boolean known,step;
        private final Boolean waterPose;
        private final boolean wetStep;
        private final Vec3 emissionVelocity;
        private boolean published,closed,poseSettled;
        private DryServerTravel(Physics source,Physics travelled,float distance,float fly,float nextStep,boolean step,Boolean waterPose,boolean wetStep,Vec3 emissionVelocity){
            this.source=source;this.travelled=travelled;entryProfile=profile;settledProfile=profile;
            this.distance=distance;this.fly=fly;this.nextStep=nextStep;known=dryEmissionKnown;this.step=step;this.waterPose=waterPose;this.wetStep=wetStep;this.emissionVelocity=emissionVelocity;
        }
        public boolean stepped(){return step;}
        public boolean wetStoneStep(){return wetStep;}
        public Vec3 emissionVelocity(){return emissionVelocity;}
        public BlockPos endSupport(){return travelled.supportingBlock();}
        public Vec3 end(){return travelled.position();}
        public void bodyBack(){
            if(Thread.currentThread()!=owner||published||closed||physics!=source||profile!=entryProfile||known!=dryEmissionKnown)
                throw new IllegalStateException("stale player body loan");
            physics=travelled;published=true;
            if(known){dryMoveDistance=distance;dryFlyDistance=fly;dryNextStep=nextStep;}
        }
        /** One actual existing water body's certified BubbleColumnBlock
         * contact, after movement/STEP and before pose/snap. The source
         * has already proved its stock state and above cell. Only
         * native fixed bubble impulses, never arbitrary motion. */
        public void finishBubbleColumnContact(boolean drag,boolean above){
            if(Thread.currentThread()!=owner||!published||closed||poseSettled||waterPose==null
                    ||physics!=travelled||profile!=entryProfile)
                throw new IllegalStateException("stale bubble column body");
            var v=travelled.velocity();double y=BodyKinematics.bubble(v.y(),drag,above,false,false).verticalVelocity();
            travelled=new Physics(travelled.position(),new Vec3(v.x(),y,v.z()),travelled.onGround(),travelled.horizontalCollision(),
                    travelled.verticalCollision(),travelled.verticalBelow(),travelled.supportingBlock(),travelled.blockless());
            physics=travelled;
        }
        public void finishWaterPose(){
            if(Thread.currentThread()!=owner||!published||closed||poseSettled||waterPose==null||physics!=travelled||profile!=entryProfile)
                throw new IllegalStateException("stale water pose settlement");
            finishStockWaterPose(waterPose);
            settledProfile=profile;poseSettled=true;
        }
        @Override public void close(){
            if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("stale player travel return");
            closed=true;
            if(published){
                if(physics!=travelled||profile!=settledProfile)throw new IllegalStateException("player body changed during server travel");
                // Native do_tick restores first-good feet, not retained
                // motion, ground/support, or movement-emission counters.
                physics=new Physics(source.position(),travelled.velocity(),travelled.onGround(),
                        travelled.horizontalCollision(),travelled.verticalCollision(),travelled.verticalBelow(),
                        travelled.supportingBlock(),travelled.blockless());
            }
        }
    }
    /** aiStep's player-specific tiny across snap (coupled), vertical snap
     * and zero-input move_relative. No packet or owner mutation. */
    public Vec3 heldDryServerVector(){return heldDryServerVector(false);}
    /** The dry sprint owner must separately prove its command/base/RNG
     * cut. This is still the original zero-input body vector, not a new
     * input acceleration or movement acceptance rule. */
    public Vec3 heldDryServerVector(boolean sprintSource){return heldDryServerVector(sprintSource,false);}
    public Vec3 heldDryServerVector(boolean sprintSource,boolean wetExit){
        if(stockSprintRequested&&!sprintSource||stockSwimPose&&!wetExit||sprintSource&&stockShift||wetExit&&!sprintSource)return null;
        return heldServerVector(physics.velocity(),sprintSource,wetExit&&stockSwimPose);
    }
    public Vec3 heldWaterServerVector(Vec3 pushed,boolean swimming,boolean fluidAbove){
        if(!dryEmissionKnown||stockShift||swimming&&!stockSprintRequested)return null;
        var wanted=heldServerVector(pushed,true,stockSwimPose);
        if(wanted==null)return null;
        if(swimming){
            // Network.aiStep tiny snap precedes Player.travel's look pull.
            double look=(double)-tableSin((double)(facing.pitch()*0.017453292F));
            if(look<=0||fluidAbove)
                wanted=new Vec3(wanted.x(),wanted.y()+(look-wanted.y())*(look<-.2?.085:.06),wanted.z());
        }
        return Math.abs(wanted.y())<1?wanted:null;
    }
    private Vec3 heldServerVector(Vec3 v,boolean needsEmission,boolean swimmingPose){
        var s=snapshot();var b=profile.body();
        var ordinary=swimmingPose?new Body(PlayerPose.SWIMMING,1,.6F,false,false,false,false,0,.08,true):Body.PLAYER;
        if(disconnected!=null||!s.loaded()||s.awaitingTeleport()||
                (profile.mode()!=Mode.SURVIVAL&&profile.mode()!=Mode.ADVENTURE)||
                !profile.abilities().equals(Abilities.SURVIVAL)||!profile.posture().equals(Posture.ON_FOOT)||
                !b.equals(ordinary)||physics.blockless()||
                !(world instanceof MovementCollisionWorld collision)||collision.nativeStuckPending()||
                !Double.isFinite(v.x())||!Double.isFinite(v.y())||!Double.isFinite(v.z())||
                Math.abs(v.x())>=1||Math.abs(v.y())>=1||Math.abs(v.z())>=1)return null;
        boolean tiny=v.x()*v.x()+v.z()*v.z()<9.0e-6;
        var wanted=new Vec3((tiny?0:v.x())+0.0,(Math.abs(v.y())<.003?0:v.y())+0.0,(tiny?0:v.z())+0.0);
        return !dryEmissionKnown&&(needsEmission||physics.onGround()||wanted.x()!=0||wanted.z()!=0)?null:wanted;
    }

    /** Actual held collider; the source owns an ordinary full-cube floor
     * with exact stock friction and no bounce, step-on or speed effect. The old vertical
     * air owner remains valid when the step clock has retired. */
    public DryServerTravel prepareHeldDryServerTravel(boolean stoneFloor){
        return prepareHeldDryServerTravel(stoneFloor,.6F);
    }
    public DryServerTravel prepareHeldDryServerTravel(boolean groundFloor,float groundFriction){
        return prepareHeldDryServerTravel(groundFloor,groundFriction,false);
    }
    public DryServerTravel prepareHeldDryServerTravel(boolean groundFloor,float groundFriction,boolean sprintSource){
        return prepareHeldDryServerTravel(groundFloor,groundFriction,sprintSource,false);
    }
    public DryServerTravel prepareHeldDryServerTravel(boolean groundFloor,float groundFriction,boolean sprintSource,boolean wetExit){
        return prepareHeldDryServerTravel(groundFloor,groundFriction,sprintSource,wetExit,false);
    }
    /** Native clear-air effective gravity from the actual retained slow
     * falling effect. Never mutate the profile, input or client checks. */
    public DryServerTravel prepareHeldDryServerTravel(boolean groundFloor,float groundFriction,boolean sprintSource,boolean wetExit,boolean slowFalling){
        if(slowFalling&&(groundFloor||sprintSource||wetExit||!dryEmissionKnown))return null;
        var wanted=heldDryServerVector(sprintSource,wetExit);if(wanted==null||groundFriction!=.6F&&groundFriction!=.98F&&groundFriction!=.989F)return null;
        var s=snapshot();var b=profile.body();var p=physics.position();var prior=physics;
        if(groundFloor!=prior.onGround()||!groundFloor&&prior.supportingBlock()!=null||
                (!dryEmissionKnown&&(groundFloor||wanted.x()!=0||wanted.z()!=0)))return null;
        var snapped=new Physics(p,wanted,prior.onGround(),prior.horizontalCollision(),prior.verticalCollision(),
                prior.verticalBelow(),prior.supportingBlock(),false);
        var input=new Snapshot(snapped,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
        var move=((MovementCollisionWorld)world).heldDryPlayerMove(input,wanted);
        if(move==null||move.hitX()||move.hitZ())return null;
        var d=move.displacement();
        // Exact ordinary full-cube restitution: only the requested negative Y
        // clips into the verified floor. No unsupported lateral collisions,
        // climbs, fluid or nonordinary speed-factor response.
        if(d.x()!=wanted.x()||d.z()!=wanted.z()||d.y()!=(groundFloor&&wanted.y()<0?0:wanted.y())||
                move.onGround()!=(groundFloor&&wanted.y()<=0)||
                wanted.y()!=0&&move.verticalCollision()!=(groundFloor&&wanted.y()<0)||
                move.onGround()&&wanted.y()<0&&move.support()==null)return null;
        // A positive rise from a floor would retain a ground-to-air transition
        // and nonfloor standing read outside this initial ordinary witness.
        if(groundFloor&&wanted.y()>0)return null;
        var at=move.updatePosition()?AuthoritativeMovement.add(p,d):p;
        double restitution=groundFloor&&wanted.y()<0?(-wanted.y())*0.0:wanted.y();
        float base=groundFloor?1F-(1F-groundFriction)*1F:1F;
        float across=base*(1F-(1F-.91F)*1F),drag=1F-(1F-.98F)*1F;
        double gravity=slowFalling&&restitution<=0?Math.min(b.gravity(),.01):b.gravity();
        var velocity=new Vec3(wanted.x()*(double)across,(restitution-gravity)*(double)drag,wanted.z()*(double)across);
        var carried=new Physics(at,velocity,move.onGround(),false,move.verticalCollision(),move.verticalBelow(),
                move.support(),false);
        // Living.emit increments its distances using the raw resolved
        // native displacement, not position differences after rounding.
        float distance=dryMoveDistance+(float)(Math.sqrt(d.x()*d.x()+d.z()*d.z())*(double).6F);
        float fly=dryFlyDistance+(float)(Math.sqrt(d.x()*d.x()+d.y()*d.y()+d.z()*d.z())*(double).6F);
        boolean step=groundFloor&&distance>dryNextStep;
        float next=step?(float)((int)distance+1L):dryNextStep;
        return new DryServerTravel(prior,carried,distance,fly,next,step,wetExit?Boolean.FALSE:null,false,null);
    }

    /** Native ordinary lava travel after the actual held player current.
     * No accepted-client movement, shape change, step, or grounding. */
    public Vec3 heldLavaServerVector(Vec3 pushed){
        if(!dryEmissionKnown||stockShift||stockSprintSeen||stockSwimPose||
                physics.onGround()||physics.supportingBlock()!=null)return null;
        return heldServerVector(pushed,true,false);
    }
    public DryServerTravel prepareHeldLavaServerTravel(Vec3 pushed,double depth){
        if(!(depth>0&&Double.isFinite(depth)))return null;
        var wanted=heldLavaServerVector(pushed);if(wanted==null)return null;
        var s=snapshot();var prior=physics;
        var snapped=new Physics(prior.position(),wanted,false,prior.horizontalCollision(),prior.verticalCollision(),
                prior.verticalBelow(),null,false);
        var input=new Snapshot(snapped,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
        var move=((MovementCollisionWorld)world).heldDryPlayerMove(input,wanted);
        if(move==null||move.hitX()||move.hitZ()||move.verticalCollision()||move.verticalBelow()
                ||move.onGround()||move.support()!=null||!move.displacement().equals(wanted))return null;
        var d=move.displacement();var at=move.updatePosition()?add(prior.position(),d):prior.position();
        double gravity=s.profile().body().gravity();
        double vy;
        if(depth<=.4){
            vy=wanted.y()*(double).8F;
            vy=wanted.y()<=0&&Math.abs(vy-.005)>=.003&&Math.abs(vy-gravity/16)<.003?-.003:vy-gravity/16;
        }else vy=wanted.y()*.5;
        // Native lava's last gravity/4 adjustment is in addition to the
        // shallow fluid_falling step, and adds +0 on the across axes.
        var velocity=new Vec3(wanted.x()*.5+0.0,vy+-gravity/4,wanted.z()*.5+0.0);
        var carried=new Physics(at,velocity,false,false,false,false,null,false);
        float distance=dryMoveDistance+(float)(Math.sqrt(d.x()*d.x()+d.z()*d.z())*(double).6F);
        float fly=dryFlyDistance+(float)(Math.sqrt(d.x()*d.x()+d.y()*d.y()+d.z()*d.z())*(double).6F);
        // In lava off ground, native emits neither STEP nor swimming.
        return new DryServerTravel(prior,carried,distance,fly,dryNextStep,false,null,false,null);
    }

    public enum StaticDryMaterial {
        AIR(1F,null), STONE(1F,"minecraft:block.stone.step"),
        SOUL_SAND(.4F,"minecraft:block.soul_sand.step"),
        SOUL_SOIL(1F,"minecraft:block.soul_soil.step"), UNPROVED(1F,null);
        private final float speed;
        private final String sound;
        StaticDryMaterial(float speed,String sound){this.speed=speed;this.sound=sound;}
        boolean floor(){return sound!=null;}
        public String sound(){return sound;}
    }
    public record StaticDryTravel(DryServerTravel body,Vec3 asked,boolean audible,StaticDryMaterial steppedMaterial){}

    /** The actual authoritative held collider, with client-owned vertical
     * bits and support retained exactly as on the old native Body. The
     * source has already verified static neutral shape materials across
     * the whole held sweep, not just the current or requested center.
     * Native step-up may resolve a different Y or lateral displacement. */
    public StaticDryTravel prepareHeldStaticDryTravel(java.util.function.Function<BlockPos,StaticDryMaterial> material){
        return prepareHeldStaticDryTravel(material,false,false);
    }
    /** The continuous sprint/base owner has already proved the actual
     * prior dry or wet body and private particle cursor. On a genuine wet
     * exit the previous short body remains in use until pose settlement. */
    public StaticDryTravel prepareHeldStaticDryTravel(java.util.function.Function<BlockPos,StaticDryMaterial> material,
                                                       boolean sprintSource,boolean wetExit){
        var wanted=heldDryServerVector(sprintSource,wetExit);
        if(wanted==null||!dryEmissionKnown||stockSprintSeen!=sprintSource||stockShift)return null;
        var s=snapshot();var prior=physics;var p=prior.position();
        var support=prior.supportingBlock();
        if(support!=null&&!material.apply(support).floor())return null;
        var snapped=new Physics(p,wanted,prior.onGround(),prior.horizontalCollision(),prior.verticalCollision(),
                prior.verticalBelow(),support,false);
        var input=new Snapshot(snapped,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
        var move=((MovementCollisionWorld)world).heldDryPlayerMove(input,wanted);
        if(move==null||move.support()!=null&&!material.apply(move.support()).floor()||
                wanted.y()!=0&&move.onGround()&&move.support()==null)return null;
        var d=move.displacement();
        var at=move.updatePosition()?add(p,d):p;
        boolean h=move.hitX()||move.hitZ();
        // Native bounce_after invokes restitution only on its actual hit
        // bits. A zero-Y client-owned step may retain previous vertical
        // bits, and a clipped component within Mth.equal keeps velocity.
        double vx=move.hitX()?-wanted.x()*0.0:wanted.x(),vz=move.hitZ()?-wanted.z()*0.0:wanted.z(),vy=wanted.y();
        if(move.verticalCollision()&&(wanted.y()!=0||h))vy=(0.0-wanted.y())*1.0*0.0;
        // Body.slow_by_block after emit, before travel_in_air drag:
        // use the actual carried feet cell first (soul sand itself can
        // contain the feet above its 14/16 collision top). Only when its
        // factor is 1 does native read on_pos_of(0.500001F); its retained
        // supporting X/Z can differ from the center over an edge.
        var endSupport=move.support();
        var here=material.apply(containing(at));
        if(here==StaticDryMaterial.UNPROVED)return null;
        float speed=here.speed;
        if(speed==1F){
            var below=new BlockPos(endSupport==null?(int)Math.floor(at.x()):endSupport.x(),
                    (int)Math.floor(at.y()-(double).500001F),endSupport==null?(int)Math.floor(at.z()):endSupport.z());
            var ground=material.apply(below);if(ground==StaticDryMaterial.UNPROVED)return null;
            speed=ground.speed;
        }
        float across=(prior.onGround()?.6F:1F)*(1F-(1F-.91F)*1F),drag=1F-(1F-.98F)*1F;
        var velocity=new Vec3((vx*(double)speed)*(double)across,(vy-s.profile().body().gravity())*(double)drag,
                (vz*(double)speed)*(double)across);
        var carried=new Physics(at,velocity,move.onGround(),h,move.verticalCollision(),move.verticalBelow(),move.support(),false);
        float distance=dryMoveDistance+(float)(Math.sqrt(d.x()*d.x()+d.z()*d.z())*(double).6F);
        float fly=dryFlyDistance+(float)(Math.sqrt(d.x()*d.x()+d.y()*d.y()+d.z()*d.z())*(double).6F);
        // Native on_pos_of(.2F) takes the neutral support's x/z but the
        // requested below height (no fence/wall exceptions); 1e-5F
        // returns the actual standing support. These can differ after
        // a step and after first-good feet snap back on the next turn.
        var stood=endSupport==null?containing(new Vec3(at.x(),at.y()-(double)1e-5F,at.z())):endSupport;
        var effect=new BlockPos(endSupport==null?(int)Math.floor(at.x()):endSupport.x(),
                (int)Math.floor(at.y()-(double).2F),endSupport==null?(int)Math.floor(at.z()):endSupport.z());
        var standing=material.apply(stood);var effected=material.apply(effect);
        if(standing==StaticDryMaterial.UNPROVED||effected==StaticDryMaterial.UNPROVED)return null;
        boolean step=distance>dryNextStep&&standing.floor()&&move.onGround();
        boolean sound=step&&effected.floor();
        float next=step?(float)((int)distance+1L):dryNextStep;
        return new StaticDryTravel(new DryServerTravel(prior,carried,distance,fly,next,step,wetExit?Boolean.FALSE:null,false,null),wanted,sound,effected);
    }

    public enum WaterStanding { AIR, WATER, STONE, UNPROVED }
    public record StaticWaterTravel(DryServerTravel body,Vec3 asked,boolean audible){}
    /** A fluid exit is a read at the same already held static geometry
     * cut, not an opportunity to load or admit a new destination. */
    public interface HeldFluidExit {
        boolean owns(Aabb target);
        boolean anyLiquid(Aabb target);
    }

    /** Ordinary source-native water travel on the already certified
     * neutral static cuboids. Native bounce_after and emit execute on the
     * actual held collider result, before its water slow/fall adjustment
     * and actual swim exit clearance. */
    public StaticWaterTravel prepareHeldStaticWaterTravel(Vec3 pushed,boolean swimming,boolean fluidAbove,
            java.util.function.Function<BlockPos,WaterStanding> material,HeldFluidExit exit){
        return prepareHeldStaticWaterTravel(pushed,swimming,fluidAbove,0F,false,material,exit);
    }
    public StaticWaterTravel prepareHeldStaticWaterTravel(Vec3 pushed,boolean swimming,boolean fluidAbove,float waterEfficiency,boolean dolphinGrace,
            java.util.function.Function<BlockPos,WaterStanding> material,HeldFluidExit exit){
        if(!(waterEfficiency>=0F&&waterEfficiency<=1F))return null;
        var wanted=heldWaterServerVector(pushed,swimming,fluidAbove);if(wanted==null)return null;
        var s=snapshot();var prior=physics;var p=prior.position();var support=prior.supportingBlock();
        if(support!=null&&material.apply(support)!=WaterStanding.STONE)return null;
        var snapped=new Physics(p,wanted,prior.onGround(),prior.horizontalCollision(),prior.verticalCollision(),
                prior.verticalBelow(),support,false);
        var input=new Snapshot(snapped,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
        var move=((MovementCollisionWorld)world).heldDryPlayerMove(input,wanted);
        if(move==null||move.support()!=null&&material.apply(move.support())!=WaterStanding.STONE||
                move.onGround()&&move.support()==null)return null;
        var d=move.displacement();var at=move.updatePosition()?add(p,d):p;
        boolean h=move.hitX()||move.hitZ();
        double vx=move.hitX()?-wanted.x()*0.0:wanted.x(),vz=move.hitZ()?-wanted.z()*0.0:wanted.z(),vy=wanted.y();
        if(move.verticalCollision()&&(wanted.y()!=0||h))vy=(0.0-wanted.y())*1.0*0.0;
        var emitted=new Vec3(vx,vy,vz);
        // Native Living.travel_in_water uses entering onGround and
        // the equipped water-efficiency float. The zero server input
        // of this body leaves move_relative's acceleration zero.
        double y=vy*(double).8F,gravity=s.profile().body().gravity();
        if(!stockSprintRequested&&gravity!=0)y=wanted.y()<=0&&Math.abs(y-.005)>=.003&&Math.abs(y-gravity/16)<.003?-.003:y-gravity/16;
        double across=heldWaterDrag(waterEfficiency,prior.onGround(),dolphinGrace);
        var velocity=new Vec3(vx*across,y,vz*across);
        var carried=new Physics(at,velocity,move.onGround(),h,move.verticalCollision(),move.verticalBelow(),move.support(),false);
        float distance=dryMoveDistance+(float)(Math.sqrt(d.x()*d.x()+d.z()*d.z())*(double).6F);
        float fly=dryFlyDistance+(float)(Math.sqrt(d.x()*d.x()+d.y()*d.y()+d.z()*d.z())*(double).6F);
        var endSupport=move.support();
        var stood=endSupport==null?containing(new Vec3(at.x(),at.y()-(double)1e-5F,at.z())):endSupport;
        var effect=new BlockPos(endSupport==null?(int)Math.floor(at.x()):endSupport.x(),
                (int)Math.floor(at.y()-(double).2F),endSupport==null?(int)Math.floor(at.z()):endSupport.z());
        var standing=material.apply(stood);var effected=material.apply(effect);
        if(standing==WaterStanding.UNPROVED||effected==WaterStanding.UNPROVED)return null;
        boolean emit=distance>dryNextStep&&standing!=WaterStanding.AIR;
        boolean stepping=emit&&move.onGround()&&!swimming;
        // If the event-only standing step took place, the effect block
        // was air and player_step did not run. Otherwise the exact wet
        // neutral stone step draws the swim then muffled stone. The
        // unrelated liquid step sound type is outside this source.
        if(stepping&&(standing!=WaterStanding.STONE||effected==WaterStanding.WATER))return null;
        boolean audible=emit&&(!stepping||effected==WaterStanding.STONE);
        boolean muffled=stepping&&effected==WaterStanding.STONE;
        float next=emit?(float)((int)distance+1L):dryNextStep;
        if(h&&swimming){
            // Native jump_out_of_fluid uses the actual old body and its
            // after-drag vector; only the retained Y velocity changes on
            // success. No second displacement or recomputed emission.
            double up=velocity.y()+(double).6F-at.y()+p.y();
            var target=s.profile().body().pose().box(at,1F).move(velocity.x(),up,velocity.z());
            if(exit==null||!exit.owns(target))return null;
            var simulated=new Snapshot(carried,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                    s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
            Boolean free=((MovementCollisionWorld)world).heldWaterExitClear(simulated,target);
            if(free==null)return null;
            if(free&&!exit.anyLiquid(target)){
                velocity=new Vec3(velocity.x(),(double).3F,velocity.z());
                carried=new Physics(at,velocity,move.onGround(),h,move.verticalCollision(),move.verticalBelow(),move.support(),false);
            }
        }
        return new StaticWaterTravel(new DryServerTravel(prior,carried,distance,fly,next,emit,swimming,muffled,emitted),wanted,audible);
    }

    /** Native ordinary Living.travel_in_water, including an already
     * verified flat unit-stone support. Actual held voxel resolution is
     * still mandatory. No sidewall, ledge, bounce or arbitrary floor
     * collision is accepted by this source. */
    public DryServerTravel prepareHeldWaterServerTravel(Vec3 pushed,boolean swimming,boolean fluidAbove,
            Integer floorTop,java.util.function.Function<BlockPos,WaterStanding> material){
        return prepareHeldWaterServerTravel(pushed,swimming,fluidAbove,0F,false,floorTop,material);
    }
    public DryServerTravel prepareHeldWaterServerTravel(Vec3 pushed,boolean swimming,boolean fluidAbove,float waterEfficiency,boolean dolphinGrace,
            Integer floorTop,java.util.function.Function<BlockPos,WaterStanding> material){
        if(!(waterEfficiency>=0F&&waterEfficiency<=1F))return null;
        var wanted=heldWaterServerVector(pushed,swimming,fluidAbove);if(wanted==null)return null;
        var s=snapshot();var prior=physics;var p=prior.position();var b=profile.body();
        var support=prior.supportingBlock();
        if(floorTop==null&&(prior.onGround()||support!=null)||floorTop!=null&&p.y()<floorTop||
                support!=null&&(floorTop==null||support.y()!=floorTop-1||material.apply(support)!=WaterStanding.STONE))return null;
        var snapped=new Physics(p,wanted,prior.onGround(),prior.horizontalCollision(),prior.verticalCollision(),
                prior.verticalBelow(),support,false);
        var input=new Snapshot(snapped,s.facing(),s.profile(),s.firstGood(),s.lastGood(),s.knownMovement(),
                s.tick(),s.movePackets(),s.knownPackets(),s.floating(),s.floatingTicks(),s.loaded(),s.awaitingTeleport());
        var move=((MovementCollisionWorld)world).heldDryPlayerMove(input,wanted);
        if(move==null||move.hitX()||move.hitZ())return null;
        var d=move.displacement();
        double expectedY=floorTop==null?wanted.y():Math.max(wanted.y(),floorTop-p.y());
        boolean hit=wanted.y()!=expectedY;
        if(d.x()!=wanted.x()||d.z()!=wanted.z()||d.y()!=expectedY||wanted.y()!=0&&
                (move.verticalCollision()!=hit||move.verticalBelow()!=hit||move.onGround()!=hit)||
                move.onGround()&&(move.support()==null||floorTop==null||move.support().y()!=floorTop-1||
                        material.apply(move.support())!=WaterStanding.STONE)||
                !move.onGround()&&move.support()!=null)return null;
        var at=move.updatePosition()?AuthoritativeMovement.add(p,d):p;
        // Body.bounce_after for a real downward plain-stone collision.
        // The old vertical bits on a zero-Y client-owned move don't
        // independently cause restitution in native went.vertically.
        double bounceY=hit?(-wanted.y())*0.0:wanted.y();
        var emitted=new Vec3(wanted.x(),bounceY,wanted.z());
        double y=bounceY*(double).8F,gravity=b.gravity();
        if(!stockSprintRequested&&gravity!=0)y=wanted.y()<=0&&Math.abs(y-.005)>=.003&&Math.abs(y-gravity/16)<.003?-.003:y-gravity/16;
        double across=heldWaterDrag(waterEfficiency,prior.onGround(),dolphinGrace);
        var velocity=new Vec3(wanted.x()*across,y,wanted.z()*across);
        var carried=new Physics(at,velocity,move.onGround(),false,move.verticalCollision(),move.verticalBelow(),move.support(),false);
        float distance=dryMoveDistance+(float)(Math.sqrt(d.x()*d.x()+d.z()*d.z())*(double).6F);
        float fly=dryFlyDistance+(float)(Math.sqrt(d.x()*d.x()+d.y()*d.y()+d.z()*d.z())*(double).6F);
        var endSupport=move.support();
        var stood=endSupport==null?containing(new Vec3(at.x(),at.y()-(double)1e-5F,at.z())):endSupport;
        var standing=material.apply(stood);
        if(standing==WaterStanding.UNPROVED)return null;
        boolean emit=distance>dryNextStep&&standing!=WaterStanding.AIR;
        boolean wetStep=emit&&move.onGround()&&!swimming;
        if(wetStep){
            // Native Step uses both effect (.2F) and standing (1e-5F).
            // This ordinary supported source only owns their same stone
            // block; a retained off-plane different effect is not guessed.
            var effect=new BlockPos(stood.x(),(int)Math.floor(at.y()-(double).2F),stood.z());
            if(!effect.equals(stood)||standing!=WaterStanding.STONE)return null;
        }
        float next=emit?(float)((int)distance+1L):dryNextStep;
        return new DryServerTravel(prior,carried,distance,fly,next,emit,swimming,wetStep,emitted);
    }

    private double heldWaterDrag(float efficiency,boolean enteringGround,boolean dolphinGrace){
        float slow=stockSprintRequested?.9F:.8F;
        float walker=enteringGround?efficiency:efficiency*.5F;
        if(walker>0F)slow=slow+(.54600006F-slow)*walker;
        // Native Living.travel_in_water applies this after Depth Strider;
        // it overrides horizontal drag, not the vertical/gravity term.
        if(dolphinGrace)slow=.96F;
        return (double)slow;
    }

    /** Apply the look carried by a use-item packet without changing position or velocity. */
    public void useItemRotation(float yaw, float pitch) {
        float y = facing.yaw(), x = facing.pitch();
        if (Float.isFinite(yaw)) y = wrap(yaw) % 360F;
        if (Float.isFinite(pitch)) x = clamp(wrap(pitch), -90F, 90F) % 360F;
        facing = new Angles(y, x);
    }

    /** Called after the player's tick; the loading timeout advances only if its own tick ran. */
    public Result endServerTick(boolean playerTickRan) {
        if (disconnected != null) return disconnected(disconnected);
        if (playerTickRan && loadTimer > 0) loadTimer--;
        if(playerTickRan && profile.body().impulseGrace()>0)profile=new Profile(profile.mode(),profile.abilities(),
                profile.posture(),profile.body().withImpulseGrace(profile.body().impulseGrace()-1));
        ++tick;
        knownPackets = movePackets;
        Posture posture = profile.posture();
        if (floating && !posture.sleeping() && !posture.riding() && profile.body().alive()) {
            if (floatingTicks != Integer.MAX_VALUE) floatingTicks++;
            if (floatingTicks > maximumFloatingTicks(profile.body().gravity())) return disconnected(FLOATING);
        } else {
            floating = false;
            floatingTicks = 0;
        }
        return result(Outcome.ACCEPTED);
    }

    /** Original updatePlayerPose in the explicitly dry normal on-foot Survival cohort. */
    void updateOnFootPose(boolean shift){
        var posture=profile.posture();var body=profile.body();
        if(disconnected!=null||profile.mode()!=Mode.SURVIVAL||!body.alive()||body.noPhysics()||
                posture.credits()||posture.riding()||posture.sleeping()||posture.waitingForRespawn()||
                posture.changingDimension()||body.spinning()||body.gliding()||profile.abilities().flying()||
                body.pose()!=PlayerPose.STANDING&&body.pose()!=PlayerPose.CROUCHING&&body.pose()!=PlayerPose.SWIMMING)
            return;
        var current=snapshot();
        if(!fitsOnFoot(current,PlayerPose.SWIMMING))return;
        var desired=stockSwimPose?PlayerPose.SWIMMING:shift?PlayerPose.CROUCHING:PlayerPose.STANDING;
        var pose=fitsOnFoot(current,desired)?desired:
                fitsOnFoot(current,PlayerPose.CROUCHING)?PlayerPose.CROUCHING:PlayerPose.SWIMMING;
        if(pose!=body.pose())profile=new Profile(profile.mode(),profile.abilities(),posture,new Body(pose,body.scale(),
                body.stepHeight(),body.noPhysics(),body.gliding(),body.spinning(),body.levitation(),body.impulseGrace(),body.gravity(),body.alive()));
    }

    private boolean fitsOnFoot(Snapshot current,PlayerPose pose){
        return world.boxFree(current,pose.box(current.position(),current.profile().body().scale()).deflate(1.0e-7));
    }

    public void clientTickEnd() {
        if (!movedThisClientTick) knownMovement = ZERO;
        movedThisClientTick = false;
        positionThisClientTick = false;
    }

    public Result move(Packet packet, Rules rules, boolean gameRuns) {
        if (disconnected != null) return disconnected(disconnected);
        Objects.requireNonNull(packet);
        Objects.requireNonNull(rules);
        Vec3 reported = packet.position();
        Angles rotation = packet.angles();
        if (invalid(reported, rotation)) return disconnected(INVALID_MOVEMENT);
        if (reported != null) {
            if (positionThisClientTick) return disconnected(INVALID_MOVEMENT);
            positionThisClientTick = true;
        }
        if (profile.posture().credits()) return result(Outcome.CREDITS);
        if (tick == 0) beginServerTick();
        if (!clientLoaded()) return result(Outcome.NOT_LOADED);
        Angles turned = rotation == null ? facing : rotation;
        if (awaitingPosition != null) {
            Teleport resend = tick - awaitingTime > 20 ? teleport(awaitingPosition, facing) : null;
            facing = normalized(turned);
            return result(Outcome.AWAITING_TELEPORT, resend, false, false);
        }
        return positionChange(reported != null ? reported : physics.position(), turned, packet.ground(),
                packet.horizontalCollision(), reported != null, true, rules, gameRuns);
    }

    public Result acceptTeleport(int id, Vec3 position, Angles angles, Rules rules, boolean gameRuns) {
        if (disconnected != null) return disconnected(disconnected);
        if (id != teleportId) return result(Outcome.STALE_TELEPORT);
        Objects.requireNonNull(position);
        Objects.requireNonNull(angles);
        if (awaitingPosition == null || invalid(position, angles)) return disconnected(INVALID_MOVEMENT);
        Vec3 pending = awaitingPosition;
        awaitingPosition = null;
        movePosition(new Vec3(clamp(pending.x(), -30_000_000, 30_000_000), pending.y(),
                clamp(pending.z(), -30_000_000, 30_000_000)));
        facing = new Angles(facing.yaw() % 360F, clamp(facing.pitch(), -90F, 90F) % 360F);
        lastGood = physics.position();
        profile = new Profile(profile.mode(), profile.abilities(), profile.posture().completedDimensionChange(), profile.body());
        return positionChange(position, angles, false, false, false, false, rules, gameRuns);
    }

    /** Predicted next owner-issued absolute teleport; its ID is still allocated only by teleport(). */
    public int nextTeleportId() {
        return teleportId + 1 == Integer.MAX_VALUE ? 0 : teleportId + 1;
    }

    /** Ordinary living on-foot realm change. Current load state is retained until the client reenters. */
    public Teleport changeRealm(World destination,Vec3 to,Angles look) {
        Objects.requireNonNull(destination);Objects.requireNonNull(to);Objects.requireNonNull(look);
        var p=profile.posture();
        if(disconnected!=null||awaitingPosition!=null||p.changingDimension()||p.riding()||p.sleeping()||p.credits()
                ||p.waitingForRespawn()||!profile.body().alive()||invalid(to,look))
            throw new IllegalStateException("movement owner cannot change realm now");
        world=destination;
        profile=new Profile(profile.mode(),profile.abilities(),new Posture(false,false,false,false,true),profile.body());
        physics=new Physics(physics.position(),ZERO,false,false,false,false,null,false);
        knownMovement=ZERO;positionThisClientTick=false;movedThisClientTick=false;floating=false;floatingTicks=0;
        var result=teleport(to,look);
        beginServerTick();
        return result;
    }

    /** A new player body, retaining the mode, connection teleport ID and tick counter. */
    public Teleport respawn(World destination,Vec3 to,Angles look){
        Objects.requireNonNull(destination);Objects.requireNonNull(to);Objects.requireNonNull(look);
        if(disconnected!=null||profile.body().alive()||(profile.mode()!=Mode.SURVIVAL&&profile.mode()!=Mode.ADVENTURE)||
                !profile.posture().waitingForRespawn()||invalid(to,look))
            throw new IllegalStateException("movement owner does not have a normal dead survival player");
        var body=profile.body();
        world=destination;profile=new Profile(profile.mode(),profile.abilities(),Posture.ON_FOOT,
                new Body(PlayerPose.STANDING,body.scale(),body.stepHeight(),false,false,false,false,0,body.gravity(),true));
        stockSprintSeen=stockSprintRequested=stockSwimPose=stockShift=false;stockSprintRevision=stockSprintFlagRevision=0;
        resetClientLoadTimer();
        physics=new Physics(physics.position(),ZERO,false,false,false,false,null,false);
        knownMovement=ZERO;positionThisClientTick=false;movedThisClientTick=false;floating=false;floatingTicks=0;
        var result=teleport(to,look);
        beginServerTick();
        return result;
    }

    public Teleport teleport(Vec3 to, Angles toFacing) { return teleportRelative(to, toFacing, 0); }

    /** Native Relative flags: protocol fields stay relative even as the resulting server state is absolute. */
    public Teleport teleportRelative(Vec3 to, Angles toFacing, int relatives) {
        Objects.requireNonNull(to);
        Objects.requireNonNull(toFacing);
        if (!Double.isFinite(to.x()) || !Double.isFinite(to.y()) || !Double.isFinite(to.z()) || invalid(to, toFacing)) {
            throw new IllegalArgumentException("teleport destination must be finite");
        }
        Vec3 before = physics.position();
        double ox = has(relatives, REL_X) ? before.x() : 0, oy = has(relatives, REL_Y) ? before.y() : 0,
                oz = has(relatives, REL_Z) ? before.z() : 0;
        float angleY = (has(relatives, REL_YAW) ? facing.yaw() : 0F) + toFacing.yaw();
        float angleX = clamp((has(relatives, REL_PITCH) ? facing.pitch() : 0F) + toFacing.pitch(), -90F, 90F);
        var absolute = new Angles(angleY, angleX);
        Vec3 remembered = world.playerKnownMovement(snapshot());
        if (has(relatives, ROTATE_DELTA)) remembered = rotateDelta(remembered, facing, absolute);
        var kept = new Vec3(has(relatives, DELTA_X) ? remembered.x() + 0 : 0,
                has(relatives, DELTA_Y) ? remembered.y() + 0 : 0,
                has(relatives, DELTA_Z) ? remembered.z() + 0 : 0);
        if(teleportId!=0)retireDryServerEmission();
        awaitingTime = tick;
        teleportId = nextTeleportId();
        physics = new Physics(new Vec3(ox + to.x(), oy + to.y(), oz + to.z()), kept, physics.onGround(),
                physics.horizontalCollision(), physics.verticalCollision(), physics.verticalBelow(), physics.supportingBlock(), physics.blockless());
        awaitingPosition = physics.position();
        facing = absolute;
        Teleport correction = new Teleport(teleportId, to, ZERO, toFacing, relatives);
        world.teleported(snapshot(), before, correction);
        return correction;
    }

    /** PositionMoveRotation ROTATE_DELTA: x-axis pitch, then y-axis yaw, with the 26.4 Mth steps. */
    public static Vec3 rotateDelta(Vec3 v, Angles from, Angles to) {
        double pitch = (float) ((from.pitch() - to.pitch()) * .017453292519943295);
        double pc = tableCos(pitch), ps = tableSin(pitch);
        double py = v.y() * pc + v.z() * ps, pz = v.z() * pc - v.y() * ps;
        double yaw = (float) ((from.yaw() - to.yaw()) * .017453292519943295);
        double yc = tableCos(yaw), ys = tableSin(yaw);
        return new Vec3(v.x() * yc + pz * ys, py, pz * yc - v.x() * ys);
    }

    private static final double SIN_SCALE = 10430.378350470453;
    public static float tableSin(double a) {
        return a >= 0 ? sinAt((long) (a * SIN_SCALE + .5) & 65535) : -sinAt((long) (-a * SIN_SCALE + .5) & 65535);
    }
    public static float tableCos(double a) { return sinAt((long) (Math.abs(a) * SIN_SCALE + 16384 + .5) & 65535); }
    private static float sinAt(long at) {
        if (at == 0 || at == 32768) return 0;
        if (at == 16384) return 1;
        if (at == 49152) return -1;
        return (float) Math.sin(at / SIN_SCALE);
    }

    private Result positionChange(Vec3 to, Angles turned, boolean ground, boolean horizontal, boolean walk,
                                  boolean packet, Rules rules, boolean gameRuns) {
        Vec3 start = physics.position();
        if (profile.posture().riding()) {
            snap(start, turned);
            return result(Outcome.TURN_ONLY);
        }
        Vec3 target = clampPosition(to);
        Vec3 fromTick = delta(target, firstGood == null ? start : firstGood);
        if (profile.posture().sleeping()) {
            Teleport correction = squareLength(fromTick) > 1 ? teleport(start, wrapped(turned)) : null;
            return result(Outcome.SLEEPING, correction, false, false);
        }
        if (gameRuns) ++movePackets;
        int packets = movePackets - knownPackets;
        if (packets > 5) packets = 1;
        Body body = profile.body();
        boolean gliding = body.gliding();
        boolean checks = rules.worldMovementCheck() && (!gliding || rules.elytraMovementCheck());
        double limit = gliding ? 300 : 100;
        if (gameRuns && checks && !profile.posture().changingDimension()
                && squareLength(fromTick) - squareLength(physics.velocity()) > limit * packets * flyMargin(profile.abilities())) {
            return result(Outcome.TOO_QUICK, teleport(start, facing), false, false);
        }
        Snapshot before = snapshot();
        Aabb old = before.box();
        Vec3 wanted = delta(target, lastGood == null ? start : lastGood);
        boolean stoodOnSomething = physics.verticalBelow();
        Angles normalized = normalized(turned);
        boolean crosses = walk && (world.listensForMoveBlock() || moveGate != null && moveGate.listensForMoveBlock())
                && !containing(start).equals(containing(target));
        boolean changes = packet && (world.listensForMove() || moveGate != null && moveGate.listensForMove())
                && (!same(start, target) || !same(facing, normalized));
        // The old client path owns acceptance but not the native step
        // clock. Never guess that a simulated packet drew no emission,
        // even if its later placement is rejected.
        if(wanted.x()!=0||wanted.y()!=0||wanted.z()!=0||dryMoveDistance>dryNextStep)retireDryServerEmission();
        physics = Objects.requireNonNull(world.simulate(before, wanted, ground));
        Snapshot simulated = snapshot();
        double wx = target.x() - physics.position().x(), wz = target.z() - physics.position().z();
        boolean spectator = profile.mode() == Mode.SPECTATOR;
        boolean wrong = !profile.posture().changingDimension() && wx * wx + wz * wz > .0625
                && profile.mode() != Mode.CREATIVE && !spectator && body.impulseGrace() == 0;
        if (!body.noPhysics() && ((wrong && world.boxFree(simulated, old))
                || world.collidesWithAnythingNew(simulated, old, target))) {
            return reject(start, turned, ground, Outcome.BLOCKED, wrong);
        }
        if (changes || crosses) {
            var plan = new Proposed(before, simulated, target, normalized, walk, crosses, changes);
            Cancel cancellation = world.cancel(plan);
            if (cancellation == Cancel.NONE && moveGate != null) cancellation = moveGate.cancel(plan);
            if (cancellation != Cancel.NONE) {
                boolean whole = cancellation == Cancel.MOVE;
                Result rejected = reject(start, whole ? before.facing() : turned, ground,
                        whole ? Outcome.CANCELLED_MOVE : Outcome.CANCELLED_BLOCK, wrong);
                world.finishedWalk(snapshot());
                return rejected;
            }
        }
        snap(target, turned);
        floating = wanted.y() >= -.03125 && !stoodOnSomething && !spectator && !rules.allowFlight()
                && !profile.abilities().mayFly() && !body.levitation() && !gliding && !body.spinning()
                && world.noBlocksAround(snapshot());
        physics = new Physics(physics.position(), physics.velocity(), ground, horizontal, physics.verticalCollision(),
                physics.verticalBelow(), physics.supportingBlock(), physics.blockless());
        world.playerMoved(snapshot(), start, ground, true, wanted.y() > 0);
        world.resolveImpulse(snapshot(), ground, gliding || body.spinning());
        knownMovement = delta(physics.position(), start);
        movedThisClientTick = true;
        boolean acted = squareLength(knownMovement) > (double) 1.0E-5F;
        lastGood = physics.position();
        if (changes || crosses) world.finishedWalk(snapshot());
        return result(Outcome.ACCEPTED, null, wrong, acted);
    }

    private Result reject(Vec3 start, Angles turn, boolean ground, Outcome why, boolean wrong) {
        Teleport correction = teleport(start, wrapped(turn));
        world.playerMoved(snapshot(), start, ground, false, false);
        return result(why, correction, wrong, false);
    }

    private void movePosition(Vec3 position) {
        physics = new Physics(position, physics.velocity(), physics.onGround(), physics.horizontalCollision(),
                physics.verticalCollision(), physics.verticalBelow(), physics.supportingBlock(), physics.blockless());
    }

    private void snap(Vec3 at, Angles turn) {
        Vec3 previous = physics.position();
        movePosition(clampPosition(at));
        facing = normalized(turn);
        world.updateChunkView(snapshot(), previous);
    }

    private boolean clientLoaded() { return !profile.posture().waitingForRespawn() && loadTimer <= 0; }

    private Result result(Outcome o) { return result(o, null, false, false); }

    private Result result(Outcome o, Teleport correction, boolean wrong, boolean acted) {
        return new Result(o, snapshot(), correction, null, wrong, acted);
    }

    private Result disconnected(String why) {
        disconnected = why;
        return new Result(Outcome.DISCONNECTED, snapshot(), null, why, false, false);
    }

    public static int maximumFloatingTicks(double gravity) {
        if (gravity < (double) 1.0E-5F) return Integer.MAX_VALUE;
        double m = .08 / gravity;
        return (int) Math.ceil(80 * (m > 1 ? m : 1));
    }

    private static boolean has(int flags, int flag) { return (flags & flag) != 0; }

    private static boolean invalid(Vec3 p, Angles a) {
        return (p != null && (Double.isNaN(p.x()) || Double.isNaN(p.y()) || Double.isNaN(p.z())))
                || (a != null && (!Float.isFinite(a.yaw()) || !Float.isFinite(a.pitch())));
    }

    private static Vec3 clampPosition(Vec3 p) {
        return new Vec3(clamp(p.x(), -30_000_000, 30_000_000), clamp(p.y(), -20_000_000, 20_000_000),
                clamp(p.z(), -30_000_000, 30_000_000));
    }

    private static double flyMargin(Abilities a) {
        if (!a.flying() || a.flyingSpeed() <= .05F) return 1;
        double ratio = a.flyingSpeed() / .05F;
        return ratio * ratio;
    }

    private static Angles normalized(Angles a) { return new Angles(wrap(a.yaw()) % 360F, clamp(wrap(a.pitch()), -90F, 90F) % 360F); }
    private static Angles wrapped(Angles a) { return new Angles(wrap(a.yaw()), wrap(a.pitch())); }
    private static float wrap(float degrees) {
        float r = degrees % 360F;
        if (r >= 180) r -= 360;
        if (r < -180) r += 360;
        return r;
    }
    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
    private static Vec3 delta(Vec3 a, Vec3 b) { return new Vec3(a.x() - b.x(), a.y() - b.y(), a.z() - b.z()); }
    static Vec3 add(Vec3 a, Vec3 b) { return new Vec3(a.x() + b.x(), a.y() + b.y(), a.z() + b.z()); }
    private static double squareLength(Vec3 v) { return v.x() * v.x() + v.y() * v.y() + v.z() * v.z(); }
    private static boolean same(Vec3 a, Vec3 b) { return a.x() == b.x() && a.y() == b.y() && a.z() == b.z(); }
    private static boolean same(Angles a, Angles b) { return a.yaw() == b.yaw() && a.pitch() == b.pitch(); }
    private static BlockPos containing(Vec3 p) { return new BlockPos((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())); }
}

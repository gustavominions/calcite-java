package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AnimalGrowth;
import calcite.game.DroppedItem;
import calcite.game.EntityNumbers;
import calcite.game.MobEffects.Kind;
import calcite.game.PlayerInventory;
import calcite.game.SheepGrazing;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PackedVelocity.Vec;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayItemEntityPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Dimension-owned loose items. The tick owner loads, moves, merges and picks up items.
 * Sidecar writes are explicit and preserve unrelated entity records.
 */
public final class LiveItemEntities {
    /** Actual owned resident before health is changed. */
    public record ResidentHeal(int entity,UUID uuid,float amount,String reason) {}
    public record HealDecision(boolean cancelled,float amount) {
        public HealDecision{
            if(!Float.isFinite(amount)||amount<0)throw new IllegalArgumentException("invalid heal amount");
        }
    }
    public Runnable onResidentHeal(java.util.function.Function<ResidentHeal,HealDecision> listener){
        check();var detach=mobs.onHeal(listener);
        return ()->{if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign resident heal owner");detach.run();};
    }
    /** Effective pre-armor increment for an admitted melee or owned projectile hit. */
    public record ResidentDamage(int entity,UUID victim,UUID attacker,int residentAttacker,String damageType,float amount,double knockback) {}
    public record DamageDecision(boolean cancelled,float amount,double knockback) {
        public DamageDecision{
            if(!Float.isFinite(amount)||amount<0||!Double.isFinite(knockback)||knockback<0)
                throw new IllegalArgumentException("invalid damage edit");
        }
    }
    private java.util.function.Function<ResidentDamage,DamageDecision> damageListener;
    public Runnable onResidentDamage(java.util.function.Function<ResidentDamage,DamageDecision> listener){
        check();Objects.requireNonNull(listener);
        if(damageListener!=null)throw new IllegalStateException("resident damage listener already bound");
        damageListener=listener;
        return ()->{if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign resident damage owner");
            if(damageListener==listener)damageListener=null;};
    }
    /** Current stock player owner as an admitted resident-sourced hit is about to be applied. */
    public record PlayerDamage(UUID victim,int entity,UUID attacker,int residentAttacker,String damageType,
            AuthoritativeMovement.Snapshot motion,int level,int food,float saturation,int selected,float health,
            float amount,double knockback) {}
    private java.util.function.Function<PlayerDamage,DamageDecision> playerDamageListener;
    public Runnable onPlayerDamage(java.util.function.Function<PlayerDamage,DamageDecision> listener){
        check();Objects.requireNonNull(listener);
        if(playerDamageListener!=null)throw new IllegalStateException("player damage listener already bound");
        playerDamageListener=listener;
        return ()->{if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign player damage owner");
            if(playerDamageListener==listener)playerDamageListener=null;};
    }
    boolean listensForPlayerDamage(){check();return playerDamageListener!=null;}
    DamageDecision playerDamage(UUID victim,int entity,int attacker,UUID expectedAttacker,String damageType,AuthoritativeMovement.Snapshot motion,
                                StockPlayVitals vitals,StockPlayInventoryOwner inventory,float amount,double push){
        check();
        var actor=mobs.pluginState(attacker);
        if(actor==null||!actor.uuid().equals(expectedAttacker)||victim==null||playerDamageListener==null)
            return new DamageDecision(false,amount,push);
        var status=vitals.status();
        return playerDamageListener.apply(new PlayerDamage(victim,entity,actor.uuid(),attacker,damageType,motion,
                status.experience().level(),status.food(),status.saturation(),inventory.selected(),status.health(),amount,push));
    }

    /** A projectile collision has exactly one target, either an entity or a block. */
    public record ProjectileImpact(int projectile,UUID projectileUuid,Integer entity,calcite.game.BlockPos block) {}
    /** Private stock first-hit continuation: target pulse or saved receiver, never both. */
    record ArrowTargetPost(BlockPos pos,int before,int next,boolean pending,long due){}
    record ArrowLandPost(LiveSavedVibrations.Candidate candidate,ArrowTargetPost target){
        ArrowLandPost(LiveSavedVibrations.Candidate candidate){this(candidate,null);}
        Tag struckState(){return target==null?LiveEmbeddedArrows.STONE:calcite.world.VanillaWorldRegistries.v26_4_1().blockStates().encode(target.before);}
        boolean needsCommit(){return candidate!=null||target!=null;}
    }
    /** Native order: a positive living hit posts ENTITY_DAMAGE before
     * Projectile.onHit posts PROJECTILE_LAND. Either candidate may win.
     * A known refusal after the first physical write resumes only the second. */
    static final class OrderedProjectileLand{
        final ArrowLandPost first,second;boolean firstCommitted;
        OrderedProjectileLand(ArrowLandPost first,ArrowLandPost second){this.first=Objects.requireNonNull(first);this.second=second;}
        boolean commit(World world)throws IOException{
            if(!firstCommitted){if(!world.commitArrowLand(first))return false;firstCommitted=true;}
            return second==null||world.commitArrowLand(second);
        }
    }
    record DripleafLandPlan(BlockPos pos,int before,int next,long due,LiveSavedVibrations.Candidate receiver){}
    static final class DripleafLandPost {
        final DripleafLandPlan plan;boolean completed;
        DripleafLandPost(DripleafLandPlan plan){this.plan=Objects.requireNonNull(plan);}
    }
    public enum Fluid { NONE, WATER, LAVA }
    public record Move(Vec3 position, Vec3 velocity, boolean onGround,calcite.game.BlockPos support,boolean supportKnown,boolean horizontalCollision) {
        public Move(Vec3 position,Vec3 velocity,boolean onGround,BlockPos support,boolean supportKnown){this(position,velocity,onGround,support,supportKnown,false);}
        public Move(Vec3 position,Vec3 velocity,boolean onGround){this(position,velocity,onGround,null,false);}
    }
    enum NativeItemReads { NONE,FAST,NORMAL,NORMAL_EDGE }
    enum NativeSnowballReads { NONE,DRY,DRY_FLUID_CONTINUITY }
    public record ItemSurface(float speed,float friction) {}
    /** Stock dry movement proof: support friction at entry, speed at the resolved position. */
    public record DryFloor(Move move,float friction,float speed,boolean honey) {
        public DryFloor(Move move,float friction){this(move,friction,1F,false);}
        public DryFloor(Move move,float friction,float speed){this(move,friction,speed,false);}
    }
    record NativeGroundCarry(Move move,Vec3 displacement){}
    /** Actual dry living restitution, later stepOn damping, and accepted native posts. */
    enum PowderSnowContact { AIR, SIDE, FEET }
    public record NativeLivingRebound(Move move,Vec3 velocity,double fall,float distance,boolean stepped) {}
    /** Ordinary supported resident inside effects, consumed by its next self move. */
    public enum ResidentStuck {
        NONE(1,1,1), WEB(.25,(double).05F,.25), YOUNG_BERRY((double).8F,.75,(double).8F), POWDER_SNOW((double).9F,1.5,(double).9F);
        private final double x,y,z;
        ResidentStuck(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        Vec3 scale(Vec3 wanted){return new Vec3(wanted.x()*x,wanted.y()*y,wanted.z()*z);}
    }
    public record NativeProjectileFluid(boolean wet,boolean waterEyes,Vec3 velocity,boolean submergedBubble){
        public NativeProjectileFluid(boolean wet,boolean waterEyes,Vec3 velocity){this(wet,waterEyes,velocity,false);}
    }
    public record NativeItemWater(Vec3 requested,Vec3 after){}
    public record NativeItemLava(Vec3 requested,Vec3 after){}
    public record NativeItemHoney(Move move,Vec3 velocity,double fall){}
    public record NativeItemCactus(Move move,int damage){}
    public record NativeItemFire(Move move,int fire,int beforeDamage,int insideDamage){}
    public record NativeLivingHoney(Move move,Vec3 velocity,double fall,boolean slid){}
    public record NativeLivingWater(Move move,Vec3 wanted,Vec3 velocity,float movedDistance){}
    record NativeFloatTravel(NativeLivingWater water,StockFloatGoal.Turn goal){}
    record NativeFarmFluidTravel(Move move,Vec3 velocity,double fall,boolean wet,int air,float distance,float nextStep,float yaw,
            StockFloatGoal.Turn goal,ResidentIdleAmbient.Sound splash,ResidentIdleAmbient.Sound movementSound){}
    record NativeDryStroll(Move move,Vec3 velocity,double fall,StockDryStroll.Turn goal){}
    public record LivingFall(calcite.game.BodyKinematics.Fall fall,ResidentStuck stuck){}
    /** An admitted unblocked dry travel and its ordered sticky contact result. */
    public record DryInside(Move move,LivingFall contact){}

    public interface World extends SheepGrazing.Terrain {
        boolean available(ChunkPos column);
        /** Current real level clock for an out-of-turn item retirement. */
        default long itemSourceGameTime(){return Long.MIN_VALUE;}
        /** Entity section queries require the current published holder,
         * not a stale body retained for save/pin or a draining full() read. */
        default boolean noSlimeReceivers(Vec3 at){return false;}
        default String stockSlimeStep(Vec3 at){return null;}
        default Boolean nativeChickenStanding(Move move){return null;}
        default boolean acceptNativeChickenMovement(UUID source,Move move,Vec3 feet,float width,float height,Vec3 wanted,
                                                    boolean step,boolean landed,boolean flap){return false;}
        default boolean acceptNativeNeutralMovementEvents(UUID source,Move move,Vec3 feet,float width,float height,Vec3 wanted,boolean step,boolean landed){return false;}
        default int nativeLivingSlimeLayer(Vec3 feet,Vec3 wanted){return Integer.MIN_VALUE;}
        default NativeLivingRebound nativeLivingSlimeFloor(UUID source,Vec3 feet,float width,float height,Vec3 wanted,
                boolean ground,boolean noGravity,double fall,float distance,float nextStep,int layer){return null;}
        default boolean acceptNativeCorpseStep(UUID source,Move move,Vec3 feet,float width,float height,Vec3 wanted){return false;}
        default boolean acceptNativeCorpseLanding(UUID source,Move move,Vec3 feet,float width,float height,Vec3 wanted){return false;}
        /** Null means this ray cannot be resolved by the held stock cut. */
        default Boolean stockSlimeSight(Vec3 from,Vec3 to){return null;}
        default boolean stockSlimeContactListed(ChunkPos column){return false;}
        default int stockSlimeCramming(){return -1;}
        default boolean residentSearchAccessible(ChunkPos column){return available(column);}
        /** An authoritative entity-search withdrawal, not a missing
         * admission or an instruction to load/advance a column. */
        default boolean residentSearchKnownClosed(ChunkPos column){return false;}
        /** Entire ordinary embedded-arrow contact shell is physically held and unchanged. */
        /** Retained stone arrow's actual bounded dry vertical corridor, headless only.
         * A missed ray is an admitted air turn, null an unsupported cut. */
        default calcite.game.BlockRaycast.Hit releasedArrowStep(Vec3 position,Vec3 motion,boolean release){return null;}
        /** Native accepted ordinary stone arrow source: no new projectile,
         * movement or notification permission is inferred by a read. */
        default boolean acceptNativeArrowBodyReads(Vec3 before,Vec3 motion,calcite.game.BlockRaycast.Hit ray,
                Vec3 after,boolean embeddedEntry,boolean removed){return false;}

        default boolean releasedArrowAdmission(Vec3 position,Vec3 motion,boolean release){return releasedArrowStep(position,motion,release)!=null;}
        default boolean embeddedArrowContact(Vec3 position){return false;}
        default boolean embeddedArrowContact(Vec3 position,Tag state){
            return LiveEmbeddedArrows.stoneState(state)&&embeddedArrowContact(position);
        }
        /** One proven ordinary air/stone next-turn hit, with no unknown event receivers. */
        default calcite.game.BlockRaycast.Hit firstArrowStoneHit(Vec3 position,Vec3 motion){return null;}
        default calcite.game.BlockRaycast.Hit firstArrowBlockHit(Vec3 position,Vec3 motion,boolean ownerless){
            return firstArrowStoneHit(position,motion);
        }
        default void ordinaryArrowHitSound(Vec3 position,float pitch){}
        default Optional<ArrowLandPost> prepareArrowLand(calcite.game.BlockPos hit,UUID source,UUID owner,long time){
            return Optional.empty();
        }
        default Optional<ArrowLandPost> prepareArrowLand(calcite.game.BlockRaycast.Hit hit,UUID source,UUID owner,long time){
            return prepareArrowLand(hit.block(),source,owner,time);
        }
        default Optional<ArrowLandPost> prepareReleasedArrowLand(calcite.game.BlockRaycast.Hit hit,UUID source,UUID owner,long time){
            return prepareArrowLand(hit,source,owner,time);
        }
        default boolean commitArrowLand(ArrowLandPost post)throws IOException{return false;}
        Move move(Vec3 position, Vec3 velocity);
        default Move moveItem(Vec3 position,Vec3 velocity,boolean noGravity){return move(position,velocity);}
        default List<Aabb> ordinaryPistonPushBoxes(BlockPos source,ResidentPistonShape moving){return List.of();}
        default Move moveResidentByPiston(BlockPos source,ResidentPistonShape moving,Vec3 feet,Vec3 velocity,Vec3 requested,double width,double height){return null;}
        default Move moveItemByPiston(BlockPos source,ResidentPistonShape moving,Vec3 feet,Vec3 velocity,Vec3 requested){return null;}
        default Move moveResidentByLid(BlockPos source,Vec3 feet,Vec3 velocity,Vec3 requested,double width,double height){return null;}
        default Move moveItemByLid(BlockPos source,Vec3 feet,Vec3 velocity,Vec3 requested){return null;}
        default calcite.game.BodyKinematics.Fall itemFallWithLid(Aabb body,Vec3 asked,Vec3 actual,double prior,
                boolean ground,double preceding,boolean queued){
            return residentFall(body,asked,actual,prior,ground);
        }
        /** Only the actual admitted stock living turn opens and commits this
         * private read cut. Other movement/geometry calls own no requests. */
        /** Native accepted short loose-item turn, then its independent
         * post-merge rainy fluid phase. No geometry witness may issue reads. */
        default NativeItemReads acceptNativeItemReads(Vec3 before,Vec3 motion,boolean ground,double fall,
                BlockPos support,Vec3 previousFrom,Vec3 previousTo,Vec3 at,Vec3 velocity,Move moved,boolean rest,boolean first){
            return NativeItemReads.NONE;
        }
        default void finishNativeItemReads(Vec3 at,NativeItemReads reads){}
        default void nativeSlimeRainFacts(java.util.function.BooleanSupplier raining,StockSpawnSettings climate,int sea){}
        default boolean stockSlimeRainSupported(){return false;}
        /** Current ordinary held source with known no precipitation, not
         * an inference from a quiet rain callback or unloaded light. */
        default boolean stockZombieDrySun(Vec3 feet,float height){return false;}
        default void acceptNativeSlimeRain(Vec3 feet,float height,boolean fast){}
        /** Actual held stock body precipitation; absent means the owner
         * could not prove the source, never synthetic dry weather. */
        default Optional<Boolean> ordinaryNativeBodyRain(Vec3 feet,float height){return Optional.empty();}
        default Optional<Boolean> nativeSmallFireballDryTick(Vec3 from,Vec3 end,calcite.game.BlockRaycast.Hit ray){return Optional.empty();}
        default boolean acceptNativeFlatSlimeReads(Vec3 feet,Vec3 velocity,int size,float movementSpeed,boolean grounded,StockSlimeAi.Turn move){return false;}
        /** Native XP orb's dry ordinary movement prefix, before Body.land's
         * existing real receiver callback and the rain/friction suffix. */
        default boolean acceptNativeOrbReadPrefix(calcite.game.ExperienceOrb orb,Vec3 before,Vec3 wanted,double fall){return false;}
        default void finishNativeOrbReadFriction(calcite.game.ExperienceOrb orb){}

        default void beginNativeResidentReads(Vec3 feet,float width,float height,float eyes,boolean alive,boolean grounded,boolean travel){}
        default boolean beginNativeBankResidentReads(Vec3 feet,float width,float height,float eyes,BlockPos support,Vec3 anchor){return false;}
        /** Already selected ordinary farm travel at a missing neighbor;
         * this private source prefix must precede its actual goal pass. */
        default boolean beginNativeLivingEdgeReads(Vec3 feet,float width,float height,float eyes,Vec3 wanted){return false;}
        default Move simpleDryLivingEdge(Vec3 feet,float width,float height,Vec3 wanted){return null;}
        default void freezeNativeResidentReads(Move accepted){}
        default void discardNativeResidentReads(){}
        default boolean acceptNativeResidentReads(Move move,Vec3 feet,float width,float height,Vec3 ask,Vec3 actual){return false;}
        /** Witness only a dry, collision-free ordinary vertical travel. */
        default Move simpleDryVertical(Vec3 feet,double width,double height,double dy){return null;}
        /** Collision-free stock-air sweep for an otherwise isolated dry adult body. */
        /** Exact unblocked zero-input carry out of a dry stock climbable into air. */
        default NativeLivingHoney nativeLivingHoney(Aabb body,Vec3 feet,float width,float height,Vec3 snapped,double prior,boolean noGravity,boolean still){return null;}
        default int drawLivingHoney(){return 0;}
        default Move simpleDryCorpseClimb(Vec3 feet,double width,double height,Vec3 clamped){return null;}
        default boolean acceptNativeCorpseClimb(UUID source,Move move,Vec3 feet,float width,float height,Vec3 wanted,boolean step){return false;}
        default Move simpleDryClimbExit(Vec3 feet,double width,double height,Vec3 clamped){return null;}
        default Move simpleDryAir(Vec3 feet,double width,double height,Vec3 wanted){return null;}
        default Move simpleDrySlimeCeiling(Vec3 feet,float width,Vec3 wanted,boolean grounded){return null;}
        /** Ordinary active cube at a proved static neutral FULL wall/floor.
         * Same held living collider, including resolved emission displacement. */
        default boolean nativeGroundSlimeHeld(Vec3 feet,float width,boolean grounded){return false;}
        default NativeGroundCarry nativeGroundSlimeCarry(Vec3 feet,float width,Vec3 wanted,boolean grounded,boolean lifted){return null;}
        default PowderSnowContact nativeStillPowderSnow(Aabb body,Vec3 feet,float width,float height,double fall,boolean admission){return null;}
        default boolean acceptNativeLocalFreeze(Vec3 feet){return false;}
        default int nativeStillCactus(Aabb body,Vec3 feet,float width,float height,boolean admission){return 0;}
        default boolean acceptStillCactusLocal(Vec3 feet){return false;}
        default boolean nativeStillMagma(Aabb body,Vec3 feet,float width,float height,boolean admission){return false;}
        default boolean acceptStillMagmaLocal(Vec3 feet){return false;}
        default boolean nativeStillOre(Aabb body,Vec3 feet,float width,float height,boolean admission){return false;}
        default boolean queueNativeOreStep(java.util.UUID source,Vec3 feet){return false;}
        default NativeItemFire nativeItemFire(Aabb body,Vec3 feet,Vec3 wanted,int fire,int health,boolean noGravity,boolean admission){return null;}
        default NativeItemCactus nativeItemCactus(Aabb body,Vec3 feet,Vec3 wanted,int health,boolean noGravity,boolean admission){return null;}
        default NativeItemHoney nativeItemHoney(Aabb body,Vec3 feet,Vec3 wanted,double prior,boolean noGravity,boolean admission){return null;}
        default DryInside nativeItemWeb(Aabb body,Vec3 feet,Vec3 wanted,double prior,boolean consumed,boolean admission){return null;}
        default DryInside simpleDryInside(Aabb body,Vec3 feet,float width,float height,Vec3 wanted,double prior,
                                          boolean consumed){return null;}
        /** Airborne neutral full-cube contact, with native signed restitution. */
        default Move simpleDryCollision(Vec3 feet,double width,double height,Vec3 wanted){return null;}
        default boolean nativeAirborneMeleeSpace(Vec3 feet,double width,double height){return false;}
        default boolean nativeBlazeLandUnsupported(List<calcite.game.BlockPos> trials){return false;}
        /** Dry airborne retained dead body through inert web/berry cells;
         * native Mob.inside_walk gives a corpse no living contacts. */
        default Move simpleDryCorpseInside(Vec3 feet,double width,double height,Vec3 wanted){return null;}
        /** Native one-cell cushion support, only with no present level audience. */
        default Boolean headlessCushionSupport(Vec3 feet){return null;}
        default boolean headlessFrameAudienceFree(){return false;}
        default Boolean headlessPaintingSupport(StockHeadlessPainting.Body painting){return null;}
        default Boolean headlessFrameSupport(StockHeadlessFrame.Body frame){return null;}
        default boolean headlessFrameBreakClear(StockHeadlessFrame.Body frame){return false;}
        /** Loaded exact stock heart block/tag UUID relation; null if unavailable or ambiguous.
         * A receipt must not set Mob.heart_protects or authorize a teardown. */
        default Boolean savedCreakingHeartMatch(BlockPos home,UUID uuid){return null;}
        /** Exact headless NoAI still-body geometry of the canonical stock creaking, no new queries. */
        default boolean dryHeadlessCreakingStill(Vec3 feet,boolean grounded){return false;}
        /** Neutral flat support, with dry air above it and no other collision or inside effect. */
        default Move simpleDryFloor(Vec3 feet,double width,double height,double dy,boolean entryGround){return null;}
        /** Neutral flat support across the complete horizontal carry and landing sweep. */
        default Move simpleDryFloor(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround){return null;}
        default DryFloor simpleDryFloorCarry(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround){
            var move=wanted.x()==0&&wanted.z()==0?simpleDryFloor(feet,width,height,wanted.y(),entryGround):
                    simpleDryFloor(feet,width,height,wanted,entryGround);
            return move==null?null:new DryFloor(move,.6F);
        }

        /** Actual native neutral full-cube path body sweep with resolved travel for emissions. */
        default NativeGroundCarry nativeGroundAnimalCarry(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround,boolean lifted){return null;}
        default NativeGroundCarry nativeFarmShapeCarry(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround,boolean lifted){
            return nativeGroundAnimalCarry(feet,width,height,wanted,entryGround,lifted);
        }

        /** Ordinary stationary sheep's actual known food cell and neutral support. */
        default StockSheepEat.Food nativeSheepFood(Vec3 feet){return null;}
        default boolean nativeSheepTravelStart(Vec3 feet,float width,float height,boolean ground){return false;}
        default StockSheepEat.Food nativeSheepTravelFood(Vec3 feet,boolean meal){return null;}
        default boolean nativeSheepTravelMeal(UUID source,Vec3 feet,float height)throws IOException{return false;}
        default NativeGroundCarry nativeSheepStill(Vec3 feet,double width,double height,Vec3 wanted,StockSheepEat.Food food,StockSheepEat.Turn turn){return null;}
        /** Same actual EAT post and ordinary grazing terrain owner, never a synthetic meal. */
        default boolean nativeSheepMeal(UUID source,Vec3 feet,float height,StockSheepEat.Food food)throws IOException{return false;}

        /** Static ordinary stock slab geometry, with the actual living step and restitution. */
        default DryFloor simpleDryNeutralShapeCarry(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround){return null;}

        // A native body stream is required: detached worlds report no known escape.
        default Vec3 itemEscape(Vec3 position,Vec3 velocity,WorldgenRandom.Legacy random){return null;}
        /** Ordinary saved-only private constructor lane. Certify actual
         * inert collision before a receipt and the dry local history before
         * each draw; no detached implementation gains a seeded turn. */
        default boolean savedItemEscapeCandidate(Vec3 position){return false;}
        default Vec3 savedItemEscape(Vec3 position,Vec3 velocity,WorldgenRandom.Legacy random){return null;}
        default boolean savedOrbEscapeCandidate(Vec3 position){return false;}
        default Vec3 savedOrbEscape(calcite.game.ExperienceOrb orb,WorldgenRandom.Legacy random){return null;}
        default ItemSurface itemSurface(Vec3 previous,Move moved){return new ItemSurface(1F,moved.onGround()?(float)groundFriction(moved.position()):.6F);}
        default Move moveBody(Vec3 position,Vec3 velocity,double width,double height){return move(position,velocity);}
        /** A witnessed ordinary grounded corpse travel; absent outside the supported stock case. */
        default Move corpseGroundTravel(Vec3 position,Vec3 velocity,double width,double height){return null;}
        default calcite.game.BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to){return null;}
        /** True/false is an actual native block ray hit/miss; absent is
         * outside the bounded ordinary free rocket collision owner. */
        default Optional<Boolean> nativeFreeRocketRay(Vec3 from,Vec3 asked,Move moved){return Optional.empty();}
        default void snowballBlockHit(calcite.game.BlockRaycast.Hit hit)throws IOException {}
        default OrderedProjectileLand prepareDamagingFireballLand(ResidentProjectileRay.Hit hit,Vec3 from,Vec3 victim,UUID source,UUID owner,UUID damaged,long time){return null;}
        default ArrowLandPost prepareEntityProjectileLand(ResidentProjectileRay.Hit hit,Vec3 from,UUID source,UUID owner,long time){return null;}
        default ArrowLandPost prepareStoneProjectileLand(calcite.game.BlockRaycast.Hit hit,Vec3 from,Vec3 to,UUID source,UUID owner,long time){return null;}
        /** Existing ownerless projectile's canonical bell candidate only. */
        default boolean bellProjectileCandidate(calcite.game.BlockRaycast.Hit hit){return false;}
        default DripleafLandPlan prepareSnowballDripleaf(calcite.game.BlockRaycast.Hit hit,Vec3 from,Vec3 to,long time){return null;}
        default boolean commitSnowballDripleaf(DripleafLandPost post)throws IOException{return false;}
        default void snowballBlockHit(calcite.game.BlockRaycast.Hit hit,boolean bell,Vec3 from,Vec3 to)throws IOException{
            snowballBlockHit(hit);
        }
        default double snowballBubbleY(Vec3 from,Vec3 to,double velocity,boolean first){return velocity;}
        /** A saved, already-shot ordinary ownerless body, after the actual
         * accepted dry local ray. No hit or new audience is authorized. */
        default NativeSnowballReads acceptNativeSnowballDryReads(Vec3 from,Vec3 to,calcite.game.BlockRaycast.Hit ray,boolean first){return NativeSnowballReads.NONE;}
        /** Newly loaded ordinary orb's own full-source-lava sweep. A cold
         * holder may read its local FULL shell before a future tick promotes it. */
        default NativeItemWater nativeItemWater(Vec3 feet,Vec3 velocity,boolean noGravity,boolean admission){return null;}
        default NativeItemLava nativeItemLava(Vec3 feet,Vec3 velocity,boolean noGravity,boolean admission){return null;}
        /** Revalidate a prior ordinary vertical self-move before native
         * ItemEntity.applyEffectsFromBlocksForLastMovements replays it. */
        default boolean nativeItemRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){return false;}
        default NativeProjectileFluid nativeOrbWater(Vec3 feet,Vec3 velocity,boolean admission){return null;}
        default boolean nativeOrbLavaShell(Vec3 feet,boolean admission){return false;}
        /** Existing physically admitted lava body's terminal no-lava
         * baseTick. This is a fluid observation, never a new admission. */
        default boolean nativeOrbBurnDeparture(Vec3 feet,Vec3 velocity){return false;}
        default NativeProjectileFluid nativeProjectileFluid(UUID source,Vec3 at,Vec3 velocity,float width,float height,float eyes,boolean wasWet,boolean first,
                                                        boolean silent,WorldgenRandom.Legacy random){return null;}
        default boolean finishNativeRocketTravel(Vec3 from,Vec3 wanted,Move moved){return false;}
        default Vec3 nativeNoAiBubble(Vec3 feet,float width,float height,Vec3 velocity){return null;}
        default NativeProjectileFluid nativeNoAiBreathingFluid(UUID source,Vec3 at,Vec3 velocity,float width,float height,float eyes,
                boolean wasWet,boolean first,boolean silent,WorldgenRandom.Legacy random,boolean mayDrown,boolean grounded,double fall){return null;}
        /** Optional dry-owner transition. A dry or unproved candidate has
         * no effect on native random, holders, read order or ambient time. */
        default NativeProjectileFluid nativeNoAiWaterEntry(UUID source,Vec3 at,Vec3 velocity,float width,float height,float eyes,
                boolean first,boolean silent,WorldgenRandom.Legacy random,boolean mayDrown,double fall){return null;}
        /** Immobile/dead body: source-water current before native snap; no
         * FloatGoal, oxygen or living inside-effect owner is introduced. */
        default NativeDryStroll nativeDryStroll(Vec3 feet,float width,float height,float eyes,Vec3 snapped,double fall,
                java.util.function.Function<StockDryStroll.Search,StockDryStroll.Turn> selector){return null;}
        default NativeLivingWater nativeCorpseWaterTravel(Vec3 feet,float width,float height,float eyes,Vec3 velocity,
                boolean noGravity,boolean noAi,float movedDistance,java.util.function.Predicate<Vec3> isolated){return null;}
        default NativeLivingWater nativeShallowWaterTravel(Vec3 feet,float width,float height,float eyes,Vec3 velocity,
                boolean noGravity,float movedDistance,java.util.function.Predicate<Vec3> isolated){return null;}
        default boolean nativeFloatPathCacheKnown(){return false;}
        default void nativeFloatPathCacheUnproved(){}
        default void beginNativeFloatPathCacheTurn(){}
        default void endNativeFloatPathCacheTurn(){}
        default NativeFloatTravel nativeFloatGoalTravel(Vec3 feet,float width,float height,float eyes,Vec3 velocity,
                boolean noGravity,float movedDistance,java.util.function.Predicate<Vec3> isolated,
                java.util.function.BiFunction<Double,StockFloatGoal.Search,StockFloatGoal.Turn> goals){return null;}
        default NativeFarmFluidTravel nativeFarmFluidTravel(UUID source,Vec3 feet,float width,float height,float eyes,Vec3 velocity,
                boolean noGravity,boolean first,boolean wasWet,boolean silent,int air,double fall,float distance,float nextStep,
                StockFloatGoal.State before,int entity,int tick,int noAction,ResidentIdleAmbient.Kind voice,
                float yaw,double speed,long time,String species,java.util.function.ToDoubleFunction<BlockPos> light,
                boolean entryGround,BlockPos entrySupport,Vec3 supportAnchor,java.util.function.Function<Vec3,ResidentIdleAmbient.Sound> stepVoice,
                java.util.function.Predicate<Vec3> isolated){return null;}
        /** Exact ordinary stock GroundPathNavigation target projection, where owned.
         * Detached or unproved terrain adapters retain their previous navigation lane. */
        default boolean stockGroundNavigation(){return false;}
        default calcite.game.MobPathSearch.Path nativeGroundAnimalPath(Vec3 feet,calcite.game.BlockPos goal,float width,float height){return null;}
        default calcite.game.MobPathSearch.Path nativeFarmShapePath(Vec3 feet,BlockPos goal,float width,float height){
            return nativeGroundAnimalPath(feet,goal,width,height);
        }
        default calcite.game.MobPathSearch.Path nativeGroundBlazePath(Vec3 feet,calcite.game.BlockPos goal,float width,float height){return null;}
        default calcite.game.MobPathSearch.Path nativeGroundZombiePath(Vec3 feet,calcite.game.BlockPos goal,float width,float height,int maxFall){return null;}
        default StockGroundFollow.Fence nativeGroundZombieFence(Vec3 feet){return null;}
        /** Negative native RemoveBlockGoal sweep, only over current FULL holders. */
        default boolean nativeGroundZombieNoEgg(Vec3 feet){return false;}
        default boolean stockGroundFollow(){return false;}
        /** Native Stroll's ten actual held local land/default choices. */
        default StockDryStroll.Selection nativeDryFarmStrollSelect(List<BlockPos> attempts,boolean land,String species,
                  java.util.function.ToDoubleFunction<BlockPos> light){return null;}
        /** Current solitary ordinary adult farm body, with the same ten
         * source attempts over proved dry neutral full-cube terraces. */
        default StockDryStroll.Selection nativeFarmTerraceStrollSelect(List<BlockPos> attempts,boolean land,String species,
                  java.util.function.ToDoubleFunction<BlockPos> light){return nativeDryFarmStrollSelect(attempts,land,species,light);}
        default StockDryStroll.Selection nativeGroundStrollSelect(List<BlockPos> attempts,boolean land){return null;}
        /** Current held neutral adult kin's ground-navigation target. */
        default BlockPos nativeParentTarget(Vec3 feet,float height){return null;}
        /** Actual held surface normalization preceding the native
         * airborne GroundPathNavigation.canUpdatePath refusal. */
        default boolean nativeAirBreedTarget(Vec3 feet){return false;}


        default StockGroundFollow.Fence nativeGroundFollowFence(Vec3 feet){return null;}
        default StockGroundFollow.Fence nativeFloatDryHandoffFence(Vec3 feet,float width,float height,
                StockGroundFollow.Fence prior,List<BlockPos> remaining){return null;}
        default StockGroundFollow.Fence nativePassiveFarmFollowFence(Vec3 feet){return nativeGroundFollowFence(feet);}
        default StockGroundFollow.Fence nativePassiveFarmAfterEdit(StockGroundFollow.Fence fence,PassiveFarmShape edit){return null;}
        default StockGroundFollow.Fence nativeFloatAfterEdit(StockGroundFollow.Fence fence,PassiveFarmShape edit){return null;}
        default boolean beginPassiveFarmDispatch(){return false;}
        default boolean acceptPassiveFarmDispatch(){return false;}
        default void discardPassiveFarmDispatch(){}
        default FloatRepath nativeFloatRepath(Vec3 feet,BlockPos target,float width,float height,boolean wet){return null;}
        default calcite.game.MobPathSearch.Path nativePassiveFarmRepath(Vec3 feet,BlockPos target,float width,float height){return null;}
        default StockGroundFollow.Fence nativeGroundBlazeFence(Vec3 feet){return null;}
        default boolean nativeGroundFollowCurrent(StockGroundFollow.Fence fence){return false;}
        default Double nativeGroundFollowY(Vec3 wanted,float height){return null;}
        default Double nativeFarmShapeY(Vec3 wanted,float height){return nativeGroundFollowY(wanted,height);}
        /** Exact MoveControl current-cell shape top, only an active move
         * in the current accepted ordinary static farm geometry. */
        default Boolean nativeFarmShapeJump(Vec3 feet,Vec3 wanted,boolean jumping){return false;}
        default calcite.game.BlockPos groundNavigationTarget(calcite.game.BlockPos at){return null;}
        default boolean canStand(calcite.game.BlockPos at,double width,double height){return false;}
        default boolean canSpawnBody(calcite.game.BlockPos at,double width,double height){return canStand(at,width,height);}
        default boolean spawnFluidFree(Vec3 at,double width,double height){
            double r=width/2;
            for(int x=(int)Math.floor(at.x()-r);x<=Math.floor(at.x()+r);x++)
                for(int y=(int)Math.floor(at.y());y<=Math.floor(at.y()+height);y++)
                    for(int z=(int)Math.floor(at.z()-r);z<=Math.floor(at.z()+r);z++)
                        if(!drySpawnCell(x,y,z))return false;
            return true;
        }
        default boolean drySpawnCell(int x,int y,int z){return fluid(new Vec3(x+.5,y+.5,z+.5))==Fluid.NONE;}
        /** The initial category's Y draw. The generic path deliberately
         * preserves the existing missing-surface return and live probe. */
        default Optional<BlockPos> initialSpawnOrigin(int x,int z,java.util.random.RandomGenerator random){
            var found=surface(x,z);int min=minY();
            if(found.isEmpty()||found.getAsInt()<min)return Optional.empty();
            int y=min+random.nextInt(found.getAsInt()-min+1);
            var pos=new BlockPos(x,y,z);
            return y>min&&spawnOriginOpen(pos)?Optional.of(pos):Optional.empty();
        }
        default boolean spawnOriginOpen(calcite.game.BlockPos at){return false;}
        default boolean spawnPosition(String type,calcite.game.BlockPos at){return false;}
        default Optional<String> biome(calcite.game.BlockPos at){return Optional.empty();}
        // Only the admitted summon owner asks the native difficulty
        // and biome status sequence; other biome consumers stay unchanged.
        default Optional<String> summonFarmBiome(calcite.game.BlockPos at){return biome(at);}
        default java.util.OptionalInt surface(int x,int z){return java.util.OptionalInt.empty();}
        default int light(calcite.game.BlockPos at,boolean sky){return 15;}
        default Optional<List<String>> structureReferences(calcite.game.BlockPos at){return Optional.empty();}
        default boolean netherBricksBelow(calcite.game.BlockPos at){return false;}
        default boolean structureContains(calcite.game.BlockPos at,String structure,boolean piece){return false;}
        default boolean structureContains(calcite.game.BlockPos at,String structure,boolean piece,int padding){
            return structureContains(at,structure,piece);
        }
        default boolean grassBelow(calcite.game.BlockPos at){return false;}
        default boolean myceliumBelow(calcite.game.BlockPos at){return false;}
        default boolean edible(calcite.game.BlockPos at){return false;}
        default boolean grassBlock(calcite.game.BlockPos at){return grassBelow(at.offset(0,1,0));}
        default boolean mobGriefing(){return false;}
        default boolean mobDrops(){return true;}
        default void ignite(calcite.game.BlockPos hit,calcite.game.FlowingFluid.Direction face)throws IOException {}
        default void graze(SheepGrazing.Change change,calcite.game.BlockPos at)throws IOException {}
        // A detached world without fluid geometry keeps the saved distance.
        default calcite.game.BodyKinematics.Fall residentFall(Aabb box,Vec3 ask,Vec3 moved,double prior,boolean land){
            return new calcite.game.BodyKinematics.Fall(prior,java.util.OptionalDouble.empty());
        }
        default calcite.game.BodyKinematics.Fall residentLivingFall(Aabb box,Vec3 feet,float width,float height,
                                                                     Vec3 ask,Vec3 moved,double prior,boolean land){
            return residentFall(box,ask,moved,prior,land);
        }
        default LivingFall residentLivingEffects(Aabb box,Vec3 feet,float width,float height,
                                                  Vec3 ask,Vec3 moved,double prior,boolean land){
            return new LivingFall(residentLivingFall(box,feet,width,height,ask,moved,prior,land),ResidentStuck.NONE);
        }
        default LivingFall residentLivingEffectsWithLid(Aabb box,Vec3 feet,float width,float height,
                Vec3 ask,Vec3 moved,double prior,boolean land,double precedingDy){
            return residentLivingEffects(box,feet,width,height,ask,moved,prior,land);
        }
        /** Null where a complete stationary dry inside witness is unavailable. */
        default LivingFall stillDryResidentContact(Aabb box,Vec3 feet,float width,float height,double prior){return null;}
        /** Only a grounded still contact that removes positive fall before the landing checks. */
        default LivingFall stillDrySupportedReset(Aabb box,Vec3 feet,float width,float height,double prior){return null;}
        default int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier){return 0;}
        default int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier,
                                  java.util.function.DoubleUnaryOperator effective){
            return landingDamage(body,feet,moved,effective.applyAsDouble(distance),safe,multiplier);
        }
        default boolean residentInLava(Aabb body){return false;}
        default boolean residentInWater(Aabb body){return false;}
        default boolean residentPowderEndpoint(Aabb body,double fall){return false;}
        default Vec3 residentGrowth(Vec3 feet,float oldW,float oldH,float w,float h){return null;}
        default boolean itemLanded(Vec3 feet,Vec3 moved,boolean silent){return false;}
        /** The accepted native living damage's dispatcher/cache ask. */
        default void askNativeResidentDamage(UUID source,Vec3 feet){}
        default void askNativeHitGround(UUID source,Aabb body,Vec3 feet,Vec3 moved,float height,boolean rainAfter){}
        default void askNativeProjectileShoot(UUID owner,Vec3 feet,float width,float height){}
        default void askNativeItemBounce(UUID source,Vec3 old,Vec3 asked,Move moved,boolean noGravity){}
        default boolean nativeItemSlimeCold(Vec3 feet,Vec3 velocity,boolean ground){return false;}
        default Vec3 nativeItemSlimeStep(UUID source,Vec3 old,Vec3 asked,Move moved,java.util.function.BooleanSupplier isolated){return null;}
        default boolean nativeItemSlimeRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){return false;}
        default boolean nativeItemShelfCold(Vec3 feet,Vec3 velocity,boolean ground){return false;}
        default boolean nativeItemShelfContact(UUID source,Vec3 old,Vec3 asked,Move moved,java.util.function.BooleanSupplier isolated){return false;}
        default boolean nativeItemShelfRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){return false;}
        default void finishNativeHitGround(){}
        default void finishNativeItemGround(UUID source,CompoundTag stack){finishNativeHitGround();}
        default void mobFarmlandLanded(Aabb body,Vec3 feet,Vec3 moved,double distance,float width,float height)throws IOException{}
        // Free rocket landings use the projectile's own presentation, not the
        // loose-item AMBIENT sound. Return the non-sound honey event even when silent.
        default boolean rocketLanded(Vec3 feet,Vec3 moved,boolean silent){return false;}
        default boolean nativeSnowballGroundImpact(Vec3 feet,Vec3 wanted,calcite.game.BlockRaycast.Hit hit){return false;}
        default boolean smallFireballTooHigh(Vec3 feet){return false;}
        default calcite.game.BlockRaycast.Hit traceSmallFireball(Vec3 from,Vec3 to){return traceProjectile(from,to);}
        default boolean nativeSmallFireballGrounded(Vec3 feet,BlockPos pushing){return false;}
        default void smallFireballLanded(Aabb body,Vec3 feet,Vec3 moved){}
        Fluid fluid(Vec3 position);
        double groundFriction(Vec3 position);
        int minY();
    }
    public record View(int entity, UUID uuid, Vec3 position, Vec3 velocity, float yaw, boolean onGround,
                       Stack stack, Stack trackedStack, long stackRevision, boolean noGravity, long honeyLandings) {
        public View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,boolean onGround,Stack stack,
                    Stack trackedStack,long revision,boolean noGravity){
            this(entity,uuid,position,velocity,yaw,onGround,stack,trackedStack,revision,noGravity,0);
        }
        public View(int entity, UUID uuid, Vec3 position, Vec3 velocity, float yaw, boolean onGround, Stack stack) {
            this(entity,uuid,position,velocity,yaw,onGround,stack,stack,0,false,0);
        }
    }
    record Pickup(long serial,UUID uuid,int entity,int collector,int amount,int itemId) {}
    @FunctionalInterface interface PickupDispatch { void complete(Pickup pickup)throws ProtocolException; }
    /** Only a physical load or a proven stock-menu source can supply this exact tuple. */
    static final class ExplorerOriginReceipt {
        private final StockLockedMapDelivery.ExplorerTarget target;
        private ExplorerOriginReceipt(StockLockedMapDelivery.ExplorerTarget target){this.target=target;}
        StockLockedMapDelivery.ExplorerTarget target(){return target;}
    }
    /** Body.last_moves is transient, not a saved fall distance. This
     * bounded dry single-axis recording belongs only to an actual self
     * move, never to a guessed ground state or an immediate piston. */
    private record ItemLastDryFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support,boolean slime,boolean shelf){}
    private static final class Item {
        final int entity;
        final UUID uuid;
        final CompoundTag original;
        final StockSelectorTags selectorTags;
        final DroppedItem data;
        CompoundTag trackedStack;
        CompoundTag actualSource,trackedSource;
        Stack actualValue,trackedValue;
        long admission,pushAdmission,tickOrder;
        long stackRevision,honeyLandings;
        double fallDistance;
        final boolean noGravity;
        Vec3 position, velocity;
        final ResidentRotation rotation;
        WorldgenRandom.Legacy bodyRandom;
        boolean savedEscapeSeed, nativeWaterCandidate,nativeLavaCandidate,nativeWebCandidate,nativeHoneyCandidate,nativeCactusCandidate,webStuck;
        boolean nativeReadCandidate,nativeLidCandidate,thrownGroundCandidate,nativeSlimeContactCandidate,nativeShelfContactCandidate,sourceRemembered;
        boolean nativeFireCandidate,fireWritten,stockTrialRewardBody;
        int fire;
        long pistonTime=Long.MIN_VALUE;
        Vec3 pistonDeltas=new Vec3(0,0,0);
        double pendingLidDy;
        boolean pendingLidMove;
        BlockPos nativeReadSupport;
        Vec3 nativeReadFrom,nativeReadTo;
        ItemLastDryFall lastDryFall;
        void retireSavedEscape(){if(savedEscapeSeed){bodyRandom=null;savedEscapeSeed=false;}}
        ExplorerOriginReceipt explorerOrigin;
        boolean ground;
        int ticks,portalCooldown,unhurt;
        Item(int entity, UUID uuid, CompoundTag original, DroppedItem data, Vec3 position, Vec3 velocity,
             ResidentRotation rotation, boolean noGravity, boolean ground, WorldgenRandom.Legacy bodyRandom) {
            this.entity=entity; this.uuid=uuid; this.original=original; this.data=data;
            selectorTags=StockSelectorTags.read(original);
            this.trackedStack=data.stack();
            this.position=position; this.velocity=velocity; this.rotation=rotation; this.noGravity=noGravity; this.ground=ground;this.bodyRandom=bodyRandom;
            fallDistance=switch(original.children().get("fall_distance")){
                case DoubleTag n->n.value();case FloatTag n->n.value();case LongTag n->n.value();
                case null,default->EntityNumbers.intOr(original.children().get("fall_distance"),0);
            };
            portalCooldown=EntityNumbers.intOr(original.children().get("PortalCooldown"),0);
            fire=EntityNumbers.shortOr(original.children().get("Fire"),0);
            unhurt=Math.max(0,EntityNumbers.intOr(original.children().get("invulnerable_time"),0));
        }
        ChunkPos column() { return columnOf(position); }
        void syncStack() { trackedStack=data.stack(); stackRevision++; }
        CompoundTag save() {
            var fields = new LinkedHashMap<String,Tag>(original.children());
            fields.put("id", new StringTag("minecraft:item"));
            fields.put("UUID", uuidTag(uuid));
            fields.put("Pos", vector(position)); fields.put("Motion", vector(velocity));
            fields.put("Rotation",rotation.save());
            fields.put("fall_distance",new DoubleTag(fallDistance));
            fields.put("OnGround", new ByteTag((byte)(ground ? 1 : 0)));
            fields.put("PortalCooldown",new IntTag(portalCooldown));
            if(fireWritten)fields.put("Fire",new ShortTag((short)fire));
            if(unhurt>0)fields.put("invulnerable_time",new IntTag(unhurt));
            else fields.remove("invulnerable_time");
            fields.remove("NoGravity");
            if (noGravity) fields.put("NoGravity", new ByteTag((byte)1));
            fields.remove("Owner"); fields.remove("Thrower"); fields.remove("Item");
            data.saveFields(fields);
            return stockTrialRewardBody?StockTrialRewards.orderedBody(fields):new CompoundTag(fields);
        }
    }
    private static final class Column {
        ItemEntityAnvil.Snapshot saved;
        final List<CompoundTag> untouched = new ArrayList<>();
        List<CompoundTag> belowWorldCushions=List.of();
        final List<HeadlessCushion> headlessCushions=new ArrayList<>();
        final List<HeadlessFrame> headlessFrames=new ArrayList<>();
        StockHeadlessFrameIndex headlessFrameIndex;
        final List<HeadlessPainting> headlessPaintings=new ArrayList<>();
        StockHeadlessPaintingIndex headlessPaintingIndex;
        MixedHeadlessHangings mixedHangings;
        MixedHeadlessHangings hangingRoster; // lazily shared by held neighboring queries
        final List<SavedCreakingRoot> creakingRoots=new ArrayList<>();
        List<KeptStockSpawnCount> keptLocal=List.of();
        FixedFrameSignals frames;
        FrameColumn frameIndex;
        List<FixedMapRun> fixedMaps=List.of();
        Column(ItemEntityAnvil.Snapshot saved) { this.saved=saved; }
    }
    private final Thread owner = Thread.currentThread();
    private final World world;
    private final ItemEntityAnvil storage;
    private final IntSupplier ids,rawIds;
    private final Supplier<UUID> uuids;
    private final Map<ChunkPos,Column> columns = new LinkedHashMap<>();
    // The native visible FULL entity storage lifecycle is separate from
    // entity ticking. For its physically empty subset, a private owner
    // receipt can answer an exact count without admitting any body or
    // promoting the column into tracking, simulation, or plugin access.
    private TicketedStockLevel emptySelectorLevel;
    private record EmptySelectorRead(TicketedStockLevel.FullEntityReceipt owner,boolean empty){}
    private final Map<ChunkPos,EmptySelectorRead> emptySelectorReads=new HashMap<>();
    // Native CAL-193 Gone is not lost when the same position is FULL again
    // before the next entity turn. Existing sidecar owner flushes first.
    private final Set<ChunkPos> rankedFullExits=new LinkedHashSet<>();
    @FunctionalInterface interface RetirementFlush{void flush()throws IOException;}
    private RetirementFlush rankedRetirementFlush;
    private boolean rankedRetirementActive;
    void bindRankedFullRetirement(TicketedStockLevel level,RetirementFlush flush){
        check();if(rankedRetirementFlush!=null||!level.rankedFullWaves())throw new IllegalStateException("ranked retirement already bound or unavailable");
        rankedRetirementFlush=Objects.requireNonNull(flush);
        level.bindRankedRetirementGate(rankedFullExits::contains);
        level.onFullExit(at->{
            check();if(columns.containsKey(at))rankedFullExits.add(at);
            emptySelectorReads.remove(at);
        });
    }
    void finishRankedFullRetirement()throws IOException{
        check();if(rankedFullExits.isEmpty())return;
        if(rankedRetirementActive)throw new IOException("ranked FULL retirement reentered");
        rankedRetirementActive=true;
        try{
            rankedRetirementFlush.flush();
            for(var at:List.copyOf(rankedFullExits))unload(at);
        }finally{rankedRetirementActive=false;}
    }
    void bindEmptySelectorFull(TicketedStockLevel level){
        check();if(emptySelectorLevel!=null)throw new IllegalStateException("empty FULL selector owner already bound");
        emptySelectorLevel=Objects.requireNonNull(level);
    }
    /** Called only by the ordinary owner after its existing level turn.
     * Bounded physical reads of held FULL slots, once per owner lifetime.
     * A missing FULL receipt, nonempty or unreadable slot stays uncertain. */
    void inspectEmptySelectorFull(Set<ChunkPos> held){
        check();if(emptySelectorLevel==null)return;
        emptySelectorReads.keySet().removeIf(at->!held.contains(at)||columns.containsKey(at));
        ArrayList<TicketedStockLevel.FullEntityReceipt> pending=null;
        for(var at:held){
            if(columns.containsKey(at))continue;
            var current=emptySelectorLevel.fullEntityReceipt(at);
            if(current==null){emptySelectorReads.remove(at);continue;}
            var read=emptySelectorReads.get(at);
            if(read!=null&&read.owner().equals(current))continue;
            emptySelectorReads.remove(at);
            if(pending==null)pending=new ArrayList<>();pending.add(current);
        }
        if(pending==null)return;
        // No sorting or pending-list allocation during a stable FULL cut.
        pending.sort(java.util.Comparator.comparingLong(TicketedStockLevel.FullEntityReceipt::publication));
        for(int i=0;i<Math.min(16,pending.size());i++){
            var receipt=pending.get(i);var at=receipt.position();boolean empty;
            try{empty=storage.provesEmpty(at);}
            catch(IOException unreadable){empty=false;} // native unreadable remains uncertain
            if(receipt.equals(emptySelectorLevel.fullEntityReceipt(at)))
                emptySelectorReads.put(at,new EmptySelectorRead(receipt,empty));
        }
    }
    private boolean selectorKnownEmpty(ChunkPos pos){
        var read=emptySelectorReads.get(pos);
        return read!=null&&read.empty()&&read.owner().equals(emptySelectorLevel.fullEntityReceipt(pos));
    }

    private final Set<ChunkPos> keptLocalColumns=new LinkedHashSet<>();
    private final Set<ChunkPos> belowWorldCushionColumns=new LinkedHashSet<>();
    private static final class HeadlessCushion {
        final CompoundTag row;final StockBelowWorldCushion.Body body;final boolean production,noDropOnly;int sinceCheck;
        HeadlessCushion(CompoundTag row,StockBelowWorldCushion.Body body,boolean production,boolean noDropOnly){
            this.row=row;this.body=body;this.production=production;this.noDropOnly=noDropOnly;
        }
    }
    private final Set<ChunkPos> headlessCushionColumns=new LinkedHashSet<>();
    private static final class HeadlessFrame {
        final CompoundTag row;final StockHeadlessFrame.Body body;final boolean noDropOnly;
        final StockHeadlessFrameIndex.Key spatialKey;
        final calcite.world.WorldgenRandom.Legacy itemChanceRandom;int sinceCheck;
        HeadlessFrame(CompoundTag row,StockHeadlessFrame.Body body,boolean noDropOnly,long seed,
                      StockHeadlessFrameIndex.Key spatialKey){
            this.row=row;this.body=body;this.noDropOnly=noDropOnly;this.spatialKey=spatialKey;
            // Body.made consumes exactly the constructor UUID from this
            // stream. An ordinary stationary frame has no other private
            // draws until a drops-enabled break rolls its held item.
            if(body.contained()==null)itemChanceRandom=null;
            else{
                itemChanceRandom=new calcite.world.WorldgenRandom.Legacy(seed);
                ResidentBodyRandom.uuid(itemChanceRandom);
            }
        }
        // Reindexing a loaded body must neither reserve a constructor
        // nor reset its check interval/private stream.
        HeadlessFrame relocated(CompoundTag nextRow,StockHeadlessFrame.Body nextBody,StockHeadlessFrameIndex.Key nextKey){
            return new HeadlessFrame(nextRow,nextBody,noDropOnly,itemChanceRandom,sinceCheck,nextKey);
        }
        private HeadlessFrame(CompoundTag row,StockHeadlessFrame.Body body,boolean noDropOnly,
                calcite.world.WorldgenRandom.Legacy itemChanceRandom,int sinceCheck,StockHeadlessFrameIndex.Key spatialKey){
            this.row=row;this.body=body;this.noDropOnly=noDropOnly;this.spatialKey=spatialKey;
            this.itemChanceRandom=itemChanceRandom;this.sinceCheck=sinceCheck;
        }
    }
    private final Set<ChunkPos> headlessFrameColumns=new LinkedHashSet<>();
    private static final class HeadlessPainting {
        final CompoundTag row;final StockHeadlessPainting.Body body;final boolean noDropOnly;
        final StockHeadlessPaintingIndex.Entry spatial;int sinceCheck;
        HeadlessPainting(CompoundTag row,StockHeadlessPainting.Body body,boolean noDropOnly,StockHeadlessPaintingIndex.Entry spatial){
            this.row=row;this.body=body;this.noDropOnly=noDropOnly;this.spatial=spatial;
        }
    }
    private record MixedHanging(HeadlessFrame frame,HeadlessPainting painting,StockMixedHangingIndex.Entry entry){
        UUID uuid(){return frame!=null?frame.body.uuid():painting.body.uuid();}
        CompoundTag row(){return frame!=null?frame.row:painting.row;}
        Vec3 position(){return frame!=null?frame.body.position():painting.body.position();}
    }
    private static final class MixedHeadlessHangings {
        final StockMixedHangingIndex index=new StockMixedHangingIndex();
        // Physical root order, scheduled turns and section-entry order
        // are independent native indexes. Relisting must not reorder saves.
        final LinkedHashMap<UUID,MixedHanging> order=new LinkedHashMap<>();
        final LinkedHashSet<UUID> tickOrder=new LinkedHashSet<>();
        final Map<UUID,Long> sectionArrival=new HashMap<>();
        long nextArrival;
        MixedHeadlessHangings(Column col){
            var frames=new java.util.IdentityHashMap<CompoundTag,HeadlessFrame>();
            var paintings=new java.util.IdentityHashMap<CompoundTag,HeadlessPainting>();
            for(var run:col.headlessFrames)frames.put(run.row,run);
            for(var run:col.headlessPaintings)paintings.put(run.row,run);
            // Actual native saved rows establish the sole admitted
            // source-column tick order. Neither spatial index chooses it.
            for(var row:col.untouched){
                var frame=frames.get(row);var painting=paintings.get(row);
                if(frame!=null)order.put(frame.body.uuid(),new MixedHanging(frame,null,index.admit(frame.body)));
                else if(painting!=null)order.put(painting.body.uuid(),new MixedHanging(null,painting,index.admit(painting.body)));
            }
            for(var id:order.keySet()){tickOrder.add(id);sectionArrival.put(id,++nextArrival);}
        }
        boolean complete(Column col){
            return order.size()==col.untouched.size()&&index.size()==order.size()&&
                    tickOrder.size()==order.size()&&sectionArrival.size()==order.size();
        }
        void relist(){
            // Native network.take_newly_listed -> in_chunk -> tick_again:
            // packed section Y (unsigned low 20 bits), then actual arrivals.
            var rows=new ArrayList<>(order.values());
            rows.sort(java.util.Comparator.comparingInt((MixedHanging r)->ResidentTurns.section(r.position().y()))
                    .thenComparingLong(r->sectionArrival.get(r.uuid())));
            tickOrder.clear();for(var r:rows)tickOrder.add(r.uuid());
        }
        void inheritSchedule(MixedHeadlessHangings old){
            // Reindex of the same physical body (give_back_hanging) is
            // not a fresh constructor or a fresh tick list entry.
            nextArrival=old.nextArrival;tickOrder.clear();sectionArrival.clear();
            for(var uuid:old.tickOrder)if(order.containsKey(uuid))tickOrder.add(uuid);
            for(var uuid:order.keySet())tickOrder.add(uuid);
            for(var uuid:tickOrder){
                var now=order.get(uuid);var before=old.order.get(uuid);
                sectionArrival.put(uuid,before!=null&&sameNativeSection(before.position(),now.position())?
                        old.sectionArrival.get(uuid):++nextArrival);
            }
        }
        void retireRow(UUID uuid){
            var run=order.remove(uuid);if(run==null)throw new IllegalStateException("unindexed hanging source");
            index.retire(run.entry);sectionArrival.remove(uuid);
        }
        void retire(UUID uuid){retireRow(uuid);tickOrder.remove(uuid);}
    }
    private static MixedHeadlessHangings hangingRoster(Column col){
        if(col.hangingRoster==null&&(!col.headlessFrames.isEmpty()||!col.headlessPaintings.isEmpty()))
            col.hangingRoster=new MixedHeadlessHangings(col);
        return col.hangingRoster;
    }
    /** Source read_entity -> add_hanging -> put_new appends rows
     * to the tick list regardless of the vertical section. Do not
     * sort by spatial key; it is only candidate membership. */
    private static boolean needsSectionHangingRoster(ChunkPos pos,Column col){
        if(!col.headlessFrames.isEmpty()&&!col.headlessPaintings.isEmpty())return true;
        Integer sy=null;
        for(var run:col.headlessFrames){
            if(StockHeadlessFrame.boundary(run.body.anchor()))return true;
            int next=run.body.anchor().y()>>4;
            if(sy!=null&&sy!=next)return true;sy=next;
        }
        for(var run:col.headlessPaintings){
            if(StockHeadlessPainting.crossesSection(run.body)||StockHeadlessPainting.crossesHorizontal(run.body,pos))return true;
            int next=run.body.anchor().y()>>4;
            if(sy!=null&&sy!=next)return true;sy=next;
        }
        return false;
    }
    private boolean completeHangingGeometry(ChunkPos pos,List<CompoundTag> rows){
        var seen=new HashSet<UUID>();
        for(var row:rows){
            var frame=StockHeadlessFrame.read(row,pos,world.minY(),true);
            if(frame!=null){if(!seen.add(frame.uuid()))return false;continue;}
            var painting=StockHeadlessPainting.read(row,pos,world.minY(),stockPaintingSizes,true);
            if(painting==null||!seen.add(painting.uuid()))return false;
        }
        return !seen.isEmpty();
    }
    /** Native Hanging.load_onto/block_pos + Entities.give_back_hanging.
     * Only the isolated local stock command owner may call this. A held
     * canonical empty ordinary frame or painting is moved in its actual
     * physical source; there is no entity/terrain load, guest or listener
     * grant and no new constructor. Native section order remains unchanged.
     */
    boolean moveHeldStockHanging(UUID uuid,BlockPos destination)throws IOException{
        check();Objects.requireNonNull(uuid);Objects.requireNonNull(destination);
        if(preparedResidents!=null||!dirty.isEmpty()||pendingTransfers||!world.headlessFrameAudienceFree()||
                !nativeSavedRootSource()||!items.isEmpty()||!mobs.views().isEmpty()||!orbs.views().isEmpty()||
                !fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return false;
        ChunkPos from=null;Column source=null;MixedHanging old=null;
        for(var e:columns.entrySet()){
            var col=e.getValue();if(col.headlessFrames.isEmpty()&&col.headlessPaintings.isEmpty())continue;
            // A UUID must resolve in the existing canonical source, never
            // in unrelated physical files or a guessed selector.
            var roster=hangingRoster(col);var found=roster.order.get(uuid);
            if(found==null)continue;
            if(old!=null)return false;from=e.getKey();source=col;old=found;
        }
        if(old==null||!completeMoveColumn(source)||!opaqueStockIdentityAvailable(uuid,from)||
                !StockBelowWorldCushion.uniqueRoot(uuid,source.saved.entities())||
                !world.available(from)||!world.residentSearchAccessible(from))return false;
        if(old.frame!=null&&old.frame.body.contained()!=null)return false; // native item re-read sound not this cut
        var current=old.frame!=null?old.frame.body.anchor():old.painting.body.anchor();
        if(current.equals(destination))return false;
        var position=old.position();
        // Entity.load uses the old saved Pos's floored block for the
        // strictly less-than-16 native block_pos distance test.
        double dx=destination.x()-Math.floor(position.x()),dy=destination.y()-Math.floor(position.y()),dz=destination.z()-Math.floor(position.z());
        if(dx*dx+dy*dy+dz*dz>=256.0)return false;
        var to=new ChunkPos(destination.x()>>4,destination.z()>>4);var target=columns.get(to);
        if(target==null||!world.available(to)||!world.residentSearchAccessible(to))return false;
        boolean same=from.equals(to);
        // A moved body crossing between equally listed accessible
        // columns leaves native global tick order unchanged. Cross-
        // column competing roots are not an established Java order.
        if(!same&&(source.untouched.size()!=1||!target.untouched.isEmpty()||!completeMoveColumn(target)||
                previousListing.containsKey(from)!=previousListing.containsKey(to)))return false;
        if(!storage.read(from).digest().equals(source.saved.digest())||
                !same&&!storage.read(to).digest().equals(target.saved.digest()))return false;
        var fields=new LinkedHashMap<>(old.row().children());
        fields.put("block_pos",new IntArrayTag(new int[]{destination.x(),destination.y(),destination.z()}));
        MixedHanging changed;
        if(old.frame!=null){
            var b=old.frame.body;var moved=new StockHeadlessFrame.Body(uuid,destination,b.direction(),b.glow(),b.silent(),null,b.dropChance());
            fields.put("Pos",hangingPosition(moved.position()));var row=new CompoundTag(fields);
            if(!moved.equals(StockHeadlessFrame.read(row,to,world.minY(),true))||world.headlessFrameSupport(moved)==null)return false;
            changed=new MixedHanging(old.frame.relocated(row,moved,null),null,null);
        }else{
            var b=old.painting.body;var moved=new StockHeadlessPainting.Body(uuid,destination,b.direction(),b.variant(),b.width(),b.height(),b.silent());
            fields.put("Pos",hangingPosition(moved.position()));var row=new CompoundTag(fields);
            if(!moved.equals(StockHeadlessPainting.read(row,to,world.minY(),stockPaintingSizes,true))||
                    world.headlessPaintingSupport(moved)==null)return false;
            var run=new HeadlessPainting(row,moved,old.painting.noDropOnly,null);run.sinceCheck=old.painting.sinceCheck;
            changed=new MixedHanging(null,run,null);
        }
        // Stage all replacement index memberships before publishing
        // either physical source. In-column replacement preserves row
        // order and the already elapsed 101-turn check interval.
        var runs=new ArrayList<MixedHanging>();
        for(var run:hangingRoster(source).order.values()){
            if(run.uuid().equals(uuid)){if(same)runs.add(changed);}
            else runs.add(run);
        }
        var movedSource=stageHangingColumn(from,source,runs);
        var movedTarget=same?null:stageHangingColumn(to,target,List.of(changed));
        publishHangingColumn(from,movedSource);
        if(!same)publishHangingColumn(to,movedTarget);
        pendingTransfers=true;
        return true;
    }
    private static ListTag hangingPosition(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static boolean completeMoveColumn(Column col){
        if(col.frameIndex!=null||!col.fixedMaps.isEmpty()||!col.belowWorldCushions.isEmpty()||!col.headlessCushions.isEmpty()||
                !col.creakingRoots.isEmpty()||!col.keptLocal.isEmpty())return false;
        if(col.untouched.isEmpty())return col.headlessFrames.isEmpty()&&col.headlessPaintings.isEmpty()&&col.saved.entities().isEmpty();
        var roster=hangingRoster(col);
        return roster!=null&&roster.complete(col)&&col.untouched.equals(col.saved.entities());
    }
    private static Column stageHangingColumn(ChunkPos pos,Column original,List<MixedHanging> runs){
        var out=new Column(original.saved);
        for(var run:runs){
            out.untouched.add(run.row());
            if(run.frame!=null){
                if(out.headlessFrameIndex==null)out.headlessFrameIndex=new StockHeadlessFrameIndex();
                var key=out.headlessFrameIndex.admit(run.frame.body);
                out.headlessFrames.add(run.frame.relocated(run.frame.row,run.frame.body,key));
            }else{
                if(out.headlessPaintingIndex==null)out.headlessPaintingIndex=new StockHeadlessPaintingIndex();
                var entry=out.headlessPaintingIndex.admit(run.painting.body);
                var copy=new HeadlessPainting(run.painting.row,run.painting.body,run.painting.noDropOnly,entry);
                copy.sinceCheck=run.painting.sinceCheck;out.headlessPaintings.add(copy);
            }
        }
        // A mixed owner that reindexes into one section may still have
        // distinct section arrivals and tick order. Keep its established
        // owner until true retirement, never silently switch to save order.
        if(needsSectionHangingRoster(pos,out)||original.mixedHangings!=null&&!runs.isEmpty())
            out.mixedHangings=hangingRoster(out);
        else if(original.hangingRoster!=null)hangingRoster(out);
        if(out.hangingRoster!=null&&original.hangingRoster!=null)
            out.hangingRoster.inheritSchedule(original.hangingRoster);
        out.frames=FixedFrameSignals.read(pos,out.untouched);return out;
    }
    private void publishHangingColumn(ChunkPos pos,Column next){
        columns.put(pos,next);emptySelectorReads.remove(pos);
        if(next.headlessFrames.isEmpty())headlessFrameColumns.remove(pos);else headlessFrameColumns.add(pos);
        if(next.headlessPaintings.isEmpty())headlessPaintingColumns.remove(pos);else headlessPaintingColumns.add(pos);
        if(next.mixedHangings==null)mixedHangingColumns.remove(pos);else mixedHangingColumns.add(pos);
        dirty.add(pos);
    }
    private final Set<ChunkPos> headlessPaintingColumns=new LinkedHashSet<>();
    private final Set<ChunkPos> mixedHangingColumns=new LinkedHashSet<>();
    private long headlessPaintingOverlapQueries,headlessPaintingCandidateTests;
    long headlessPaintingOverlapQueries(){check();return headlessPaintingOverlapQueries;}
    long headlessPaintingCandidateTests(){check();return headlessPaintingCandidateTests;}
    int headlessPaintingIndexRows(ChunkPos pos){
        check();var col=columns.get(pos);
        return col==null||col.headlessPaintingIndex==null?0:col.headlessPaintingIndex.size();
    }
    int headlessPaintingIndexCells(ChunkPos pos){
        check();var col=columns.get(pos);
        return col==null||col.headlessPaintingIndex==null?0:col.headlessPaintingIndex.occupiedCells();
    }
    private Map<String,calcite.world.EnvironmentOracle.StockPaintingSize> stockPaintingSizes=Map.of();
    void bindHeadlessPaintings(Map<String,calcite.world.EnvironmentOracle.StockPaintingSize> sizes){
        check();if(!columns.isEmpty()||!stockPaintingSizes.isEmpty())throw new IllegalStateException("painting geometry owner must bind before admission");
        stockPaintingSizes=Map.copyOf(sizes);
    }
    private long headlessFrameOverlapQueries;
    long headlessFrameOverlapQueries(){check();return headlessFrameOverlapQueries;}
    int headlessFrameIndexRows(ChunkPos source){
        check();var col=columns.get(source);
        return col==null||col.headlessFrameIndex==null?0:col.headlessFrameIndex.size();
    }
    int headlessFrameIndexKeys(ChunkPos source){
        check();var col=columns.get(source);
        return col==null||col.headlessFrameIndex==null?0:col.headlessFrameIndex.distinct();
    }
    record SavedCreakingHome(int entity,UUID uuid,ChunkPos source,BlockPos home,Optional<Boolean> heldHeartMatch){}
    private static final class SavedCreakingRoot {
        final int entity;CompoundTag current;final StockSavedCreakingHome.Body body;final StockCreakingIdle idle;
        SavedCreakingRoot(int entity,CompoundTag current,StockSavedCreakingHome.Body body,long seed){
            this.entity=entity;this.current=current;this.body=body;
            // Only the canonical, empty-Brain saved projection can retain
            // the native private constructor/ambient state.
            idle=StockSavedCreakingHome.terminalDeath(current)<0?null:StockCreakingIdle.loaded(seed);
        }
    }
    private final Set<ChunkPos> savedCreakingColumns=new LinkedHashSet<>();
    private boolean savedCreakingHomes;
    private java.util.function.LongSupplier creakingSoundSeed;
    void bindSavedCreakingHomes(){bindSavedCreakingHomes(null);}
    void bindSavedCreakingHomes(java.util.function.LongSupplier soundSeeds){
        check();if(savedCreakingHomes||!columns.isEmpty())throw new IllegalStateException("creaking saved roster must bind before admission");
        savedCreakingHomes=true;creakingSoundSeed=soundSeeds;
    }
    private java.util.function.BooleanSupplier cushionDrops;
    private java.util.function.LongSupplier cushionSoundSeed;
    void bindHeadlessCushionSupport(java.util.function.BooleanSupplier drops,java.util.function.LongSupplier seeds){
        check();if(cushionDrops!=null||!columns.isEmpty())throw new IllegalStateException("cushion support must bind before loading");
        cushionDrops=Objects.requireNonNull(drops);cushionSoundSeed=Objects.requireNonNull(seeds);
    }
    private boolean trackFixedFrames;
    // No stock rider owner here. A nested saved root can migrate with its
    // admitted carrier before any checkpoint; keep selector certainty false
    // for this owner lifetime rather than losing that evidence on unload.
    private boolean selectorRiderUncertainty;
    private static boolean selectorNestedRoot(Map<String,Tag> fields){
        return fields.containsKey("Passengers")||fields.containsKey("RootVehicle")||fields.containsKey("Vehicle");
    }
    private final HashSet<UUID> fixedFrameUuids=new HashSet<>();
    private final HashSet<ChunkPos> fixedMapColumns=new HashSet<>();
    @FunctionalInterface interface FixedMapTick {void tick(Stack stack)throws IOException;}
    @FunctionalInterface interface FixedMapAdmission {
        boolean eligible(int id,BlockPos anchor);
        // Only the bound physical map owner can admit the saved named stack.
        default boolean namedEligible(int id,BlockPos anchor,Stack stack){return false;}
    }
    record FixedMapReceipt(int entity,BlockPos anchor,int rotation,Stack stack,long gameTime){}
    @FunctionalInterface interface FixedMapReceiptTick {void tick(FixedMapReceipt frame)throws IOException;}
    private static final class FixedMapRun {
        final FixedFramePresentation.View frame;
        boolean started;
        int runs;
        FixedMapRun(FixedFramePresentation.View frame){this.frame=frame;}
    }
    private FixedMapAdmission fixedMapEligible=(id,at)->false;
    private java.util.function.Consumer<FixedFramePresentation.View> enterFrameMap=v->{},leaveFrameMap=v->{};
    void bindFrameMapLifetime(java.util.function.Consumer<FixedFramePresentation.View> enter,
                              java.util.function.Consumer<FixedFramePresentation.View> leave){
        check();if(!trackFixedFrames||!columns.isEmpty())throw new IllegalStateException("frame map lifetime must bind before activation");
        enterFrameMap=Objects.requireNonNull(enter);leaveFrameMap=Objects.requireNonNull(leave);
    }
    private FixedMapReceiptTick fixedMapTick=frame->{};
    private java.util.function.IntConsumer fixedMapObserved=id->{};
    private java.util.function.BiConsumer<Integer,Boolean> frameMapObservation;
    void bindFrameMapObservation(java.util.function.BiConsumer<Integer,Boolean> completed){
        check();if(!trackFixedFrames||!columns.isEmpty()||frameMapObservation!=null)
            throw new IllegalStateException("frame map observation must bind before activation");
        frameMapObservation=Objects.requireNonNull(completed);
    }
    private java.util.function.Consumer<FixedFramePresentation.LoadSound> fixedFrameLoadSound=sound->{};
    void bindFixedFrameLoadSounds(java.util.function.Consumer<FixedFramePresentation.LoadSound> sink){
        check();if(!trackFixedFrames||!columns.isEmpty())throw new IllegalStateException("frame load sounds must bind before activation");
        fixedFrameLoadSound=Objects.requireNonNull(sink);
    }
    void bindFixedFrameTracking(){bindFixedFrameTracking(id->false,stack->{});}
    void bindFixedFrameTracking(java.util.function.IntPredicate eligible,FixedMapTick tick){
        bindFixedFrameTracking(eligible,tick,id->{});
    }
    void bindFixedFrameTracking(java.util.function.IntPredicate eligible,FixedMapTick tick,java.util.function.IntConsumer observed){
        Objects.requireNonNull(eligible);Objects.requireNonNull(tick);
        bindFixedMapReceipts((id,at)->eligible.test(id),receipt->tick.tick(receipt.stack()),observed);
    }
    void bindFixedMapReceipts(FixedMapAdmission eligible,FixedMapReceiptTick tick,java.util.function.IntConsumer observed){
        check();if(trackFixedFrames||!columns.isEmpty())throw new IllegalStateException("frame tracker must bind before activation");
        fixedMapEligible=Objects.requireNonNull(eligible);fixedMapTick=Objects.requireNonNull(tick);
        fixedMapObserved=Objects.requireNonNull(observed);
        trackFixedFrames=true;
    }
    /** Read-only denial evidence from the held entity sidecar, even where
     * unsupported nonfixed/frame-stack/passenger rows stay untouched. */
    private void observePhysicalFrameMaps(CompoundTag row,int depth,List<Integer> observed){
        var fields=row.children();
        if(fields.get("id") instanceof StringTag name&&
                (name.value().equals("minecraft:item_frame")||name.value().equals("minecraft:glow_item_frame")||
                 name.value().equals("item_frame")||name.value().equals("glow_item_frame"))&&
                fields.get("Item") instanceof CompoundTag item){
            Tag raw=item.children().get("components") instanceof CompoundTag patch?patch.children().get("minecraft:map_id"):null;
            // Codec.INT is Number.intValue: float/double truncate, long narrows.
            int id=switch(raw){
                case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();
                case LongTag n->(int)n.value();case FloatTag n->(int)n.value();case DoubleTag n->(int)n.value();
                case null,default->-1;
            };
            if(id>=0){
                if(observed!=null)observed.add(id);
                fixedMapObserved.accept(id);
            }else if(frameMapObservation!=null){
                // A legacy/malformed physical filled map whose ID
                // cannot be linked is not an affirmative managed view.
                boolean mapLike=item.children().get("id") instanceof StringTag itemName&&ScalarItemStacks.stockFilledMap(
                        itemName.value().contains(":")?itemName.value():"minecraft:"+itemName.value());
                if(raw!=null||mapLike)frameMapObservation.accept(-1,false);
            }
        }
        if(fields.get("Passengers") instanceof ListTag passengers){
            if(depth<64){
                for(var child:passengers.elements())if(child instanceof CompoundTag saved)observePhysicalFrameMaps(saved,depth+1,observed);
            }else if(frameMapObservation!=null&&!passengers.elements().isEmpty())
                frameMapObservation.accept(-1,false); // unobserved nested rows: fail coexistence closed
        }
    }
    private final ResidentOwnerStore<UUID,Item> items=new ResidentOwnerStore<>(i->i.uuid,Item::column,
            i->unlinkedResidentRoot(i.original));
    static boolean unlinkedResidentRoot(CompoundTag original){
        var f=original.children();
        return !selectorNestedRoot(f)&&!f.containsKey("leash")&&!f.containsKey("Leash");
    }
    /** The existing column owner keeps its arrival view for save/tick
     * consumers and the native packed-Y section entries for spatial reads.
     * Both views own the same actual Item objects and retire together. */
    private static final class ItemColumn {
        private final java.util.TreeMap<Long,Item> arrival=new java.util.TreeMap<>();
        private final java.util.TreeMap<Integer,ArrayList<Item>> sections=new java.util.TreeMap<>();
        Collection<Item> values(){return arrival.values();}
        int size(){return arrival.size();}
        boolean isEmpty(){return arrival.isEmpty();}
        void enterSection(Item item){
            int key=ResidentTurns.section(item.position.y());
            var row=sections.computeIfAbsent(key,k->new ArrayList<>(2));
            // Native into_section appends new entries. A same-section
            // object replacement preserves its original slot and stamp.
            int i=row.size();
            if(i!=0&&row.getLast().pushAdmission>=item.pushAdmission){
                i=java.util.Collections.binarySearch(row,item,java.util.Comparator.comparingLong(v->v.pushAdmission));
                if(i>=0)throw new IllegalStateException("duplicate item section entry");
                i=-i-1;
            }
            row.add(i,item);
        }
        void leaveSection(Item item){
            int key=ResidentTurns.section(item.position.y());var row=sections.get(key);
            if(row==null||!row.remove(item))throw new IllegalStateException("item missing from native section");
            if(row.isEmpty())sections.remove(key);
        }
        void enter(Item item){
            if(arrival.putIfAbsent(item.admission,item)!=null)throw new IllegalStateException("duplicate item admission");
            enterSection(item);
        }
        void leave(Item item){
            if(!arrival.remove(item.admission,item))throw new IllegalStateException("item missing from column");
            leaveSection(item);
        }
    }
    private final Map<ChunkPos,ItemColumn> itemColumns=new HashMap<>();
    record ResponsibleItemSource(int entity,UUID uuid,UUID thrower,UUID responsible){}
    private record GoneItemSource(ResponsibleItemSource source,long time){}
    private final Set<UUID> thrownItemIds=new LinkedHashSet<>();
    private final List<GoneItemSource> goneItemSources=new ArrayList<>();
    private static final long GONE_ITEM_SOURCE_TICKS=100;
    private static ResponsibleItemSource responsibleItem(Item item){
        return new ResponsibleItemSource(item.entity,item.uuid,item.data.thrower(),item.data.thrower());
    }
    /** Native non_mob_source_ids: live owned item insertion order, followed
     * by previously removed sources. Only currently online throwers qualify. */
    List<ResponsibleItemSource> responsibleItemSources(long time,Set<UUID> online){
        check();Objects.requireNonNull(online);
        if(online.isEmpty()||thrownItemIds.isEmpty()&&(goneItemSources.isEmpty()||time-goneItemSources.getLast().time()>=GONE_ITEM_SOURCE_TICKS))return List.of();
        var out=new ArrayList<ResponsibleItemSource>();
        for(UUID id:thrownItemIds){var item=items.get(id);if(item!=null&&!item.data.removed()&&online.contains(item.data.thrower()))out.add(responsibleItem(item));}
        for(var gone:goneItemSources)if(time-gone.time()<GONE_ITEM_SOURCE_TICKS&&online.contains(gone.source().thrower()))out.add(gone.source());
        return List.copyOf(out);
    }
    private void rememberItemSource(Item item,long time){
        if(item.sourceRemembered||item.data.thrower()==null||time==Long.MIN_VALUE)return;
        item.sourceRemembered=true;
        if(!goneItemSources.isEmpty()&&goneItemSources.getLast().time()!=time)
            goneItemSources.removeIf(g->time-g.time()>=GONE_ITEM_SOURCE_TICKS);
        goneItemSources.add(new GoneItemSource(responsibleItem(item),time));
    }
    private long itemAdmission,pushAdmission;
    private long nextPushAdmission(){return ++pushAdmission;}
    private static boolean sameNativeSection(Vec3 a,Vec3 b){
        return (((int)Math.floor(a.x()))>>4)==(((int)Math.floor(b.x()))>>4)
                &&(((int)Math.floor(a.z()))>>4)==(((int)Math.floor(b.z()))>>4)
                &&ResidentTurns.section(a.y())==ResidentTurns.section(b.y());
    }
    private void relocatePushItem(Item item,Vec3 to){
        if(!item.position.equals(to))item.lastDryFall=null;
        if(sameNativeSection(item.position,to)){item.position=to;return;}
        var from=item.column();var destination=columnOf(to);var column=itemColumns.get(from);
        if(column==null)throw new IllegalStateException("missing resident source column");
        if(from.equals(destination)){
            column.leaveSection(item);item.pushAdmission=nextPushAdmission();item.position=to;column.enterSection(item);
        }else{
            leave(item,from);item.pushAdmission=nextPushAdmission();item.position=to;enter(item,destination);items.moved(item.uuid);
        }
    }

    private void admit(Item item){
        var old=items.put(item.uuid,item);
        if(old==null){item.admission=++itemAdmission;if(item.pushAdmission==0)item.pushAdmission=nextPushAdmission();item.tickOrder=item.pushAdmission;}
        else {leave(old,old.column());item.admission=old.admission;item.tickOrder=old.tickOrder;item.pushAdmission=sameNativeSection(old.position,item.position)?old.pushAdmission:nextPushAdmission();}
        if(item.data.thrower()!=null)thrownItemIds.add(item.uuid);else thrownItemIds.remove(item.uuid);
        enter(item,item.column());
    }
    private void enter(Item item,ChunkPos at){
        itemColumns.computeIfAbsent(at,k->new ItemColumn()).enter(item);
    }
    private void leave(Item item,ChunkPos at){
        var group=itemColumns.get(at);
        if(group==null)throw new IllegalStateException("missing resident column");
        group.leave(item);
        if(group.isEmpty())itemColumns.remove(at);
    }
    private void remove(Item item){remove(item,item.data.thrower()==null?Long.MIN_VALUE:world.itemSourceGameTime());}
    private void remove(Item item,long time){
        if(items.remove(item.uuid,item)){
            rememberItemSource(item,time);thrownItemIds.remove(item.uuid);
            destroyedStockBody(item.uuid);leave(item,item.column());
        }
    }
    private Collection<Item> inColumn(ChunkPos pos){
        var group=itemColumns.get(pos);
        return group==null?List.of():group.values();
    }
    /** Bounded candidate rectangle, in the same order as the whole owner. */
    private Collection<Item> inRectangle(double minX,double minZ,double maxX,double maxZ,boolean snapshot){
        if(!Double.isFinite(minX)||!Double.isFinite(minZ)||!Double.isFinite(maxX)||!Double.isFinite(maxZ))
            return snapshot?List.copyOf(items.values()):items.values();
        var lo=ChunkPos.containing(Math.nextDown(minX),Math.nextDown(minZ));
        var hi=ChunkPos.containing(Math.nextUp(maxX),Math.nextUp(maxZ));
        long cells=((long)hi.x()-lo.x()+1)*((long)hi.z()-lo.z()+1);
        if(cells>items.size())return snapshot?List.copyOf(items.values()):items.values();
        var found=new ArrayList<Item>();
        int nonempty=0;
        for(int x=lo.x();x<=hi.x();x++)for(int z=lo.z();z<=hi.z();z++){
            var group=itemColumns.get(new ChunkPos(x,z));
            if(group!=null){found.addAll(group.values());nonempty++;}
        }
        if(nonempty>1)found.sort(java.util.Comparator.comparingLong(i->i.admission));
        return found;
    }
    private final ArrayDeque<Pickup> pickups=new ArrayDeque<>();
    private long pickupSerial;
    private static final class DirtyColumns extends HashSet<ChunkPos>{
        private Set<ChunkPos> afterCut;
        private long epoch;
        @Override public boolean add(ChunkPos at){
            epoch++;
            if(afterCut!=null)afterCut.add(at);
            return super.add(at);
        }
        void begin(){if(afterCut!=null)throw new IllegalStateException("entity checkpoint already captured");afterCut=new HashSet<>();}
        void accept(){var later=Objects.requireNonNull(afterCut);afterCut=null;clear();addAll(later);}
        void refuse(){afterCut=null;}
    }
    private final DirtyColumns dirty = new DirtyColumns();
    private final ResidentTurns<Item> turns=new ResidentTurns<>();
    private Map<ChunkPos,Long> previousListing=Map.of();
    private final LiveExperienceOrbs orbs;
    private final LiveFireworks fireworks;
    private final LiveSnowballs snowballs;
    private final LiveEmbeddedArrows arrows;
    private boolean arrowFlightEmptyRoster,arrowReleaseEmptyRoster;
    void arrowFlightPlayers(java.util.Set<UUID> online){check();arrowFlightEmptyRoster=arrowReleaseEmptyRoster=online.isEmpty();}
    /** Complete production roster authorizes only the narrow support-loss
     * continuation, never the separate full-fixture arbitrary-flight gate. */
    void arrowReleasePlayers(java.util.Set<UUID> online){check();arrowReleaseEmptyRoster=online.isEmpty();}
    final ResidentProjectilePlayers projectilePlayers=new ResidentProjectilePlayers();
    private final LiveResidentMobs mobs;
    private StockSpawnSettings spawnSettings;
    private LiveNaturalSpawning spawning;
    private StockNaturalAudit naturalAudit;
    void bindNaturalAudit(StockNaturalAudit audit){
        check();if(naturalAudit!=null||spawning!=null)throw new IllegalStateException("natural audit already bound");
        naturalAudit=Objects.requireNonNull(audit);
    }
    private java.util.function.BooleanSupplier spawnMobs=()->true,spawnMonsters=()->true;
    void universalAnger(java.util.function.BooleanSupplier rule){check();mobs.universalAnger(rule);}
    public void spawnRules(java.util.function.BooleanSupplier mobs,java.util.function.BooleanSupplier monsters){
        check();spawnMobs=Objects.requireNonNull(mobs);spawnMonsters=Objects.requireNonNull(monsters);
        if(spawning!=null)spawning.rules(spawnMobs,spawnMonsters);
    }
    private java.util.function.Predicate<NaturalSpawn> naturalSpawnGate=ignored->true;
    private boolean failed, pendingTransfers;
    private long soundSeeds;

    /** Actual direct command edit receipt. A reference to the already
     * held body is lent only for this synchronous callback. */
    // Non-null cut may prove a native search whose result is no path.
    record FloatRepath(StockGroundFollow.Fence fence,calcite.game.MobPathSearch.Path path){}
    record PassiveFarmShape(BlockPos at,calcite.world.WorldChunk body,long residency,long beforeBlock,long beforeFarm,long time){}
    void passiveFarmShapeChanged(PassiveFarmShape edit){
        check();
        // The source cut is a direct between-turn command notification,
        // never a lent active body, owed worker or speculative prepared turn.
        if(preparedResidents!=null||!items.isEmpty()||orbs.hasResidents()||!fireworks.residents().isEmpty()
                ||!snowballs.residents().isEmpty()||!embeddedArrowViews().isEmpty()||!blazeFireballViews().isEmpty())return;
        mobs.passiveFarmShapeChanged(edit,this);
    }

    public LiveItemEntities(World world, ItemEntityAnvil storage, IntSupplier ids, Supplier<UUID> uuids) {
        this.world=Objects.requireNonNull(world); this.storage=Objects.requireNonNull(storage);
        this.rawIds=Objects.requireNonNull(ids);this.ids=this::nextConstructorId;this.uuids=Objects.requireNonNull(uuids);
        this.orbs=new LiveExperienceOrbs(world,this.ids,uuids,dirty);
        this.orbs.bindPushAdmission(this::nextPushAdmission);
        this.orbs.bindNativeReadOwnerGate(this::isolatedOrbDryReads);
        this.fireworks=new LiveFireworks(world,this.ids,uuids,dirty,projectilePlayers);
        this.fireworks.bindOrdinaryRayGate(this::isolatedRocketRay);
        this.fireworks.bindPushAdmission(this::nextPushAdmission);
        this.mobs=new LiveResidentMobs(world,this.ids,uuids,dirty);
        this.mobs.bindPushAdmission(this::nextPushAdmission);
        this.snowballs=new LiveSnowballs(world,this.ids,uuids,dirty,mobs,projectilePlayers);
        this.snowballs.bindPushAdmission(this::nextPushAdmission);
        this.arrows=new LiveEmbeddedArrows(world,this.ids,dirty);
    }
    private void check() {
        if (Thread.currentThread()!=owner || failed) throw new IllegalStateException("item entity owner is unavailable");
    }
    private RegionCounters.Seeds bodySeedCounter;
    private StockConstructorReservations constructorReservations;
    private StockConstructorReservations.Reserved lastConstructor;
    private int nextConstructorId(){
        int id=rawIds.getAsInt();
        if(constructorReservations!=null&&id>=0)lastConstructor=constructorReservations.reserve(id);
        return id;
    }
    /** Actual ordinary stock online owner: reserve every existing constructor
     * in allocation order, but only admit independently proven saved roots.
     * The complete seeded fixture (AI, general fresh drops, arbitrary airborne arrows) stays off. */
    void bindNativeSavedConstructorReservations(StockConstructorReservations reservations){
        check();if(!columns.isEmpty()||itemBodySeeds!=null||constructorReservations!=null)
            throw new IllegalStateException("bind native constructor receipts before loading");
        constructorReservations=Objects.requireNonNull(reservations);
        arrows.bindStationarySeeds(this::takeSelectedConstructor);
        snowballs.bindSavedSplashSeeds(this::takeSelectedConstructor);
        fireworks.bindSavedSplashSeeds(this::takeSelectedConstructor);
        orbs.bindSavedBodySeeds(this::takeSelectedConstructor,this::isolatedSavedOrbEscape);
        mobs.bindSavedAmbientSeeds(this::takeSelectedConstructor);
    }
    private java.util.OptionalLong takeSelectedConstructor(int id){
        var seed=constructorReservations.selected(lastConstructor,id);
        lastConstructor=null;return seed;
    }
    /** Authored stock trial display creation consumes the same entity ID
     * and constructor seed as native loadEntityRecursive. It is only a
     * display: never add a resident, UUID, entity-sidecar row or packet. */
    boolean stockTrialDisplayReady(){check();return constructorReservations!=null&&constructorReservations.precise();}
    java.util.OptionalLong reserveStockTrialDisplay(){
        check();if(!stockTrialDisplayReady())return java.util.OptionalLong.empty();
        int id=nextConstructorId();
        return takeSelectedConstructor(id);
    }
    /** Same currently listed stock resident owner; never load or summon
     * a missing UUID to reconcile a trial spawner. */
    LiveResidentMobs.TrialResident trackedTrialZombie(UUID uuid,java.util.function.Predicate<ChunkPos> listed){
        check();var resident=mobs.trackedTrialZombie(uuid);if(resident==null)return null;
        var at=columnOf(resident.position());
        return columns.containsKey(at)&&listed.test(at)?resident:null;
    }
    boolean generationFarmEnabled(){check();return constructorReservations!=null&&constructorReservations.precise()&&spawnMobs.getAsBoolean();}
    List<CompoundTag> generateFarmRows(List<StockGenerationFarm.Animal> plan)throws IOException{
        check();if(!generationFarmEnabled())return List.of();
        var rows=new ArrayList<CompoundTag>(plan.size());
        var identities=new java.util.HashSet<UUID>();
        for(var animal:plan){
            int id=nextConstructorId();
            long seed=takeSelectedConstructor(id).orElseThrow();
            var row=mobs.generatedFarm(animal,id,seed);
            UUID uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
            if(!identities.add(uuid))throw new IOException("duplicate generated farm constructor");
            rows.add(row);
        }
        return List.copyOf(rows);
    }
    /** Existing exclusive stock constructor owner, no guest or arbitrary NBT admission. */
    public boolean stockFarmSummonAvailable(){check();return nativeSavedRootSource()&&preparedResidents==null;}
    record FarmSummon(int entity,UUID uuid,String type){}
    static final class DuplicateFarmUuid extends IOException{
        DuplicateFarmUuid(){super("duplicate stock summon UUID");}
    }
    Optional<FarmSummon> summonStockFarm(String type,Vec3 at,java.util.random.RandomGenerator levelRandom,
            Set<UUID> admittedPlayers)throws IOException{
        check();
        if(!stockFarmSummonAvailable()||!calcite.world.StockFarmSpawn.PLAIN_SUMMON.contains(type)||!finite(at))return Optional.empty();
        var column=columnOf(at);
        if(!world.available(column))return Optional.empty();
        // This is the same existing entity storage activation as ordinary
        // physical drops. Never open a new terrain ticket or create chunks.
        activate(column);
        if(!stockFarmSummonAvailable()||!columns.containsKey(column))return Optional.empty();
        var block=new calcite.game.BlockPos((int)Math.floor(at.x()),(int)Math.floor(at.y()),(int)Math.floor(at.z()));
        var biome=world.summonFarmBiome(block);
        if(biome.isEmpty())return Optional.empty();
        int id=nextConstructorId();
        long seed=savedRootSeed(id);
        var uuid=ResidentBodyRandom.uuid(new calcite.world.WorldgenRandom.Legacy(seed));
        if(admittedPlayers.contains(uuid)||!slimeBirthIdentity(uuid,column))throw new DuplicateFarmUuid();
        var identity=mobs.summonConstructor(type,id,seed);
        // Native /summon finalizes with no group, and uses the level draw
        // directly (not natural spawning's extra yaw draw or group child roll).
        var traits=calcite.world.StockFarmSpawn.draw(type,biome.orElseThrow(),0,levelRandom);
        if(!mobs.spawn(identity.finish(at,0f,traits,null,null)))return Optional.empty();
        pendingTransfers=true; // same held entity owner flushes before retirement/close
        return Optional.of(new FarmSummon(id,identity.uuid(),type));
    }
    /** Same already-authorized stock child birth, with its precise
     * reserved constructor and the smaller dry newborn/orb geometry.
     * No general spawn or fresh-orb authority is enabled. */
    boolean nativeAirBreedBirthReady(Vec3 at){
        check();var col=columnOf(at);
        return nativeSavedRootSource()&&world.headlessFrameAudienceFree()&&columns.containsKey(col)
                &&world.available(col)&&!orbs.hasResidents()&&items.isEmpty()&&arrows.views().isEmpty()
                &&fireworks.views().isEmpty()&&snowballs.views().isEmpty()&&mobs.fireballViews().isEmpty()
                &&world.simpleDryAir(at,.45F,.7F,SavedBodyMotion.REST)!=null
                &&world.simpleDryAir(at,.5,.5,SavedBodyMotion.REST)!=null;
    }
    LiveResidentMobs.NaturalMob reserveNativeAirBreedChild(Vec3 at)throws IOException{
        check();if(!nativeAirBreedBirthReady(at))throw new IOException("stock breeding constructor lost its held source");
        int id=nextConstructorId();if(id<0)throw new IOException("invalid stock breeding child ID");
        long seed=savedRootSeed(id);UUID uuid=ResidentBodyRandom.uuid(new calcite.world.WorldgenRandom.Legacy(seed));
        if(!slimeBirthIdentity(uuid,columnOf(at)))throw new IOException("duplicate stock breeding child UUID");
        return mobs.summonConstructor("minecraft:cow",id,seed);
    }
    Runnable prepareNativeAirBreedOrb(Vec3 at,int amount,UUID child)throws IOException{
        check();if(amount<1||amount>7||child==null||!nativeAirBreedBirthReady(at))
            throw new IOException("stock breeding experience lost its held source");
        var col=columnOf(at);
        var commit=orbs.prepareNativeBreedAward(at,amount,this::savedRootSeed,
                uuid->!uuid.equals(child)&&slimeBirthIdentity(uuid,col));
        return ()->{check();commit.run();pendingTransfers=true;};
    }
    void finishNativeAirBreedBirth(UUID child){
        check();if(mobs.entityId(child)<0)throw new IllegalStateException("confirmed stock child missing");
        pendingTransfers=true;
    }
    boolean exactSlimeBirthSource(){check();return nativeSavedRootSource();}
    long reserveSlimeBirthSeed(int id){check();return savedRootSeed(id);}
    boolean slimeBirthIdentity(UUID uuid,ChunkPos col){
        check();if(!opaqueStockIdentityAvailable(uuid,col))return false;
        var held=columns.get(col);return held!=null&&held.saved.entities().stream()
                .noneMatch(row->uuid.equals(calcite.game.EntityUuids.read(row.children().get("UUID"))));
    }
    private StockBlockLoot slimeDeathLoot;
    private java.util.function.IntSupplier slimeOrbPick;
    void bindStockSlimeDeathLoot(StockBlockLoot loot,java.util.function.IntSupplier pick){
        check();if(slimeDeathLoot!=null||!columns.isEmpty())throw new IllegalStateException("slime death loot owner already used");
        if(!loot.stockSlimeDeathReady())return;
        slimeDeathLoot=Objects.requireNonNull(loot);slimeOrbPick=Objects.requireNonNull(pick);
        mobs.bindStockSlimeDeathLoot();
    }
    boolean stockSlimeDeathReady(){return slimeDeathLoot!=null&&slimeOrbPick!=null&&nativeSavedRootSource();}
    boolean stockSlimeRewardAvailable(Vec3 at,int size){
        if(!stockSlimeDeathReady()||!columns.containsKey(columnOf(at))||!world.available(columnOf(at))
                ||size<1||size>4||!orbs.stockSlimeAwardAvailable(at,size))return false;
        // The parent is already held, but the orb's smaller spawn box
        // needs proof against unstuckIfPossible's constructor query too.
        return world.simpleDryAir(at,.5,.5,SavedBodyMotion.REST)!=null
                ||world.simpleDryFloor(at,.5,.5,SavedBodyMotion.REST,false)!=null;
    }
    private void stockSlimeDeathReward(Vec3 at,int size)throws IOException{
        if(!stockSlimeRewardAvailable(at,size))throw new IOException("stock slime loot cut changed");
        int count=slimeDeathLoot.stockSlimeDeathCount(size);
        var values=calcite.game.ExperienceOrb.split(size);
        var picks=new int[values.size()];
        // Native death queues item drops, then takes every level pick;
        // actual entity construction follows when those queued drops emit.
        for(int i=0;i<picks.length;i++){
            picks[i]=slimeOrbPick.getAsInt();
            if(picks[i]<0||picks[i]>=40)throw new IOException("invalid stock experience draw");
        }
        var col=columnOf(at);
        if(count>0){
            var stack=StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:slime_ball"),count,List.of()));
            if(stack==null)throw new IOException("stock slime_ball stack codec unavailable");
            int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock slime drop ID");
            var birth=ItemBodyRandom.made(savedRootSeed(id),true);
            if(!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate stock slime drop UUID");
            var initial=new LinkedHashMap<String,Tag>();
            initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
            initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
            initial.put("fall_distance",new DoubleTag(0));
            var item=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(stack,5,0,10,null,null),
                    at,birth.motion(),new ResidentRotation(birth.yaw(),0),false,false,birth.random());
            item.savedEscapeSeed=itemBodySeeds==null;admit(item);dirty.add(col);
        }
        for(int i=0;i<picks.length;i++)orbs.stockSlimeAward(at,values.get(i),picks[i],this::savedRootSeed,uuid->slimeBirthIdentity(uuid,col));
        pendingTransfers=true;
    }
    /** Preserve only a previously admitted exact constructor receipt
     * during the ordinary paired attack lookup; no target is acquired here. */
    boolean stockFarmDeathPotential(LiveResidentMobs.Target target){
        check();return stockSlimeDeathReady()&&slimeDeathLoot.stockFarmDeathReady(target.type())
                &&world.mobDrops()&&damageListener==null&&mobs.stockFarmDeathPotential(target);
    }
    private boolean stockFarmDeathAvailable(LiveResidentMobs.Target target,int xp){
        var at=target.position();var col=columnOf(at);
        return stockFarmDeathPotential(target)&&columns.containsKey(col)&&world.available(col)
                &&world.stockSlimeContactListed(col)&&simpleCarryResidents(target.box(),SavedBodyMotion.REST)
                &&noSlimeReceivers(at)&&world.noSlimeReceivers(at)&&orbs.stockSlimeAwardAvailable(at,xp)
                &&dryFarmDeathBody(at,LiveResidentMobs.type(target.type()).width(),LiveResidentMobs.type(target.type()).height())
                &&dryFarmDeathBody(at,.5,.5);
    }
    private boolean dryFarmDeathBody(Vec3 at,double width,double height){
        return world.simpleDryAir(at,width,height,SavedBodyMotion.REST)!=null
                ||world.simpleDryFloor(at,width,height,SavedBodyMotion.REST,false)!=null;
    }
    private void stockFarmDeathReward(LiveResidentMobs.FarmDeathPlan plan)throws IOException{
        var strike=plan.strike();var target=strike.target();var at=target.position();var col=columnOf(at);
        // The named sequence is consumed only after the actual lethal body
        // settles. Native emit_death_items queues every item in table order;
        // level orb picks precede the queued constructors as for stock slime.
        var drops=slimeDeathLoot.stockFarmDeathDrops(target.type(),strike.burning(),target.color(),target.sheared());
        var values=calcite.game.ExperienceOrb.split(plan.reward());
        var picks=new int[values.size()];
        for(int i=0;i<picks.length;i++){
            picks[i]=slimeOrbPick.getAsInt();if(picks[i]<0||picks[i]>=40)throw new IOException("invalid stock farm experience draw");
        }
        for(var drop:drops){
            var stack=StockItemData.toSavedPlay(drop);
            if(stack==null)throw new IOException("stock farm drop codec unavailable");
            int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock farm drop ID");
            var birth=ItemBodyRandom.made(savedRootSeed(id),true);
            if(!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate stock farm drop UUID");
            var initial=new LinkedHashMap<String,Tag>();
            initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
            initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
            initial.put("fall_distance",new DoubleTag(0));
            var item=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(stack,5,0,10,null,null),
                    at,birth.motion(),new ResidentRotation(birth.yaw(),0),false,false,birth.random());
            item.savedEscapeSeed=itemBodySeeds==null;admit(item);dirty.add(col);
        }
        for(int i=0;i<picks.length;i++)orbs.stockSlimeAward(at,values.get(i),picks[i],this::savedRootSeed,uuid->slimeBirthIdentity(uuid,col));
        pendingTransfers=true;
    }
    private boolean nativeSavedRootSource(){return itemBodySeeds!=null||constructorReservations!=null&&constructorReservations.precise();}
    private long savedRootSeed(int id){return itemBodySeeds!=null?itemBodySeeds.applyAsLong(id):takeSelectedConstructor(id).orElseThrow();}
    private boolean keptArmorStandRoots;
    /** Explicit Easy fixture of Calx's kept armor-stand route, when the living facts
     * are not ready. Other Java-unported or malformed records do not imply that route. */
    void bindKeptArmorStandRoots(){
        check();
        if(itemBodySeeds==null||!columns.isEmpty()||keptArmorStandRoots)
            throw new IllegalStateException("bind kept-root reservations before admission and after the body seed source");
        keptArmorStandRoots=true;
    }
    private java.util.function.IntToLongFunction itemBodySeeds;
    /** Opt-in native body draw source; saved UUIDs still override the constructor UUID. */
    void bindBodySeeds(RegionCounters.Seeds seeds,java.util.function.LongSupplier now){
        check();if(!columns.isEmpty()||constructorReservations!=null||itemBodySeeds!=null)throw new IllegalStateException("bind body seeds before loading");
        Objects.requireNonNull(seeds);Objects.requireNonNull(now);
        itemBodySeeds=id->seeds.take(id,now.getAsLong());
        mobs.bindBodySeeds(itemBodySeeds);fireworks.bindBodySeeds(itemBodySeeds);snowballs.bindBodySeeds(itemBodySeeds);arrows.bindBodySeeds(itemBodySeeds);orbs.bindBodySeeds(itemBodySeeds);bodySeedCounter=seeds;
    }
    Optional<calcite.world.WorldgenRandom.Legacy.State> bodyRandomState(UUID uuid){
        check();var item=items.get(uuid);
        if(item!=null&&item.bodyRandom!=null)return Optional.of(item.bodyRandom.snapshot());
        var rocket=fireworks.bodyRandomState(uuid);if(rocket.isPresent())return rocket;
        var snowball=snowballs.bodyRandomState(uuid);if(snowball.isPresent())return snowball;
        var arrow=arrows.bodyRandomState(uuid);if(arrow.isPresent())return arrow;
        var orb=orbs.bodyRandomState(uuid);if(orb.isPresent())return orb;
        return mobs.bodyRandomState(uuid);
    }
    RegionalSpawnDraws.Batch beginRegionalDraws(RegionalSpawnDraws draws,Collection<Long> active,RegionCounters.Seeds seeds,long now){
        check();if(!(rawIds instanceof StockEntityIds allocator)||constructorReservations!=null)throw new IllegalStateException("no compatible regional reserver for shared entity IDs");
        if(bodySeedCounter!=null&&bodySeedCounter!=seeds)throw new IllegalArgumentException("regional seeds must share the level entity source");
        return draws.begin(active,allocator,seeds,now);
    }
    /** Read-only validation of the existing stock cube owner for a private
     * local save. No new registry, spawn or guest authority is granted. */
    public static boolean managedStockSlime(CompoundTag row){
        var f=row.children();var slime=StockSavedSlime.read(f);
        return new StringTag(StockSavedSlime.ID).equals(f.get("id"))&&slime!=null&&StockSavedSlime.flag(f,"Invulnerable")&&
                !f.containsKey("last_hurt_by_mob")&&!f.containsKey("last_hurt_by_player");
    }
    /** An ordinary private admission must be positively loaded, never an
     * opaque sidecar returned when a geometry or body owner declines. */
    void requirePrivateManagedRoots()throws IOException{
        check();for(var column:columns.values())if(!column.untouched.isEmpty())
            throw new IOException("private managed ordinary body not admitted by its actual stock owner");
    }
    /** Load a held entity section. Unsupported records remain in the sidecar unchanged. */
    public void activate(ChunkPos pos) throws IOException {
        check();
        if(rankedFullExits.contains(pos))finishRankedFullRetirement();
        if (columns.containsKey(pos)) return;
        // Any actual entity admission supersedes the read-only empty receipt,
        // including failed/partial admission and later materialization.
        emptySelectorReads.remove(pos);
        if (!world.available(pos)) throw new IOException("item column has no loaded terrain");
        var snapshot=storage.read(pos);
        var column=new Column(snapshot);
        var loaded=new ArrayList<Item>();
        var seen=new HashSet<UUID>();
        var seenFrames=new HashSet<UUID>();
        var frameViews=new ArrayList<FixedFramePresentation.View>();
        var belowWorldCushions=new ArrayList<CompoundTag>();
        var duplicatedRoots=new HashSet<UUID>();
        if(trackFixedFrames){
            var roots=new HashSet<UUID>();
            for(var row:snapshot.entities()){
                var uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
                if(uuid!=null&&!roots.add(uuid))duplicatedRoots.add(uuid);
            }
        }
        var allObserved=frameMapObservation==null?null:new HashSet<Integer>();
        var observed=frameMapObservation==null?null:new ArrayList<Integer>();
        boolean completed=false;
        Boolean extendedHangingRoster=null;
        try {
        for (var row : snapshot.entities()) {
            if(observed!=null)observed.clear();
            int viewsBefore=frameViews.size();
            try {
            if(trackFixedFrames)observePhysicalFrameMaps(row,0,observed);
            if(selectorNestedRoot(row.children())){
                selectorRiderUncertainty=true;
                if(constructorReservations!=null)constructorReservations.uncertain();
            }
            // Source read_entity takes its counters before ItemEntity.read
            // discards a missing stack or ExperienceOrb.loaded rejects NaN
            // Pos. These two already-proven rejection paths do not make the
            // remaining constructor order uncertain. Keep the opaque repair
            // row and no live object, as the existing Java owner does.
            if(constructorReservations!=null&&constructorReservations.precise()){
                var f=row.children();var kind=f.get("id");
                boolean rejected=new StringTag("minecraft:item").equals(kind)&&!f.containsKey("Item")||
                        new StringTag("minecraft:experience_orb").equals(kind)&&LiveExperienceOrbs.nativeRejectedPosition(f.get("Pos"));
                if(rejected){
                    int id=ids.getAsInt();if(id<0)throw new IOException("invalid rejected stock constructor ID");
                    savedRootSeed(id);column.untouched.add(row);continue;
                }
                // EntityType.createNothing never allocates a player or
                // admits it from a saved entity region. This is not an auth
                // or join path. Keep this known simple row without a draw.
                if(new StringTag("minecraft:player").equals(kind)){
                    column.untouched.add(row);continue;
                }
            }
            // Source read_entity constructs a cushion and consumes its
            // native entity ID and seed before Hanging.tick can discard it.
            var cushion=!nativeSavedRootSource()?null:StockBelowWorldCushion.read(row,pos,world.minY());
            if(cushion!=null&&opaqueStockIdentityAvailable(cushion,pos)&&StockBelowWorldCushion.uniqueRoot(cushion,snapshot.entities())){
                int id=ids.getAsInt();if(id<0)throw new IOException("invalid cushion entity ID");
                savedRootSeed(id);
                column.untouched.add(row);belowWorldCushions.add(row);continue;
            }
            // Selected production roots can now reserve this exact support-
            // break birth independently of the general item RNG path. Keep
            // an earlier no-drop-only receipt conservative across a rule change.
            boolean productionSupport=itemBodySeeds==null&&cushionDrops!=null&&nativeSavedRootSource();
            boolean noDropSupport=productionSupport&&!cushionDrops.getAsBoolean();
            var support=cushionDrops==null||itemBodySeeds==null&&!productionSupport?null:
                    StockBelowWorldCushion.headlessSupportBody(row,pos,world.minY());
            if(support!=null&&opaqueStockIdentityAvailable(support.uuid(),pos)&&StockBelowWorldCushion.uniqueRoot(support.uuid(),snapshot.entities())
                    &&world.headlessCushionSupport(support.position())!=null){
                int id=ids.getAsInt();if(id<0)throw new IOException("invalid cushion entity ID");
                savedRootSeed(id); // native cushion constructor reservation, independent of the later drop body
                column.untouched.add(row);column.headlessCushions.add(new HeadlessCushion(row,support,productionSupport,noDropSupport));continue;
            }
            // The production saved-constructor source may admit a separate,
            // bounded non-map nonfixed frame support owner. Nothing about the
            // physical map/tracker/interaction gates changes.
            var ordinaryFrame=productionSupport?StockHeadlessFrame.read(row,pos,world.minY()):null;
            if(ordinaryFrame==null&&productionSupport){
                var boundary=StockHeadlessFrame.read(row,pos,world.minY(),true);
                if(boundary!=null){
                    if(extendedHangingRoster==null)extendedHangingRoster=completeHangingGeometry(pos,snapshot.entities());
                    if(extendedHangingRoster)ordinaryFrame=boundary;
                }
            }
            if(ordinaryFrame!=null&&opaqueStockIdentityAvailable(ordinaryFrame.uuid(),pos)&&
                    StockBelowWorldCushion.uniqueRoot(ordinaryFrame.uuid(),snapshot.entities())&&
                    world.headlessFrameSupport(ordinaryFrame)!=null){
                int id=ids.getAsInt();if(id<0)throw new IOException("invalid ordinary frame identity");
                long seed=savedRootSeed(id); // saved UUID overrides generated constructor UUID
                if(column.headlessFrameIndex==null)column.headlessFrameIndex=new StockHeadlessFrameIndex();
                var key=column.headlessFrameIndex.admit(ordinaryFrame);
                column.untouched.add(row);column.headlessFrames.add(new HeadlessFrame(row,ordinaryFrame,noDropSupport,seed,key));
                // Native load_onto sets read_sound for a held item. There
                // is no registered level audience in this owner, but its
                // ordinary sound supplier must advance in saved-row order.
                if(ordinaryFrame.contained()!=null&&!ordinaryFrame.silent())cushionSoundSeed.getAsLong();
                continue;
            }
            var painting=productionSupport&&!stockPaintingSizes.isEmpty()?StockHeadlessPainting.read(row,pos,world.minY(),stockPaintingSizes):null;
            if(painting==null&&productionSupport&&!stockPaintingSizes.isEmpty()){
                var crossing=StockHeadlessPainting.read(row,pos,world.minY(),stockPaintingSizes,true);
                if(crossing!=null){
                    // This source was outside the narrower one-section
                    // parser. Only a complete canonical ordinary root cut
                    // can extend it, never an opaque neighboring row.
                    if(extendedHangingRoster==null)extendedHangingRoster=completeHangingGeometry(pos,snapshot.entities());
                    if(extendedHangingRoster)painting=crossing;
                }
            }
            if(painting!=null&&opaqueStockIdentityAvailable(painting.uuid(),pos)&&
                    StockBelowWorldCushion.uniqueRoot(painting.uuid(),snapshot.entities())&&world.headlessPaintingSupport(painting)!=null){
                int id=ids.getAsInt();if(id<0)throw new IOException("invalid painting identity");
                savedRootSeed(id); // Body.made's private constructor UUID
                if(column.headlessPaintingIndex==null)column.headlessPaintingIndex=new StockHeadlessPaintingIndex();
                var spatial=column.headlessPaintingIndex.admit(painting);
                column.untouched.add(row);column.headlessPaintings.add(new HeadlessPainting(row,painting,noDropSupport,spatial));continue;
            }
            var creaking=!savedCreakingHomes||!nativeSavedRootSource()?null:StockSavedCreakingHome.read(row,pos);
            if(creaking==null&&savedCreakingHomes&&nativeSavedRootSource())
                creaking=StockSavedCreakingHome.terminalRoot(row,pos);
            // The ordinary factory must not reserve a merely recognizable
            // opaque saved Brain. The existing narrow NoAI owner is the
            // source-backed admission, only when the body is actually held.
            if(creaking!=null&&constructorReservations!=null&&(StockSavedCreakingHome.terminalDeath(row)<0||
                    !world.dryHeadlessCreakingStill(StockSavedCreakingHome.position(row),StockSavedCreakingHome.grounded(row))))creaking=null;
            if(creaking!=null&&opaqueStockIdentityAvailable(creaking.uuid(),pos)&&StockBelowWorldCushion.uniqueRoot(creaking.uuid(),snapshot.entities())){
                // Mob.made also builds a live creaking Brain using its
                // private body stream. Only reserve the constructor from
                // the shared level ID/seed stream; never fake that Brain
                // or run ordinary resident AI on this saved root.
                int id=ids.getAsInt();if(id<0)throw new IOException("invalid creaking root ID");
                long seed=savedRootSeed(id);
                column.untouched.add(row);column.creakingRoots.add(new SavedCreakingRoot(id,row,creaking,seed));continue;
            }
            if(keptArmorStandRoots&&KeptRootIds.armorStand(row)){
                KeptRootIds.reserve(row,ids);
                column.untouched.add(row);continue;
            }
            if(orbs.load(row,pos))continue;
            if(fireworks.load(row,pos))continue;
            if(snowballs.load(row,pos))continue;
            if(arrows.load(row,pos,snapshot.entities().size()==1,nativeSavedRootSource()))continue;
            boolean slimeCut=false;
            if(row.children().get("id") instanceof StringTag kind&&StockSavedSlime.ID.equals(kind.value())
                    &&(snapshot.entities().size()==1||savedSlimeGroup(snapshot.entities(),pos))&&nativeSavedRootSource()){
                var uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
                slimeCut=uuid!=null&&opaqueStockIdentityAvailable(uuid,pos);
            }
            if(row.children().get("id") instanceof StringTag kind&&StockSavedRabbit.ID.equals(kind.value())
                    &&snapshot.entities().size()==1&&nativeSavedRootSource()&&world.headlessFrameAudienceFree()
                    &&items.isEmpty()&&orbs.views().isEmpty()&&fireworks.views().isEmpty()&&snowballs.views().isEmpty()
                    &&arrows.count()==0&&mobs.fireballViews().isEmpty()){
                var uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
                slimeCut=uuid!=null&&opaqueStockIdentityAvailable(uuid,pos);
            }
            if(mobs.load(row,pos,slimeCut))continue;
            var parsed=parse(row, pos);
            if (parsed.isEmpty()) {
                column.untouched.add(row);
                if(trackFixedFrames)FixedFramePresentation.read(pos,row,world.minY(),
                        uuid->!duplicatedRoots.contains(uuid)&&!fixedFrameUuids.contains(uuid)&&
                                !items.containsKey(uuid)&&mobs.entityId(uuid)<0&&seenFrames.add(uuid),()->{
                            int id=ids.getAsInt();
                            if(id>=0&&itemBodySeeds!=null)itemBodySeeds.applyAsLong(id);
                            return id;
                        },fixedMapEligible).ifPresent(frame->{
                            // Native read_entity emits this sound before reading the next row.
                            frameViews.add(frame.view());
                            if(frame.view().mapStack()!=null)enterFrameMap.accept(frame.view());
                            if(frame.loadSound()!=null)fixedFrameLoadSound.accept(frame.loadSound());
                        });
                // Unknown/malformed stock roots have no settled native
                // constructor ordering. Do not infer extra IDs or begin
                // a new exact saved-root lane after one of these records.
                if(constructorReservations!=null&&viewsBefore==frameViews.size())constructorReservations.uncertain();
                continue;
            }
            var item=parsed.orElseThrow();
            if (items.containsKey(item.uuid) || !seen.add(item.uuid))
                throw new IOException("duplicate item UUID in entity section");
            item.pushAdmission=nextPushAdmission(); // saved root order, before deferred item map admission
            loaded.add(item);
            } finally {
                if(observed!=null){
                    int admitted=-1;
                    if(frameViews.size()==viewsBefore+1){
                        var stack=frameViews.getLast().mapStack();
                        if(stack!=null&&stack.patch().size()==1&&stack.patch().getFirst().component()==Component.MAP_ID&&
                                stack.patch().getFirst().value() instanceof NumberValue id)admitted=id.value();
                    }
                    // Only this exact root's one observed map stack
                    // received a real managed fixed-frame view. A
                    // skipped/nested/duplicate/unsupported row never
                    // gains drawing authority from another valid frame.
                    boolean managed=observed.size()==1&&admitted>=0&&observed.getFirst()==admitted;
                    for(int id:observed){allObserved.add(id);frameMapObservation.accept(id,managed);}
                    if(admitted>=0&&!observed.contains(admitted)){
                        allObserved.add(admitted);frameMapObservation.accept(admitted,false);
                    }
                }
            }
        }
        // Read-only projection; the original rows remain untouched in the sidecar.
        column.frames=FixedFrameSignals.read(pos,column.untouched);
        // The untouched roots are immutable for this admission: cache
        // only the narrow stock-local counting projections.
        if(!column.untouched.isEmpty()){
            var kept=new ArrayList<KeptStockSpawnCount>();
            for(var row:column.untouched){
                var entry=KeptStockSpawnCount.read(pos,row);
                if(entry!=null)kept.add(entry);
            }
            if(!kept.isEmpty()){
                var roots=new HashMap<UUID,Integer>();
                for(var root:kept)roots.put(root.uuid(),0);
                for(var row:snapshot.entities()){
                    var uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
                    if(uuid!=null)roots.computeIfPresent(uuid,(id,n)->n+1);
                }
                kept.removeIf(root->roots.get(root.uuid())!=1);
                column.keptLocal=List.copyOf(kept);
            }
        }
        if(!frameViews.isEmpty()){
            column.frameIndex=new FrameColumn(pos,List.copyOf(frameViews));
            column.fixedMaps=frameViews.stream().filter(frame->frame.mapStack()!=null)
                    .map(FixedMapRun::new).toList();
            if(!column.fixedMaps.isEmpty())fixedMapColumns.add(pos);
        }
        if(!belowWorldCushions.isEmpty()){
            column.belowWorldCushions=List.copyOf(belowWorldCushions);belowWorldCushionColumns.add(pos);
        }
        if(!column.headlessCushions.isEmpty())headlessCushionColumns.add(pos);
        if(!column.headlessFrames.isEmpty())headlessFrameColumns.add(pos);
        if(!column.headlessPaintings.isEmpty())headlessPaintingColumns.add(pos);
        if(needsSectionHangingRoster(pos,column)){
            column.mixedHangings=hangingRoster(column);mixedHangingColumns.add(pos);
        }
        if(!column.creakingRoots.isEmpty())savedCreakingColumns.add(pos);
        columns.put(pos,column);fixedFrameUuids.addAll(seenFrames);
        if(!column.keptLocal.isEmpty())keptLocalColumns.add(pos);
        for (var item : loaded) admit(item);
        completed=true;
        } finally {
            if(!completed&&constructorReservations!=null)constructorReservations.uncertain();
            if(!completed&&allObserved!=null)for(int id:allObserved)frameMapObservation.accept(id,false);
            if(!columns.containsKey(pos))for(var view:frameViews)if(view.mapStack()!=null)leaveFrameMap.accept(view);
        }
    }
    private boolean savedSlimeGroup(List<CompoundTag> rows,ChunkPos col){
        if(rows.size()<2||world.mobDrops()&&!stockSlimeDeathReady())return false;
        if(rows.size()>16)return false; // bounded saved group and its ordinary drops
        int slimeCount=0;
        var boxes=new ArrayList<Aabb>();var ids=new HashSet<UUID>();Boolean active=null;int section=0;
        for(var row:rows){
            var f=row.children();
            if(stockSlimeDeathReady()&&f.get("id") instanceof StringTag kind
                    &&(kind.value().equals("minecraft:item")||kind.value().equals("minecraft:experience_orb")))continue;
            if(++slimeCount>4)return false;
            var slime=StockSavedSlime.read(f);var id=calcite.game.EntityUuids.read(f.get("UUID"));
            if(!(f.get("id") instanceof StringTag kind)||!StockSavedSlime.ID.equals(kind.value())||slime==null
                    ||StockSavedSlime.flag(f,"Invulnerable")||id==null||!ids.add(id))return false;
            var at=savedPosition(f.get("Pos"));
            if(at==null||!columnOf(at).equals(col)||!slime.held(world,at,StockSavedSlime.flag(f,"OnGround")))return false;
            int y=ResidentTurns.section(at.y());
            if(active==null){active=slime.active;section=y;}else if(active!=slime.active||section!=y)return false;
            double half=slime.width()/2.0;
            var box=new Aabb(at.x()-half,at.y(),at.z()-half,at.x()+half,at.y()+slime.width(),at.z()+half);
            if(!slime.active)for(var other:boxes)if(box.intersects(other))return false;
            boxes.add(box);
        }
        return slimeCount>0;
    }
    record FrameColumn(ChunkPos pos,List<FixedFramePresentation.View> views){}
    List<FrameColumn> fixedFrameColumns(Vec3 viewer,double range,
            java.util.function.Predicate<ChunkPos> sent,java.util.function.Predicate<ChunkPos> listed){
        check();if(fixedFrameUuids.isEmpty())return List.of();
        var found=new ArrayList<FrameColumn>();
        int x0=ChunkPos.containing(viewer.x()-range,viewer.z()).x(),x1=ChunkPos.containing(viewer.x()+range,viewer.z()).x();
        int z0=ChunkPos.containing(viewer.x(),viewer.z()-range).z(),z1=ChunkPos.containing(viewer.x(),viewer.z()+range).z();
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var at=new ChunkPos(x,z);var column=columns.get(at);
            if(column!=null&&column.frameIndex!=null&&listed.test(at)&&sent.test(at))found.add(column.frameIndex);
        }
        return List.copyOf(found);
    }
    private void tickFixedMaps(PreparedResidents cut,long gameTime)throws IOException{
        if(fixedMapColumns.isEmpty())return;
        // Native Hanging.frame starts needs_sync=true; its tracker runs once
        // at admission and afterward only while ticking (the passive frame
        // has no further dirty motion). framed_map runs before increment.
        var listed=cut.listing==null?cut.active:cut.listed;
        for(var at:listed){
            if(!fixedMapColumns.contains(at))continue;
            var column=columns.get(at);if(column==null||column.fixedMaps.isEmpty())continue;
            for(var map:column.fixedMaps){
                if(map.started&&!cut.active.contains(at))continue;
                if(map.runs%10==0){
                    var frame=map.frame;
                    fixedMapTick.tick(new FixedMapReceipt(frame.entity(),frame.anchor(),frame.mapRotation(),frame.mapStack(),gameTime));
                }
                map.started=true;map.runs++;
            }
        }
    }
    java.util.OptionalInt frameSignal(calcite.game.BlockPos pos,calcite.game.FlowingFluid.Direction dir){
        check();
        var column=columns.get(new ChunkPos(pos.x()>>4,pos.z()>>4));
        return column==null||column.frames==null?java.util.OptionalInt.empty():column.frames.get(pos,dir);
    }
    /** Create an ordinary physical item. The caller decrements the source in the same owner turn. */
    public Optional<View> drop(UUID thrower, Stack stack, Vec3 position, Vec3 velocity, int pickupDelay) throws IOException {
        return drop(thrower,stack,position,velocity,pickupDelay,null);
    }
    /** The validated source menu withdraws exactly this tuple in the same owner turn. */
    Optional<View> dropMenuStock(UUID thrower,Stack stack,Vec3 position,Vec3 velocity,int pickupDelay,
                                 StockPlayInventoryOwner source)throws IOException{
        var target=StockLockedMapDelivery.explorerTarget(stack);
        return drop(thrower,stack,position,velocity,pickupDelay,
                source!=null&&target!=null&&source.savedExplorerTarget(target)?new ExplorerOriginReceipt(target):null);
    }
    private Optional<View> drop(UUID thrower, Stack stack, Vec3 position, Vec3 velocity, int pickupDelay,
                                ExplorerOriginReceipt origin) throws IOException {
        check();
        Objects.requireNonNull(stack); Objects.requireNonNull(position); Objects.requireNonNull(velocity);
        if (pickupDelay<0 || pickupDelay>32767 || !finite(position) || !finite(velocity)) return Optional.empty();
        var pos=columnOf(position);
        if (!world.available(pos)) return Optional.empty();
        var saved=StockItemData.toSavedPlay(stack);
        if (saved==null) return Optional.empty();
        activate(pos);
        var item=createItem(thrower,saved,position,velocity,pickupDelay);
        item.explorerOrigin=origin;
        admit(item); dirty.add(pos); pendingTransfers=true;
        return Optional.of(view(item));
    }
    private Item createItem(UUID thrower,CompoundTag saved,Vec3 position,Vec3 velocity,int pickupDelay)throws IOException {
        return createItem(thrower,null,saved,position,velocity,pickupDelay);
    }
    private Item createItem(UUID thrower,UUID owner,CompoundTag saved,Vec3 position,Vec3 velocity,int pickupDelay)throws IOException {
        return createItem(thrower,owner,saved,position,velocity,pickupDelay,false);
    }
    private Item createItem(UUID thrower,UUID owner,CompoundTag saved,Vec3 position,Vec3 velocity,int pickupDelay,
                            boolean keepConstructorMotion)throws IOException {
        // Ordinary native drops use new, even when a player's toss subsequently overwrites motion.
        // Preserve the pre-existing supplier order for the unseeded owner.
        UUID uuid=itemBodySeeds==null?Objects.requireNonNull(uuids.get()):null;
        if(uuid!=null&&items.containsKey(uuid))throw new IOException("duplicate generated item UUID");
        int id=ids.getAsInt();
        if (id<0) throw new IOException("invalid item entity ID");
        var birth=itemBodySeeds==null?null:ItemBodyRandom.made(itemBodySeeds.applyAsLong(id),true);
        if(birth!=null){uuid=birth.uuid();if(items.containsKey(uuid))throw new IOException("duplicate generated item UUID");}
        var initial=new LinkedHashMap<String,Tag>();
        initial.put("Fire",new ShortTag((short)0)); initial.put("Air",new ShortTag((short)300));
        initial.put("Invulnerable",new ByteTag((byte)0)); initial.put("PortalCooldown",new IntTag(0));
        initial.put("fall_distance",new DoubleTag(0));
        var motion=birth!=null&&keepConstructorMotion?birth.motion():velocity;
        float yaw=birth!=null?birth.yaw():(float)(Integer.toUnsignedLong((int)uuid.getLeastSignificantBits())*(360.0 / 4294967296.0));
        var item=new Item(id,uuid,new CompoundTag(initial),new DroppedItem(saved,5,0,pickupDelay,owner,thrower),
                position,motion,new ResidentRotation(yaw,0),false,false,birth==null?null:birth.random());
        if(thrower!=null&&owner==null){
            var stack=StockItemData.fromOwnedStockPlay(saved).stack();
            item.thrownGroundCandidate=stack!=null&&stack.count()==1&&stack.patch().isEmpty();
        }
        return item;
    }
    private StockBlockLoot chickenGiftLoot;
    void bindStockChickenGiftLoot(StockBlockLoot loot){
        check();if(chickenGiftLoot!=null||!columns.isEmpty())throw new IllegalStateException("chicken gift after admission");
        if(loot.stockChickenGiftReady())chickenGiftLoot=loot;
    }
    boolean stockChickenGiftReady(Vec3 at,String variant,String name){
        check();var column=columnOf(at);
        return chickenGiftLoot!=null&&nativeSavedRootSource()&&world.headlessFrameAudienceFree()
                &&columns.containsKey(column)&&world.available(column)&&name.equals(chickenGiftLoot.stockChickenGiftItem(variant));
    }
    boolean layEgg(Vec3 at,String name)throws IOException{return layEgg(at,name,null);}
    boolean layEgg(Vec3 at,String name,String giftVariant)throws IOException{
        check();
        var column=columnOf(at);if(!world.available(column))return false;
        var saved=StockItemData.toSavedPlay(new Stack(StockItemData.id(name),1,List.of()));
        if(saved==null)return false;
        activate(column);
        if(giftVariant!=null&&stockChickenGiftReady(at,giftVariant,name)
                &&!name.equals(chickenGiftLoot.stockChickenGift(giftVariant)))
            throw new IllegalStateException("proved stock chicken gift changed");
        var egg=createItem(null,null,saved,at,new Vec3(0,0,0),10,true);
        if(egg.bodyRandom==null){
            var random=new WorldgenRandom.Legacy(egg.uuid.getLeastSignificantBits());
            egg.velocity=new Vec3(random.nextDouble()*.2-.1,.2,random.nextDouble()*.2-.1);
        }
        admit(egg);dirty.add(column);pendingTransfers=true;
        return true;
    }
    /** Known seeded stock item owner of an already admitted held column.
     * Does not activate a new column or consume a body/level draw. */
    boolean canStageSeededBlockDrop(calcite.game.BlockPos pos){
        check();var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        return itemBodySeeds!=null&&columns.containsKey(at)&&world.available(at);
    }
    /** Reserve all loot before the block edit, then publish it in the same owner turn. */
    final class BlockDrops {
        private final ChunkPos column;
        private final List<Item> staged;
        private boolean used;
        private ItemEntityAnvil.CoupledDrop coupled;
        BlockDrops(ChunkPos column,List<Item> staged){this.column=column;this.staged=List.copyOf(staged);}
        ItemEntityAnvil.CoupledDrop prepareCoupledInline(int timestamp)throws IOException{return prepareCoupledInline(timestamp,false);}
        ItemEntityAnvil.CoupledDrop prepareCoupledInline(int timestamp,boolean allowAbsent)throws IOException{
            check();
            var current=columns.get(column);
            if(used||coupled!=null||current==null||staged.size()!=1||!current.saved.entities().isEmpty()
                    ||!world.available(column)||!dirty.isEmpty()||pendingTransfers||items.containsKey(staged.getFirst().uuid))
                throw new IOException("coupled block drop requires exact held empty ordinary entity owner");
            return coupled=storage.prepareCoupledDrop(current.saved,staged.getFirst().save(),timestamp,allowAbsent);
        }
        /** Same actual reserved native body; adopt only the exact durable
         * sidecar receipt, never run another constructor or dirty write. */
        void admitCoupledInline(ItemEntityAnvil.CoupledDrop receipt)throws IOException{
            check();var current=columns.get(column);
            if(used||coupled==null||receipt!=coupled||current==null||!world.available(column)||!current.saved.entities().isEmpty()
                    ||!dirty.isEmpty()||pendingTransfers||items.containsKey(staged.getFirst().uuid))
                throw new IOException("coupled live drop lost its reservation");
            var saved=storage.verifyCoupledDropAfter(receipt);
            var newborn=staged.getFirst();
            if(!saved.entities().equals(List.of(newborn.save())))throw new IOException("coupled live drop differs from durable body");
            used=true;admit(newborn);current.saved=saved;
        }
        List<CompoundTag> managedSpillRows(){check();if(used||coupled!=null)throw new IllegalStateException("spill reservation retired");return staged.stream().map(Item::save).toList();}
        void commit(){
            check();
            if(used||coupled!=null||!columns.containsKey(column))throw new IllegalStateException("block drops lost their column");
            for(var item:staged)if(items.containsKey(item.uuid))throw new IllegalStateException("duplicate block drop UUID");
            used=true;
            for(var item:staged)admit(item);
            if(!staged.isEmpty()){dirty.add(column);pendingTransfers=true;}
        }
    }
    Optional<BlockDrops> prepareBlockDrops(calcite.game.BlockPos block,List<Stack> stacks,java.util.random.RandomGenerator random)
            throws IOException {
        check();
        var column=new ChunkPos(block.x()>>4,block.z()>>4);
        if(!world.available(column))return Optional.empty();
        activate(column);
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        for(var stack:stacks){
            var saved=StockItemData.toSavedPlay(stack);
            if(saved==null)return Optional.empty();
            var position=blockDropPosition(block,random);
            var item=ordinaryDrop(saved,position,random);
            if(!reserved.add(item.uuid))throw new IOException("duplicate reserved item UUID");
            staged.add(item);
        }
        return Optional.of(new BlockDrops(column,staged));
    }

    /** Native TrialSpawner.ejectReward/throw_up: reserve no ID, seed, body
     * or sidecar before the held trial row accepts its reward. This is a
     * preview of one exact new stock reward in an already listed dry
     * receiving column, not a general entity construction entrypoint. */
    record TrialRewardDrop(Stack stack,CompoundTag saved,StockTrialRewards.Toss toss,
                           StockConstructorReservations.Reserved constructor,UUID uuid){}
    private boolean stockTrialRewardColumn(StockTrialRewards.Toss toss){
        var at=toss.position();var column=columnOf(at);
        if(constructorReservations==null||!constructorReservations.precise()||!(rawIds instanceof StockEntityIds)
                ||!finite(at)||!finite(toss.velocity())||items.size()>=64
                ||!columns.containsKey(column)||!world.residentSearchAccessible(column))return false;
        // throw_up constructs the body above the actual spawner, not a
        // resident travel shell. The native spawner itself is necessarily
        // in that inflated shell; prove only the centered receiving cell
        // and the stricter stationary box under the existing spawn-shape
        // reader (which also checks neighboring projecting shapes).
        var cell=new BlockPos((int)Math.floor(at.x()),(int)Math.floor(at.y()),(int)Math.floor(at.z()));
        double offset=at.y()-cell.y();
        return at.x()==cell.x()+.5&&at.z()==cell.z()+.5&&offset>=0&&offset+.25<=1
                &&world.drySpawnCell(cell.x(),cell.y(),cell.z())&&world.canSpawnBody(cell,.25,.25+offset);
    }
    Optional<TrialRewardDrop> previewStockTrialReward(Stack stack,StockTrialRewards.Toss toss){
        check();
        if(!StockTrialRewards.authenticStack(stack)||!stockTrialRewardColumn(toss))return Optional.empty();
        var next=((StockEntityIds)rawIds).previewNextStockTrial();
        if(next.isEmpty())return Optional.empty();
        var constructor=constructorReservations.previewStockTrial(next.getAsInt());
        if(constructor==null)return Optional.empty();
        var birth=ItemBodyRandom.made(constructor.seed(),true);
        var column=columnOf(toss.position());
        if(!slimeBirthIdentity(birth.uuid(),column))return Optional.empty();
        try{
            var saved=StockItemData.toSavedPlay(stack);
            return saved==null?Optional.empty():Optional.of(new TrialRewardDrop(stack,saved,toss,constructor,birth.uuid()));
        }catch(calcite.wire.ProtocolException rejected){return Optional.empty();}
    }
    boolean currentStockTrialReward(TrialRewardDrop plan){
        check();
        if(plan==null||!stockTrialRewardColumn(plan.toss)||!StockTrialRewards.authenticStack(plan.stack))return false;
        var next=((StockEntityIds)rawIds).previewNextStockTrial();
        return next.isPresent()&&next.getAsInt()==plan.constructor.id()
                &&plan.constructor.equals(constructorReservations.previewStockTrial(next.getAsInt()))
                &&slimeBirthIdentity(plan.uuid,columnOf(plan.toss.position()));
    }
    void commitStockTrialReward(TrialRewardDrop plan){
        check();if(!currentStockTrialReward(plan))throw new IllegalStateException("held trial reward lost exact item constructor");
        int id=nextConstructorId();long seed=savedRootSeed(id);
        if(id!=plan.constructor.id()||seed!=plan.constructor.seed())throw new IllegalStateException("trial reward constructor changed");
        var birth=ItemBodyRandom.made(seed,true);
        if(!birth.uuid().equals(plan.uuid))throw new IllegalStateException("trial reward body changed");
        var initial=new LinkedHashMap<String,Tag>();
        initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
        initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
        initial.put("fall_distance",new DoubleTag(0));
        var item=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(plan.saved,5,0,0,null,null),
                plan.toss.position(),plan.toss.velocity(),new ResidentRotation(birth.yaw(),0),false,false,birth.random());
        item.savedEscapeSeed=itemBodySeeds==null;item.stockTrialRewardBody=true;
        admit(item);dirty.add(item.column());pendingTransfers=true;
    }

    /** Exact Containers.dropItemStack for the managed stock campfire's
     * actual cooked stacks. Level stream draws position, split, triangle;
     * native constructor takes its independent seed and its initial motion
     * draws before the level-provided spilled motion overrides them. */
    Optional<BlockDrops> prepareManagedCampfireSpills(BlockPos block,List<Stack> stacks,StockLevelRandom random)throws IOException{
        check();var col=new ChunkPos(block.x()>>4,block.z()>>4);
        if(!nativeSavedRootSource()||!world.available(col)||!columns.containsKey(col)||stacks.size()>4||items.size()+stacks.size()>64)
            return Optional.empty();
        return prepareSingleStockSpills(block,col,stacks,random,false);
    }
    /** Current already-listed receiving column only; no generic spawn or
     * caller-supplied item acceptance for the authentic rooted-dirt drop. */
    private boolean canStageStockInteractionDrop(calcite.game.BlockPos adjacent){
        check();var col=new ChunkPos(adjacent.x()>>4,adjacent.z()>>4);
        return nativeSavedRootSource()&&world.residentSearchAccessible(col)&&columns.containsKey(col);
    }
    boolean canStageStockRoots(calcite.game.BlockPos adjacent){return canStageStockInteractionDrop(adjacent);}
    void stockRootsDrop(StockSoilTool.Drop toss,Stack item,Set<UUID> online)throws IOException{
        check();var col=columnOf(toss.position());
        if(!StockSoilTool.roots().equals(item)||!finite(toss.position())||!finite(toss.velocity())||
                !nativeSavedRootSource()||!world.residentSearchAccessible(col)||!columns.containsKey(col))
            throw new IOException("stock roots lost exact receiving column");
        // Native Dropped.Popped constructs ItemEntity.moving: UUID/bob/yaw
        // from its own constructor, never the two normal new() motion draws.
        int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock roots item ID");
        var birth=ItemBodyRandom.made(savedRootSeed(id),false);
        if(online.contains(birth.uuid())||!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate stock roots UUID");
        var saved=StockItemData.toSavedPlay(item);
        var initial=new LinkedHashMap<String,Tag>();initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
        initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
        var made=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(saved,5,0,10,null,null),toss.position(),toss.velocity(),
                new ResidentRotation(birth.yaw(),0),false,false,birth.random());
        made.savedEscapeSeed=itemBodySeeds==null;
        admit(made);dirty.add(col);pendingTransfers=true;
    }

    /** Authentic fixed pumpkin-seed spill; unlike pop_from_face it
     * constructs ItemEntity.new (its two own motion draws), then overrides
     * velocity, with no pickup delay. Always made by native carve_pumpkin,
     * regardless of block_drops. No arbitrary stack/position producer. */
    boolean canStageStockPumpkin(calcite.game.BlockPos adjacent){return canStageStockInteractionDrop(adjacent);}
    void stockPumpkinDrop(StockShearsBlock.Drop toss,Stack item,Set<UUID> online)throws IOException{
        check();var col=columnOf(toss.position());
        if(!StockShearsBlock.seeds().equals(item)||!finite(toss.position())||!finite(toss.velocity())||
                !nativeSavedRootSource()||!world.residentSearchAccessible(col)||!columns.containsKey(col))
            throw new IOException("stock carving lost exact receiving column");
        int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock pumpkin item ID");
        var birth=ItemBodyRandom.made(savedRootSeed(id),true);
        if(online.contains(birth.uuid())||!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate pumpkin seed UUID");
        var saved=StockItemData.toSavedPlay(item);var initial=new LinkedHashMap<String,Tag>();
        initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));initial.put("Invulnerable",new ByteTag((byte)0));
        initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
        var made=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(saved,5,0,0,null,null),toss.position(),toss.velocity(),
                new ResidentRotation(birth.yaw(),0),false,false,birth.random());
        made.savedEscapeSeed=itemBodySeeds==null;admit(made);dirty.add(col);pendingTransfers=true;
    }

    /** Ordinary native dragon's breath crafting remainder only. The exact
     * existing held item owner, level stream and constructor source create
     * one glass bottle, without replacing its native spilled motion. */
    Optional<BlockDrops> prepareOrdinaryBrewRemainder(BlockPos block,List<Stack> stacks,StockLevelRandom random)throws IOException{
        check();var col=new ChunkPos(block.x()>>4,block.z()>>4);
        if(!nativeSavedRootSource()||!world.available(col)||stacks.size()!=1)return Optional.empty();
        var stack=stacks.getFirst();
        if(stack.count()!=1||!stack.patch().isEmpty()||!StockItemData.name(stack.item()).equals("minecraft:glass_bottle"))return Optional.empty();
        activate(col);
        return prepareSingleStockSpills(block,col,stacks,random,true);
    }
    boolean nativeCampfireSpillSource(){check();return nativeSavedRootSource();}
    /** The actual ordinary held campfire's ordered one-item recipe/fallback
     * results, with the original level RNG and reserved body source. */
    Optional<BlockDrops> prepareOrdinaryCampfireSpills(BlockPos block,List<Stack> stacks,StockLevelRandom random)throws IOException{
        check();var col=new ChunkPos(block.x()>>4,block.z()>>4);
        if(!nativeSavedRootSource()||!world.available(col)||stacks.isEmpty()||stacks.size()>4)return Optional.empty();
        for(var stack:stacks)if(stack.count()!=1||!stack.patch().isEmpty())return Optional.empty();
        activate(col);
        return prepareSingleStockSpills(block,col,stacks,random,true);
    }
    private Optional<BlockDrops> prepareSingleStockSpills(BlockPos block,ChunkPos col,List<Stack> stacks,StockLevelRandom random,boolean ordinary)throws IOException{
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        final double spread=.11485000171139836;
        for(var stack:stacks){
            if(stack.count()!=1||!stack.patch().isEmpty())return Optional.empty();
            var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
            var position=new Vec3(block.x()+random.nextDouble()*.75+.125,block.y()+random.nextDouble()*.75,block.z()+random.nextDouble()*.75+.125);
            random.nextInt(21); // native split range10..30, one food item
            var motion=new Vec3(spread*(random.nextDouble()-random.nextDouble()),.2+spread*(random.nextDouble()-random.nextDouble()),spread*(random.nextDouble()-random.nextDouble()));
            int id=ids.getAsInt();if(id<0)throw new IOException("invalid campfire spill entity ID");
            var birth=ItemBodyRandom.made(savedRootSeed(id),true);
            if(!reserved.add(birth.uuid())||!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate campfire spill body UUID");
            var initial=new LinkedHashMap<String,Tag>();
            initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));initial.put("Invulnerable",new ByteTag((byte)0));
            initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
            var item=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(saved,5,0,0,null,null),position,motion,new ResidentRotation(birth.yaw(),0),false,false,birth.random());
            if(ordinary)item.savedEscapeSeed=itemBodySeeds==null;
            staged.add(item);
        }
        return Optional.of(new BlockDrops(col,staged));
    }
    private Vec3 blockDropPosition(calcite.game.BlockPos block,java.util.random.RandomGenerator random){
        if(itemBodySeeds==null)return new Vec3(block.x()+.25+random.nextDouble()*.5,block.y()+.25+random.nextDouble()*.5,
                block.z()+.25+random.nextDouble()*.5);
        // Block.popResource uses the level stream only for position, with the item's half-height.
        return new Vec3(block.x()+.5+(random.nextDouble()*.5-.25),block.y()+.5+(random.nextDouble()*.5-.25)-.125,
                block.z()+.5+(random.nextDouble()*.5-.25));
    }
    private Item ordinaryDrop(CompoundTag saved,Vec3 position,java.util.random.RandomGenerator random)throws IOException{
        var velocity=itemBodySeeds==null?new Vec3((random.nextDouble()-.5)*.2,.2,(random.nextDouble()-.5)*.2):new Vec3(0,0,0);
        return createItem(null,null,saved,position,velocity,10,true);
    }
    /** Stage ordinary physical drops at the exact supplied position. */
    Optional<BlockDrops> prepareCommandDrops(Vec3 position,List<Stack> stacks,java.util.random.RandomGenerator random)
            throws IOException {
        return prepareDropsAt(position,stacks,random);
    }
    private Optional<BlockDrops> prepareDropsAt(Vec3 position,List<Stack> stacks,java.util.random.RandomGenerator random)
            throws IOException {
        check();
        if(!finite(position))return Optional.empty();
        var column=columnOf(position);
        if(!world.available(column))return Optional.empty();
        activate(column);
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        for(var stack:stacks) {
            var saved=StockItemData.toSavedPlay(stack);
            if(saved==null)return Optional.empty();
            var item=ordinaryDrop(saved,position,random);
            if(!reserved.add(item.uuid))throw new IOException("duplicate reserved command drop UUID");
            staged.add(item);
        }
        return Optional.of(new BlockDrops(column,staged));
    }
    Optional<BlockDrops> preparePlayerDeathDrops(Vec3 position,List<Stack> stacks,java.util.random.RandomGenerator random)
            throws IOException {
        check();Objects.requireNonNull(position);Objects.requireNonNull(stacks);Objects.requireNonNull(random);
        var column=columnOf(position);
        if(!world.available(column))return Optional.empty();
        activate(column);
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        for(var stack:stacks){
            var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
            var at=new Vec3(position.x(),position.y()+.3,position.z());
            double angle=random.nextDouble()*Math.PI*2, speed=random.nextDouble()*.5;
            var velocity=new Vec3(-Math.sin(angle)*speed,.2,Math.cos(angle)*speed);
            var item=createItem(null,saved,at,velocity,40);
            if(!reserved.add(item.uuid))throw new IOException("duplicate reserved death drop UUID");
            staged.add(item);
        }
        return Optional.of(new BlockDrops(column,staged));
    }
    /** Reserve overflow for a command recipient before changing their inventory. */
    Optional<BlockDrops> prepareGiveDrops(UUID player,Vec3 position,List<Stack> stacks,
            java.util.random.RandomGenerator random)throws IOException {
        check();Objects.requireNonNull(player);Objects.requireNonNull(position);Objects.requireNonNull(random);
        var column=columnOf(position);
        if(!finite(position)||!world.available(column))return Optional.empty();
        activate(column);
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        for(var stack:stacks){
            var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
            double angle=random.nextDouble()*Math.PI*2, speed=random.nextDouble()*.5;
            var item=createItem(player,player,saved,position,new Vec3(-Math.sin(angle)*speed,.2,Math.cos(angle)*speed),0);
            if(!reserved.add(item.uuid))throw new IOException("duplicate reserved give drop UUID");
            staged.add(item);
        }
        return Optional.of(new BlockDrops(column,staged));
    }
    Optional<BlockDrops> prepareUseOverflow(Stack stack,LiveItemTransfers.Toss toss)throws IOException{
        check();
        var column=columnOf(toss.position());
        if(!world.available(column))return Optional.empty();
        var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
        activate(column);
        return Optional.of(new BlockDrops(column,List.of(createItem(null,saved,toss.position(),toss.velocity(),40))));
    }
    /** A physical drop receipt in an already held column. No item ID/body is consumed until
     * the exact menu source is validated. A built-in memory top publishes before admission,
     * without guest code or fallible external stores between those two owner-local writes. */
    final class PlayerMenuDrop {
        private final ChunkPos key;private final Column column;private final Stack stack;private final UUID thrower;
        private final CompoundTag saved;private final LiveItemTransfers.Toss toss;private final ExplorerOriginReceipt explorerOrigin;
        private boolean used;
        PlayerMenuDrop(ChunkPos key,Column column,Stack stack,UUID thrower,CompoundTag saved,LiveItemTransfers.Toss toss,ExplorerOriginReceipt explorerOrigin){
            this.key=key;this.column=column;this.stack=stack;this.thrower=thrower;this.saved=saved;this.toss=toss;this.explorerOrigin=explorerOrigin;
        }
        boolean commit(){return commit(null);}
        boolean commit(LocalStockMenu.PreparedTopDrop top){return commit(top,stack);}
        boolean commit(LocalStockMenu.PreparedTopDrop top,Stack removed){
            check();if(used||columns.get(key)!=column||!world.available(key)||top!=null&&!top.current(removed))return false;
            final Item item;
            try{item=createItem(thrower,saved,toss.position(),toss.velocity(),40);}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            if(items.containsKey(item.uuid))return false;
            item.explorerOrigin=explorerOrigin;
            if(top!=null)top.publish(); // native virtual_slots are current before menu_effects(Thrown)
            used=true;admit(item);dirty.add(key);pendingTransfers=true;return true;
        }
    }
    Optional<PlayerMenuDrop> preparePlayerMenuDrop(UUID player,Stack stack,LiveItemTransfers.Toss toss,
                                                    StockPlayInventoryOwner source)throws IOException{
        check();Objects.requireNonNull(toss);var key=columnOf(toss.position());var column=columns.get(key);
        if(column==null||!world.available(key)||!finite(toss.position())||!finite(toss.velocity()))return Optional.empty();
        var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
        var target=StockLockedMapDelivery.explorerTarget(stack);
        var origin=source!=null&&target!=null&&source.savedExplorerTarget(target)?new ExplorerOriginReceipt(target):null;
        return Optional.of(new PlayerMenuDrop(key,column,stack,player,saved,toss,origin));
    }
    /** Exact held ordinary entity row cut for a rescue-coupled guest leave.
     * The staged item has a real constructor ID/UUID but is not admitted or
     * dirty until its paired player+entity journal/physical receipt succeeds. */
    public final class GuestDepartureDrop {
        private final ChunkPos pos;private final Column column;private final ItemEntityAnvil.Snapshot before;
        private final Item item;private final Stack stack;private final List<CompoundTag> after;
        private boolean used;
        private GuestDepartureDrop(ChunkPos pos,Column column,Item item,Stack stack){
            this.pos=pos;this.column=column;this.item=item;this.stack=stack;before=column.saved;
            var next=new ArrayList<>(before.entities());next.add(item.save());after=List.copyOf(next);
        }
        public ChunkPos position(){return pos;}
        public Stack stack(){return stack;}
        public ItemEntityAnvil.Snapshot before(){return before;}
        public List<CompoundTag> after(){return after;}
        public boolean current(ItemEntityAnvil exact){
            check();return !used&&storage==exact&&columns.get(pos)==column&&column.saved==before&&world.available(pos)
                    &&dirty.isEmpty()&&!pendingTransfers&&!arrows.pendingLands()&&!items.containsKey(item.uuid);
        }
        public void publishSaved(ItemEntityAnvil exact,ItemEntityAnvil.Snapshot saved){
            if(!current(exact)||!saved.position().equals(pos)||!saved.entities().equals(after))
                throw new IllegalStateException("guest departure physical receipt changed");
            used=true;column.saved=saved;admit(item); // already persisted, not a second pending transfer
        }
    }
    Optional<GuestDepartureDrop> prepareGuestDeparture(Stack stack,LiveItemTransfers.Toss toss)throws IOException{
        check();Objects.requireNonNull(stack);Objects.requireNonNull(toss);
        var pos=columnOf(toss.position());var col=columns.get(pos);
        if(col==null||!world.available(pos)||!dirty.isEmpty()||pendingTransfers||arrows.pendingLands()
                ||!finite(toss.position())||!finite(toss.velocity()))return Optional.empty();
        var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Optional.empty();
        return Optional.of(new GuestDepartureDrop(pos,col,createItem(null,saved,toss.position(),toss.velocity(),40),stack));
    }
    /** Reserve every stack returned by a closing menu before changing its inventory. */
    Optional<BlockDrops> prepareMenuDrops(List<Stack> stacks,LiveItemTransfers.Toss toss)throws IOException {
        check();Objects.requireNonNull(stacks);Objects.requireNonNull(toss);
        var column=columnOf(toss.position());
        if(!finite(toss.position())||!finite(toss.velocity())||!world.available(column))return Optional.empty();
        activate(column);
        var staged=new ArrayList<Item>();var reserved=new HashSet<UUID>();
        for(var stack:stacks){
            var saved=StockItemData.toSavedPlay(stack);
            if(saved==null)return Optional.empty();
            var item=createItem(null,saved,toss.position(),toss.velocity(),40);
            if(!reserved.add(item.uuid))throw new IOException("duplicate reserved menu drop UUID");
            staged.add(item);
        }
        return Optional.of(new BlockDrops(column,staged));
    }
    /** Spawn one ordinary block loot stack at a randomized position inside the broken block. */
    public Optional<View> dropBlock(calcite.game.BlockPos block,Stack stack,java.util.random.RandomGenerator random)
            throws IOException {
        check();Objects.requireNonNull(block);Objects.requireNonNull(stack);Objects.requireNonNull(random);
        if(itemBodySeeds!=null){
            var drops=prepareBlockDrops(block,List.of(stack),random).orElse(null);
            if(drops==null)return Optional.empty();
            drops.commit();return Optional.of(view(drops.staged.getFirst()));
        }
        var position=new Vec3(block.x()+.25+random.nextDouble()*.5,block.y()+.25+random.nextDouble()*.5,
                block.z()+.25+random.nextDouble()*.5);
        var velocity=new Vec3((random.nextDouble()-.5)*.2,.2,(random.nextDouble()-.5)*.2);
        return drop(null,stack,position,velocity,10);
    }
    /** Exact count of existing indexed ordinary resident bodies on the
     * weather load cut. An opaque root could conceal any type or passenger;
     * do not guess its count or activate a missing entity sidecar. */
    Optional<Map<ChunkPos,Long>> weatherResidentCounts(Set<ChunkPos> centers){
        check();
        if(preparedResidents!=null||selectorRiderUncertainty)return Optional.empty();
        for(var pos:centers)if(!columns.containsKey(pos)&&!selectorKnownEmpty(pos))return Optional.empty();
        for(var c:columns.values()){
            if(!c.untouched.isEmpty()||!c.headlessFrames.isEmpty()||!c.headlessPaintings.isEmpty()||
                    !c.belowWorldCushions.isEmpty()||!c.headlessCushions.isEmpty()||!c.creakingRoots.isEmpty()||
                    c.frameIndex!=null&&!c.frameIndex.views().isEmpty())return Optional.empty();
        }
        var counts=new HashMap<ChunkPos,Long>();
        java.util.function.Consumer<Vec3> add=pos->{
            var at=ChunkPos.containing(pos.x(),pos.z());if(centers.contains(at))counts.merge(at,1L,Long::sum);
        };
        for(var item:items.values())if(!item.data.removed())add.accept(item.position);
        for(var mob:mobs.views())add.accept(mob.position());
        for(var orb:orbs.views())add.accept(orb.position());
        for(var arrow:arrows.views())add.accept(arrow.position());
        for(var rocket:fireworks.views())add.accept(rocket.position());
        for(var ball:snowballs.views())add.accept(ball.position());
        for(var ball:mobs.fireballViews())add.accept(ball.position());
        return Optional.of(Map.copyOf(counts));
    }

    public List<View> views() {
        check();
        return items.values().stream().filter(i->!i.data.removed()).map(this::view).toList();
    }
    /** #1789 plain type=item count on an already proven accessible cut.
     * No item views, entity activation, loads or dirty publications here. */
    java.util.OptionalLong selectorItemCount(Set<ChunkPos> accessible){
        check();
        if(!completeSelectorCut(accessible,"item"))return java.util.OptionalLong.empty();
        long count=0;
        // Reuse the existing admission/relocation index, not a second
        // census. Iterate the smaller column cut; removed rows can still
        // exist during a body turn and must never be counted as live.
        if(accessible.size()<itemColumns.size()){
            for(var pos:accessible){
                var group=itemColumns.get(pos);if(group==null)continue;
                for(var item:group.values())if(!item.data.removed())count++;
            }
        }else{
            for(var group:itemColumns.entrySet())if(accessible.contains(group.getKey()))
                for(var item:group.getValue().values())if(!item.data.removed())count++;
        }
        return java.util.OptionalLong.of(count);
    }
    Optional<PreparedCohortService.TicketedWorld.StorageLensItemCut> storageLensItemCut(Set<ChunkPos> accessible,boolean first){
        check();var count=selectorItemCount(accessible);if(count.isEmpty())return Optional.empty();
        long n=count.getAsLong();CompoundTag stack=null;
        if(first&&n>0){
            // Legacy selected-pack constructors are not the native seed lane.
            // A single physical row has unambiguous arbitrary selection; the
            // native arrival order of multiple rows is not inferred here.
            if(n!=1)return Optional.empty();
            for(var i:items.values())if(!i.data.removed()&&accessible.contains(i.column())){
                if(!i.data.isEmpty())stack=i.data.stack();break;
            }
            if(stack==null)return Optional.empty();
        }
        return Optional.of(new PreparedCohortService.TicketedWorld.StorageLensItemCut(n,stack));
    }
    java.util.OptionalLong selectorPigCount(Set<ChunkPos> accessible,List<String> tags){
        return selectorLivingCount("minecraft:pig",accessible,tags);
    }
    java.util.OptionalLong selectorLivingCount(String family,Set<ChunkPos> accessible,List<String> tags){
        check();
        if(LiveResidentMobs.type(family)==null)return java.util.OptionalLong.empty();
        String name=family.substring("minecraft:".length());
        return completeSelectorCut(accessible,name)?mobs.selectorLivingCount(family,accessible,tags):java.util.OptionalLong.empty();
    }
    static boolean stockSelectorFamily(String family){
        return LiveResidentMobs.type(family)!=null||switch(family){
            case "minecraft:item","minecraft:experience_orb","minecraft:snowball","minecraft:firework_rocket","minecraft:arrow","minecraft:small_fireball"->true;
            default->false;
        };
    }
    java.util.OptionalLong selectorStockCount(String family,Set<ChunkPos> accessible,List<String> tags){
        if(family.equals("minecraft:item")&&tags.isEmpty())return selectorItemCount(accessible);
        if(LiveResidentMobs.type(family)!=null)return selectorLivingCount(family,accessible,tags);
        return selectorResidentArea(family,accessible,tags,null);
    }
    java.util.OptionalLong selectorResidentArea(String family,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area){
        check();
        if(!stockSelectorFamily(family)||!completeSelectorCut(accessible,family.substring("minecraft:".length())))
            return java.util.OptionalLong.empty();
        return selectorProvedArea(family,accessible,tags,area);
    }
    Optional<List<StockResidentActor>> commandActors(List<StockResidentPick> picked,Set<ChunkPos> accessible,boolean withData){
        check();if(!nativeSavedRootSource())return Optional.empty();
        var families=new HashSet<String>();var actors=new ArrayList<StockResidentActor>(picked.size());
        for(var pick:picked){
            var actor=mobs.commandActor(pick,accessible,withData);
            if(actor.isEmpty())return Optional.empty();
            actors.add(actor.orElseThrow());families.add(actor.orElseThrow().type().substring("minecraft:".length()));
        }
        // One actual owner completeness pass, not a world scan per actor.
        if(!completeSelectorCut(accessible,null,families))return Optional.empty();
        return Optional.of(List.copyOf(actors));
    }
    Optional<List<StockResidentPick>> selectorLivingPicks(String dimension,String family,Set<ChunkPos> accessible,List<String> tags,
            StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        check();
        if((!family.equals("minecraft:item")&&LiveResidentMobs.type(family)==null)||!nativeSavedRootSource()||!completeSelectorCut(accessible,family.substring("minecraft:".length())))
            return Optional.empty();
        if(!family.equals("minecraft:item"))return mobs.selectorLivingPicks(dimension,family,accessible,tags,area,scoreboard);
        var predicate=new StockSelectorTags.Tests(tags,scoreboard);
        var sections=new java.util.TreeMap<Long,List<Item>>();
        boolean boxed=area!=null&&area.box()!=null;
        for(var item:items.values())if(accessible.contains(item.column())){
            int match=selectorMatch(item,predicate,area);if(match<0)return Optional.empty();if(match==0)continue;
            var pos=item.position;long x=((int)Math.floor(pos.x()))>>4,z=((int)Math.floor(pos.z()))>>4,y=ResidentTurns.section(pos.y());
            long key=(x&0x3fffffL)<<42|(z&0x3fffffL)<<20|(y&0xfffffL);
            sections.computeIfAbsent(key,ignored->new ArrayList<>()).add(item);
        }
        if(!boxed&&sections.size()>1)return Optional.empty();
        var out=new ArrayList<StockResidentPick>();
        for(var group:sections.values()){
            var ordered=new ArrayList<>(group);ordered.sort(java.util.Comparator.comparingLong(i->i.pushAdmission));
            if(!boxed&&!ordered.equals(group))return Optional.empty();
            for(var i:ordered)out.add(new StockResidentPick(dimension,i.entity,i.uuid,i.position,i.rotation.yaw(),0,0.2125F));
        }
        return Optional.of(List.copyOf(out));
    }
    private Item commandItem(StockResidentPick pick){
        var i=items.get(pick.uuid());
        return i!=null&&i.entity==pick.entity()&&!i.data.removed()&&i.position.equals(pick.position())&&world.available(i.column())?i:null;
    }
    Optional<calcite.game.PlayerInventory.PickedStack<Stack>> readCommandItem(StockResidentPick pick){
        check();var i=commandItem(pick);return i==null?Optional.empty():Optional.of(new calcite.game.PlayerInventory.PickedStack<>(view(i).stack(),-1));
    }
    Optional<StockResidentActor> commandItemActor(StockResidentPick pick){
        check();var i=commandItem(pick);return i==null?Optional.empty():commandItemActor(pick,view(i).stack());
    }
    Optional<StockResidentActor> commandItemActor(StockResidentPick pick,Stack stack){
        check();var i=commandItem(pick);if(i==null)return Optional.empty();
        var custom=i.original.children().get("CustomName");
        if(custom!=null&&!(custom instanceof StringTag))return Optional.empty();
        Tag name=custom;
        if(name==null){
            if(stack==null)name=new StringTag("");
            else {
                String id=StockItemData.name(stack.item());
                // These native Item.getName variants have dynamic component-specific
                // localization not owned by the ordinary scalar name projection.
                if(java.util.Set.of("minecraft:potion","minecraft:splash_potion","minecraft:lingering_potion",
                        "minecraft:tipped_arrow","minecraft:player_head","minecraft:compass","minecraft:shield").contains(id))
                    return Optional.empty();
                if(ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.ITEM_NAME) instanceof ScalarItemStacks.ItemName n)
                    name=n.translated()?new calcite.wire.TranslatableText(n.text()).toNbt():new StringTag(n.text());
                else return Optional.empty();
            }
        }
        return Optional.of(new StockResidentActor(pick,"minecraft:item",name,null));
    }
    boolean replaceCommandItem(StockResidentPick pick,calcite.game.PlayerInventory.PickedStack<Stack> copy)throws IOException{
        check();var i=commandItem(pick);if(i==null||copy.index()>=0)return false;
        var stack=copy.stack();CompoundTag next=null;
        if(stack!=null){
            try{next=StockItemData.toSavedPlay(stack);if(next==null)return false;}
            catch(ProtocolException|IllegalArgumentException invalid){return false;}
        }
        i.data.replaceStack(next);i.syncStack();i.explorerOrigin=null;
        dirty.add(i.column());pendingTransfers=true;return true;
    }
    java.util.OptionalLong selectorScoredResident(String family,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        check();
        if(!stockSelectorFamily(family)||!completeSelectorCut(accessible,family.substring("minecraft:".length())))return java.util.OptionalLong.empty();
        return selectorProvedArea(family,accessible,tags,area,scoreboard);
    }
    private java.util.OptionalLong selectorProvedArea(String family,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area){
        return selectorProvedArea(family,accessible,tags,area,null);
    }
    private java.util.OptionalLong selectorProvedArea(String family,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        if(LiveResidentMobs.type(family)!=null)return area==null?mobs.selectorLivingCount(family,accessible,tags,scoreboard):
                mobs.selectorLivingArea(family,accessible,tags,area,scoreboard);
        var predicate=new StockSelectorTags.Tests(tags,scoreboard);
        switch(family){
            case "minecraft:experience_orb":return orbs.selectorCount(accessible,predicate,area);
            case "minecraft:snowball":return snowballs.selectorCount(accessible,predicate,area);
            case "minecraft:firework_rocket":return fireworks.selectorCount(accessible,predicate,area);
            case "minecraft:arrow":return arrows.selectorCount(accessible,predicate,area);
            case "minecraft:small_fireball":return mobs.selectorFireballs(accessible,predicate,area);
            default:break;
        }
        long count=0;var bounds=area==null?null:area.box();
        if(bounds!=null){
            var lo=ChunkPos.containing(bounds.minX()-.125,bounds.minZ()-.125);
            var hi=ChunkPos.containing(bounds.maxX()+.125,bounds.maxZ()+.125);
            long cells=((long)hi.x()-lo.x()+1)*((long)hi.z()-lo.z()+1);
            if(cells<=itemColumns.size()){
                for(int x=lo.x();x<=hi.x();x++)for(int z=lo.z();z<=hi.z();z++){
                    var at=new ChunkPos(x,z);if(!accessible.contains(at))continue;
                    for(var item:inColumn(at)){
                        int match=selectorMatch(item,predicate,area);if(match<0)return java.util.OptionalLong.empty();count+=match;
                    }
                }
                return java.util.OptionalLong.of(count);
            }
        }
        for(var group:itemColumns.entrySet())if(accessible.contains(group.getKey()))
            for(var item:group.getValue().values()){
                int match=selectorMatch(item,predicate,area);if(match<0)return java.util.OptionalLong.empty();count+=match;
            }
        return java.util.OptionalLong.of(count);
    }
    private static int selectorMatch(Item item,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        if(item.data.removed()||area!=null&&!area.matches(item.position,box(item.position)))return 0;
        return tests.match(item.selectorTags,item.uuid);
    }
    java.util.OptionalLong selectorProjectileTypes(Set<String> families,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area){
        return selectorProjectileTypes(families,accessible,tags,area,null);
    }
    java.util.OptionalLong selectorProjectileTypes(Set<String> families,Set<ChunkPos> accessible,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        check();
        if(!StockProjectileTypeTags.projectileMembers(families))return java.util.OptionalLong.empty();
        var unqualified=families.stream().map(id->id.substring("minecraft:".length())).collect(java.util.stream.Collectors.toUnmodifiableSet());
        // Every member shares the physical sidecar ownership cut. Unknown and
        // nested bodies, or any matching opaque projectile, refuse the count.
        if(!completeSelectorCut(accessible,null,unqualified))return java.util.OptionalLong.empty();
        long count=0;
        for(var family:families)if(stockSelectorFamily(family)){
            var n=selectorProvedArea(family,accessible,tags,area,scoreboard);
            if(n.isEmpty())return n;
            count=Math.addExact(count,n.getAsLong());
        }
        return java.util.OptionalLong.of(count);
    }
    /** The ordinary chest obstruction may include a seated cat's body
     * above its lid, including a body overlapping a column edge. Cats
     * aren't active in this bounded stock roster; any opaque matching,
     * nested or unknown root or missing physical cut refuses the fill. */
    boolean stockChestCatClear(BlockPos at){
        check();if(LiveResidentMobs.type("minecraft:cat")!=null)return false;
        var accessible=new LinkedHashSet<ChunkPos>();
        for(int x=(at.x()-1)>>4;x<=(at.x()+1)>>4;x++)for(int z=(at.z()-1)>>4;z<=(at.z()+1)>>4;z++){
            var p=new ChunkPos(x,z);if(!world.available(p))return false;accessible.add(p);
        }
        return completeSelectorCut(accessible,"cat");
    }
    /** The conductor read may observe an attached frame. Unlike the
     * ordinary analog index's no-signal fallback, this requires proof
     * that no such source (including opaque frames) is held near the chest. */
    boolean stockChestLootFrameClear(BlockPos at){
        check();
        var accessible=new LinkedHashSet<ChunkPos>();
        // Native hanging.load_onto retains a saved anchor strictly less
        // than 16 blocks from its floored body. Include that entire
        // horizontal physical source range, not merely the obstruction cut.
        for(int x=(at.x()-15)>>4;x<=(at.x()+15)>>4;x++)for(int z=(at.z()-15)>>4;z<=(at.z()+15)>>4;z++){
            var p=new ChunkPos(x,z);if(!world.available(p))return false;accessible.add(p);
        }
        return completeSelectorCut(accessible,null,Set.of("item_frame","glow_item_frame"));
    }
    private boolean completeSelectorCut(Set<ChunkPos> accessible,String family){
        return completeSelectorCut(accessible,family,null);
    }
    private boolean completeSelectorCut(Set<ChunkPos> accessible,String family,Set<String> families){
        if(selectorRiderUncertainty&&!accessible.isEmpty())return false;
        for(var pos:accessible){
            var column=columns.get(pos);
            if(column==null){if(!selectorKnownEmpty(pos))return false;continue;}
            // An opaque matching type or nested/unknown entity root could
            // conceal a native accessible entity of the exact queried type.
            for(var row:column.untouched){
                var f=row.children();
                if(!(f.get("id") instanceof StringTag name)||selectorNestedRoot(f))return false;
                String actual=name.value();
                if(actual.startsWith("minecraft:"))actual=actual.substring("minecraft:".length());
                else if(actual.startsWith(":"))actual=actual.substring(1);
                if(family!=null?family.equals(actual):families.contains(actual))return false;
                try{StatisticRegistry.VANILLA_26_4_1.entityTypeId(name.value());}
                catch(IllegalArgumentException unknown){return false;}
            }
        }
        return true;
    }
    List<View> visibleViews(Vec3 viewer,double range,java.util.function.Predicate<ChunkPos> sent) {
        check();
        var found=new ArrayList<View>();
        double x=viewer.x(),z=viewer.z(),limit=range*range;
        for(var item:inRectangle(x-range,z-range,x+range,z+range,false)){
            if(item.data.removed())continue;
            var p=item.position;
            double dx=p.x()-x,dz=p.z()-z;
            if(dx*dx+dz*dz>limit||!sent.test(item.column()))continue;
            found.add(view(item));
        }
        return found;
    }
    /** Owner-thread facts for an active entity, including nonliving item entities. */
    public record EntityState(int entity,UUID uuid,String type,Vec3 position,Vec3 velocity,
                              float yaw,float pitch,float health,int flags) {}
    public Optional<EntityState> entityState(int entity) {
        check();
        var mob=mobs.pluginState(entity);
        if(mob!=null)return Optional.of(mob);
        for(var item:items.values())if(item.entity==entity&&!item.data.removed())
            return Optional.of(new EntityState(entity,item.uuid,"minecraft:item",item.position,item.velocity,
                    item.rotation.yaw(),item.rotation.pitch(),0,item.ground?1:0));
        var resident=orbs.pluginState(entity);
        if(resident==null)resident=fireworks.pluginState(entity);
        if(resident==null)resident=snowballs.pluginState(entity);
        if(resident==null)resident=mobs.pluginFireballState(entity);
        return Optional.ofNullable(resident);
    }
    /** Native box_ids returns its non-player IDs in ascending order across resident families. */
    public List<EntityState> pluginEntities(java.util.function.Predicate<Vec3> inside){
        check();
        var out=new ArrayList<EntityState>();
        mobs.pluginStates(inside,out);
        for(var v:items.values())if(!v.data.removed()&&inside.test(v.position))
            out.add(new EntityState(v.entity,v.uuid,"minecraft:item",v.position,v.velocity,v.rotation.yaw(),v.rotation.pitch(),0,v.ground?1:0));
        orbs.pluginStates(inside,out);fireworks.pluginStates(inside,out);
        snowballs.pluginStates(inside,out);mobs.pluginFireballStates(inside,out);
        out.sort(java.util.Comparator.comparingInt(EntityState::entity));
        return out;
    }

    /** Read through the current entity owner; never publish a saved row from a previous callback. */
    public CompoundTag pluginEntityNbt(int entity,UUID expected){
        check();
        var item=items.get(expected);
        CompoundTag saved=item!=null&&item.entity==entity&&!item.data.removed()?item.save():mobs.pluginSave(entity,expected);
        if(saved==null)try {
            saved=orbs.pluginSave(entity,expected);
            if(saved==null)saved=fireworks.pluginSave(entity,expected);
            if(saved==null)saved=snowballs.pluginSave(entity,expected);
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        if(saved==null)return null;
        var fields=new LinkedHashMap<>(saved.children());
        fields.remove("id");
        return new CompoundTag(fields);
    }

    List<LiveExperienceOrbs.View> orbViews(){check();return orbs.views();}
    List<LiveFireworks.View> fireworkViews(){check();return fireworks.views();}
    List<LiveFireworks.Event> fireworkEvents(){check();return fireworks.events();}
    List<LiveSnowballs.View> snowballViews(){check();return snowballs.views();}
    List<LiveBlazeFireballs.View> blazeFireballViews(){check();return mobs.fireballViews();}
    List<LiveBlazeFireballs.Shot> blazeFireballShots(){check();return mobs.fireballShots();}
    boolean projectileGoneContact(UUID source,UUID owner,Vec3 point,long time,boolean entityOnly){
        check();return snowballs.physicalGoneContact(source,owner,point,time,entityOnly)||mobs.physicalFireballGoneContact(source,owner,point,time,entityOnly);
    }
    List<LiveBlazeFireballs.ResponsibleSource> responsibleSmallFireballSources(long gameTime,Set<UUID> online){
        check();return mobs.responsibleFireballSources(gameTime,online);
    }
    void sunlight(java.util.function.ToDoubleFunction<calcite.game.BlockPos> source){check();mobs.sunlight(source);}
    void sunBurning(java.util.function.BooleanSupplier source){check();mobs.sunBurning(source);}
    void residentRain(java.util.function.Predicate<calcite.game.BlockPos> source){check();mobs.rain(source);}
    void nativeSlimeRainFacts(java.util.function.BooleanSupplier raining,StockSpawnSettings climate,int sea){
        check();world.nativeSlimeRainFacts(raining,climate,sea);
    }
    void sheepColors(StockSheepColors colors,java.util.function.BooleanSupplier random){check();mobs.sheepColors(colors,random);}
    void sunWearRandom(java.util.function.DoubleSupplier random){check();mobs.sunWearRandom(random);}
    int residentIdleTicks(UUID uuid){check();return mobs.idleTicks(uuid);}
    int residentDamageCooldown(UUID uuid){check();return mobs.damageCooldown(uuid);}
    Optional<WorldgenRandom.Legacy.State> savedResidentAmbientRandomState(UUID uuid){check();return mobs.savedAmbientRandomState(uuid);}
    void retireSavedResidentAmbient(LiveResidentMobs.Target target){check();mobs.retireSavedAmbient(target);}
    UUID residentKinTarget(UUID uuid,boolean partner){check();return mobs.kinTarget(uuid,partner);}
    LiveResidentMobs.ParentGoalView residentParentGoal(UUID uuid){check();return mobs.parentGoal(uuid);}
    UUID residentTemptTarget(UUID uuid){check();return mobs.temptingPlayer(uuid);}
    ResidentTemptGoal.View nativeFarmTemptView(UUID uuid){check();return mobs.nativeFarmTemptView(uuid);}
    /** Shared native found-section receipt. The current admitted one-column
     * body owner uses its signed packed Y section then actual entry order. */
    private record PushTurn(int section,long order,Item item,int mob,int orb,int rocket,int snowball,int fireball){}
    private List<PushTurn> nativePushTurns(BlockPos source,Aabb area){
        var turns=new ArrayList<PushTurn>();
        var column=new ChunkPos(source.x()>>4,source.z()>>4);
        if(!world.residentSearchAccessible(column)||!simpleVerticalResidents(column))return List.of();
        for(var item:inRectangle(area.minX()-.125,area.minZ()-.125,area.maxX()+.125,area.maxZ()+.125,true)){
            if(item.data.removed()||!box(item.position).intersects(area))continue;
            if(!item.nativeLidCandidate||item.portalCooldown!=0||!column.equals(item.column()))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(item.position.y()),item.pushAdmission,item,-1,-1,-1,-1,-1));
        }
        var residents=mobs.nativePushCandidates(area);
        if(residents.size()>1)return List.of(); // unresolved living peer effects remain outside the receipt
        var experience=orbs.nativePushCandidates(area);
        var rockets=fireworks.nativePushCandidates(area);
        var thrown=snowballs.nativePushCandidates(area);
        var accelerating=mobs.nativeFireballPushCandidates(area);
        int families=(turns.isEmpty()?0:1)+(residents.isEmpty()?0:1)+(experience.isEmpty()?0:1)+(rockets.isEmpty()?0:1)+(thrown.isEmpty()?0:1)+(accelerating.isEmpty()?0:1);
        if((!thrown.isEmpty()||!accelerating.isEmpty())&&!world.headlessFrameAudienceFree())return List.of();
        if(families>1&&(!world.headlessFrameAudienceFree()
                ||snowballs.count()!=thrown.size()
                ||arrows.count()!=0||mobs.fireballCount()!=accelerating.size()))return List.of();
        for(var orb:experience){
            if(!orb.eligible()||!column.equals(columnOf(orb.feet())))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(orb.feet().y()),orb.order(),null,-1,orb.entity(),-1,-1,-1));
        }
        for(var mob:residents){
            if(!column.equals(columnOf(mob.feet()))||!mobs.nativePushEligible(this,source,mob.entity()))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(mob.feet().y()),mob.order(),null,mob.entity(),-1,-1,-1,-1));
        }
        for(var rocket:rockets){
            if(!rocket.eligible()||!column.equals(columnOf(rocket.feet())))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(rocket.feet().y()),rocket.order(),null,-1,-1,rocket.entity(),-1,-1));
        }
        for(var snowball:thrown){
            if(!snowball.eligible()||!column.equals(columnOf(snowball.feet())))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(snowball.feet().y()),snowball.order(),null,-1,-1,-1,snowball.entity(),-1));
        }
        for(var fireball:accelerating){
            if(!fireball.eligible()||!column.equals(columnOf(fireball.feet())))return List.of();
            turns.add(new PushTurn(ResidentTurns.section(fireball.feet().y()),fireball.order(),null,-1,-1,-1,-1,fireball.entity()));
        }
        turns.sort(java.util.Comparator.comparingInt(PushTurn::section).thenComparingLong(PushTurn::order));
        return turns;
    }
    /** Native lid push records each body movement but no fall effects yet. */
    void pushNativeLid(BlockPos source,Aabb sweep,Vec3 wanted){
        check();
        for(var turn:nativePushTurns(source,sweep)){
            var item=turn.item();
            if(turn.fireball()>=0){if(mobs.pushNativeFireballLid(this,source,turn.fireball(),wanted))pendingTransfers=true;continue;}
            if(turn.snowball()>=0){if(snowballs.pushNativeLid(this,source,turn.snowball(),wanted))pendingTransfers=true;continue;}
            if(turn.rocket()>=0){if(fireworks.pushNativeLid(this,source,turn.rocket(),wanted))pendingTransfers=true;continue;}
            if(turn.orb()>=0){if(orbs.pushNativeLid(this,source,turn.orb(),wanted))pendingTransfers=true;continue;}
            if(item==null){if(mobs.pushNativeLid(this,source,turn.mob(),wanted))pendingTransfers=true;continue;}
            if(!simpleCarryResidents(box(item.position),wanted))continue;
            var old=item.position;var from=item.column();
            var moved=world.moveItemByLid(source,old,item.velocity,wanted);
            if(moved==null||!from.equals(columnOf(moved.position())))continue;
            item.retireSavedEscape();
            relocatePushItem(item,moved.position());item.velocity=moved.velocity();item.ground=moved.onGround();
            item.pendingLidDy+=moved.position().y()-old.y();item.pendingLidMove=true;
            dirty.add(from);pendingTransfers=true;
        }
    }
    /** Native horizontal honey moveStuckEntities after the ordinary
     * collision phase, which must be empty in this isolated item lane.
     * No generic piston source/admission restrictions are changed. */
    private void pushNativeHoneyPiston(BlockPos source,ResidentPistonShape piston,long now){
        if(!(world instanceof LiveItemPhysics physics)||!world.headlessFrameAudienceFree()||!projectilePlayers.empty()||items.size()!=1
                ||!mobs.views().isEmpty()||!mobs.fireballViews().isEmpty()||!orbs.views().isEmpty()
                ||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||arrows.count()!=0)return;
        var column=new ChunkPos(source.x()>>4,source.z()>>4);
        if(!world.residentSearchAccessible(column)||!simpleVerticalResidents(column))return;
        var item=items.values().iterator().next();
        if(!item.nativeLidCandidate||item.data.removed()||!column.equals(item.column())
                ||item.portalCooldown!=0||item.pendingLidMove||item.fire!=0||item.data.health()!=5||item.unhurt!=0
                ||item.noGravity||!item.velocity.equals(SavedBodyMotion.REST)||!item.data.stack().equals(item.original.children().get("Item"))
                ||item.nativeWaterCandidate||item.nativeLavaCandidate||item.nativeWebCandidate||item.nativeHoneyCandidate
                ||item.nativeCactusCandidate||item.nativeFireCandidate||item.webStuck||item.fallDistance!=0)return;
        var surface=physics.ordinaryHoneyPistonSurface(source,piston);if(surface==null)return;
        var old=item.position;var body=box(old);
        if(!StockHoneyPistonCarry.carries(surface,body,old,item.ground))return;
        var limit=StockHoneyPistonCarry.limit(surface,item.pistonDeltas,item.pistonTime,now);
        var asked=limit.applied();
        if(!simpleCarryResidents(body,asked)||!isolatedBodyEventObservers(old,asked))return;
        var moved=physics.moveItemByHoneyPiston(source,piston,old,item.velocity,asked);
        if(moved==null||!column.equals(columnOf(moved.position())))return;
        item.pistonTime=now;item.pistonDeltas=limit.accumulated();
        item.retireSavedEscape();
        if(!asked.equals(SavedBodyMotion.REST)){
            relocatePushItem(item,moved.position());item.velocity=moved.velocity();item.ground=moved.onGround();
        }
        // Native immediate item pistonEffects consumes only the shove.
        // The exact dry source has no landing, hazard, sound or other post.
        settleItemFall(item,old,asked,item.position,item.ground,false);
        world.finishNativeItemGround(item.uuid,item.data.stack());
        // No native ambient/chunk-cache inference from a new push lane.
        item.nativeReadCandidate=false;item.lastDryFall=null;
        dirty.add(column);pendingTransfers=true;
    }

    /** Native moving block tick, ordinary dry non-source stone/dirt piston pieces.
     * Each physical item's immediate push effects are separate from its own move list. */
    void pushNativePiston(BlockPos source,ResidentPistonShape piston,long now){
        check();
        if(piston.moved()==StockHoneyPistonCarry.HONEY){pushNativeHoneyPiston(source,piston,now);return;}
        var boxes=world.ordinaryPistonPushBoxes(source,piston);if(boxes.isEmpty())return;
        int direction=piston.extending()?piston.facing():piston.facing()^1;
        int axis=direction<2?1:direction<4?2:0;
        int sign=(direction&1)==0?-1:1;
        Aabb area=null;var faces=new ArrayList<Aabb>(boxes.size());
        for(var b:boxes){
            double edge=sign>0?b.hi(axis):b.lo(axis);
            var face=switch(axis){
                case 0 -> new Aabb(edge,b.minY(),b.minZ(),edge+sign*.5,b.maxY(),b.maxZ());
                case 1 -> new Aabb(b.minX(),edge,b.minZ(),b.maxX(),edge+sign*.5,b.maxZ());
                default -> new Aabb(b.minX(),b.minY(),edge,b.maxX(),b.maxY(),edge+sign*.5);
            };
            faces.add(face);area=area==null?face.union(b):area.union(face).union(b);
        }
        for(var turn:nativePushTurns(source,area)){
            var item=turn.item();
            if(turn.fireball()>=0){if(mobs.pushNativeFireballPiston(this,source,piston,faces,turn.fireball(),axis,sign,now))pendingTransfers=true;continue;}
            if(turn.snowball()>=0){if(snowballs.pushNativePiston(this,source,piston,faces,turn.snowball(),axis,sign,now))pendingTransfers=true;continue;}
            if(turn.rocket()>=0){if(fireworks.pushNativePiston(this,source,piston,faces,turn.rocket(),axis,sign,now))pendingTransfers=true;continue;}
            if(turn.orb()>=0){if(orbs.pushNativePiston(this,source,piston,faces,turn.orb(),axis,sign,now))pendingTransfers=true;continue;}
            if(item==null){
                if(mobs.pushNativePiston(this,source,piston,faces,turn.mob(),axis,sign,now))pendingTransfers=true;
                continue;
            }
            if(item.pendingLidMove)continue;
            var body=box(item.position);double delta=0;
            for(var face:faces)if(face.intersects(body))
                delta=Math.max(delta,sign>0?face.hi(axis)-body.lo(axis):body.hi(axis)-face.lo(axis));
            if(delta<=0)continue;
            double amount=sign*(Math.min(delta,.5)+.01);
            var prior=item.pistonTime==now?item.pistonDeltas:new Vec3(0,0,0);
            double had=axis==0?prior.x():axis==1?prior.y():prior.z();
            double most=Math.clamp(had+amount,-.51,.51),limited=most-had;
            var next=axis==0?new Vec3(most,prior.y(),prior.z()):axis==1?new Vec3(prior.x(),most,prior.z()):new Vec3(prior.x(),prior.y(),most);
            var asked=axis==0?new Vec3(limited,0,0):axis==1?new Vec3(0,limited,0):new Vec3(0,0,limited);
            boolean noMove=Math.abs(limited)<=(double)1e-5F;
            if(!simpleCarryResidents(body,asked)||!new ChunkPos(source.x()>>4,source.z()>>4).equals(item.column()))continue;
            var old=item.position;
            var moved=world.moveItemByPiston(source,piston,old,item.velocity,asked);
            if(moved==null||!item.column().equals(columnOf(moved.position())))continue;
            item.pistonTime=now;item.pistonDeltas=next;
            item.retireSavedEscape();
            if(!noMove){relocatePushItem(item,moved.position());item.velocity=moved.velocity();item.ground=moved.onGround();}
            // Native piston_effects runs even if the limit leaves nowhere to go;
            // no push displacement survives into the item's next own fall check.
            settleItemFall(item,old,noMove?new Vec3(0,0,0):asked,item.position,item.ground,false);
            world.finishNativeItemGround(item.uuid,item.data.stack());
            dirty.add(item.column());pendingTransfers=true;
        }
    }
    void pushResidentMobsUp(calcite.game.BlockPos pos){check();mobs.pushUp(pos);pendingTransfers=true;}
    /** Lift loose items intersecting the top slab when farmland becomes dirt. */
    public void pushUp(calcite.game.BlockPos pos) {
        check();Objects.requireNonNull(pos);
        double top=pos.y()+1;
        var slab=new Aabb(pos.x(),top-1.0/16,pos.z(),pos.x()+1,top,pos.z()+1);
        for(var item:items.values()) {
            if(item.data.removed()||!box(item.position).intersects(slab))continue;
            double rise=Math.min(1.0/16,top-item.position.y());
            if(rise<=0)continue;
            var p=item.position;
            item.retireSavedEscape();
            relocatePushItem(item,new Vec3(p.x(),p.y()+rise,p.z()));
            dirty.add(item.column());pendingTransfers=true;
        }
    }
    List<LiveResidentMobs.View> mobViews(){check();return mobs.views();}
    boolean residentBodyLent(int entity){check();return mobs.bodyLent(entity);}
    int plateResidentCount(Aabb box,java.util.function.Predicate<ChunkPos> listed){
        check();return mobs.plateCount(box,listed);
    }
    void plateResidentBodies(java.util.function.Predicate<ChunkPos> active,java.util.function.Consumer<Aabb> visit){
        check();mobs.forEachPlateBody(active,visit);
    }
    List<LiveResidentMobs.View> mobViews(Vec3 viewer,int radius,java.util.function.Predicate<ChunkPos> sent){
        check();return mobs.visibleViews(viewer,radius,sent);
    }
    boolean bedBlocked(calcite.game.BlockPos head,AuthoritativeMovement.Mode mode){
        check();return mode!=AuthoritativeMovement.Mode.CREATIVE&&mobs.monsterNearBed(head);
    }
    List<LiveResidentMobs.Death> mobDeaths(){check();return mobs.deaths();}
    Optional<LiveResidentMobs.Target> mobTarget(int entity){check();return mobs.target(entity);}
    List<LiveResidentMobs.Target> mobTargetsIn(calcite.game.Aabb area){check();return mobs.targetsIn(area);}
    void igniteMob(UUID target,int ticks){check();mobs.igniteTarget(target,ticks);}
    boolean nameResident(LiveResidentMobs.Target target,StringTag name){return nameResident(target,(Tag)name);}
    boolean nameResident(LiveResidentMobs.Target target,Tag name){
        check();
        if(!mobs.name(target,name))return false;
        pendingTransfers=true;return true;
    }
    AnimalGrowth.Feeding feedMob(LiveResidentMobs.Target target,Stack stack,UUID player){
        check();if(stack==null)return AnimalGrowth.Feeding.PASS;
        var fed=mobs.feed(target,stack.item(),player);
        if(fed!=AnimalGrowth.Feeding.PASS)pendingTransfers=true;
        return fed;
    }
    record ResidentSound(Vec3 position,byte[] packet) {
        boolean audible(Vec3 at){
            double dx=at.x()-position.x(),dy=at.y()-position.y(),dz=at.z()-position.z();
            return dx*dx+dy*dy+dz*dz<16*16;
        }
    }
    ResidentSound dyeSheep(LiveResidentMobs.Target target,Stack stack)throws IOException{
        check();
        String name=StockItemData.name(stack.item());
        if(!target.type().equals("minecraft:sheep")||!name.startsWith("minecraft:")||!name.endsWith("_dye"))return null;
        var items=ScalarItemStacks.builtin();
        if(!(items.effective(stack,Component.DYE) instanceof ScalarItemStacks.DyeColor dye))return null;
        if(!mobs.dye(target,dye.ordinal()))return null;
        pendingTransfers=true;
        return residentSound(target,"minecraft:item.dye.use");
    }
    ResidentSound useGoldenDandelion(LiveResidentMobs.Target target)throws IOException{
        check();
        var lock=mobs.useGoldenDandelion(target);
        if(lock==AnimalGrowth.Lock.PASS)return null;
        pendingTransfers=true;
        var p=target.position();var at=new Vec3(Math.floor(p.x())+.5,Math.floor(p.y())+.5,Math.floor(p.z())+.5);
        return residentSoundAt(at,"minecraft:"+lock.sound());
    }
    ResidentSound milkSound(Vec3 player)throws IOException{
        check();return residentSoundAt(player,"minecraft:entity.cow.milk");
    }
    private java.util.function.LongSupplier residentInteractionSoundSeeds=this::nextResidentSoundSeed;
    // Called by the stock level owner for its shared interaction sound sequence.
    void bindMooshroomSoundSeeds(java.util.function.LongSupplier seeds){
        check();if(!columns.isEmpty())throw new IllegalStateException("mooshroom sound owner already activated");
        residentInteractionSoundSeeds=Objects.requireNonNull(seeds);
    }
    record MushroomStew(Stack stack,Tag effects,LiveResidentMobs.MooshroomBody body) {}
    MushroomStew mushroomStew(LiveResidentMobs.Target target)throws IOException{
        check();
        var body=mobs.mooshroomBody(target);if(body==null)return null;
        var effects=mobs.mooshroomStewEffects(target);
        if(effects==null){
            if(!mobs.ordinaryMushroomStew(target))return null;
            return new MushroomStew(new Stack(StockItemData.id("minecraft:mushroom_stew"),1,List.of()),null,body);
        }
        if(!(effects instanceof ListTag list)||list.elements().size()!=1
                ||!(list.elements().getFirst() instanceof CompoundTag entry)
                ||!(entry.children().get("id") instanceof StringTag id)
                ||!id.value().startsWith("minecraft:"))return null;
        try{
            var kind=calcite.game.MobEffects.Kind.valueOf(id.value().substring(10).toUpperCase(java.util.Locale.ROOT));
            int duration=EntityNumbers.intOr(entry.children().get("duration"),160);
            var stew=new ScalarItemStacks.StewEffects(List.of(new ScalarItemStacks.StewEffect(kind,duration)));
            if(!stew.pinnedRecipe())return null;
            var stack=new Stack(StockItemData.id("minecraft:suspicious_stew"),1,
                    List.of(new ScalarItemStacks.Change(Component.SUSPICIOUS_STEW_EFFECTS,stew)));
            return new MushroomStew(stack,effects,body);
        }catch(IllegalArgumentException invalid){return null;}
    }
    ResidentInteractionFeedback finishMushroomStew(LiveResidentMobs.Target target,MushroomStew result)throws IOException{
        check();
        if(!Objects.equals(mobs.mooshroomBody(target),result.body()))throw new IllegalStateException("mooshroom body changed");
        if(result.effects()!=null){
            if(!mobs.clearMooshroomStewEffects(target,result.effects()))throw new IllegalStateException("mooshroom stew changed");
            pendingTransfers=true;
        }else if(!mobs.ordinaryMushroomStew(target))throw new IllegalStateException("mooshroom stew changed");
        // Sound seed only when the reserved exchange has actually committed.
        return ResidentInteractionFeedback.stew(result.body(),result.effects()!=null,residentInteractionSoundSeeds);
    }
    record FlowerInteraction(LiveResidentMobs.FlowerFeed result,LiveResidentMobs.MooshroomBody body) {}
    FlowerInteraction feedMooshroomFlower(LiveResidentMobs.Target target,Stack stack)throws IOException{
        check();
        var body=mobs.mooshroomBody(target);
        if(body==null)return new FlowerInteraction(LiveResidentMobs.FlowerFeed.PASS,null);
        var result=mobs.feedMooshroomFlower(target,stack.item());
        if(result==LiveResidentMobs.FlowerFeed.PASS)return new FlowerInteraction(result,null);
        boolean fed=result==LiveResidentMobs.FlowerFeed.FED;
        if(fed)pendingTransfers=true;
        return new FlowerInteraction(result,body);
    }
    ResidentInteractionFeedback finishMooshroomFlower(FlowerInteraction result)throws IOException{
        check();
        if(result.result()==LiveResidentMobs.FlowerFeed.PASS)return null;
        return ResidentInteractionFeedback.flower(result.body(),result.result()==LiveResidentMobs.FlowerFeed.FED,residentInteractionSoundSeeds);
    }
    ResidentSound eggSound(Vec3 at,float pitch)throws IOException{
        check();return residentSoundAt(at,"minecraft:entity.chicken.egg",PlaySoundPackets.Source.NEUTRAL,pitch);
    }
    private ResidentSound residentSoundAt(Vec3 at,String sound)throws IOException{
        // Milk and age-lock item sounds advance the common native level
        // sound stream (play_sound_except / play_sound_from_source).
        return residentSoundAt(at,sound,PlaySoundPackets.Source.PLAYERS,1,residentInteractionSoundSeeds);
    }
    private ResidentSound residentSoundAt(Vec3 at,String sound,PlaySoundPackets.Source source,float pitch)throws IOException{
        // The legacy egg fallback has no proven common body/level sequence.
        return residentSoundAt(at,sound,source,pitch,this::nextResidentSoundSeed);
    }
    private ResidentSound residentSoundAt(Vec3 at,String sound,PlaySoundPackets.Source source,float pitch,
                                          java.util.function.LongSupplier seeds)throws IOException{
        var holder=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockBreakSoundId(sound));
        var packet=new PlaySoundPackets.At(holder,source,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,pitch,seeds.getAsLong()).encode();
        return new ResidentSound(at,packet);
    }
    /** Owner-only receipt of one actual completed ordinary conversion, in
     * native publication order. No detached caller can construct a receipt. */
    static final class MooshroomPublication {
        private final LiveItemEntities source;
        private final LiveResidentMobs.Target removed;
        private final List<View> drops;
        private final LiveResidentMobs.View cow;
        private MooshroomPublication(LiveItemEntities source,LiveResidentMobs.Target removed,List<View> drops,LiveResidentMobs.View cow){
            this.source=source;this.removed=removed;this.drops=List.copyOf(drops);this.cow=cow;
        }
        LiveResidentMobs.Target removed(){return removed;}
        List<View> drops(){return drops;}
        LiveResidentMobs.View cow(){return cow;}
    }
    boolean currentMooshroomPublication(MooshroomPublication cut){
        check();
        if(cut==null||cut.source!=this||mobs.entityId(cut.removed.uuid())>=0||!mobs.currentConvertedCow(cut.cow))return false;
        for(var drop:cut.drops){var item=items.get(drop.uuid());if(item==null||!drop.equals(view(item)))return false;}
        return true;
    }
    ResidentInteractionFeedback shearMooshroom(LiveResidentMobs.Target target,StockBlockLoot loot)throws IOException{
        check();
        if(loot==null||!loot.stockMooshroomShearingReady()||!nativeSavedRootSource()||preparedResidents!=null)return null;
        var cut=mobs.mooshroomConversion(target);if(cut==null)return null;
        var col=columnOf(target.position());var held=columns.get(col);
        if(held==null||!world.available(col)||!world.residentSearchAccessible(col)||!completeSelectorCut(Set.of(col),null,Set.of("mooshroom","cow","item")))return null;
        var at=target.position();var top=new Vec3(at.x(),at.y()+(double)cut.height(),at.z());
        if(!col.equals(columnOf(top))||world.simpleDryAir(top,.25F,.25F,SavedBodyMotion.REST)==null)return null;
        var stack=StockMooshroomShear.mushroom(cut.variant());var saved=StockItemData.toSavedPlay(stack);
        if(saved==null)return null;
        int cowId=nextConstructorId();long cowSeed=savedRootSeed(cowId);
        var cow=mobs.summonConstructor("minecraft:cow",cowId,cowSeed);
        if(!slimeBirthIdentity(cow.uuid(),col))throw new IOException("duplicate converted cow UUID");
        var distinct=new HashSet<UUID>();distinct.add(cow.uuid());
        var drops=new ArrayList<Item>(StockMooshroomShear.DROPS);
        for(int i=0;i<StockMooshroomShear.DROPS;i++){
            int id=nextConstructorId();var birth=ItemBodyRandom.made(savedRootSeed(id),true);
            if(!distinct.add(birth.uuid())||!slimeBirthIdentity(birth.uuid(),col))throw new IOException("duplicate mooshroom drop UUID");
            var initial=new LinkedHashMap<String,Tag>();initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
            initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
            var item=new Item(id,birth.uuid(),new CompoundTag(initial),new DroppedItem(saved,5,0,0,null,null),top,birth.motion(),
                    new ResidentRotation(birth.yaw(),0),false,false,birth.random());
            item.savedEscapeSeed=itemBodySeeds==null;drops.add(item);
        }
        if(!stack.equals(loot.stockMooshroomShearing(cut.variant())))throw new IOException("stock mooshroom table changed");
        var sound=residentSound(target,"minecraft:entity.mooshroom.shear",residentInteractionSoundSeeds);
        var feedback=ResidentInteractionFeedback.mooshroomShear(sound,at,cut.height());
        var staged=new BlockDrops(col,drops);
        var converted=mobs.convertMooshroom(cut,cow,staged::commit);
        if(converted==null)throw new IOException("mooshroom conversion owner changed");
        pendingTransfers=true;
        return feedback.withMooshroom(new MooshroomPublication(this,target,drops.stream().map(this::view).toList(),converted));
    }
    ResidentSound shearSheep(LiveResidentMobs.Target target)throws IOException{
        return shearSheep(target,null);
    }
    ResidentSound shearSheep(LiveResidentMobs.Target target,StockBlockLoot loot)throws IOException{
        check();
        var random=mobs.shearingRandom(target).orElse(null);
        if(random==null)return null;
        var at=target.position();var woolAt=new Vec3(at.x(),at.y()+1,at.z());
        var column=columnOf(woolAt);
        if(!world.available(column))return null;
        activate(column);
        String color=ScalarItemStacks.DyeColor.values()[target.color()].saved();
        int wool=StockItemData.id("minecraft:"+color+"_wool");
        var saved=StockItemData.toSavedPlay(new Stack(wool,1,List.of()));
        if(saved==null)return null;
        // Ordinary server player shearing calls the root shearing/sheep
        // context; the nested color table draws from that same named
        // random sequence. No independently seeded child/level RNG here.
        int count;
        if(loot!=null){
            var rolled=loot.sheepShearingCount();
            if(rolled.isEmpty())return null;
            count=rolled.getAsInt();
        }else count=1+java.util.concurrent.ThreadLocalRandom.current().nextInt(3); // legacy detached adapter

        var staged=new ArrayList<Item>(count);var reserved=new HashSet<UUID>();
        for(int i=0;i<count;i++){
            float vx=(random.nextFloat()-random.nextFloat())*.1f;
            float vy=random.nextFloat()*.05f;
            float vz=(random.nextFloat()-random.nextFloat())*.1f;
            var drop=createItem(null,null,saved,woolAt,new Vec3(0,0,0),10,true);
            if(!reserved.add(drop.uuid))throw new IOException("duplicate reserved wool item UUID");
            if(drop.bodyRandom==null){
                var itemRandom=new WorldgenRandom.Legacy(drop.uuid.getLeastSignificantBits());
                drop.velocity=new Vec3(itemRandom.nextDouble()*.2-.1,.2,itemRandom.nextDouble()*.2-.1);
            }
            drop.velocity=new Vec3(drop.velocity.x()+vx,drop.velocity.y()+vy,drop.velocity.z()+vz);
            staged.add(drop);
        }
        var sound=residentSound(target,"minecraft:entity.sheep.shear",loot==null?this::nextResidentSoundSeed:residentInteractionSoundSeeds);
        mobs.shear(target,random);
        new BlockDrops(column,staged).commit();
        return sound;
    }
    private ResidentSound residentSound(LiveResidentMobs.Target target,String sound)throws IOException{
        // Native ordinary wool dye plays from its entity, by the same
        // level sound owner as the positional interaction sounds above.
        return residentSound(target,sound,residentInteractionSoundSeeds);
    }
    private ResidentSound residentSound(LiveResidentMobs.Target target,String sound,java.util.function.LongSupplier seeds)throws IOException{
        var items=ScalarItemStacks.builtin();
        var holder=new PlaySoundPackets.Registered(items.stockBreakSoundId(sound));
        var packet=new PlaySoundPackets.FromEntity(holder,PlaySoundPackets.Source.PLAYERS,
                target.entity(),1,1,seeds.getAsLong()).encode();
        return new ResidentSound(target.position(),packet);
    }
    private long nextResidentSoundSeed(){return RegionCounters.mix(soundSeeds+=RegionCounters.GOLDEN);}
    /** Reserve ordinary drops and experience before applying a lethal resident strike. */
    Runnable prepareMobStrike(LiveResidentMobs.Target target,float damage,Vec3 source)throws IOException{
        return prepareMobStrike(target,damage,source,null);
    }
    Runnable prepareMobStrike(LiveResidentMobs.Target target,float damage,Vec3 source,UUID attacker)throws IOException{
        return prepareMobStrike(target,damage,source,attacker,null);
    }
    Runnable prepareMobStrike(LiveResidentMobs.Target target,float damage,Vec3 source,UUID attacker,Stack held)throws IOException{
        check();
        if(target.type().equals(StockSavedSlime.ID)&&(damageListener!=null||held!=null&&StockEquipmentSlots.enchanted(held)
                ||!mobs.slimeStrikeWitness(target,source,attacker,this)))return null;
        var strike=mobs.planStrike(target,damage,LiveResidentMobs.HitKind.ORDINARY);
        // Do not invent player_attack for a mace smash or an item with its own damage_type.
        if(strike!=null&&damageListener!=null&&attacker!=null&&(held==null||
                !StockItemData.name(held.item()).equals("minecraft:mace")&&
                ScalarItemStacks.builtin().effective(held,Component.DAMAGE_TYPE)==null)){
            strike=askResidentDamage(strike,attacker,-1,"minecraft:player_attack");
        }
        return prepareStrike(strike,source,attacker,attacker!=null,held==null?null:()->held);
    }
    record StockPrimaryStrike(LiveResidentMobs.Target target,boolean accepted,boolean full,float afterHealth,
                              long sequence,Vec3 velocity) {}
    /** Apply the same authorized actual resident strike on its held owner.
     * A null result means this source still uses its former (unproved) path. */
    StockPrimaryStrike stockPrimaryStrike(LiveResidentMobs.Target target,float amount,Vec3 source,UUID attacker,Stack held)throws IOException{
        return stockPrimaryStrike(target,amount,source,attacker,held,false);
    }
    StockPrimaryStrike stockPrimaryStrike(LiveResidentMobs.Target target,float amount,Vec3 source,UUID attacker,Stack held,
                                           boolean plainWorn)throws IOException{
        check();
        if(attacker==null||damageListener!=null||!StockPlayerMeleeReceipt.supports(held))return null;
        var death=plainWorn&&!StockEquipmentSlots.enchanted(held)&&stockFarmDeathPotential(target)
                ?mobs.stockFarmDeathPlan(target,amount,source,attacker):null;
        if(death!=null&&!stockFarmDeathAvailable(target,death.reward()))death=null;
        if(!mobs.stockPrimaryReady(target,source,amount,death!=null))return null;
        var before=mobs.stockStrikeBody(target);
        if(death!=null){
            mobs.checkFarmDeathPlan(death);mobs.resetStockStrikeIdle(target);
            float health=mobs.damage(death.strike(),source);mobs.hurtBy(target.uuid(),attacker,true);
            if(health!=0)throw new IllegalStateException("lost stock farm terminal hit");
            mobs.finishStockFarmDeath(death);stockFarmDeathReward(death);
            var after=mobs.stockStrikeBody(target);
            return new StockPrimaryStrike(target,true,true,after.health(),after.sequence(),after.velocity());
        }
        var hit=prepareMobStrike(target,amount,source,attacker,held);
        mobs.resetStockStrikeIdle(target);
        if(hit==null)return new StockPrimaryStrike(target,false,false,before.health(),before.sequence(),before.velocity());
        hit.run();
        var after=mobs.stockStrikeBody(target);
        return new StockPrimaryStrike(target,true,before.sequence()!=after.sequence(),after.health(),after.sequence(),after.velocity());
    }
    void stockResidentSweepPush(LiveResidentMobs.Target target,float yaw){
        check();if(damageListener==null)mobs.stockSweepPush(target,yaw);
    }
    /** Resolve an ordinary resident strike on the same owning level, without player kill credit. */
    void residentMobMelee(int entity,Vec3 source,float damage,UUID attacker,int attackerEntity)throws IOException{
        check();
        var target=mobs.target(entity).orElse(null);
        if(target==null||mobs.entityId(attacker)!=attackerEntity)return;
        var strike=mobs.planStrike(target,damage,LiveResidentMobs.HitKind.ORDINARY);
        if(strike!=null&&damageListener!=null)strike=askResidentDamage(strike,attacker,attackerEntity,"minecraft:mob_attack");
        var effect=prepareStrike(strike,source,attacker,false,null);
        if(effect!=null)effect.run();
    }
    UUID mobGoalTarget(UUID victim){check();return mobs.goalTarget(victim);}
    StockZombieMeleeGoal.View airborneMeleeView(UUID victim){check();return mobs.airborneMeleeView(victim);}
    boolean nativeGroundMotion(UUID victim){check();return mobs.nativeGroundMotion(victim);}
    StockSheepEat.State nativeSheepEat(UUID victim){check();return mobs.nativeSheepEat(victim);}
    StockSheepTravel nativeSheepTravel(UUID victim){check();return mobs.nativeSheepTravel(victim);}

    StockGroundFollow.View nativeGroundFollow(UUID victim){check();return mobs.nativeGroundFollow(victim);}
    StockGroundZombieChase.View nativeGroundZombie(UUID victim){check();return mobs.nativeGroundZombie(victim);}
    StockChickenTravel nativeChickenTravel(UUID victim){check();return mobs.nativeChickenTravel(victim);}
    StockPigStroll.State nativePigStroll(UUID victim){check();return mobs.nativePigStroll(victim);}
    StockPigStroll.State nativeFarmStroll(UUID victim){check();return mobs.nativeFarmStroll(victim);}
    StockFollowParent nativeFollowParent(UUID victim){check();return mobs.nativeFollowParent(victim);}
    StockAirBreed nativeAirBreed(UUID victim){check();return mobs.nativeAirBreed(victim);}
    StockGroundBreed nativeGroundBreed(UUID victim){check();return mobs.nativeGroundBreed(victim);}



    List<calcite.game.BlockPos> nativeGroundEntityPath(UUID victim){check();return mobs.nativeGroundEntityPath(victim);}
    LiveBlazeBehavior.View blazeAirView(UUID victim){check();return mobs.blazeAirView(victim);}
    StockBlazeGround.State nativeBlazeGround(UUID victim){check();return mobs.nativeBlazeGround(victim);}
    void mobVoid(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,4,LiveResidentMobs.HitKind.VOID),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    void mobBurned(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,1,LiveResidentMobs.HitKind.ON_FIRE),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    void mobDrowned(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,1,LiveResidentMobs.HitKind.DROWN),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    void mobFrozen(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,1,LiveResidentMobs.HitKind.FREEZE),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    boolean ordinaryHotFloorReady(){check();return damageListener==null;}
    void mobHotFloor(LiveResidentMobs.Target target)throws IOException{
        if(!ordinaryHotFloorReady())return;
        var effect=prepareStrike(mobs.planStrike(target,1,LiveResidentMobs.HitKind.HOT_FLOOR),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    void mobCactusHurt(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,1,LiveResidentMobs.HitKind.CACTUS),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    void mobAirDrowned(LiveResidentMobs.Target target)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,2,LiveResidentMobs.HitKind.DROWN),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    ResidentCombatAttributes.Absorption mobAbsorption(int entity){return mobs.absorption(entity);}
    void mobEffectPulse(int entity,Kind effect,int amp)throws IOException{
        var target=mobs.target(entity).orElse(null);
        if(target==null)return;
        if(effect==Kind.REGENERATION){mobs.healEffect(entity,1,true);return;}
        float damage=1;
        if(effect==Kind.INSTANT_DAMAGE||effect==Kind.INSTANT_HEALTH){
            boolean inverted=target.type().equals("minecraft:zombie");
            if((effect==Kind.INSTANT_DAMAGE)==inverted){
                mobs.healEffect(entity,Math.max(4<<(amp&31),0),false);return;
            }
            damage=Math.max(6<<(amp&31),0);
        }else if(effect==Kind.POISON&&target.health()<=1)return;
        var kind=effect==Kind.WITHER?LiveResidentMobs.HitKind.WITHER:LiveResidentMobs.HitKind.MAGIC;
        var hit=prepareStrike(mobs.planStrike(target,damage,kind),target.position(),null,false,null);
        if(hit!=null)hit.run();
    }
    void mobLanded(LiveResidentMobs.Target target,float damage)throws IOException{
        var effect=prepareStrike(mobs.planStrike(target,damage,LiveResidentMobs.HitKind.FALL),target.position(),null,false,null);
        if(effect!=null)effect.run();
    }
    LiveResidentMobs.Target harmlessProjectileLandWitness(ResidentProjectileRay.Hit hit,Vec3 from,Vec3 clippedEnd,int age,UUID shooter,boolean fireball){
        return ordinaryProjectileLandWitness(hit,from,clippedEnd,age,shooter,fireball,false);
    }
    LiveResidentMobs.Target damagingFireballLandWitness(ResidentProjectileRay.Hit hit,Vec3 from,Vec3 clippedEnd,int age,UUID shooter){
        return ordinaryProjectileLandWitness(hit,from,clippedEnd,age,shooter,true,true);
    }
    boolean confirmedFireballDamage(LiveResidentMobs.Target before){return world.headlessFrameAudienceFree()&&mobs.confirmedFireballDamage(before);}
    boolean ordinaryResidentDamageSource(UUID source){return world.headlessFrameAudienceFree()&&mobs.ordinaryDamageSource(source);}
    private LiveResidentMobs.Target ordinaryProjectileLandWitness(ResidentProjectileRay.Hit hit,Vec3 from,Vec3 clippedEnd,int age,UUID shooter,boolean fireball,boolean damage){
        if(hit==null||hit.player()||damageListener!=null||!world.headlessFrameAudienceFree()
                ||!items.isEmpty()||!orbs.views().isEmpty()||!fireworks.views().isEmpty()||!arrows.views().isEmpty()
                ||snowballs.count()+mobs.fireballCount()!=1||mobs.count()!=1)return null;
        var player=projectilePlayers.get(shooter);
        boolean creative=player!=null&&player.creative();
        var target=damage?mobs.damagingFireballTarget(hit,creative):mobs.harmlessProjectileTarget(hit,fireball,creative);
        if(target==null)return null;
        var col=columnOf(from);if(!col.equals(columnOf(hit.point()))||!col.equals(columnOf(target.position())))return null;
        var p=hit.point();int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
        // Every resident sidecar in the dispatch cube is known, with no
        // unprojected living listener, vehicle, or colliding opaque body.
        int vx=damage?(int)Math.floor(target.position().x()):x,vz=damage?(int)Math.floor(target.position().z()):z;
        for(int cx=(Math.min(x,vx)-16)>>4;cx<=(Math.max(x,vx)+16)>>4;cx++)for(int cz=(Math.min(z,vz)-16)>>4;cz<=(Math.max(z,vz)+16)>>4;cz++){
            var at=new ChunkPos(cx,cz);var held=columns.get(at);
            if(held==null||!held.untouched.isEmpty()||!world.residentSearchAccessible(at))return null;
        }
        var ray=new ResidentProjectileRay(from,clippedEnd,age);ray.consider(target.entity(),target.uuid(),false,target.box());
        return hit.equals(ray.hit())?target:null;
    }
    void snowballHit(int entity,Vec3 motion,UUID shooter)throws IOException{
        var target=mobs.target(entity).orElse(null);
        if(target==null)return;
        var player=projectilePlayers.get(shooter);
        var kind=player!=null&&player.creative()?LiveResidentMobs.HitKind.CREATIVE_SNOWBALL:LiveResidentMobs.HitKind.SNOWBALL;
        var strike=mobs.planStrike(target,target.type().equals("minecraft:blaze")?3:0,kind);
        var effect=projectileStrike(strike,motion,shooter,player);
        if(effect!=null)effect.run();
    }
    void smallFireballHit(int entity,Vec3 motion,UUID shooter)throws IOException{
        var target=mobs.target(entity).orElse(null);
        if(target==null)return;
        var player=projectilePlayers.get(shooter);
        var kind=player!=null&&player.creative()?LiveResidentMobs.HitKind.CREATIVE_FIREBALL:LiveResidentMobs.HitKind.FIREBALL;
        var effect=projectileStrike(mobs.planStrike(target,5,kind),motion,shooter,player);
        if(effect!=null)effect.run();
    }
    private Runnable projectileStrike(LiveResidentMobs.Strike strike,Vec3 source,UUID shooter,ResidentProjectilePlayers.Player player)throws IOException{
        int resident=player==null?mobs.entityId(shooter):-1;
        var attacker=player!=null||resident>=0?shooter:null;
        if(strike!=null&&attacker!=null&&damageListener!=null)
            strike=askResidentDamage(strike,attacker,resident,strike.kind().fireball()?"minecraft:fireball":"minecraft:thrown");
        return prepareStrike(strike,source,attacker,player!=null,player==null?null:player.mainHand());
    }
    private LiveResidentMobs.Strike askResidentDamage(LiveResidentMobs.Strike strike,UUID attacker,int resident,String kind){
        var target=strike.target();
        var edit=damageListener.apply(new ResidentDamage(target.entity(),target.uuid(),attacker,resident,kind,
                strike.offered(),strike.push()));
        return edit.cancelled()?null:mobs.editedStrike(strike,edit);
    }
    private record DeathRewards(BlockDrops drops,Runnable experience,ResidentDeathEquipment.Plan worn) {}
    private DeathRewards reserveDeathRewards(LiveResidentMobs.Strike strike,Vec3 source,boolean player,
            java.util.function.Supplier<Stack> mainHand)throws IOException {
        var target=strike.target();
        var at=target.position();var random=java.util.concurrent.ThreadLocalRandom.current();
        boolean playerKill=player||strike.recentPlayer();
        var loot=new ArrayList<Stack>();
        java.util.function.BiConsumer<String,Integer> add=(name,count)->{
            if(count>0)loot.add(new Stack(StockItemData.id("minecraft:"+name),count,List.of()));
        };
        switch(target.type()){
            case "minecraft:cow","minecraft:mooshroom" -> {add.accept("leather",random.nextInt(3));add.accept(strike.burning()?"cooked_beef":"beef",1+random.nextInt(3));}
            case "minecraft:pig" -> {add.accept(strike.burning()?"cooked_porkchop":"porkchop",1+random.nextInt(3));}
            case "minecraft:sheep" -> {
                var colors=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                        "light_gray","cyan","purple","blue","brown","green","red","black");
                if(!target.sheared())add.accept(colors.get(target.color())+"_wool",1);
                add.accept(strike.burning()?"cooked_mutton":"mutton",1+random.nextInt(2));
            }
            case "minecraft:chicken" -> {add.accept("feather",random.nextInt(3));add.accept(strike.burning()?"cooked_chicken":"chicken",1);}
            case "minecraft:zombie" -> {add.accept("rotten_flesh",random.nextInt(3));}
            case "minecraft:blaze" -> {if(playerKill)add.accept("blaze_rod",random.nextInt(2));}
            default -> throw new IllegalArgumentException("unsupported resident");
        }
        int looting=player&&mainHand!=null?LiveCombatEnchantments.level(mainHand.get(),"looting"):0;
        var gear=mobs.deathEquipment(strike,source,playerKill,looting);
        for(var slot:gear.dropped())loot.add(slot.stack());
        int experience=gear.reward();
        var drops=prepareDropsAt(at,loot,random).orElse(null);
        if(drops==null)return null;
        Runnable xp=experience>0?prepareExperience(at,experience):()->{};
        return new DeathRewards(drops,xp,gear);
    }

    private Runnable prepareStrike(LiveResidentMobs.Strike strike,Vec3 source,UUID attacker,boolean player,java.util.function.Supplier<Stack> mainHand)throws IOException{
        if(strike==null)return null;
        var target=strike.target();
        if(target.type().equals(StockSavedSlime.ID)){
            if(!player||!exactSlimeBirthSource()||!mobs.slimeStrikeWitness(target,source,attacker,this))return null;
            return ()->{
                check();if(!mobs.slimeStrikeWitness(target,source,attacker,this))return;
                int size=mobs.slimeSize(target.uuid());
                float health=mobs.damage(strike,source);mobs.hurtBy(target.uuid(),attacker,true);
                if(health<=0&&world.mobDrops()){
                    try{stockSlimeDeathReward(target.position(),size);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                }
                pendingTransfers=true;
            };
        }
        boolean eligible=strike.dealt()>=target.health()&&(!target.baby()||target.type().equals("minecraft:zombie"));
        // Prepare a successful reservation before the caller consumes its attack, as before.
        boolean requested=eligible&&world.mobDrops();
        DeathRewards planned=requested?reserveDeathRewards(strike,source,player,mainHand):null;
        if(requested&&planned==null)return null;
        return ()->{
            check();
            if(target.type().equals(StockSavedSlime.ID)&&!mobs.slimeStrikeWitness(target,source,attacker,this))return;
            DeathRewards reward=planned;
            if(eligible){
                // CAL-2872: the rule as it is now, not as the mob's last turn or the
                // reserved strike had it. A deferred action may have crossed a rule edit.
                if(!world.mobDrops())reward=null;
                else if(reward==null){
                    try{reward=reserveDeathRewards(strike,source,player,mainHand);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                    if(reward==null)return;
                }
            }
            if(reward!=null)mobs.checkEquipmentDeath(target,reward.worn());
            float health=mobs.damage(strike,source);
            if(attacker!=null)mobs.hurtBy(target.uuid(),attacker,player);
            if(health<=0&&reward!=null){
                reward.drops().commit();
                mobs.applyEquipmentDeath(target,reward.worn());
                reward.experience().run();
            }
            pendingTransfers=true;
        };
    }
    /** Bind the dimension's cancellable projectile-hit event on its owner thread. */
    private java.util.function.Predicate<ProjectileImpact> ordinaryProjectileImpact=ignored->true;
    public void projectileImpact(java.util.function.Predicate<ProjectileImpact> gate){
        check();ordinaryProjectileImpact=java.util.Objects.requireNonNull(gate);snowballs.impactGate(gate);
    }
    void residentHomeBarrier(RegionLayout.Snapshot layout,int dimension){
        check();items.barrier(layout,dimension);mobs.homeBarrier(layout,dimension);
    }
    // Only the explicit foreign reader captures a before-image.
    private RegionLayout.Snapshot residentReadLayout;
    private int residentReadDimension;
    private ResidentForeignSpatialCut residentForeignRead;
    void publishSpawnRegionCut(RegionLayout.Snapshot layout,int dimension){
        check();residentHomeBarrier(layout,dimension);residentReadLayout=layout;residentReadDimension=dimension;residentForeignRead=null;
        if(spawning!=null)spawning.publishRegionCut(layout,dimension,java.util.concurrent.ForkJoinPool.commonPool());
    }
    /** Explicit, owner-local, read-only comparison cut. The existing
     * resident sidecars must be physically complete for every current
     * accessible column in the caller's bounded query envelope. This is
     * never a request to admit a body, allocate a ticket, or run an actor. */
    Optional<ResidentForeignSpatialCut> captureResidentForeignRead(Aabb area){
        check();if(residentForeignRead!=null)throw new IllegalStateException("foreign resident cut already open");
        var layout=residentReadLayout;int dim=residentReadDimension;
        var scope=ResidentForeignSpatialCut.Columns.of(area);
        if(scope==null||layout==null||layout.regionsIn(dim).size()<2||!world.headlessFrameAudienceFree()
                ||layout.regions().stream().anyMatch(r->r.dim()==dim&&!r.players().isEmpty()))return Optional.empty();
        record PhysicalRoot(String type,ChunkPos column){}
        var visible=new HashSet<ChunkPos>();var physical=new HashMap<UUID,PhysicalRoot>();
        for(int x=scope.x0();x<=scope.x1();x++)for(int z=scope.z0();z<=scope.z1();z++){
            var at=new ChunkPos(x,z);
            if(!world.residentSearchAccessible(at)){if(!world.residentSearchKnownClosed(at))return Optional.empty();continue;}
            var col=columns.get(at);
            if(col==null||!col.untouched.isEmpty()||dirty.contains(at)||!world.available(at))return Optional.empty();
            for(var root:col.saved.entities()){
                var fields=root.children();var uuid=uuid(fields.get("UUID"));
                if(uuid==null||!(fields.get("id") instanceof StringTag kind)||physical.putIfAbsent(uuid,new PhysicalRoot(kind.value(),at))!=null)return Optional.empty();
            }
            visible.add(at);
        }
        var rows=new ArrayList<ResidentForeignSpatialCut.Value>();
        var passive=mobs.foreignPassiveRows(visible);if(passive.isEmpty())return Optional.empty();
        rows.addAll(passive.orElseThrow());
        for(var at:visible){
            var group=itemColumns.get(at);if(group==null)continue;
            for(var section:group.sections.values())for(var i:section){
                if(i.data.removed()||!i.nativeLidCandidate||i.data.thrower()!=null||i.portalCooldown!=0||i.pendingLidMove)return Optional.empty();
                rows.add(new ResidentForeignSpatialCut.Value(i.entity,i.uuid,"minecraft:item",ResidentForeignSpatialCut.ITEMS,i.position,box(i.position),i.pushAdmission));
            }
        }
        // Require a complete physical root roster for this supported slice,
        // not a guessed empty result for an opaque or unsaved resident.
        if(physical.size()!=rows.size())return Optional.empty();
        for(var row:rows)if(!new PhysicalRoot(row.type(),row.column()).equals(physical.remove(row.uuid())))return Optional.empty();
        try{residentForeignRead=new ResidentForeignSpatialCut(layout,dim,scope,visible,rows,
                    r->r.kind()==ResidentForeignSpatialCut.ITEMS?items.owner(r.uuid()):mobs.homeOf(r.id()));return Optional.of(residentForeignRead);}
        catch(IllegalArgumentException outside){return Optional.empty();}
    }
    Optional<List<ResidentForeignSpatialCut.Row>> residentForeignIn(ResidentForeignSpatialCut cut,long reader,Aabb area,int except,int kinds){
        check();if(cut==null||residentForeignRead!=cut)throw new IllegalStateException("stale or foreign resident read cut");
        return cut.foreignIn(reader,area,except,kinds);
    }
    void closeResidentForeignRead(ResidentForeignSpatialCut cut){
        check();if(cut==null||residentForeignRead!=cut)throw new IllegalStateException("stale or foreign resident read cut");
        residentForeignRead=null;
    }
    public void spawnSettings(StockSpawnSettings settings){
        check();if(spawning!=null)throw new IllegalStateException("spawn settings already bound");
        spawnSettings=Objects.requireNonNull(settings);spawning=new LiveNaturalSpawning(world,mobs,settings);
        spawning.keptLocal(this::keptLocalCounts);
        if(naturalAudit!=null)spawning.audit(naturalAudit);
        spawning.rules(spawnMobs,spawnMonsters);
        spawning.gate(naturalSpawnGate);
    }
    public void skyDarkening(java.util.function.IntSupplier source){
        check();if(spawning==null)throw new IllegalStateException("spawn settings not bound");
        spawning.skyDarkening(source);mobs.magicDarkening(source);
    }
    void spawnDifficulty(java.util.function.IntFunction<java.util.function.Function<calcite.game.BlockPos,Optional<calcite.game.LocalDifficulty>>> source){
        check();if(spawning==null)throw new IllegalStateException("natural spawn settings not bound");
        spawning.spawnDifficulty(source);
    }
    void spawnLight(String type,java.util.function.BooleanSupplier thundering){
        check();if(spawning==null)throw new IllegalStateException("spawn settings not bound");
        spawning.spawnLight(type,thundering);mobs.ambientLight(spawnSettings.monsterLight(type).ambient());
    }
    public void spawnArea(java.util.function.Predicate<calcite.game.BlockPos> border,calcite.game.BlockPos respawn){
        check();if(spawning==null)throw new IllegalStateException("spawn settings not bound");
        spawning.spawnArea(border,respawn);
    }
    public record NaturalSpawn(int entity,UUID uuid,String type,calcite.game.Vec3 position,float yaw,float health,
                               boolean baby) {}
    public void naturalSpawn(java.util.function.Predicate<NaturalSpawn> gate){
        check();naturalSpawnGate=Objects.requireNonNull(gate);
        if(spawning!=null)spawning.gate(naturalSpawnGate);
    }
    public void breedingSpawn(java.util.function.Predicate<NaturalSpawn> gate){
        check();mobs.breedingSpawn(gate);
    }
    private java.util.function.Consumer<StockBreedingStatistics.Parents> breedingStatistics;
    void bindBreedingStatistics(java.util.function.Consumer<StockBreedingStatistics.Parents> receipt){
        check();
        if(breedingStatistics!=null)throw new IllegalStateException("birth statistics owner already bound");
        breedingStatistics=Objects.requireNonNull(receipt);
    }
    void residentBred(UUID own,UUID partner){
        check();
        if(breedingStatistics!=null&&(own!=null||partner!=null))
            breedingStatistics.accept(new StockBreedingStatistics.Parents(own,partner));
    }
    List<LiveSnowballs.Burst> snowballBursts(){check();return snowballs.bursts();}
    List<LiveEmbeddedArrows.View> embeddedArrowViews(){check();return arrows.views();}
    List<LiveEmbeddedArrows.Presentation> embeddedArrowPresentations(Vec3 viewer,double range,
            java.util.function.Predicate<ChunkPos> sent,java.util.function.Predicate<ChunkPos> listed){
        check();return arrows.presentations(viewer,range,sent,listed);
    }
    /** Current admitted local identity is read only for projectile spawn data. */
    int embeddedArrowOwnerEntity(UUID uuid){
        check();if(uuid==null)return 0;
        int resident=mobs.entityId(uuid);if(resident>=0)return resident;
        var item=items.get(uuid);if(item!=null)return item.entity;
        return arrows.entityId(uuid);
    }
    /** Only the current roster can resolve a retained ordinary saved arrow identity. */
    List<LiveEmbeddedArrows.ResponsibleSource> responsibleArrowSources(long gameTime,Set<UUID> online){
        check();return arrows.responsibleSources(gameTime,online);
    }
    boolean embeddedArrowSourceContact(UUID uuid,Vec3 blockCenter,long gameTime){
        check();return arrows.sourceContact(uuid,blockCenter,gameTime);
    }
    /** Vibration-source ownership only; these facts confer no interaction authority. */
    List<LiveSnowballs.ResponsibleSource> responsibleSnowballSources(long gameTime,Set<UUID> online){
        check();return snowballs.responsibleSources(gameTime,online);
    }
    boolean launchSnowball(UUID owner,Stack stack,calcite.game.AuthoritativeMovement.Snapshot player,
                           java.util.random.RandomGenerator random)throws IOException{
        check();var pos=columnOf(player.position());
        if(!world.available(pos))return false;
        activate(pos);
        if(!snowballs.launch(owner,stack,player,random))return false;
        pendingTransfers=true;return true;
    }
    /** The authentic stock player launch may select only the exact current
     * constructor reservation, after opening its already held column. Other
     * projectile families and existing fallback sources are unchanged. */
    Optional<LiveSnowballs.View> launchStockSnowball(UUID owner,Stack stack,calcite.game.AuthoritativeMovement.Snapshot player,
                           java.util.random.RandomGenerator levelRandom,Set<UUID> online,java.util.function.Consumer<Float> sound)throws IOException{
        check();var pos=columnOf(player.position());
        if(owner==null||!online.contains(owner)||stack==null||stack.count()<1||stack.count()>16||!stack.patch().isEmpty()||
                !StockItemData.name(stack.item()).equals("minecraft:snowball")||constructorReservations==null||
                !constructorReservations.precise()||!world.available(pos)||!player.loaded()||player.awaitingTeleport()||
                !player.profile().body().alive()||player.profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)
            return Optional.empty();
        activate(pos);
        if(!constructorReservations.precise()||!columns.containsKey(pos))return Optional.empty();
        var view=snowballs.launchStock(owner,stack,player,levelRandom,this::takeSelectedConstructor,
                uuid->!online.contains(uuid)&&slimeBirthIdentity(uuid,pos),sound);
        if(view==null)return Optional.empty();
        pendingTransfers=true;return Optional.of(view);
    }
    void bindStockGroundRocketSounds(java.util.function.LongSupplier seeds){check();fireworks.stockLaunchSoundSeeds(seeds);}
    Optional<LiveFireworks.View> launchStockGroundRocket(UUID owner,Stack held,Vec3 position,
                calcite.game.AuthoritativeMovement.Snapshot player,Set<UUID> online)throws IOException{
        check();var column=columnOf(position);
        if(owner==null||!online.contains(owner)||StockGroundRocket.flight(held)<0||constructorReservations==null||
                !constructorReservations.precise()||!finite(position)||!world.available(column)||!player.loaded()||player.awaitingTeleport()||
                !player.profile().body().alive()||player.profile().body().gliding()||
                player.profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)return Optional.empty();
        activate(column);
        if(!constructorReservations.precise()||!columns.containsKey(column))return Optional.empty();
        var view=fireworks.launchStock(owner,held,position,this::takeSelectedConstructor,
                uuid->!online.contains(uuid)&&slimeBirthIdentity(uuid,column));
        if(view==null)return Optional.empty();
        pendingTransfers=true;return Optional.of(view);
    }
    boolean launchFirework(Stack stack,Vec3 position,java.util.random.RandomGenerator random)throws IOException {
        return launchFirework(stack,position,random,null);
    }
    boolean launchFirework(Stack stack,Vec3 position,java.util.random.RandomGenerator random,Integer attached)throws IOException {
        return launchFirework(stack,position,random,attached,null);
    }
    boolean launchOwnedFirework(UUID owner,Stack stack,Vec3 position,java.util.random.RandomGenerator random)throws IOException {
        return launchFirework(stack,position,random,null,owner);
    }
    List<LiveFireworks.ResponsibleSource> responsibleFireworkSources(long gameTime,Set<UUID> online){
        check();return fireworks.responsibleSources(gameTime,online);
    }
    private boolean launchFirework(Stack stack,Vec3 position,java.util.random.RandomGenerator random,Integer attached,UUID owner)throws IOException {
        check();var column=columnOf(position);
        if(!finite(position)||!world.available(column))return false;
        activate(column);
        if(!fireworks.launch(stack,position,random,attached,owner))return false;
        pendingTransfers=true;return true;
    }
    void followFireworks(int entity,calcite.game.AuthoritativeMovement.Snapshot player){check();fireworks.follow(entity,player);}
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player){
        followSnowballs(id,entity,player,-1,-1);
    }
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand){
        followSnowballs(id,entity,player,mainHand,offHand,ResidentHostileSight.PLAIN);
    }
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,ResidentHostileSight sight){
        followSnowballs(id,entity,player,mainHand,offHand,sight,null);
    }
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,
                         ResidentHostileSight sight,java.util.function.Supplier<Stack> held){
        followSnowballs(id,entity,player,mainHand,offHand,sight,held,null);
    }
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,
                         ResidentHostileSight sight,java.util.function.Supplier<Stack> held,String scoreboardName){
        followSnowballs(id,entity,player,mainHand,offHand,sight,held,scoreboardName,true);
    }
    void followSnowballs(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,
                         ResidentHostileSight sight,java.util.function.Supplier<Stack> held,String scoreboardName,boolean naturalInLevel){
        check();projectilePlayers.follow(id,entity,player,held);
        mobs.follow(id,entity,player,mainHand,offHand,sight,scoreboardName,naturalInLevel);
    }
    void bindResidentIdleAmbient(java.util.function.Consumer<ResidentIdleAmbient.Sound> sink){
        check();mobs.bindIdleAmbient(sink);orbs.bindLavaBurnSound(sink);
    }
    void bindResidentTeams(calcite.world.SavedWorldStart.StockScoreboardSave save){
        check();mobs.bindResidentTeams(save);
    }
    // Only exact admitted bodies report terminal identities; unloading and
    // unsupported owner handback never enter this queue. Qualify against
    // the current canonical holder index at destruction, not every tick.
    private final java.util.ArrayDeque<UUID> destroyedScoreHolders=new java.util.ArrayDeque<>();
    void destroyedStockBody(UUID id){
        if(mobs.hasDestroyedHolder(id))destroyedScoreHolders.addLast(id);
    }
    private void finishDestroyedScoreHolders()throws IOException{
        while(!destroyedScoreHolders.isEmpty()){
            mobs.finishDestroyedHolder(destroyedScoreHolders.getFirst());
            destroyedScoreHolders.removeFirst();
        }
    }
    void bindStockMobTeamConversions(StockScoreboardCommands board,java.util.function.Consumer<List<byte[]>> publish){
        check();mobs.bindStockMobTeamConversions(board,publish);
        orbs.bindDestroyedBodies(this::destroyedStockBody);
        fireworks.bindDestroyedBodies(this::destroyedStockBody);
        snowballs.bindDestroyedBodies(this::destroyedStockBody);
        arrows.bindDestroyedBodies(this::destroyedStockBody);
        mobs.bindDestroyedBodies(this::destroyedStockBody);
    }
    void forgetPlayer(int entity){
        check();
        fireworks.forgetPlayer(entity);
        projectilePlayers.forgetPlayer(entity);
        orbs.forgetPlayer(entity);
        mobs.forgetPlayer(entity);
    }
    List<LiveResidentMobs.Attack> mobAttacks(){check();return mobs.attacks();}
    List<LiveResidentMobs.Attack> stockSlimeContacts(UUID player,int entity,AuthoritativeMovement.Snapshot motion){
        check();return mobs.slimeContacts(player,entity,motion,this);
    }
    void stockSlimeContactAccepted(LiveResidentMobs.Attack receipt){check();mobs.slimeContactAccepted(receipt);}
    int attachedFireworks(int entity){check();return fireworks.attachedCount(entity);}
    List<LiveExperienceOrbs.Pickup> orbCollections(){check();return orbs.collections();}
    void orbViewer(calcite.game.ExperienceOrb.Player player){check();orbs.viewer(player);}
    void bindOrbRoster(LiveExperienceOrbs.Roster roster,String realm){check();orbs.bindRoster(roster,realm);}
    Runnable prepareExperience(Vec3 position,int amount)throws IOException {
        check();var pos=columnOf(position);
        if(!world.available(pos))throw new IOException("experience column unavailable");
        activate(pos);
        var commit=orbs.prepareAward(position,amount);
        return ()->{check();commit.run();if(amount>0)pendingTransfers=true;};
    }
    Optional<LiveExperienceOrbs.View> pickupOrb(Aabb contact,int collector){
        check();var result=orbs.pickup(contact,collector);
        if(result.isPresent())pendingTransfers=true;
        return result;
    }
    private View view(Item i) {
        var actual=i.data.stack();
        if(i.actualSource!=actual){
            i.actualValue=decodeResidentStack(actual);
            i.actualSource=actual;
        }
        var stack=i.actualValue;
        // a count shrunk by a partial pickup does not replace the tracker's pairing data
        if(i.trackedSource!=i.trackedStack){
            i.trackedValue=i.trackedStack==actual?stack:decodeResidentStack(i.trackedStack);
            i.trackedSource=i.trackedStack;
        }
        var tracked=i.trackedValue;
        return new View(i.entity,i.uuid,i.position,i.velocity,i.rotation.yaw(),i.ground,stack,tracked,i.stackRevision,i.noGravity,i.honeyLandings);
    }
    private static Stack decodeResidentStack(CompoundTag tag) {
        if(tag.children().isEmpty())return null;
        var decoded=StockItemData.fromOwnedStockPlay(tag);
        if (decoded.status()!=StockItemData.Read.DecodedStatus.OK || decoded.stack()==null)
            throw new IllegalStateException("invalid resident item stack");
        return decoded.stack();
    }
    /**
     * One owner-local admission cut, before resident movement. Listing order
     * and ticking membership are borrowed as immutable values, not mutable
     * containers. Storage admission happens at the cut; no entity turn or
     * listing acknowledgement happens until the corresponding receipt runs.
     */
    static final class PreparedResidents {
        private final List<ChunkPos> ticking,relisted;
        private final Set<ChunkPos> active,listed;
        private final Map<ChunkPos,Long> listing;
        private boolean consumed;
        private PreparedResidents(Collection<ChunkPos> ticking,List<ChunkPos> relisted,Map<ChunkPos,Long> listing){
            this.ticking=List.copyOf(ticking);
            this.relisted=List.copyOf(relisted);
            this.active=java.util.Collections.unmodifiableSet(new LinkedHashSet<>(this.ticking));
            this.listing=listing==null?null:java.util.Collections.unmodifiableMap(new LinkedHashMap<>(listing));
            this.listed=this.listing==null?Set.of():this.listing.keySet();
        }
        Set<ChunkPos> active(){return active;}
        private boolean matches(Collection<ChunkPos> current,Map<ChunkPos,Long> currentListing){
            if(!ticking.equals(List.copyOf(current)))return false;
            if(listing==null||currentListing==null)return listing==currentListing;
            // Relisting's iteration order is observable even with equal map keys/values.
            return List.copyOf(listing.entrySet()).equals(List.copyOf(currentListing.entrySet()));
        }
    }
    private PreparedResidents preparedResidents;

    PreparedResidents prepareResidents(Collection<ChunkPos> ticking,Map<ChunkPos,Long> listing)throws IOException{
        check();
        if(preparedResidents!=null)throw new IllegalStateException("resident turn already prepared");
        var relisted=listing==null?List.<ChunkPos>of():listing.entrySet().stream()
                .filter(e->!e.getValue().equals(previousListing.get(e.getKey())))
                .map(Map.Entry::getKey).toList();
        var cut=new PreparedResidents(ticking,relisted,listing);
        preparedResidents=cut;
        try{
            for(var pos:cut.active)if(world.available(pos))activate(pos);
            return cut;
        }catch(IOException|RuntimeException|Error failure){
            preparedResidents=null;
            throw failure;
        }
    }

    /**
     * The caller supplies the current owner listing again, e.g. after a
     * preceding chunk phase. A stale cut never moves entities or advances
     * the listing cursor. Admissions already done are ordinary held resident
     * loads, not speculative spawns. Re-capture the new cut before ticking.
     */
    boolean tickPrepared(PreparedResidents cut,Collection<ChunkPos> current,Map<ChunkPos,Long> listing,long gameTime,int difficulty)throws IOException{
        return tickPrepared(cut,current,listing,gameTime,difficulty,true);
    }
    private boolean tickPrepared(PreparedResidents cut,Collection<ChunkPos> current,Map<ChunkPos,Long> listing,long gameTime,int difficulty,boolean includeNatural)throws IOException{
        check();
        if(cut==null||preparedResidents!=cut||cut.consumed)throw new IllegalStateException("stale or foreign resident turn");
        cut.consumed=true;
        try{
            if(!cut.matches(current,listing))return false;
            // Capture the order witness before another entity could die
            // or leave this owner during its ordinary turn.
            boolean cushionOrder=headlessCushionDue(cut)&&headlessCushionOrderKnown(cut);
            boolean frameOrder=!headlessFrameColumns.isEmpty()&&headlessFrameOrderKnown(cut);
            boolean paintingOrder=!headlessPaintingColumns.isEmpty()&&headlessPaintingOrderKnown(cut);
            boolean mixedOrder=!mixedHangingColumns.isEmpty()&&mixedHangingOrderKnown(cut);
            // Native checkDespawn precedes an ordinary mob's own turn:
            // peaceful may retire a listed but non-ticking body as well.
            boolean peaceful=difficulty==0;
            ChunkPos orphanOwner=difficulty>=0?isolatedCreakingResidueOwner(cut,peaceful):null;
            tickResidents(cut,gameTime,difficulty,includeNatural);
            tickBelowWorldCushions(cut);
            tickHeadlessCushions(cut,cushionOrder);
            tickMixedHangings(cut,mixedOrder);
            tickHeadlessFrames(cut,frameOrder);
            tickHeadlessPaintings(cut,paintingOrder);
            if(orphanOwner!=null&&orphanOwner.equals(isolatedCreakingResidueOwner(cut,peaceful)))
                tickCreakingResidues(orphanOwner,peaceful);
            tickFixedMaps(cut,gameTime);
            if(cut.listing!=null)previousListing=Map.copyOf(cut.listing);
            return true;
        }finally{preparedResidents=null;}
    }

    /** Native-shaped saved home roster, not EntityList.creaking_homes of
     * a live ticking mob. Read actual held root and heart before-images;
     * no target action, world edit, visibility or new tickets follows. */
    List<SavedCreakingHome> savedCreakingHomes()throws IOException{
        check();if(savedCreakingColumns.isEmpty())return List.of();
        var out=new ArrayList<SavedCreakingHome>();
        for(var pos:savedCreakingColumns){
            var col=columns.get(pos);
            if(col==null||!world.residentSearchAccessible(pos)||!storage.read(pos).digest().equals(col.saved.digest()))continue;
            for(var root:col.creakingRoots){
                var id=root.body.uuid();
                if(!col.untouched.contains(root.current)||StockSavedCreakingHome.read(root.current,pos)==null
                        ||!opaqueStockIdentityAvailable(id,pos)||!StockBelowWorldCushion.uniqueRoot(id,col.saved.entities()))continue;
                out.add(new SavedCreakingHome(root.entity,id,pos,root.body.home(),Optional.ofNullable(world.savedCreakingHeartMatch(root.body.home(),id))));
            }
        }
        out.sort(java.util.Comparator.comparingInt(SavedCreakingHome::entity));
        return List.copyOf(out);
    }
    private ChunkPos isolatedCreakingResidueOwner(PreparedResidents cut,boolean peaceful){
        if(savedCreakingColumns.isEmpty()||!items.isEmpty()||!mobs.views().isEmpty()||!orbs.views().isEmpty()
                ||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return null;
        ChunkPos selected=null;
        // No new column admission: a non-ticking peaceful source must
        // already be in the held saved-root owner and current listing.
        var selectedColumns=peaceful&&cut.listing!=null?cut.listed:cut.active;
        for(var pos:selectedColumns){
            var col=columns.get(pos);if(col==null)continue;
            if(col.untouched.size()!=col.creakingRoots.size())return null;
            if(col.creakingRoots.isEmpty())continue;
            if(selected!=null)return null;
            selected=pos;
            // Unlike a dead silent row, a live creaking may push peers.
            // This bounded physical lane keeps each exact stock body
            // and entire search shell in its source column and disjoint
            // from the other admitted roots' boxes.
            var boxes=new ArrayList<Aabb>();
            for(var root:col.creakingRoots){
                if(StockSavedCreakingHome.terminalDeath(root.current)<0)return null;
                var p=StockSavedCreakingHome.position(root.current);if(p==null)return null;
                double half=(double)(.9F/2F);
                var box=new Aabb(p.x()-half,p.y(),p.z()-half,p.x()+half,p.y()+(double)2.7F,p.z()+half);
                var shell=dryCarryShell(box);
                if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(pos)
                        ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(pos))return null;
                for(var other:boxes)if(shell.intersects(other)||dryCarryShell(other).intersects(box))return null;
                boxes.add(box);
            }
        }
        return selected;
    }
    /** Native canonical NoAI empty-Brain residual tick: exact loaded
     * matching heart and living ambient, or ordinary non-tearing death
     * even after a matching heart returns. Peaceful despawn precedes either.
     * Not a generic live creaking/Brain owner. */
    private void tickCreakingResidues(ChunkPos pos,boolean peaceful)throws IOException{
        var col=columns.get(pos);
        if(col==null||!world.residentSearchAccessible(pos)||!storage.read(pos).digest().equals(col.saved.digest()))return;
        // All roots must be supported in this isolated cut before any
        // draw/change, including an actual loaded known heart relation;
        // an unheld home is not a protected or orphan death receipt.
        var protectedRoots=new HashSet<Integer>();
        for(var root:col.creakingRoots){
            var id=root.body.uuid();int death=StockSavedCreakingHome.terminalDeath(root.current);
            if(death<0||!col.untouched.contains(root.current)||root.idle==null
                    ||!opaqueStockIdentityAvailable(id,pos)||!StockBelowWorldCushion.uniqueRoot(id,col.saved.entities())
                    ||!world.dryHeadlessCreakingStill(StockSavedCreakingHome.position(root.current),StockSavedCreakingHome.grounded(root.current)))return;
            var matching=world.savedCreakingHeartMatch(root.body.home(),id);
            if(matching==null)return;
            if(!peaceful&&matching&&death==0){
                // Only an actually living body rolls ambient. Restoring
                // its heart cannot heal zero Health or reset DeathTime.
                if(creakingSoundSeed==null)return;
                protectedRoots.add(root.entity);
            }
        }
        for(var it=col.creakingRoots.iterator();it.hasNext();){
            var root=it.next();
            if(peaceful){
                // Native monster checkDespawn: no own base tick, health
                // update, private RNG, death event, or tear-down effect
                // when discarded here. This row was already admitted.
                int offset=col.untouched.indexOf(root.current);
                if(offset<0)throw new IllegalStateException("lost canonical creaking owner");
                destroyedStockBody(root.body.uuid());col.untouched.remove(offset);it.remove();
                dirty.add(pos);pendingTransfers=true;continue;
            }
            if(protectedRoots.contains(root.entity)){
                var sound=root.idle.tick(StockSavedCreakingHome.position(root.current),StockSavedCreakingHome.silent(root.current));
                // No level player in this proven headless cut. Preserve
                // the actual native sound stream, not a recipient.
                if(sound!=null)creakingSoundSeed.getAsLong();
                // ai_start_as still snaps the retained delta on a NoAI
                // body. No actual travel, acceleration or drag follows.
                var snapped=StockSavedCreakingHome.snappedMotion(root.current);
                if(snapped!=root.current){
                    int offset=col.untouched.indexOf(root.current);
                    if(offset<0)throw new IllegalStateException("lost canonical creaking owner");
                    root.current=snapped;col.untouched.set(offset,snapped);dirty.add(pos);
                }
                continue;
            }
            int death=StockSavedCreakingHome.terminalDeath(root.current)+1;
            int offset=col.untouched.indexOf(root.current);
            if(offset<0)throw new IllegalStateException("lost canonical creaking owner");
            if(death>=20){
                // Native ordinary death event60 has no audience in this
                // headless residue. Do not emit a tear-down or loot.
                destroyedStockBody(root.body.uuid());col.untouched.remove(offset);it.remove();pendingTransfers=true;
            }else{
                root.current=StockSavedCreakingHome.deathTurn(root.current,death);
                col.untouched.set(offset,root.current);
            }
            dirty.add(pos);
        }
        if(col.creakingRoots.isEmpty())savedCreakingColumns.remove(pos);
    }
    /** Read-only audit of the selected canonical saved root's private body stream. */
    Optional<calcite.world.WorldgenRandom.Legacy.State> savedCreakingRandomState(UUID id){
        check();for(var pos:savedCreakingColumns){
            var col=columns.get(pos);if(col==null||!world.residentSearchAccessible(pos))continue;
            for(var root:col.creakingRoots)if(root.idle!=null&&root.body.uuid().equals(id)
                    &&col.untouched.contains(root.current)&&opaqueStockIdentityAvailable(id,pos))
                return Optional.of(root.idle.snapshot());
        }
        return Optional.empty();
    }
    private boolean opaqueStockIdentityAvailable(UUID uuid,ChunkPos pos){
        if(items.containsKey(uuid)||mobs.entityId(uuid)>=0||fixedFrameUuids.contains(uuid)
                ||arrows.views().stream().anyMatch(a->uuid.equals(a.uuid()))
                ||orbs.views().stream().anyMatch(a->uuid.equals(a.uuid()))
                ||fireworks.views().stream().anyMatch(a->uuid.equals(a.uuid()))
                ||snowballs.views().stream().anyMatch(a->uuid.equals(a.uuid())))return false;
        for(var entry:columns.entrySet()){
            if(entry.getKey().equals(pos))continue;
            for(var other:entry.getValue().saved.entities()){
                if(other.children().containsKey("Passengers")||uuid.equals(calcite.game.EntityUuids.read(other.children().get("UUID"))))return false;
            }
        }
        return true;
    }
    // Hanging.tick returns immediately when below min_y-64. No survival,
    // break sound, particles, loot, terrain read or new owner request.
    private void tickBelowWorldCushions(PreparedResidents cut){
        if(belowWorldCushionColumns.isEmpty())return;
        for(var pos:cut.active){
            if(!belowWorldCushionColumns.contains(pos)||!world.available(pos))continue;
            var col=columns.get(pos);if(col==null)continue;
            var remove=new ArrayList<CompoundTag>();
            for(var row:col.belowWorldCushions){
                var uuid=StockBelowWorldCushion.read(row,pos,world.minY());
                if(uuid!=null&&opaqueStockIdentityAvailable(uuid,pos)&&StockBelowWorldCushion.uniqueRoot(uuid,col.saved.entities()))
                    remove.add(row);
            }
            if(!remove.isEmpty()){
                for(var row:remove)destroyedStockBody(StockBelowWorldCushion.read(row,pos,world.minY()));
                col.untouched.removeAll(remove);
                dirty.add(pos);pendingTransfers=true;
            }
            // A stale/ambiguous saved identity is retained opaque.
            col.belowWorldCushions=List.of();belowWorldCushionColumns.remove(pos);
        }
    }

    private boolean headlessCushionDue(PreparedResidents cut){
        if(headlessCushionColumns.isEmpty())return false;
        for(var pos:cut.active){
            if(!headlessCushionColumns.contains(pos))continue;
            var col=columns.get(pos);if(col==null)continue;
            for(var run:col.headlessCushions)if(run.sinceCheck>=100)return true;
        }
        return false;
    }
    private boolean headlessCushionOrderKnown(PreparedResidents cut){
        // Do not guess at interleaving of native cross-region Check acts,
        // or of their sound/body seeds with a different live entity type.
        if(!items.isEmpty()||!mobs.views().isEmpty()||!orbs.views().isEmpty()
                ||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return false;
        int ownerColumns=0;
        for(var pos:cut.active){
            var col=columns.get(pos);if(col==null)continue;
            if(col.untouched.size()!=col.headlessCushions.size())return false;
            if(!col.headlessCushions.isEmpty()&&++ownerColumns>1)return false;
        }
        return ownerColumns==1;
    }
    /** Native ItemEntity.new only for a previously admitted, exact
     * headless support-break root. Do not enable the general seeded item
     * constructor or any other fresh item birth source. */
    private Item cushionDrop(Column col,HeadlessCushion source,CompoundTag saved)throws IOException{
        if(!source.production||source.noDropOnly)return null;
        return selectedHangingDrop(col,saved,source.body.position(),"cushion");
    }
    private Item selectedHangingDrop(Column col,CompoundTag saved,Vec3 position,String kind)throws IOException{
        if(!nativeSavedRootSource())return null;
        int id=ids.getAsInt();
        if(id<0)throw new IOException("invalid "+kind+" drop constructor");
        var seed=takeSelectedConstructor(id);
        if(seed.isEmpty())return null;
        var birth=ItemBodyRandom.made(seed.getAsLong(),true);
        UUID uuid=birth.uuid();
        // A born item cannot replace any saved physical occupant, even
        // another hanging root at this same held column.
        if(!opaqueStockIdentityAvailable(uuid,columnOf(position))
                ||col.saved.entities().stream().anyMatch(r->uuid.equals(calcite.game.EntityUuids.read(r.children().get("UUID")))))
            return null;
        var initial=new LinkedHashMap<String,Tag>();
        initial.put("Fire",new ShortTag((short)0));initial.put("Air",new ShortTag((short)300));
        initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
        initial.put("fall_distance",new DoubleTag(0));
        var item=new Item(id,uuid,new CompoundTag(initial),new DroppedItem(saved,5,0,10,null,null),
                position,birth.motion(),new ResidentRotation(birth.yaw(),0),false,false,birth.random());
        // The existing bounded ordinary item private escape receipt may
        // retire on its next unsupported move; this is a birth proof, not
        // authorization to use the all-body fixture's general seeded physics.
        item.savedEscapeSeed=true;
        return item;
    }

    /** Native Hanging.tick checks the old transient counter, then increments.
     * Under this no-player proof the break's normal particles/sound have
     * no audience; its sound seed and ordinary drop still belong to the
     * actual level/body owners. */
    private void tickHeadlessCushions(PreparedResidents cut,boolean ordered)throws IOException{
        if(headlessCushionColumns.isEmpty())return;
        for(var pos:cut.active){
            if(!headlessCushionColumns.contains(pos)||!world.available(pos))continue;
            var col=columns.get(pos);if(col==null)continue;
            Boolean beforeValid=null;
            for(var it=col.headlessCushions.iterator();it.hasNext();){
                var run=it.next();
                // Native Hanging.tick advances its own check clock
                // independently of entity_drops. A supported body need not
                // retire merely because the rule changes. An unproved
                // actual drop-enabled break remains opaque below.
                if(run.production&&!nativeSavedRootSource()){it.remove();continue;}
                if(run.sinceCheck++<100)continue;
                run.sinceCheck=0;
                if(!ordered){if(run.production)it.remove();continue;}
                Boolean support=world.headlessCushionSupport(run.body.position());
                if(support==null||!opaqueStockIdentityAvailable(run.body.uuid(),pos)
                        ||!StockBelowWorldCushion.uniqueRoot(run.body.uuid(),col.saved.entities())){
                    if(run.production)it.remove();continue;
                }
                if(support)continue;
                // A stale physical sidecar cannot consume sound or birth
                // draws. This check is on the already-held physical owner,
                // only when a break is actually due.
                if(beforeValid==null)beforeValid=storage.read(pos).digest().equals(col.saved.digest());
                if(!beforeValid){if(run.production)it.remove();continue;}
                Item drop=null;
                if(cushionDrops.getAsBoolean()){
                    if(run.noDropOnly){it.remove();continue;}
                    var saved=StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:"+run.body.color()+"_cushion"),1,List.of()));
                    if(saved==null)continue;
                    // Native make_drop: ItemEntity.new at the cushion
                    // position with pickup delay 10, constructor motion.
                    // Reserve before changing the saved occupant.
                    drop=run.production?cushionDrop(col,run,saved):
                            createItem(null,null,saved,run.body.position(),new Vec3(0,0,0),10,true);
                    if(drop==null){it.remove();continue;}
                }
                if(!run.body.silent())cushionSoundSeed.getAsLong();
                if(!col.untouched.remove(run.row))throw new IllegalStateException("lost cushion owner");
                destroyedStockBody(run.body.uuid());
                if(drop!=null)admit(drop);
                it.remove();dirty.add(pos);pendingTransfers=true;
            }
            if(col.headlessCushions.isEmpty())headlessCushionColumns.remove(pos);
        }
    }

    /** A single ordinary frame-only physical section retains native root
     * order; an actual player, another body, unknown roots or unavailable
     * event-dispatch region prevents speculative continuation. */
    private boolean headlessFrameOrderKnown(PreparedResidents cut){
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()||!items.isEmpty()||!mobs.views().isEmpty()||
                !orbs.views().isEmpty()||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return false;
        ChunkPos owner=null;Integer sy=null;
        for(var pos:cut.active){
            var col=columns.get(pos);if(col==null)return false;
            if(col.untouched.size()!=col.headlessFrames.size())return false;
            if(col.headlessFrames.isEmpty())continue;
            if(col.headlessFrameIndex==null||col.headlessFrameIndex.size()!=col.headlessFrames.size())return false;
            if(owner!=null)return false;owner=pos;
            for(var run:col.headlessFrames){
                int current=run.body.anchor().y()>>4;
                if(sy!=null&&sy!=current)return false;sy=current;
            }
        }
        return owner!=null;
    }
    private boolean headlessFrameDispatchEmpty(StockHeadlessFrame.Body body,ChunkPos owner,HangingPhysical physical)throws IOException{
        var at=body.anchor();
        // Native post dispatches over the existing held 16-block radius.
        // Every such physical resident column must have been admitted;
        // no undiscovered listener or new read/ticket is authorized.
        for(int x=(at.x()-16)>>4;x<=(at.x()+16)>>4;x++)for(int z=(at.z()-16)>>4;z<=(at.z()+16)>>4;z++){
            var pos=new ChunkPos(x,z);var col=columns.get(pos);
            if(col==null||!world.residentSearchAccessible(pos))return false;
            if(pos.equals(owner)){
                if(col.mixedHangings!=null){
                    if(!col.mixedHangings.complete(col))return false;
                }else if(col.untouched.size()!=col.headlessFrames.size()||col.headlessFrameIndex==null||
                        col.headlessFrameIndex.size()!=col.headlessFrames.size())return false;
            }else if(!col.untouched.isEmpty()){
                // Ordinary stock frames and paintings cannot receive
                // the native BLOCK_CHANGE; all other roots remain opaque.
                var roster=hangingRoster(col);
                if(roster==null||!roster.complete(col)||!physical.valid(pos,col))return false;
            }
        }
        return world.headlessFrameBreakClear(body);
    }
    private static void retireHeadlessFrame(Column col,java.util.Iterator<HeadlessFrame> it,HeadlessFrame run){
        col.headlessFrameIndex.retire(run.spatialKey);it.remove();
        if(col.hangingRoster!=null)col.hangingRoster.retire(run.body.uuid());
    }
    private static void retireHeadlessFrameOwner(Column col){
        col.headlessFrames.clear();col.headlessFrameIndex=null;col.hangingRoster=null;
    }
    private void tickHeadlessFrames(PreparedResidents cut,boolean ordered)throws IOException{
        if(headlessFrameColumns.isEmpty())return;
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()){
            // A real audience or an uncertain native owner ends the
            // whole headless receipt, including temporarily paused rows.
            for(var pos:headlessFrameColumns){var col=columns.get(pos);if(col!=null)retireHeadlessFrameOwner(col);}
            headlessFrameColumns.clear();return;
        }
        for(var pos:cut.active){
            if(!headlessFrameColumns.contains(pos)||!world.available(pos))continue;
            var col=columns.get(pos);if(col==null||col.mixedHangings!=null)continue;
            if(!ordered){retireHeadlessFrameOwner(col);headlessFrameColumns.remove(pos);continue;}
            // The ordinary frame owner remains source-local, with
            // native same-section saved row order. For a shared anchor
            // and direction, the first check sees the next surviving
            // frame; an earlier break is absent for the next check.
            var physical=new HangingPhysical(pos,col);
            for(var it=col.headlessFrames.iterator();it.hasNext();){
                var run=it.next();
                if(tickHeadlessFrame(pos,col,run,physical,null))retireHeadlessFrame(col,it,run);
            }
            if(col.headlessFrames.isEmpty()){
                col.headlessFrameIndex=null;headlessFrameColumns.remove(pos);
            }
            col.frames=FixedFrameSignals.read(pos,col.untouched);
        }
    }

    private boolean headlessPaintingOrderKnown(PreparedResidents cut){
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()||!items.isEmpty()||!mobs.views().isEmpty()||
                !orbs.views().isEmpty()||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return false;
        ChunkPos owner=null;Integer sy=null;
        for(var pos:cut.active){
            var col=columns.get(pos);if(col==null||col.untouched.size()!=col.headlessPaintings.size())return false;
            if(col.headlessPaintings.isEmpty())continue;
            if(col.headlessPaintingIndex==null||col.headlessPaintingIndex.size()!=col.headlessPaintings.size())return false;
            if(owner!=null)return false;owner=pos;
            for(var run:col.headlessPaintings){
                int current=run.body.anchor().y()>>4;
                if(sy!=null&&sy!=current)return false;sy=current;
            }
        }
        return owner!=null;
    }
    private static void retireHeadlessPainting(Column col,java.util.Iterator<HeadlessPainting> it,HeadlessPainting run){
        col.headlessPaintingIndex.retire(run.spatial);it.remove();
        if(col.hangingRoster!=null)col.hangingRoster.retire(run.body.uuid());
    }
    private static void retireHeadlessPaintingOwner(Column col){
        col.headlessPaintings.clear();col.headlessPaintingIndex=null;col.hangingRoster=null;
    }
    private void tickHeadlessPaintings(PreparedResidents cut,boolean ordered)throws IOException{
        if(headlessPaintingColumns.isEmpty())return;
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()){
            for(var pos:headlessPaintingColumns){var col=columns.get(pos);if(col!=null)retireHeadlessPaintingOwner(col);}
            headlessPaintingColumns.clear();return;
        }
        for(var pos:cut.active){
            if(!headlessPaintingColumns.contains(pos)||!world.available(pos))continue;
            var col=columns.get(pos);if(col==null||col.mixedHangings!=null)continue;
            if(!ordered){retireHeadlessPaintingOwner(col);headlessPaintingColumns.remove(pos);continue;}
            var physical=new HangingPhysical(pos,col);
            for(var it=col.headlessPaintings.iterator();it.hasNext();){
                var run=it.next();
                if(tickHeadlessPainting(pos,col,run,physical,null))retireHeadlessPainting(col,it,run);
            }
            if(col.headlessPaintings.isEmpty()){
                col.headlessPaintingIndex=null;headlessPaintingColumns.remove(pos);
            }
        }
    }

    private final class HangingPhysical{
        final ChunkPos pos;final Column col;Boolean verified;
        Map<ChunkPos,Boolean> neighbors;
        HangingPhysical(ChunkPos pos,Column col){this.pos=pos;this.col=col;}
        boolean valid()throws IOException{
            if(verified==null)verified=storage.read(pos).digest().equals(col.saved.digest());
            return verified;
        }
        boolean valid(ChunkPos other,Column candidate)throws IOException{
            if(pos.equals(other))return valid();
            if(neighbors==null)neighbors=new HashMap<>();
            var known=neighbors.get(other);
            if(known==null){known=storage.read(other).digest().equals(candidate.saved.digest());neighbors.put(other,known);}
            return known;
        }
    }
    private record HangingOverlap(boolean blocked,int tests){}
    private HangingOverlap sharedHangingOverlap(ChunkPos pos,Column source,StockMixedHangingIndex.Entry own,
                                                HangingPhysical physical)throws IOException{
        var b=own.box;
        int x0=(int)Math.floor(b.minX()-2.0)>>4,x1=(int)Math.floor(b.maxX()+2.0)>>4;
        int z0=(int)Math.floor(b.minZ()-2.0)>>4,z1=(int)Math.floor(b.maxZ()+2.0)>>4;
        boolean blocked=false;int tests=0;
        // Native found_over visits the center columns from ±2 around
        // the query. Every external source must already be physically
        // accessible, admitted and unchanged; no missing ticket is asked.
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var near=new ChunkPos(x,z);
            if(!world.residentSearchAccessible(near)){
                // Native found_over visits only accessible entity
                // sections. A known withdrawn publication is not an
                // unknown open source: it is deliberately omitted.
                if(!near.equals(pos)&&world.residentSearchKnownClosed(near))continue;
                return null;
            }
            var col=columns.get(near);
            if(col==null)return null; // open but not admitted cannot be guessed empty
            if(near.equals(pos)){
                if(col!=source||source.mixedHangings==null||!source.mixedHangings.complete(source))return null;
                if(!blocked){var index=source.mixedHangings.index;blocked=index.overlaps(own);tests+=index.lastTests();}
            }else{
                if(!physical.valid(near,col))return null;
                if(col.untouched.isEmpty())continue;
                var roster=hangingRoster(col);
                if(roster==null||!roster.complete(col))return null;
                if(!blocked){blocked=roster.index.overlapsFrom(own);tests+=roster.index.lastTests();}
            }
        }
        return new HangingOverlap(blocked,tests);
    }
    private boolean tickHeadlessFrame(ChunkPos pos,Column col,HeadlessFrame run,HangingPhysical physical,
                                      StockMixedHangingIndex.Entry mixed)throws IOException{
        var body=run.body;
        // The native support clock is rule-independent. Consult the
        // present drop rule only after an actual failed survival check.
        if(!nativeSavedRootSource()){return true;}
        if(run.sinceCheck++<100)return false;
        run.sinceCheck=0;
        var support=world.headlessFrameSupport(body);
        if(support==null||!opaqueStockIdentityAvailable(body.uuid(),pos)||
                !StockBelowWorldCushion.uniqueRoot(body.uuid(),col.saved.entities())){return true;}
        // Native hanging_in searches intersecting rows of its
        // section and excludes this ID. For the admitted non-map
        // frame boxes/facing this is the exact one-key count.
        headlessFrameOverlapQueries++;
        boolean overlapping;
        if(mixed==null)overlapping=col.headlessFrameIndex.overlaps(run.spatialKey);
        else {var shared=sharedHangingOverlap(pos,col,mixed,physical);if(shared==null)return true;overlapping=shared.blocked;}
        if(support&&!overlapping)return false;
        // Native hanging_survives never posts an event. Only its actual
        // broken-frame branch requires the complete local dispatch owner.
        if(!headlessFrameDispatchEmpty(body,pos,physical)||!physical.valid())return true;
        Item ownDrop=null,containedDrop=null;
        if(cushionDrops.getAsBoolean()){
            if(run.noDropOnly)return true; // no new authorized constructor/drop
            // Native hanging_loot builds the whole-frame stack,
            // then rolls its one contained item (even chance zero
            // or one). hanging_dropped makes the two in that order.
            boolean contained=run.itemChanceRandom!=null&&run.itemChanceRandom.nextFloat()<body.dropChance();
            var saved=StockItemData.toSavedPlay(new Stack(StockItemData.id(body.item()),1,List.of()));
            if(saved==null){return true;}
            ownDrop=selectedHangingDrop(col,saved,body.dropPosition(),"frame");
            if(ownDrop==null){constructorReservations.uncertain();return true;}
            if(contained){
                containedDrop=selectedHangingDrop(col,body.contained(),body.dropPosition(),"frame item");
                if(containedDrop==null||ownDrop.uuid.equals(containedDrop.uuid)){
                    // Both births must be proved before changing the
                    // one sidecar. Never publish only the first row.
                    constructorReservations.uncertain();return true;
                }
            }
        }
        // Native break sound, then ordinary drops, then the
        // BLOCK_CHANGE and output-signal pass. The proven empty
        // event/neighbor owner requires no outward mutation.
        if(!body.silent())cushionSoundSeed.getAsLong();
        if(!col.untouched.remove(run.row))throw new IllegalStateException("lost frame owner");
        destroyedStockBody(body.uuid());
        if(ownDrop!=null)admit(ownDrop);
        if(containedDrop!=null)admit(containedDrop);
        dirty.add(pos);pendingTransfers=true;return true;
    }
    private boolean tickHeadlessPainting(ChunkPos pos,Column col,HeadlessPainting run,HangingPhysical physical,
                                         StockMixedHangingIndex.Entry mixed)throws IOException{
        var body=run.body;
        // The native support clock is rule-independent. Consult the
        // present drop rule only after an actual failed survival check.
        if(!nativeSavedRootSource()){return true;}
        if(run.sinceCheck++<100)return false;
        run.sinceCheck=0;
        var support=world.headlessPaintingSupport(body);
        // The narrow pure index is local; an extended query must
        // prove every native center-column source independently.
        if(support==null||(mixed==null?(col.untouched.size()!=col.headlessPaintings.size()||
                col.headlessPaintingIndex==null||col.headlessPaintingIndex.size()!=col.headlessPaintings.size()):
                !col.mixedHangings.complete(col))||
                !opaqueStockIdentityAvailable(body.uuid(),pos)||
                !StockBelowWorldCushion.uniqueRoot(body.uuid(),col.saved.entities())){return true;}
        // Native hanging_in's same-kind block condition is the
        // other painting's exact intersecting AABB, irrespective
        // of facing. Covered-cell candidates are not the final test.
        headlessPaintingOverlapQueries++;
        boolean overlapping;
        if(mixed==null){overlapping=col.headlessPaintingIndex.overlaps(run.spatial);headlessPaintingCandidateTests+=col.headlessPaintingIndex.lastTests();}
        else {var shared=sharedHangingOverlap(pos,col,mixed,physical);if(shared==null)return true;overlapping=shared.blocked;headlessPaintingCandidateTests+=shared.tests;}
        if(support&&!overlapping)return false;
        if(!physical.valid())return true;
        Item drop=null;
        if(cushionDrops.getAsBoolean()){
            if(run.noDropOnly)return true; // no new authorized constructor/drop
            var saved=StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:painting"),1,List.of()));
            if(saved==null){return true;}
            drop=selectedHangingDrop(col,saved,body.dropPosition(),"painting");
            if(drop==null){constructorReservations.uncertain();return true;}
            // Unlike a frame, native hanging_loot's painting
            // branch only plays its break sound when drops are on.
            if(!body.silent())cushionSoundSeed.getAsLong();
        }
        // hanging_dropped posts BLOCK_CHANGE/output only for
        // frames, and particles only for cushions, not paintings.
        if(!col.untouched.remove(run.row))throw new IllegalStateException("lost painting owner");
        destroyedStockBody(body.uuid());
        if(drop!=null)admit(drop);
        dirty.add(pos);pendingTransfers=true;return true;
    }
    private boolean mixedHangingOrderKnown(PreparedResidents cut){
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()||!items.isEmpty()||!mobs.views().isEmpty()||
                !orbs.views().isEmpty()||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||!arrows.views().isEmpty())return false;
        ChunkPos owner=null;
        for(var pos:cut.active){
            var col=columns.get(pos);if(col==null)return false;
            if(col.untouched.isEmpty())continue;
            var mixed=col.mixedHangings;
            if(mixed==null||!mixed.complete(col)||owner!=null)return false;
            owner=pos;
        }
        return owner!=null;
    }
    private void retireMixedOwner(ChunkPos pos,Column col){
        retireHeadlessFrameOwner(col);retireHeadlessPaintingOwner(col);col.mixedHangings=null;
        mixedHangingColumns.remove(pos);headlessFrameColumns.remove(pos);headlessPaintingColumns.remove(pos);
    }
    private void tickMixedHangings(PreparedResidents cut,boolean ordered)throws IOException{
        if(mixedHangingColumns.isEmpty())return;
        if(!world.headlessFrameAudienceFree()||!nativeSavedRootSource()){
            for(var pos:List.copyOf(mixedHangingColumns)){var col=columns.get(pos);if(col!=null)retireMixedOwner(pos,col);}
            return;
        }
        // Relisting can precede the actual entity-ticking turn. It
        // changes only this already-admitted schedule, never the held cut.
        for(var pos:cut.relisted){
            var col=columns.get(pos);
            if(col!=null&&col.mixedHangings!=null&&col.mixedHangings.complete(col))
                col.mixedHangings.relist();
        }
        for(var pos:cut.active){
            var col=columns.get(pos);
            if(col==null||col.mixedHangings==null||!world.available(pos))continue;
            if(!ordered){retireMixedOwner(pos,col);continue;}
            var mixed=col.mixedHangings;var physical=new HangingPhysical(pos,col);
            var retiredFrames=Collections.newSetFromMap(new java.util.IdentityHashMap<HeadlessFrame,Boolean>());
            var retiredPaintings=Collections.newSetFromMap(new java.util.IdentityHashMap<HeadlessPainting,Boolean>());
            for(var it=mixed.tickOrder.iterator();it.hasNext();){
                // An unproved retirement can leave an opaque saved row.
                // Never infer it vanished from a later candidate query.
                if(!mixed.complete(col)){retireMixedOwner(pos,col);break;}
                var uuid=it.next();var run=mixed.order.get(uuid);
                if(run==null)throw new IllegalStateException("unindexed hanging turn");
                boolean retire=run.frame!=null?tickHeadlessFrame(pos,col,run.frame,physical,run.entry):
                        tickHeadlessPainting(pos,col,run.painting,physical,run.entry);
                if(!retire)continue;
                if(run.frame!=null){col.headlessFrameIndex.retire(run.frame.spatialKey);retiredFrames.add(run.frame);}
                else {col.headlessPaintingIndex.retire(run.painting.spatial);retiredPaintings.add(run.painting);}
                mixed.retireRow(uuid);it.remove();
            }
            if(col.mixedHangings!=null){
                col.headlessFrames.removeIf(retiredFrames::contains);col.headlessPaintings.removeIf(retiredPaintings::contains);
                if(!mixed.complete(col)||mixed.order.isEmpty())retireMixedOwner(pos,col);
            }
            col.frames=FixedFrameSignals.read(pos,col.untouched);
        }
    }

    /** Tick only the owner's entity-ticking columns. */
    public void tick(Collection<ChunkPos> ticking,long gameTime,int difficulty) throws IOException {
        var cut=prepareResidents(ticking,null);
        if(!tickPrepared(cut,ticking,null,gameTime,difficulty))throw new IllegalStateException("resident cut changed in its owner turn");
    }
    void tick(Collection<ChunkPos> ticking,Map<ChunkPos,Long> listing,long gameTime,int difficulty)throws IOException {
        var cut=prepareResidents(ticking,Objects.requireNonNull(listing));
        if(!tickPrepared(cut,ticking,listing,gameTime,difficulty))throw new IllegalStateException("resident cut changed in its owner turn");
    }
    void tickOwnedNatural(TicketedStockLevel.SpawnCandidates candidates,Collection<ChunkPos> active,
            Map<ChunkPos,Long> listing,long time,int difficulty,java.util.random.RandomGenerator ownerRandom,LiveNaturalSpawning.Inhabit inhabit)throws IOException{
        tickOwnedNatural(candidates,active,listing,time,difficulty,ownerRandom,inhabit,null);
    }
    void tickOwnedNatural(TicketedStockLevel.SpawnCandidates candidates,Collection<ChunkPos> active,
            Map<ChunkPos,Long> listing,long time,int difficulty,java.util.random.RandomGenerator ownerRandom,
            LiveNaturalSpawning.Inhabit inhabit,Set<ChunkPos> fullCut)throws IOException{
        check();
        if(spawning==null){for(var pos:candidates.ordered())inhabit.tick(pos);return;}
        var listed=java.util.Collections.unmodifiableSet(new LinkedHashSet<>(listing.keySet()));
        for(var pos:listed)if(world.available(pos))activate(pos);
        // Capture the known physical resident count boundary separately
        // from the ticking/ordered spawn candidates. Withdrawal can leave
        // rows admitted until the end-of-turn save and unload.
        var counted=fullCut==null?null:Set.copyOf(fullCut);
        spawning.tickOwnedCandidates(candidates.tracked(),candidates.ordered(),listed,new LinkedHashSet<>(active),
                time,difficulty,this::activate,category->untouchedCount(category,counted),ownerRandom,inhabit,counted);
    }
    void tickAfterNatural(Collection<ChunkPos> ticking,Map<ChunkPos,Long> listing,long gameTime,int difficulty)throws IOException{
        var cut=prepareResidents(ticking,Objects.requireNonNull(listing));
        if(!tickPrepared(cut,ticking,listing,gameTime,difficulty,false))throw new IllegalStateException("resident cut changed in its owner turn");
    }
    /** Loose items and experience orbs are different physical owners, but
     * native Entities.tick_list is shared. The section index orders only a
     * relisting, not each ordinary turn; use the already shared section
     * arrival ordinal rather than sorting by entity type or global ID. */
    private record LooseTurn(Item item,LiveExperienceOrbs.Resident orb,LiveFireworks.Rocket rocket,LiveSnowballs.Ball snowball,
                             LiveBlazeFireballs.Ball fireball){
        LooseTurn(Item item,LiveExperienceOrbs.Resident orb){this(item,orb,null,null,null);}
        LooseTurn(LiveFireworks.Rocket rocket){this(null,null,rocket,null,null);}
        LooseTurn(LiveSnowballs.Ball snowball){this(null,null,null,snowball,null);}
        LooseTurn(LiveBlazeFireballs.Ball fireball){this(null,null,null,null,fireball);}
        long order(){return item!=null?item.tickOrder:orb!=null?orb.tickOrder:rocket!=null?rocket.tickOrder:snowball!=null?snowball.tickOrder:fireball.tickOrder;}
        long arrival(){return item!=null?item.pushAdmission:orb!=null?orb.pushAdmission:rocket!=null?rocket.pushAdmission:snowball!=null?snowball.pushAdmission:fireball.pushAdmission;}
        int section(){return ResidentTurns.section(item!=null?item.position.y():orb!=null?orb.orb.position().y():rocket!=null?rocket.position.y():snowball!=null?snowball.pos.y():fireball.pos.y());}
        void append(long ordinal){
            if(item!=null)item.tickOrder=ordinal;else if(orb!=null)orb.tickOrder=ordinal;
            else if(rocket!=null)rocket.tickOrder=ordinal;else if(snowball!=null)snowball.tickOrder=ordinal;else fireball.tickOrder=ordinal;
        }
        CompoundTag save()throws IOException{
            if(item!=null)return item.save();if(orb!=null)return orb.save();
            return rocket!=null?rocket.save():snowball!=null?snowball.save():fireball.save();
        }
    }
    private void relistLooseTurns(List<ChunkPos> relisted){
        if(relisted.isEmpty())return;
        // Build the projectile part of the existing owned section cut once,
        // never scan all projectiles independently for every relisted column.
        Map<ChunkPos,List<LooseTurn>> projectiles=Map.of();
        var fireballs=mobs.fireballTurnOwner();
        if(!fireworks.residents().isEmpty()||!snowballs.residents().isEmpty()||!fireballs.residents().isEmpty()){
            var grouped=new HashMap<ChunkPos,List<LooseTurn>>();
            var pending=Set.copyOf(relisted);
            for(var r:fireworks.residents())if(pending.contains(r.column()))
                grouped.computeIfAbsent(r.column(),k->new ArrayList<>()).add(new LooseTurn(r));
            for(var b:snowballs.residents())if(pending.contains(b.column()))
                grouped.computeIfAbsent(b.column(),k->new ArrayList<>()).add(new LooseTurn(b));
            for(var b:fireballs.residents())if(pending.contains(b.column()))
                grouped.computeIfAbsent(b.column(),k->new ArrayList<>()).add(new LooseTurn(b));
            projectiles=grouped;
        }
        for(var at:relisted){
            var group=itemColumns.get(at);var xp=orbs.residents(at);var thrown=projectiles.get(at);
            if(group==null&&xp.isEmpty()&&thrown==null)continue;
            var rows=new ArrayList<LooseTurn>((group==null?0:group.size())+xp.size()+(thrown==null?0:thrown.size()));
            if(group!=null)for(var item:group.values())rows.add(new LooseTurn(item,null));
            for(var orb:xp)rows.add(new LooseTurn(null,orb));
            if(thrown!=null)rows.addAll(thrown);
            rows.sort(java.util.Comparator.comparingInt(LooseTurn::section).thenComparingLong(LooseTurn::arrival));
            for(var row:rows)row.append(nextPushAdmission());
        }
    }
    private boolean mixedLooseOrderKnown(boolean allowProjectiles){
        var fireballs=mobs.fireballTurnOwner();
        boolean rocket=!fireworks.residents().isEmpty(),ball=!snowballs.residents().isEmpty(),fireball=!fireballs.residents().isEmpty();
        int families=(items.isEmpty()?0:1)+(orbs.hasResidents()?1:0)+(rocket?1:0)+(ball?1:0)+(fireball?1:0);
        if(families<2||!nativeSavedRootSource()||!world.headlessFrameAudienceFree()||mobs.count()!=0||arrows.count()!=0)return false;
        // The already-supported free uncolored, ownerless, shot rocket and
        // ownerless shot grounded snowball or stationary small fireball
        // may join this schedule. Actual ray/target/impact gates stay in
        // their respective body ticks;
        // no colored, flying unknown, attached or pending-hit owner enters.
        if((rocket||ball||fireball)&&(!allowProjectiles||!projectilePlayers.empty()
                ||!fireworks.mixedOrderKnown()||!snowballs.mixedOrderKnown()||!fireballs.mixedOrderKnown()))return false;
        for(var col:columns.values())if(!col.untouched.isEmpty())return false;
        for(var item:items.values())if(!item.nativeLidCandidate||item.data.removed())return false;
        for(var orb:orbs.residents())if(!orb.nativePushCandidate||orb.orb.removed()||orb.orb.following()!=null)return false;
        return true;
    }
    /** Complete neutral ground fast turn, after the shared clocks advance.
     * Exact same owner tail as a general item turn; no new admission or
     * interpretation of an unknown body/column. */
    private boolean nativeRestingItem(Item item,ChunkPos from,Vec3 old,CompoundTag stack,long gameTime){
        if(!(world instanceof LiveItemPhysics physics)||!item.nativeReadCandidate||!item.nativeLidCandidate
                ||!item.ground||item.noGravity||item.ticks<=1||item.fallDistance!=0||item.fire!=0||item.unhurt!=0
                ||item.portalCooldown!=0||item.pendingLidMove||item.pistonTime!=Long.MIN_VALUE
                ||item.savedEscapeSeed||item.lastDryFall!=null||item.webStuck
                ||item.nativeWaterCandidate||item.nativeLavaCandidate||item.nativeWebCandidate||item.nativeHoneyCandidate
                ||item.nativeCactusCandidate||item.nativeFireCandidate||item.data.health()!=5)return false;
        var motion=item.velocity;
        boolean rest=motion.x()*motion.x()+motion.z()*motion.z()<=1.0e-5F&&(item.ticks+item.entity)%4!=0;
        var turn=physics.nativeRestingItem(old,motion,item.nativeReadSupport,item.nativeReadFrom,item.nativeReadTo,rest);
        if(turn==null||!isolatedSavedItemEscape(item)
                ||!simpleCarryResidents(box(old),new Vec3(motion.x(),motion.y()-.04,motion.z())))return false;
        // The witness is already a single held FULL hit, uniform plain floor
        // and air. Commit the same actual native look once, before mutation.
        physics.commitNativeRestingItem(from);
        if(turn.moved()){
            relocatePushItem(item,turn.position());
            item.nativeReadFrom=old;item.nativeReadTo=item.position;
        }
        item.velocity=turn.velocity();
        finishItemBody(item,from,from,old,stack,NativeItemReads.FAST,null,null,gameTime);
        return true;
    }
    private void tickItemBody(Item i,Set<ChunkPos> active,long gameTime)throws IOException{
            if(i.data.removed()||!active.contains(i.column()))return;
            if(!i.data.beginTick()){
                if(i.data.removed())rememberItemSource(i,gameTime);
                return;
            }
            var from=i.column(); var old=i.position;var eventStack=i.data.stack();
            var nativeMotion=i.velocity;boolean nativeGround=i.ground;double nativeFall=i.fallDistance;
            boolean hadLid=i.pendingLidMove;
            int nativePortal=i.portalCooldown;
            int nativeUnhurt=i.unhurt;
            i.ticks++;
            if(i.unhurt>0)i.unhurt--;
            if(i.portalCooldown>0)i.portalCooldown--;
            i.data.beforeMove();
            if(nativePortal==0&&nativeUnhurt==0&&nativeRestingItem(i,from,old,eventStack,gameTime))return;
            var v=i.velocity;
            var fluid=world.fluid(old);
            NativeItemWater waterTurn=null;
            if(i.nativeWaterCandidate){
                if(!i.ground&&!hadLid&&nativePortal==0&&i.bodyRandom!=null&&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),v))
                    waterTurn=world.nativeItemWater(old,v,i.noGravity,false);
                if(waterTurn==null){i.nativeWaterCandidate=false;i.retireSavedEscape();}
            }
            NativeItemLava lavaTurn=null;
            if(i.nativeLavaCandidate){
                if(!i.ground&&!hadLid&&nativePortal==0&&i.bodyRandom!=null&&i.fire==0&&i.unhurt==0&&i.data.health()==5
                        &&i.pistonTime==Long.MIN_VALUE&&i.data.stack().equals(i.original.children().get("Item"))
                        &&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old).inflate(.06,.06,.06),v))
                    lavaTurn=world.nativeItemLava(old,v,i.noGravity,false);
                if(lavaTurn==null){i.nativeLavaCandidate=false;i.retireSavedEscape();}
            }
            if(waterTurn!=null){v=waterTurn.requested();i.fallDistance=0;}
            else if(lavaTurn!=null)v=lavaTurn.requested();
            else if (fluid!=Fluid.NONE) {
                double drag=fluid==Fluid.LAVA?0.95F:0.99F;
                double lift=v.y()<0.06F?0.0005F:0;
                v=new Vec3(v.x()*drag,v.y()+lift,v.z()*drag);
            } else if (!i.noGravity) v=new Vec3(v.x(),v.y()-0.04,v.z());
            DryInside webTurn=null;boolean webConsumed=i.webStuck;
            if(i.nativeWebCandidate){
                var asked=webConsumed?ResidentStuck.WEB.scale(v):v;
                if(!i.ground&&!hadLid&&nativePortal==0&&fluid==Fluid.NONE&&i.bodyRandom!=null
                        &&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),asked))
                    webTurn=world.nativeItemWeb(box(old),old,asked,i.fallDistance,webConsumed,false);
                if(webTurn==null){i.nativeWebCandidate=false;i.webStuck=false;i.retireSavedEscape();}
                else v=asked;
            }
            NativeItemHoney honeyTurn=null;
            if(i.nativeHoneyCandidate){
                if(!i.ground&&!hadLid&&nativePortal==0&&fluid==Fluid.NONE&&i.bodyRandom!=null
                        &&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),v))
                    honeyTurn=world.nativeItemHoney(box(old),old,v,i.fallDistance,i.noGravity,false);
                if(honeyTurn==null){i.nativeHoneyCandidate=false;i.retireSavedEscape();}
            }
            NativeItemFire fireTurn=null;
            if(i.nativeFireCandidate){
                if(!i.ground&&!hadLid&&nativePortal==0&&fluid==Fluid.NONE&&i.bodyRandom!=null&&i.unhurt==0
                        &&i.pistonTime==Long.MIN_VALUE&&i.data.stack().equals(i.original.children().get("Item"))
                        &&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),v)&&isolatedBodyEventObservers(old,v))
                    fireTurn=world.nativeItemFire(box(old),old,v,i.fire,i.data.health(),i.noGravity,false);
                if(fireTurn==null){i.nativeFireCandidate=false;i.retireSavedEscape();}
                else {
                    // baseTick's out-of-lava burn happens before the move and
                    // the inside collector. It can retire the item even when
                    // the current movement would have left the fire.
                    i.fireWritten=true;
                    i.data.hurtOrdinary(fireTurn.beforeDamage());
                }
            }
            NativeItemCactus cactusTurn=null;
            if(i.nativeCactusCandidate){
                if(!i.ground&&!hadLid&&nativePortal==0&&fluid==Fluid.NONE&&i.bodyRandom!=null&&i.unhurt==0
                        &&isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),v)&&isolatedBodyEventObservers(old,v))
                    cactusTurn=world.nativeItemCactus(box(old),old,v,i.data.health(),i.noGravity,false);
                if(cactusTurn==null){i.nativeCactusCandidate=false;i.retireSavedEscape();}
            }
            // Entity.noCollision/closest_space is before the ordinary four-tick rest decision.
            // Only the seed-backed resident has the native body stream needed for this draw.
            Vec3 escape=null;
            if(i.bodyRandom!=null&&waterTurn==null&&lavaTurn==null&&webTurn==null&&honeyTurn==null&&cactusTurn==null&&fireTurn==null){
                if(i.savedEscapeSeed){
                    // This limited production receipt follows only a
                    // continuous, ungrounded local dry escape. No later
                    // return to a collision can revive an unproven stream.
                    if(!i.ground&&fluid==Fluid.NONE&&simpleCarryResidents(box(old),new Vec3(0,0,0))
                            &&isolatedSavedItemEscape(i))escape=world.savedItemEscape(old,v,i.bodyRandom);
                    if(escape==null)i.retireSavedEscape();
                }else escape=world.itemEscape(old,v,i.bodyRandom);
            }
            if(escape!=null)v=escape;
            var destination=from;
            Move nativeMove=null;
            boolean nativeRest=i.ground&&v.x()*v.x()+v.z()*v.z()<=1.0e-5F&&(i.ticks+i.entity)%4!=0;
            boolean nativeAccepted=waterTurn==null&&lavaTurn==null&&webTurn==null&&honeyTurn==null&&cactusTurn==null&&fireTurn==null&&escape==null&&fluid==Fluid.NONE;
            boolean slimeCandidate=i.nativeSlimeContactCandidate&&nativeAccepted&&!hadLid&&nativePortal==0
                    &&nativeUnhurt==0&&i.fire==0&&i.pistonTime==Long.MIN_VALUE&&i.data.health()==5;
            boolean shelfCandidate=i.nativeShelfContactCandidate&&nativeAccepted&&!hadLid&&nativePortal==0
                    &&nativeUnhurt==0&&i.fire==0&&i.pistonTime==Long.MIN_VALUE&&i.data.health()==5;
            Vec3 stepAsked=v;
            if(nativeRest){
                var step=slimeCandidate?world.nativeItemSlimeStep(i.uuid,old,v,null,()->isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),stepAsked)):null;
                boolean shelf=shelfCandidate&&world.nativeItemShelfContact(i.uuid,old,v,null,()->isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),stepAsked));
                i.velocity=step==null?v:step;
                // Native ItemEntity.blocks_act_last keeps Body.last_moves
                // until the next actual self move, not just its pending
                // fall distance. A stationary rest turn can therefore
                // draw farmland and post HIT_GROUND again from the
                // recorded descending motion, without moving the body.
                var replay=i.lastDryFall;
                if(replay!=null&&nativeAccepted&&nativePortal==0&&!hadLid&&(replay.shelf()?shelf:replay.slime()?step!=null:i.nativeLidCandidate)
                        &&i.fallDistance==0&&old.equals(replay.to())
                        &&simpleCarryResidents(box(replay.from()),replay.asked())
                        &&(replay.shelf()?world.nativeItemShelfRestFall(replay.from(),replay.to(),replay.asked(),replay.support()):
                        replay.slime()?world.nativeItemSlimeRestFall(replay.from(),replay.to(),replay.asked(),replay.support()):
                        world.nativeItemRestFall(replay.from(),replay.to(),replay.asked(),replay.support()))){
                    settleItemFall(i,replay.from(),replay.asked(),replay.to(),true,false,step!=null||shelf);
                }else{
                    i.lastDryFall=null;
                    // Positive cold pending fall remains the separate
                    // existing owner. A cold image has no last_moves.
                    if(i.fallDistance!=0)settleItemFall(i,old,v,old,true,false,step!=null||shelf);
                }
            }else{
                i.lastDryFall=null; // Body.finish_moves replaces the previous recording.
                Vec3 slimeStep=null;boolean shelfContact=false;
                Move moved=fireTurn!=null?fireTurn.move():cactusTurn!=null?cactusTurn.move():honeyTurn!=null?honeyTurn.move():webTurn!=null?webTurn.move():escape==null?world.moveItem(old,v,i.noGravity):new Move(new Vec3(old.x()+v.x(),old.y()+v.y(),old.z()+v.z()),v,i.ground);
                if (!finite(moved.position()) || !finite(moved.velocity())) throw new IOException("invalid item motion");
                destination=columnOf(moved.position());
                if (!world.available(destination)) {
                    if(waterTurn!=null||lavaTurn!=null||webTurn!=null||honeyTurn!=null||cactusTurn!=null||fireTurn!=null)throw new IllegalStateException("checked item inside owner unavailable");
                    moved=new Move(old,new Vec3(0,0,0),i.ground);destination=from;nativeAccepted=false;
                }
                else if(fireTurn!=null){
                    // Ordinary stock fire effects: ignition and source-less
                    // damage, followed by landing only for a surviving body.
                    i.fire=fireTurn.fire();
                    i.data.hurtOrdinary(fireTurn.insideDamage());
                    if(!i.data.removed())settleItemFall(i,old,v,moved.position(),false,true);
                }
                else if(cactusTurn!=null){
                    // Native ItemEntity.hurt consumes one whole health per
                    // distinct accepted cactus cell, stopping at removal.
                    i.data.hurtOrdinary(cactusTurn.damage());
                    if(!i.data.removed())settleItemFall(i,old,v,moved.position(),false,true);
                }
                else if(honeyTurn!=null)i.fallDistance=honeyTurn.fall();
                else if(webTurn!=null){
                    // Web makes the prior distance zero before Body.land
                    // adds this move's descent. The transient multiplier is
                    // installed by contact, not inferred from the current cell.
                    i.fallDistance=webTurn.contact().fall().pendingDistance();
                    i.webStuck=webTurn.contact().stuck()==ResidentStuck.WEB;
                }
                else if(waterTurn!=null){
                    // Both native fluid observations were proved on the same
                    // already-held ordinary water shell. No physical fall or
                    // collision is possible; preserve the actual requested move.
                    if(moved.onGround()||!moved.position().equals(new Vec3(old.x()+v.x(),old.y()+v.y(),old.z()+v.z()))||!moved.velocity().equals(v))
                        throw new IllegalStateException("checked item water sweep changed");
                }
                else if(lavaTurn!=null){
                    if(moved.onGround()||!moved.position().equals(new Vec3(old.x()+v.x(),old.y()+v.y(),old.z()+v.z()))||!moved.velocity().equals(v))
                        throw new IllegalStateException("checked resistant item lava sweep changed");
                    // Native Body.land halves the accumulated nonliving
                    // fall even on positive/still turns with no landing.
                    i.fallDistance=calcite.game.BodyKinematics.fall(i.fallDistance,moved.position().y()-old.y(),false,true,false).pendingDistance();
                }
                else if(escape==null){
                    // Native emit_moved's restitution event precedes
                    // speed_factor_at and Body.land's paired event.
                    if((i.nativeLidCandidate||i.thrownGroundCandidate)&&fluid==Fluid.NONE)world.askNativeItemBounce(i.uuid,old,v,moved,i.noGravity);
                    if(slimeCandidate&&moved.onGround())slimeStep=world.nativeItemSlimeStep(i.uuid,old,v,moved,()->isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),stepAsked));
                    if(shelfCandidate&&moved.onGround())shelfContact=world.nativeItemShelfContact(i.uuid,old,v,moved,()->isolatedSavedItemEscape(i)&&simpleCarryResidents(box(old),stepAsked));
                    if(i.fallDistance!=0||moved.position().y()<old.y()||i.pendingLidMove)
                        settleItemFall(i,old,v,moved.position(),moved.onGround(),true,slimeStep!=null||shelfContact);
                }
                if (!destination.equals(from)) activate(destination);
                nativeMove=moved;
                relocatePushItem(i,moved.position()); i.ground=moved.onGround();
                // Entity.move's speed factor acts on motion before ItemEntity's air/ground drag.
                var surface=escape==null?world.itemSurface(old,moved):new ItemSurface(1F,i.ground?(float)world.groundFriction(i.position):.6F);
                float friction=i.ground?0.98F*surface.friction():0.98F;
                // Body.unstuck_move consumed a real prior contact:
                // it clears delta BEFORE clipping the scaled displacement.
                var mv=slimeStep!=null?slimeStep:honeyTurn!=null?honeyTurn.velocity():webTurn!=null&&webConsumed?new Vec3(0,0,0):moved.velocity();
                double vy=mv.y()*0.98F;
                if(i.ground&&vy<0)vy*=-0.5;
                i.velocity=new Vec3(mv.x()*surface.speed()*friction,vy,mv.z()*surface.speed()*friction);
                // Record only the positively proved ordinary own descent.
                // Lid/piston history, fluid/stuck/hazard fallback, an
                // unknown supporting shape or cross-column owner never
                // installs a later replay receipt.
                if(nativeAccepted&&nativePortal==0&&!hadLid&&(i.nativeLidCandidate||slimeStep!=null||shelfContact)
                        &&i.ground&&i.fallDistance==0&&moved.supportKnown()&&moved.support()!=null&&v.y()<0
                        &&i.position.y()<old.y()&&i.position.y()-old.y()>=v.y()
                        &&from.equals(destination)&&simpleCarryResidents(box(old),v)){
                    if(shelfContact&&world.nativeItemShelfRestFall(old,i.position,v,moved.support()))
                        i.lastDryFall=new ItemLastDryFall(old,i.position,v,moved.support(),false,true);
                    else if(slimeStep!=null&&world.nativeItemSlimeRestFall(old,i.position,v,moved.support()))
                        i.lastDryFall=new ItemLastDryFall(old,i.position,v,moved.support(),true,false);
                    else if(i.nativeLidCandidate&&v.x()==0&&v.z()==0&&old.x()==i.position.x()&&old.z()==i.position.z()
                            &&world.nativeItemRestFall(old,i.position,v,moved.support()))
                        i.lastDryFall=new ItemLastDryFall(old,i.position,v,moved.support(),false,false);
                }
            }
            var nativeReads=NativeItemReads.NONE;
            if(!nativeAccepted||nativePortal!=0){i.nativeLidCandidate=false;i.thrownGroundCandidate=false;i.nativeSlimeContactCandidate=false;i.nativeShelfContactCandidate=false;}
            if(i.nativeReadCandidate){
                if(!nativeAccepted||i.noGravity||nativePortal!=0)i.nativeReadCandidate=false;
                else if(!hadLid&&isolatedSavedItemEscape(i)&&
                        (simpleCarryResidents(box(old),v)||!nativeGround&&from.equals(destination)&&missingReadResidents(box(old),v)))
                    nativeReads=world.acceptNativeItemReads(old,nativeMotion,nativeGround,nativeFall,i.nativeReadSupport,
                            i.nativeReadFrom,i.nativeReadTo,i.position,i.velocity,nativeMove,nativeRest,i.ticks==1);
                if(nativeMove!=null){
                    i.nativeReadFrom=old;i.nativeReadTo=i.position;
                    i.nativeReadSupport=nativeMove.supportKnown()?nativeMove.support():null;
                }
            }
            finishItemBody(i,from,destination,old,eventStack,nativeReads,waterTurn,lavaTurn,gameTime);
    }
    private void finishItemBody(Item i,ChunkPos from,ChunkPos destination,Vec3 old,CompoundTag eventStack,
            NativeItemReads nativeReads,NativeItemWater waterTurn,NativeItemLava lavaTurn,long gameTime){
            dirty.add(from); dirty.add(destination);
            if (i.position.y()<world.minY()-64) i.data.discard();
            if (!i.data.removed() && i.data.mergeDue(old,i.position,maximum(i.data.stack()))) merge(i,gameTime);
            if (!i.data.removed()) {
                if(nativeReads!=NativeItemReads.NONE)world.finishNativeItemReads(i.position,nativeReads);
                i.data.finishTick(()->{});
                // Native tick_after observes the final box after a merge,
                // and applies its second current impulse after normal drag.
                if(waterTurn!=null)i.velocity=waterTurn.after();
                else if(lavaTurn!=null)i.velocity=lavaTurn.after();
            }
            if(i.data.removed())rememberItemSource(i,gameTime);
            world.finishNativeItemGround(i.uuid,eventStack);
    }
    private void tickResidents(PreparedResidents cut,long gameTime,int difficulty,boolean includeNatural)throws IOException{
        check();
        var ticking=cut.ticking;
        var relisted=cut.relisted;
        var listed=cut.listed;
        var active=cut.active;
        relistLooseTurns(relisted);
        var turn=turns.snapshot(items.tickView(),relisted,Item::column,i->ResidentTurns.section(i.position.y()));
        boolean mixed=mixedLooseOrderKnown(!includeNatural||spawning==null);
        boolean mixedOrbs=mixed&&orbs.hasResidents();
        boolean mixedRockets=mixed&&!fireworks.residents().isEmpty();
        boolean mixedBalls=mixed&&!snowballs.residents().isEmpty();
        var fireballs=mobs.fireballTurnOwner();
        boolean mixedFireballs=mixed&&!fireballs.residents().isEmpty();
        if(mixed){
            var ordered=new ArrayList<LooseTurn>(items.size()+orbs.residents().size()+fireworks.residents().size()+snowballs.residents().size()+fireballs.residents().size());
            for(var i:turn)ordered.add(new LooseTurn(i,null));
            if(mixedOrbs)for(var o:orbs.captureTurns(relisted))ordered.add(new LooseTurn(null,o));
            if(mixedRockets)for(var r:fireworks.captureTurns(relisted))ordered.add(new LooseTurn(r));
            if(mixedBalls)for(var b:snowballs.captureTurns(relisted))ordered.add(new LooseTurn(b));
            if(mixedFireballs)for(var b:fireballs.captureTurns(relisted))ordered.add(new LooseTurn(b));
            ordered.sort(java.util.Comparator.comparingLong(LooseTurn::order));
            var xp=mixedOrbs?orbs.prepareBodyTurn(active,gameTime,this::activate):null;
            var rockets=mixedRockets?fireworks.prepareBodyTurn(active,this::activate,gameTime):null;
            var balls=mixedBalls?snowballs.prepareBodyTurn(active,this::activate,this,gameTime):null;
            var smallFireballs=mixedFireballs?fireballs.prepareBodyTurn(active,this::activate,this,gameTime):null;
            for(var body:ordered){
                if(body.item()!=null)tickItemBody(body.item(),active,gameTime);
                else if(body.orb()!=null)xp.tick(body.orb());
                else if(body.rocket()!=null)rockets.tick(body.rocket());
                else if(body.snowball()!=null)balls.tick(body.snowball());
                else smallFireballs.tick(body.fireball());
            }
            if(rockets!=null)rockets.finish();
        }else for(var i:items.phaseTurns(turn))tickItemBody(i,active,gameTime);
        for (var i : List.copyOf(items.values())) if (i.data.removed()) {
            dirty.add(i.column()); remove(i,gameTime);
        }
        if(mixedOrbs)orbs.retireRemoved();else orbs.tick(ticking,relisted,gameTime,this::activate);
        // A family not included in the captured cut retains its original
        // phase, including later native births in another existing owner.
        if(!mixedRockets)fireworks.tick(ticking,relisted,this::activate,gameTime);
        if(includeNatural&&spawning!=null)spawning.tick(active,gameTime,difficulty,this::activate,this::untouchedCount);
        mobs.tick(ticking,relisted,listed,this::activate,difficulty,this,gameTime,!mixedFireballs);
        if(!mixedBalls)snowballs.tick(ticking,relisted,this::activate,this,gameTime);
        arrows.tick(ticking,relisted,gameTime,this::isolatedArrowFlight,this::isolatedArrowRelease,ordinaryProjectileImpact);
        finishDestroyedScoreHolders();
        projectilePlayers.clear();
    }
    /** The bell's native living search grows the block by 48. Require the
     * entire corresponding owner neighborhood, with margin for section bodies
     * and no living/opaque rows or active player roster. No new load/ticket. */
    boolean isolatedBellProjectile(calcite.game.BlockPos hit){return isolatedProjectileReceivers(hit,50);}
    boolean isolatedDripleafProjectile(calcite.game.BlockPos hit){return isolatedProjectileReceivers(hit,16);}
    private boolean isolatedProjectileReceivers(calcite.game.BlockPos hit,int radius){
        if(!arrowFlightEmptyRoster||!mobs.views().isEmpty())return false;
        for(int x=(hit.x()-radius)>>4;x<=(hit.x()+radius)>>4;x++)for(int z=(hit.z()-radius)>>4;z<=(hit.z()+radius)>>4;z++){
            var col=new ChunkPos(x,z);var current=columns.get(col);
            if(!world.residentSearchAccessible(col)||current==null||!current.untouched.isEmpty())return false;
        }
        return true;
    }
    /** Entire native projectile-land notification footprint has no
     * other entity owner rows and the current active roster is empty.
     * Refuse unknown sidecars; never load chunks to make a ray succeed. */
    private boolean isolatedArrowFlight(calcite.game.BlockPos hit){return arrowFlightEmptyRoster&&isolatedArrowOwners(hit);}
    private boolean isolatedArrowRelease(calcite.game.BlockPos hit){return arrowReleaseEmptyRoster&&isolatedArrowOwners(hit);}
    private boolean isolatedArrowOwners(calcite.game.BlockPos hit){
        if(arrows.count()!=1||!items.isEmpty()||!mobs.views().isEmpty()||
                !mobs.fireballViews().isEmpty()||!orbs.views().isEmpty()||!fireworks.views().isEmpty()||
                !snowballs.views().isEmpty())return false;
        for(int x=(hit.x()-16)>>4;x<=(hit.x()+16)>>4;x++)for(int z=(hit.z()-16)>>4;z<=(hit.z()+16)>>4;z++){
            var column=new ChunkPos(x,z);var current=columns.get(column);
            if(!world.residentSearchAccessible(column)||current==null||!current.untouched.isEmpty())return false;
        }
        return true;
    }
    private void settleItemFall(Item item,Vec3 old,Vec3 requested,Vec3 feet,boolean grounded,boolean consumeLid){
        settleItemFall(item,old,requested,feet,grounded,consumeLid,false);
    }
    private void settleItemFall(Item item,Vec3 old,Vec3 requested,Vec3 feet,boolean grounded,boolean consumeLid,boolean stockContact){
        var delta=new Vec3(feet.x()-old.x(),feet.y()-old.y(),feet.z()-old.z());
        var body=new Aabb(old.x()-.125,old.y(),old.z()-.125,old.x()+.125,old.y()+.25,old.z()+.125);
        boolean queued=consumeLid&&item.pendingLidMove;
        var fall=queued?world.itemFallWithLid(body,requested,delta,item.fallDistance,grounded,item.pendingLidDy,true)
                :world.residentFall(body,requested,delta,item.fallDistance,grounded);
        if(queued){item.pendingLidMove=false;item.pendingLidDy=0;}
        item.fallDistance=fall.pendingDistance();
        if(fall.landedDistance().isPresent()){
            if(item.nativeLidCandidate||item.thrownGroundCandidate||stockContact)world.askNativeHitGround(item.uuid,body.move(delta.x(),delta.y(),delta.z()),feet,delta,.25F,true);
            if(world.itemLanded(feet,delta,EntityNumbers.intOr(item.original.children().get("Silent"),0)!=0))
                item.honeyLandings++;
        }
    }
    /** The native hard colliders (boats/shulkers) are not live stock
     * resident types here. An opaque saved row must refuse the dry witness. */
    /** The known whole-body phase cannot grant a cache history when
     * any currently held opaque root might run an unported selector. */
    boolean completeFloatPathCacheRoster(){
        check();for(var c:columns.values())if(!c.untouched.isEmpty())return false;
        return true;
    }
    boolean simpleVerticalResidents(ChunkPos pos){
        check();
        var column=columns.get(pos);
        return column!=null&&column.untouched.isEmpty();
    }
    // Use the exact same sweep margin for the admitted entity owner proof
    // and for the terrain geometry proof. No lookup loads or admits a column.
    static Aabb dryCarryShell(Aabb swept){return swept.inflate(2.001,3.001,2.001);}
    static boolean boundedDryCarry(Vec3 wanted){
        return Double.isFinite(wanted.x())&&Double.isFinite(wanted.y())&&Double.isFinite(wanted.z())
                &&Math.abs(wanted.x())<=10&&Math.abs(wanted.y())<=10&&Math.abs(wanted.z())<=10;
    }
    /** The current published source owner must cover the complete isolated
     * read shell. This is only a choice of read implementation, not a body,
     * holder or foreign publication authorization. Whole mode stays whole. */
    boolean localStillRead(long home,Aabb shell){
        check();
        var layout=residentReadLayout;if(layout==null)return true;
        var lo=ChunkPos.containing(shell.minX(),shell.minZ());
        var hi=ChunkPos.containing(shell.maxX(),shell.maxZ());
        return home!=ResidentOwnerStore.UNPARTITIONED&&layout.ownsChunkBox(residentReadDimension,home,lo.x(),lo.z(),hi.x(),hi.z());
    }
    boolean simpleCarryResidents(Aabb body,Vec3 wanted){
        check();
        if(!boundedDryCarry(wanted))return false;
        var shell=dryCarryShell(body.sweep(wanted.x(),wanted.y(),wanted.z()));
        var low=ChunkPos.containing(shell.minX(),shell.minZ());
        var high=ChunkPos.containing(shell.maxX(),shell.maxZ());
        for(int z=low.z();z<=high.z();z++)for(int x=low.x();x<=high.x();x++){
            var pos=new ChunkPos(x,z);
            if(!world.available(pos)||!simpleVerticalResidents(pos))return false;
        }
        return true;
    }
    /** Local player travel before do_tick snaps it back. No other body
     * may be picked up/pushed, nor an opaque boat/holder guessed away. */
    boolean stockPlayerAirTravelEmpty(Aabb body,Vec3 wanted){
        check();return simpleCarryResidents(body,wanted)&&items.isEmpty()&&mobs.count()==0
                &&mobs.fireballViews().isEmpty()&&orbs.views().isEmpty()&&fireworks.views().isEmpty()
                &&snowballs.views().isEmpty()&&arrows.count()==0;
    }
    /** Player STEP's full radius has no resident or block listener. Do
     * not synthesize a successful response from an unknown saved receiver. */
    boolean stockPlayerStepEmpty(Vec3 at){check();return noSlimeReceivers(at)&&world.noSlimeReceivers(at);}
    /** An existing admitted body at its held-center edge. Missing neighbors
     * have no active resident body; a stale or opaque parked column is not
     * evidence of an empty one. Actual read/movement authorization is separate. */
    boolean missingReadResidents(Aabb body,Vec3 wanted){
        check();
        if(!boundedDryCarry(wanted))return false;
        var shell=dryCarryShell(body.sweep(wanted.x(),wanted.y(),wanted.z()));
        var low=ChunkPos.containing(shell.minX(),shell.minZ());
        var high=ChunkPos.containing(shell.maxX(),shell.maxZ());
        boolean missing=false;
        for(int z=low.z();z<=high.z();z++)for(int x=low.x();x<=high.x();x++){
            var pos=new ChunkPos(x,z);
            if(world.available(pos)){if(!simpleVerticalResidents(pos))return false;}
            else {if(columns.containsKey(pos))return false;missing=true;}
        }
        return missing;
    }
    private List<KeptStockSpawnCount> keptLocalCounts(Set<ChunkPos> fullCut){
        check();
        // No world.available/full call: this is a view of the already
        // published owner cut, not a request to load a body or a column.
        if(keptLocalColumns.isEmpty())return List.of();
        var counts=new LinkedHashMap<UUID,KeptStockSpawnCount>();
        var repeated=new HashSet<UUID>();
        for(var at:keptLocalColumns){
            if(!fullCut.contains(at))continue;
            for(var root:columns.get(at).keptLocal){
                var id=root.uuid();
                if(repeated.contains(id))continue;
                if(items.containsKey(id)||mobs.entityId(id)>=0||fixedFrameUuids.contains(id)||counts.putIfAbsent(id,root)!=null){
                    counts.remove(id);repeated.add(id);
                }
            }
        }
        return List.copyOf(counts.values());
    }
    private long untouchedCount(String category){return untouchedCount(category,null);}
    private long untouchedCount(String category,Set<ChunkPos> fullCut){
        long count=0;
        for(var entry:columns.entrySet()){
            if(fullCut!=null&&!fullCut.contains(entry.getKey()))continue;
            for(var row:entry.getValue().untouched){
                var f=row.children();
                if(f.get("PersistenceRequired") instanceof calcite.wire.NbtCodec.ByteTag p&&p.value()!=0)continue;
                if(f.get("id") instanceof calcite.wire.NbtCodec.StringTag id&&category.equals(spawnSettings.category(id.value())))count++;
            }
        }
        return count;
    }
    boolean noSlimeReceivers(Vec3 at){
        check();int bx=(int)Math.floor(at.x()),bz=(int)Math.floor(at.z());
        for(int x=(bx-16)>>4;x<=(bx+16)>>4;x++)for(int z=(bz-16)>>4;z<=(bz+16)>>4;z++)
            if(!simpleVerticalResidents(new ChunkPos(x,z)))return false;
        return true;
    }
    boolean isolatedSavedSlime(Aabb body){
        return simpleCarryResidents(body,SavedBodyMotion.REST)&&(slimeDeathLoot!=null||items.isEmpty()&&orbs.views().isEmpty())&&mobs.fireballViews().isEmpty()&&fireworks.views().isEmpty()&&snowballs.views().isEmpty()&&arrows.count()==0;
    }
    /** A private loan of the two actual existing entity sidecars and
     * the original live body's current held native fence. This is the
     * same scalar transfer writer used by the ordinary resident seam;
     * no new holder or body admission is performed. */
    static final class FarmBankTransfer {
        private final LiveItemEntities owner;
        private final PreparedResidents cut;
        private final ChunkPos from,to;
        private final Column source,target;
        private final ItemEntityAnvil.Snapshot beforeSource,beforeTarget;
        private final int entity;
        private final UUID uuid;
        private final StockGroundFollow.Fence fence;
        private boolean used;
        private FarmBankTransfer(LiveItemEntities owner,ChunkPos from,ChunkPos to,Column source,Column target,
                int entity,UUID uuid,StockGroundFollow.Fence fence){
            this.owner=owner;this.cut=owner.preparedResidents;this.from=from;this.to=to;this.source=source;this.target=target;
            beforeSource=source.saved;beforeTarget=target.saved;this.entity=entity;this.uuid=uuid;this.fence=fence;
        }
    }
    FarmBankTransfer prepareFarmBankTransfer(UUID uuid,int entity,ChunkPos from,ChunkPos to,long home,
            Aabb body,Vec3 wanted,StockGroundFollow.Fence fence){
        check();
        if(from.equals(to)||from.regionX()!=to.regionX()||from.regionZ()!=to.regionZ()
                ||Math.abs(from.x()-to.x())+Math.abs(from.z()-to.z())!=1
                ||pendingTransfers||hasEntityCheckpoint()||!world.headlessFrameAudienceFree()
                ||!projectilePlayers.empty()||mobs.count()!=1||!items.isEmpty()||orbs.hasResidents()
                ||!fireworks.residents().isEmpty()||!snowballs.residents().isEmpty()||arrows.count()!=0
                ||!mobs.fireballViews().isEmpty()
                // Native give_back_mob_box / move_section does not
                // require the destination to be ticking or listed.
                // The actual scheduled source is lent in this cut;
                // both existing entity-accessible FULL sidecars must
                // remain published, and a non-ticking target parks.
                ||preparedResidents==null||!preparedResidents.consumed||!preparedResidents.active.contains(from)
                ||!world.residentSearchAccessible(from)||!world.residentSearchAccessible(to)
                ||!simpleCarryResidents(body,wanted)||!localStillRead(home,dryCarryShell(body.sweep(wanted.x(),wanted.y(),wanted.z())))
                ||fence==null||!fence.farmNeutral()||!world.nativeGroundFollowCurrent(fence)
                ||!mobs.ownsRetainedFarmBank(uuid,entity,from,home))return null;
        boolean heldSource=false,heldTarget=false;
        for(var row:fence.columns())if(row.residency()!=0){
            heldSource|=row.pos().equals(from);heldTarget|=row.pos().equals(to);
        }
        if(!heldSource||!heldTarget)return null;
        var source=columns.get(from);var target=columns.get(to);
        if(source==null||target==null||!source.untouched.isEmpty()||!completeMoveColumn(target)
                ||!source.headlessFrames.isEmpty()||!source.headlessPaintings.isEmpty()||source.frameIndex!=null
                ||!source.fixedMaps.isEmpty()||!source.belowWorldCushions.isEmpty()||!source.headlessCushions.isEmpty()
                ||!source.creakingRoots.isEmpty()||!source.keptLocal.isEmpty()
                ||source.saved.entities().size()!=1||!uuid.equals(uuid(source.saved.entities().getFirst().children().get("UUID")))
                ||mobs.target(entity).isEmpty())return null;
        return new FarmBankTransfer(this,from,to,source,target,entity,uuid,fence);
    }
    void commitFarmBankTransfer(FarmBankTransfer loan){
        check();var actor=mobs.target(loan.entity).orElse(null);
        if(loan.owner!=this||loan.used||pendingTransfers||hasEntityCheckpoint()
                ||preparedResidents!=loan.cut||!loan.cut.active.contains(loan.from)
                ||columns.get(loan.from)!=loan.source||columns.get(loan.to)!=loan.target
                ||loan.source.saved!=loan.beforeSource||loan.target.saved!=loan.beforeTarget
                ||actor==null||!actor.uuid().equals(loan.uuid)||!loan.to.equals(ChunkPos.containing(actor.position().x(),actor.position().z()))
                ||!world.residentSearchAccessible(loan.from)||!world.residentSearchAccessible(loan.to)
                ||!world.nativeGroundFollowCurrent(loan.fence))throw new IllegalStateException("lost previously checked farm bank owner");
        loan.used=true;commitHeldResidentSeam(loan.from,loan.to);
    }
    /** Both owners were checked while the source turn was still speculative.
     * The same body is now indexed at its new location. Queue the ordinary
     * atomic entity-row transfer; never construct or read another column. */
    void commitSlimeSeam(ChunkPos source,ChunkPos destination){commitHeldResidentSeam(source,destination);}
    private void commitHeldResidentSeam(ChunkPos source,ChunkPos destination){
        check();
        if(source.equals(destination)||!columns.containsKey(source)||!columns.containsKey(destination))
            throw new IllegalStateException("stock resident transfer owner changed");
        dirty.add(source);dirty.add(destination);pendingTransfers=true;
    }
    boolean isolatedSavedRabbit(Aabb body){
        return world.headlessFrameAudienceFree()&&projectilePlayers.empty()&&simpleCarryResidents(body,SavedBodyMotion.REST)
                &&items.isEmpty()&&orbs.views().isEmpty()&&mobs.fireballViews().isEmpty()
                &&fireworks.views().isEmpty()&&snowballs.views().isEmpty()&&arrows.count()==0;
    }
    void returnSavedResident(ChunkPos at,CompoundTag row){
        check();var column=Objects.requireNonNull(columns.get(at));
        column.untouched.add(row);dirty.add(at);
        var kept=KeptStockSpawnCount.read(at,row);
        if(kept!=null){
            var rows=new ArrayList<>(column.keptLocal);rows.add(kept);
            column.keptLocal=List.copyOf(rows);keptLocalColumns.add(at);
        }
    }
    private boolean isolatedOrbDryReads(calcite.game.ExperienceOrb orb,Vec3 before,Vec3 wanted){
        check();double half=.25;
        var body=new Aabb(before.x()-half,before.y(),before.z()-half,before.x()+half,before.y()+.5,before.z()+half);
        return world.headlessFrameAudienceFree()&&projectilePlayers.empty()&&orbs.residents().size()==1&&items.isEmpty()
                &&mobs.views().isEmpty()&&mobs.fireballViews().isEmpty()&&fireworks.views().isEmpty()
                &&snowballs.views().isEmpty()&&arrows.count()==0&&simpleCarryResidents(body,wanted);
    }
    private boolean isolatedSavedOrbEscape(calcite.game.ExperienceOrb orb){
        return !orb.onGround()&&simpleCarryResidents(orb.box(),new Vec3(0,0,0))&&items.isEmpty()
                &&mobs.views().isEmpty()&&mobs.fireballViews().isEmpty()&&fireworks.views().isEmpty()
                &&snowballs.views().isEmpty()&&arrows.count()==0;
    }
    boolean isolatedSnowballDryReads(Aabb body,Vec3 wanted){
        check();
        return world.headlessFrameAudienceFree()&&projectilePlayers.empty()&&snowballs.count()==1&&items.isEmpty()
                &&mobs.views().isEmpty()&&mobs.fireballViews().isEmpty()&&orbs.views().isEmpty()
                &&fireworks.views().isEmpty()&&arrows.count()==0
                &&(simpleCarryResidents(body,wanted)||missingReadResidents(body,wanted));
    }
    private boolean isolatedRocketRay(Vec3 feet,Vec3 wanted){
        if(!items.isEmpty()||!mobs.views().isEmpty()||!mobs.fireballViews().isEmpty()||
                !orbs.views().isEmpty()||!snowballs.views().isEmpty()||arrows.count()!=0||fireworks.views().size()!=1)return false;
        return simpleCarryResidents(box(feet),wanted)&&isolatedBodyEventObservers(feet,wanted);
    }
    private boolean isolatedBodyEventObservers(Vec3 feet,Vec3 wanted){
        // No loaded opaque entity in the actual stock event's
        // entire possible radius. Other admitted body types are excluded
        // by isolatedSavedItemEscape; no listener or player is fabricated.
        int x0=(int)Math.floor(Math.min(feet.x(),feet.x()+wanted.x())-16)>>4;
        int x1=(int)Math.floor(Math.max(feet.x(),feet.x()+wanted.x())+16)>>4;
        int z0=(int)Math.floor(Math.min(feet.z(),feet.z()+wanted.z())-16)>>4;
        int z1=(int)Math.floor(Math.max(feet.z(),feet.z()+wanted.z())+16)>>4;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var pos=new ChunkPos(x,z);if(!world.residentSearchAccessible(pos)||!simpleVerticalResidents(pos))return false;
        }
        return true;
    }
    private boolean isolatedSavedItemEscape(Item item){
        // No opaque hard-collider roots (checked in simpleCarryResidents),
        // live projectile/mob/XP effects, or nearby loose-item merging.
        if(!mobs.views().isEmpty()||!mobs.fireballViews().isEmpty()||!orbs.views().isEmpty()
                ||!fireworks.views().isEmpty()||!snowballs.views().isEmpty()||arrows.count()!=0)return false;
        var pos=item.position;
        for(var other:inRectangle(pos.x()-2,pos.z()-2,pos.x()+2,pos.z()+2,false))
            if(other!=item&&!other.data.removed()&&near(pos,other.position,2,2))return false;
        return true;
    }
    // Native Entities.found_items_for_merge walks occupied sections in
    // signed X, packed unsigned Z/Y and section-entry order. The live
    // section owner now provides this order without sorting candidates.
    private List<Item> nativeMergeCandidates(Item item){
        var query=box(item.position).inflate(.5,0,.5);
        var low=ChunkPos.containing(query.minX()-2,query.minZ()-2);
        var high=ChunkPos.containing(query.maxX()+2,query.maxZ()+2);
        int y0=((int)Math.floor(query.minY()-4))>>4,y1=((int)Math.floor(query.maxY()))>>4;
        var found=new ArrayList<Item>();
        for(int x=low.x();x<=high.x();x++)for(int pass=0;pass<2;pass++){
            int za=pass==0?Math.max(0,low.z()):low.z(),zb=pass==0?high.z():Math.min(-1,high.z());
            for(int z=za;z<=zb;z++){
                var at=new ChunkPos(x,z);var column=itemColumns.get(at);
                if(column==null||!world.residentSearchAccessible(at))continue;
                for(var section:column.sections.entrySet()){
                    int y=section.getKey()<<12>>12;if(y<y0||y>y1)continue;
                    for(var other:section.getValue())if(other!=item&&!other.data.removed()&&box(other.position).intersects(query))found.add(other);
                }
            }
        }
        return found;
    }
    private void merge(Item item,long gameTime) {
        for (var other : nativeMergeCandidates(item)) {
            if (other.data.removed()) continue;
            int before=item.data.count();
            var result=item.data.mergeWith(other.data,new DroppedItem.Stacks() {
                public int maximum(CompoundTag stack) { return LiveItemEntities.maximum(stack); }
                public boolean sameItemAndComponents(CompoundTag a,CompoundTag b) {
                    var x=StockItemData.fromOwnedStockPlay(a); var y=StockItemData.fromOwnedStockPlay(b);
                    return x.stack()!=null && y.stack()!=null && sameStackKind(x.stack(),y.stack());
                }
            });
            if (result!=DroppedItem.Merge.NONE) {
                item.retireSavedEscape();other.retireSavedEscape();
                boolean intoThis=result==DroppedItem.Merge.INTO_THIS;
                (intoThis ? item : other).syncStack();
                dirty.add(item.column());dirty.add(other.column());
                if(intoThis?item.data.count()>before:item.data.count()<before)pendingTransfers=true;
                // A native merge retires its consumed body here, not in
                // the later Java map/index cleanup pass. Capture in actual
                // retirement order, before the next resident turn.
                if(item.data.removed())rememberItemSource(item,gameTime);
                if(other.data.removed())rememberItemSource(other,gameTime);
            }
            if (item.data.removed()) return;
        }
    }
    /** Insert into the real player inventory, retaining any uncollected remainder on the entity. */
    public int pickup(UUID player, Aabb contact, PlayerInventory<Stack> inventory, int selected) throws ProtocolException {
        return pickup(player,-1,contact,inventory,selected);
    }

    List<Pickup> pickups(){check();return List.copyOf(pickups);}

    int pickup(UUID player,int collector,Aabb contact,PlayerInventory<Stack> inventory,int selected)throws ProtocolException{
        return pickup(player,collector,contact,inventory,selected,pickup->{});
    }

    int pickup(UUID player,int collector,Aabb contact,PlayerInventory<Stack> inventory,int selected,
            PickupDispatch dispatch)throws ProtocolException {
        return pickup(player,collector,contact,inventory,selected,dispatch,r->{});
    }
    /** The actual collecting player's owner receives proven physical item provenance only. */
    int pickup(UUID player,int collector,Aabb contact,StockPlayInventoryOwner inventory,PickupDispatch dispatch)throws ProtocolException {
        return pickup(player,collector,contact,inventory.inventory(),inventory.selected(),dispatch,inventory::receivedExplorerTarget);
    }
    private int pickup(UUID player,int collector,Aabb contact,PlayerInventory<Stack> inventory,int selected,
            PickupDispatch dispatch,java.util.function.Consumer<ExplorerOriginReceipt> provenTarget)throws ProtocolException {
        check(); Objects.requireNonNull(player); Objects.requireNonNull(contact); Objects.requireNonNull(inventory);
        Objects.requireNonNull(dispatch);
        int total=0;
        for (var item : inRectangle(contact.minX()-.125,contact.minZ()-.125,contact.maxX()+.125,contact.maxZ()+.125,true)) {
            if (item.data.isEmpty()||!item.data.canPlayerPickUp(player) || !contact.intersects(box(item.position))) continue;
            Stack stack=view(item).stack();
            int remaining=insertPickup(inventory,selected,stack);
            total+=stack.count()-remaining;
            if (remaining!=stack.count()) {
                item.data.setCount(remaining); if (remaining==0) item.data.discard();
                dirty.add(item.column()); pendingTransfers=true;
                // Both complete and partial transfers insert into the real inventory.
                // Grant just the exact origin tuple, not a client value or an unproven runtime drop.
                if(item.explorerOrigin!=null&&item.explorerOrigin.target().equals(StockLockedMapDelivery.explorerTarget(stack)))
                    provenTarget.accept(item.explorerOrigin);
                if (item.data.removed()){
                    remove(item);
                    if(collector>=0){
                        var pickup=new Pickup(++pickupSerial,item.uuid,item.entity,collector,stack.count(),stack.item());
                        pickups.addLast(pickup);
                        if(pickups.size()>4096)pickups.removeFirst();
                        dispatch.complete(pickup);
                    }
                }
            }
        }
        return total;
    }
    /** Opaque current entity-body receipt for private native block-entity
     * hopper suction. No player pickup event or new entity is manufactured. */
    final class ManagedHopperItem {
        private final Item item;
        private final calcite.world.ManagedRuntimeLease.HopperItemSource source;
        private final CompoundTag stack;
        private boolean consumed;
        private ManagedHopperItem(Item item,calcite.world.ManagedRuntimeLease.HopperItemSource source){this.item=item;this.source=source;stack=item.data.stack();}
        CompoundTag stack(){return stack;}
        calcite.world.ManagedRuntimeLease.HopperItemSource source(){return source;}
        void consume(int moved)throws IOException{
            check();if(consumed||items.get(source.uuid())!=item||item.data.removed()||!stack.equals(item.data.stack())||!item.position.equals(source.position())||moved<1||moved>source.count())
                throw new IOException("managed hopper item receipt retired or changed");
            item.data.setCount(source.count()-moved);dirty.add(item.column());pendingTransfers=true;consumed=true;
            if(source.count()==moved){item.data.discard();remove(item);}
        }
    }
    /** Actual native box candidates after the resident body phase. Mixed
     * campfire spills never silently disappear into a stationary-only hopper
     * receipt: an unproved moving/new candidate fences the whole local turn. */
    void verifyManagedHopperReach(BlockPos pos,Optional<calcite.world.ManagedRuntimeLease.HopperItemSource> selected)throws IOException{
        check();UUID expected=selected.map(calcite.world.ManagedRuntimeLease.HopperItemSource::uuid).orElse(null);
        boolean found=false;
        for(var item:inRectangle(pos.x()-.125,pos.z()-.125,pos.x()+1.125,pos.z()+1.125,false)){
            if(item.data.removed()||!calcite.world.ManagedRuntimeLease.hopperReach(pos,item.position))continue;
            if(found||!item.uuid.equals(expected))throw new IOException("managed hopper encountered an unproved actual item body");
            found=true;
        }
        if(found!=(expected!=null))throw new IOException("managed hopper selected item absent from actual reach");
    }
    ManagedHopperItem prepareManagedHopperItem(calcite.world.ManagedRuntimeLease.HopperItemSource source)throws IOException{
        check();var item=items.get(source.uuid());if(item==null||item.data.removed()||!item.noGravity||!item.position.equals(source.position())||
                item.velocity.x()!=0||item.velocity.y()!=0||item.velocity.z()!=0)throw new IOException("managed hopper live stationary resident differs");
        var stack=view(item).stack();if(stack==null||stack.count()!=source.count()||!StockItemData.name(stack.item()).equals(source.item())||!stack.patch().isEmpty())
            throw new IOException("managed hopper live item count differs");
        return new ManagedHopperItem(item,source);
    }
    /** Reserve the actual ready ordinary item on this one loaded column.
     * No normal item removal/inventory write occurs before coupled durable
     * storage; the private owner can subsequently emit the genuine pickup. */
    final class CoupledPickup {
        private final Item item;
        private final Column column;
        private final ItemEntityAnvil.CoupledPickup images;
        private boolean used;
        private CoupledPickup(Item item,Column column,ItemEntityAnvil.CoupledPickup images){this.item=item;this.column=column;this.images=images;}
        ItemEntityAnvil.CoupledPickup images(){return images;}
        Pickup admitAfterDurable(int collector)throws IOException{
            check();
            if(used||items.get(item.uuid)!=item||columns.get(item.column())!=column||!item.save().equals(
                    NbtCodec.readNamed(images.live(),NbtCodec.DEFAULT_LIMITS).tag()))throw new IOException("coupled pickup lost live body");
            var absent=storage.verifyCoupledPickupAfter(images);
            if(absent.digest().isPresent()||!absent.entities().isEmpty())throw new IOException("coupled pickup sidecar not cleared");
            int itemId=view(item).stack().item();
            used=true;item.data.discard();remove(item);column.saved=absent;dirty.remove(images.at());pendingTransfers=false;
            var pickup=new Pickup(++pickupSerial,item.uuid,item.entity,collector,1,itemId);
            pickups.addLast(pickup);return pickup;
        }
    }
    Optional<CoupledPickup> prepareCoupledHarvestPickup(UUID player,Vec3 feet,Aabb contact,int timestamp,String expected)throws IOException{
        check();
        if(!expected.equals("minecraft:dirt")&&!calcite.world.DeclaredStockHarvest.supportedDrop(expected))
            throw new IOException("coupled live pickup outside supported harvest");
        if(items.size()!=1||columns.size()!=1||pendingTransfers||dirty.size()>1)return Optional.empty();
        var item=items.values().iterator().next();var column=columns.get(item.column());
        if(column==null||!world.available(item.column())||column.saved.entities().size()!=1||!column.untouched.isEmpty()
                ||!item.data.canPlayerPickUp(player)||!contact.intersects(box(item.position)))return Optional.empty();
        var stack=view(item).stack();
        if(stack==null||stack.item()!=StockItemData.id(expected)||stack.count()!=1||!stack.patch().isEmpty())return Optional.empty();
        var images=storage.prepareCoupledPickup(column.saved,item.save(),feet,timestamp);
        return Optional.of(new CoupledPickup(item,column,images));
    }
    private static boolean sameStackKind(Stack a,Stack b) {
        if (a.item()!=b.item()) return false;
        var left=a.patch(); var right=b.patch();
        return left.size()==right.size() && (left.equals(right) || new HashSet<>(left).equals(new HashSet<>(right)));
    }

    static int insertPickup(PlayerInventory<Stack> inventory,int selected,Stack stack) {
        int left=stack.count(),max=Math.min(99,maximum(stack));
        if (selected>=0 && selected<PlayerInventory.HOTBAR_SLOTS)
            left=mergePickup(inventory,selected,selected,stack,left,max);
        if (left>0) left=mergePickup(inventory,99,selected,stack,left,max);
        for (int i=0;i<PlayerInventory.SLOTS && left>0;i++)
            left=mergePickup(inventory,i,selected,stack,left,max);
        for (int i=0;i<PlayerInventory.SLOTS && left>0;i++) {
            if (inventory.slot(i,selected)!=null) continue;
            int moved=Math.min(max,left);
            inventory.setSlot(i,selected,new Stack(stack.item(),moved,stack.patch()));
            left-=moved;
        }
        return left;
    }

    private static int mergePickup(PlayerInventory<Stack> inventory,int slot,int selected,Stack stack,int left,int max) {
        var old=inventory.slot(slot,selected);
        if (old==null || old.count()>=max || !sameStackKind(old,stack)) return left;
        int moved=Math.min(left,max-old.count());
        inventory.setSlot(slot,selected,new Stack(old.item(),old.count()+moved,old.patch()));
        return left-moved;
    }

    /** Flush all changed columns after comparing their original sidecar bytes. */
    public boolean pendingArrowLand(){check();return arrows.pendingLands();}
    public void flush(int timestamp,Runnable beginWrite) throws IOException {
        flushEntityRows(timestamp,beginWrite);publishArrowLands();
    }
    private record EntityRows(Map<ChunkPos,ItemEntityAnvil.Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> after){}
    private void prepareEntityRows()throws IOException{
        snowballs.finishPendingDripleaf();snowballs.finishPendingPhysicalLand();mobs.finishPendingPhysicalFireballLand();
        finishDestroyedScoreHolders(); // pickups and committed late impacts before physical sidecar retirement
    }
    private EntityRows collectEntityRows()throws IOException{
        var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        boolean mixedOrder=mixedLooseOrderKnown(true);
        for (var pos : dirty) {
            var col=columns.get(pos);
            if (col==null) throw new IOException("dirty item column is not held");
            before.put(pos,col.saved);
            var rows=new ArrayList<>(col.untouched);
            if(mixedOrder){
                var ordered=new ArrayList<LooseTurn>();
                for(var item:inColumn(pos))if(!item.data.removed())ordered.add(new LooseTurn(item,null));
                for(var orb:orbs.residents(pos))if(!orb.orb.removed())ordered.add(new LooseTurn(null,orb));
                for(var r:fireworks.residents())if(r.column().equals(pos))ordered.add(new LooseTurn(r));
                for(var b:snowballs.residents())if(b.column().equals(pos))ordered.add(new LooseTurn(b));
                for(var b:mobs.fireballTurnOwner().residents())if(b.column().equals(pos))ordered.add(new LooseTurn(b));
                ordered.sort(java.util.Comparator.comparingInt(LooseTurn::section).thenComparingLong(LooseTurn::arrival));
                for(var row:ordered)rows.add(row.save());
            }else{
                for(var item:inColumn(pos))if(!item.data.removed())rows.add(item.save());
                rows.addAll(orbs.save(pos));
                rows.addAll(fireworks.save(pos));
                rows.addAll(snowballs.save(pos));
            }
            rows.addAll(arrows.save(pos));
            rows.addAll(mobs.save(pos,!mixedOrder));
            after.put(pos,List.copyOf(rows));
        }
        return new EntityRows(before,after);
    }
    /** Unforgeable actual live-owner image; the physical lease cannot
     * manufacture a new detached row map or borrow another store's receipt. */
    public static final class EntityCheckpointImages{
        private final LiveItemEntities source;
        private final EntityRows rows;
        private boolean claimed;
        private EntityCheckpointImages(LiveItemEntities source,EntityRows rows){this.source=source;this.rows=rows;}
        public boolean claim(ItemEntityAnvil store){
            source.check();if(claimed||source.storage!=store||source.hasEntityCheckpoint()||source.pendingTransfers)return false;
            claimed=true;
            for(var entry:rows.before().entrySet()){
                var col=source.columns.get(entry.getKey());
                if(col==null||col.saved!=entry.getValue()||!source.dirty.contains(entry.getKey()))return false;
            }
            return true;
        }
        public Map<ChunkPos,ItemEntityAnvil.Snapshot> before(){return Map.copyOf(rows.before());}
        public Map<ChunkPos,List<CompoundTag>> after(){return Map.copyOf(rows.after());}
    }
    /** Actual existing live entity owner selected by a peer-free mixed
     * periodic checkpoint. Capture is read-only; take dirty custody only
     * after all selected physical before-images have been prepared. */
    public static final class MixedEntityImages{
        private final LiveItemEntities source;
        private final String dimension;
        private final EntityRows rows;
        private final long epoch;
        private boolean begun,finished;
        private MixedEntityImages(LiveItemEntities source,String dimension,EntityRows rows){
            this.source=source;this.dimension=dimension;this.rows=rows;epoch=source.dirty.epoch;
        }
        public String dimension(){return dimension;}
        public boolean owns(ItemEntityAnvil storage){source.check();return source.storage==storage;}
        public Map<ChunkPos,ItemEntityAnvil.Snapshot> before(){return Map.copyOf(rows.before());}
        public Map<ChunkPos,List<CompoundTag>> after(){return Map.copyOf(rows.after());}
        public boolean current(){
            source.check();
            if(begun||finished||source.hasEntityCheckpoint()||source.mixedEntityEvents()||
                    epoch!=source.dirty.epoch||!source.dirty.equals(rows.before().keySet()))return false;
            for(var old:rows.before().entrySet()){
                var col=source.columns.get(old.getKey());if(col==null||col.saved!=old.getValue())return false;
            }
            return true;
        }
        public boolean begin(){
            if(!current())return false;
            source.dirty.begin();source.mixedEntity=this;begun=true;return true;
        }
        public void accept(calcite.world.SavedWorldStart.MixedEntityAccepted receipt)throws IOException{
            source.check();
            if(!begun||finished||source.mixedEntity!=this)throw new IOException("mixed entity owner no longer active");
            var saved=receipt.consume(this);
            if(!saved.keySet().equals(rows.before().keySet()))throw new IOException("mixed entity physical receipt keys differ");
            for(var old:rows.before().entrySet()){
                var col=source.columns.get(old.getKey());
                if(col==null||col.saved!=old.getValue()||!source.dirty.contains(old.getKey()))
                    throw new IOException("mixed entity physical receipt lost live column");
            }
            saved.forEach((at,value)->source.columns.get(at).saved=value);
            source.dirty.accept();source.mixedEntity=null;finished=true;
        }
        public void refuse(Throwable failure){
            source.check();
            if(!begun||finished)return;
            if(source.mixedEntity==this){source.dirty.refuse();source.mixedEntity=null;}
            if(failure!=null)source.entityCheckpointFailure=failure instanceof IOException io?io:new IOException("mixed entity publication failed",failure);
            finished=true;
        }
    }
    private MixedEntityImages mixedEntity;
    private boolean mixedEntityEvents(){
        if(pendingTransfers||pendingArrowLand()||!destroyedScoreHolders.isEmpty())return true;
        for(var column:columns.keySet())
            if(snowballs.pendingDripleafAt(column)||snowballs.pendingPhysicalLandAt(column)||mobs.pendingPhysicalFireballLandAt(column))return true;
        return false;
    }
    boolean mixedEntityAvailable(){check();return !hasEntityCheckpoint()&&!mixedEntityEvents()&&dirty.size()<=16;}
    MixedEntityImages captureMixedEntity(String dimension)throws IOException{
        check();if(!mixedEntityAvailable()||dirty.isEmpty())return null;
        // Do not finish any gameplay callbacks or transfers during read-only
        // mixed selection. Those keep the prior actual scalar path.
        return new MixedEntityImages(this,dimension,collectEntityRows());
    }

    private record EntityCheckpoint(EntityRows rows,calcite.world.SavedWorldStart.StockEntityCheckpoint receipt){}
    private EntityCheckpoint entityCheckpoint;
    private IOException entityCheckpointFailure;
    boolean hasEntityCheckpointWork(){check();return !dirty.isEmpty()||pendingTransfers||pendingArrowLand();}
    boolean beginEntityCheckpoint(calcite.world.SavedWorldStart save,String dimension,int timestamp,
            java.util.concurrent.ExecutorService lane)throws IOException{
        check();if(entityCheckpoint!=null||entityCheckpointFailure!=null||dirty.isEmpty()||dirty.size()>16
                ||pendingTransfers||pendingArrowLand())return false;
        prepareEntityRows();
        if(dirty.isEmpty()||dirty.size()>16||pendingTransfers||pendingArrowLand())return false;
        var rows=collectEntityRows();
        var receipt=save.beginStockEntityCheckpoint(dimension,storage,new EntityCheckpointImages(this,rows),timestamp,lane).orElse(null);
        if(receipt==null)return false;
        dirty.begin();entityCheckpoint=new EntityCheckpoint(rows,receipt);return true;
    }
    /** A saved baseline is replaced only after the actual physical write.
     * Dirty additions even to already-dirty columns are retained in a second
     * generation. Every direct save/unload still drains this earlier cut. */
    boolean collectEntityCheckpoint(calcite.world.SavedWorldStart save,boolean wait)throws IOException{
        check();if(mixedEntity!=null)throw new IOException("mixed entity checkpoint still publishing");
        if(entityCheckpointFailure!=null)throw new IOException("stock entity checkpoint failed",entityCheckpointFailure);
        var held=entityCheckpoint;if(held==null)return true;
        if(!wait&&!held.receipt().done())return false;
        try{
            var saved=held.receipt().await();
            if(!saved.keySet().equals(held.rows().before().keySet()))throw save.fenceStockEntityWrite(new IOException("stock entity checkpoint result keys changed"));
            for(var old:held.rows().before().entrySet()){
                var col=columns.get(old.getKey());
                if(col==null||col.saved!=old.getValue()||!dirty.contains(old.getKey()))
                    throw save.fenceStockEntityWrite(new IOException("stock entity checkpoint lost its live column"));
            }
            saved.forEach((at,value)->columns.get(at).saved=value);
            dirty.accept();
            try{held.receipt().finish(true);}
            catch(IOException lost){throw save.fenceStockEntityWrite(lost);}
            return true;
        }catch(IOException|RuntimeException|Error failure){
            try{held.receipt().finish(false);}catch(IOException|RuntimeException refused){failure.addSuppressed(refused);}
            dirty.refuse();
            entityCheckpointFailure=failure instanceof IOException io?io:new IOException("stock entity checkpoint result failed",failure);
            throw failure;
        }finally{entityCheckpoint=null;}
    }
    boolean hasEntityCheckpoint(){return entityCheckpoint!=null||entityCheckpointFailure!=null||mixedEntity!=null;}
    /** Physical entity-sidecar transaction only; its caller owns that fence. */
    void flushEntityRows(int timestamp,Runnable beginWrite)throws IOException{
        check();if(hasEntityCheckpoint())throw new IOException("earlier entity checkpoint requires its world collector");
        prepareEntityRows();
        if(dirty.isEmpty())return;
        var rows=collectEntityRows();
        var saved=storage.write(rows.before(),rows.after(),timestamp,beginWrite);
        saved.forEach((pos,snapshot)->columns.get(pos).saved=snapshot);
        dirty.clear();pendingTransfers=false;
    }
    void publishArrowLands()throws IOException{
        check();
        if(!dirty.isEmpty())throw new IllegalStateException("arrow source sidecar must commit before its landing receipt");
        // The admitted source sidecar is physically committed. The isolated
        // same-column listener has its own checked durable receipt; a known
        // refusal retains it for retry without re-running the hit or sound.
        arrows.publishLands();
    }
    public boolean pendingTransfers(){check();return pendingTransfers;}
    public Set<ChunkPos> loadedColumns(){check();return Set.copyOf(columns.keySet());}
    public boolean hasColumnsOutside(Set<ChunkPos> held){
        check();return columns.keySet().stream().anyMatch(p->!held.contains(p));
    }
    /** Release read-only physical frame lifetimes on level shutdown, including failed drains. */
    void detachFrameMaps(){
        check();
        for(var column:columns.values())for(var run:column.fixedMaps)leaveFrameMap.accept(run.frame);
    }
    /** Call after a successful flush before retiring a terrain column. */
    public void unload(ChunkPos pos) {
        check();
        if (dirty.contains(pos)||arrows.pendingLandAt(pos)||snowballs.pendingDripleafAt(pos)||snowballs.pendingPhysicalLandAt(pos)||mobs.pendingPhysicalFireballLandAt(pos)) throw new IllegalStateException("item column still has unsaved changes or landing receipt");
        var removed=columns.remove(pos);
        rankedFullExits.remove(pos);
        if (removed!=null) {
            keptLocalColumns.remove(pos);
            fixedMapColumns.remove(pos);
            belowWorldCushionColumns.remove(pos);
            headlessCushionColumns.remove(pos);
            headlessFrameColumns.remove(pos);
            headlessPaintingColumns.remove(pos);
            mixedHangingColumns.remove(pos);
            savedCreakingColumns.remove(pos);
            if(removed.frameIndex!=null)for(var frame:removed.frameIndex.views()){
                fixedFrameUuids.remove(frame.uuid());
                if(frame.mapStack()!=null)leaveFrameMap.accept(frame);
            }
            var group=itemColumns.remove(pos);
            if(group!=null)for(var item:group.values())if(items.remove(item.uuid,item))thrownItemIds.remove(item.uuid);
            orbs.unload(pos);fireworks.unload(pos);snowballs.unload(pos);arrows.unload(pos);mobs.unload(pos);
        }
    }
    private Optional<Item> parse(CompoundTag root, ChunkPos expected) throws IOException {
        var f=root.children();
        if (!new StringTag("minecraft:item").equals(f.get("id")))return Optional.empty();
        // The native stock constructor runs before discarding an absent Item stack.
        // Its unshared body RNG dies with it. Do not infer the same rejection from
        // our narrower stack codec's INVALID/UNSUPPORTED projections.
        if(itemBodySeeds!=null&&!f.containsKey("Item")){
            int rejected=ids.getAsInt();if(rejected<0)throw new IOException("invalid rejected item identity");
            itemBodySeeds.applyAsLong(rejected);return Optional.empty();
        }
        if (!(f.get("Item") instanceof CompoundTag stack))return Optional.empty();
        var decoded=StockItemData.fromOwnedStockPlay(stack);
        var pos=savedPosition(f.get("Pos")); var vel=savedMotion(f.get("Motion"));
        UUID uuid=uuid(f.get("UUID"));
        if (decoded.status()!=StockItemData.Read.DecodedStatus.OK || decoded.stack()==null || pos==null || vel==null
                || uuid==null || !columnOf(pos).equals(expected)) return Optional.empty();
        int id=ids.getAsInt(); if (id<0) throw new IOException("invalid loaded item entity ID");
        // A native load calls made, not new; saved UUID and finite rotation then override the body.
        boolean savedEscape=false,waterCandidate=false,lavaCandidate=false,webCandidate=false,honeyCandidate=false,cactusCandidate=false,fireCandidate=false;
        boolean gravity=EntityNumbers.byteOr(f.get("NoGravity"),0)!=0;
        ItemBodyRandom birth=itemBodySeeds==null?null:ItemBodyRandom.made(itemBodySeeds.applyAsLong(id),false);
        boolean canonical=StockSavedItemConstructor.canonical(root,decoded.stack());
        if(constructorReservations!=null&&constructorReservations.precise()){
            boolean honeyRoot=canonical||StockSavedItemConstructor.canonicalHoney(root,decoded.stack());
            boolean wet=canonical&&world.nativeItemWater(pos,vel,gravity,true)!=null;
            boolean lava=canonical&&!wet&&StockSavedItemConstructor.plainLavaResistant(decoded.stack())
                    &&world.nativeItemLava(pos,vel,gravity,true)!=null;
            var wanted=gravity?vel:new Vec3(vel.x(),vel.y()-.04,vel.z());
            boolean web=canonical&&!wet&&!lava&&world.nativeItemWeb(box(pos),pos,wanted,((DoubleTag)f.get("fall_distance")).value(),false,true)!=null;
            boolean honey=honeyRoot&&!wet&&!lava&&!web&&world.nativeItemHoney(box(pos),pos,wanted,((DoubleTag)f.get("fall_distance")).value(),gravity,true)!=null;
            // Cheap negative terrain probe precedes component and damaged-row
            // checks. Admission never commits cache reads or damage.
            boolean cactus=!wet&&!lava&&!web&&!honey&&f.get("Health") instanceof ShortTag health&&health.value()>0&&health.value()<=5
                    &&world.nativeItemCactus(box(pos),pos,wanted,health.value(),gravity,true)!=null
                    &&StockSavedItemConstructor.cactus(root,decoded.stack());
            // Initial eligibility is still an already admitted canonical
            // ordinary root, not a generic burning/damaged cold constructor.
            boolean fire=canonical&&!wet&&!lava&&!web&&!honey&&!cactus&&
                    world.nativeItemFire(box(pos),pos,wanted,0,5,gravity,true)!=null&&StockSavedItemConstructor.plainDamage(decoded.stack());
            if(wet||lava||web||honey||cactus||fire||canonical&&world.savedItemEscapeCandidate(pos)){
                var seed=takeSelectedConstructor(id);
                if(seed.isPresent()){birth=ItemBodyRandom.made(seed.getAsLong(),false);savedEscape=true;waterCandidate=wet;lavaCandidate=lava;webCandidate=web;honeyCandidate=honey;cactusCandidate=cactus;fireCandidate=fire;}
            }
        }
        var rotation=ResidentRotation.load(f.get("Rotation"),birth==null?ResidentRotation.ZERO:new ResidentRotation(birth.yaw(),0));
        boolean ground=EntityNumbers.byteOr(f.get("OnGround"),0)!=0;
        var loaded=new Item(id,uuid,root,DroppedItem.read(root,stack),pos,vel,rotation,gravity,ground,birth==null?null:birth.random());
        loaded.savedEscapeSeed=savedEscape;loaded.nativeWaterCandidate=waterCandidate;loaded.nativeLavaCandidate=lavaCandidate;loaded.nativeWebCandidate=webCandidate;loaded.nativeHoneyCandidate=honeyCandidate;loaded.nativeCactusCandidate=cactusCandidate;loaded.nativeFireCandidate=fireCandidate;
        loaded.nativeLidCandidate=canonical;
        loaded.nativeSlimeContactCandidate=canonical||StockSavedItemConstructor.slimeCold(root,decoded.stack())
                &&world.nativeItemSlimeCold(pos,vel,ground);
        loaded.nativeShelfContactCandidate=canonical||StockSavedItemConstructor.shelfCold(root,decoded.stack())
                &&world.nativeItemShelfCold(pos,vel,ground);
        loaded.thrownGroundCandidate=loaded.data.thrower()!=null&&StockSavedItemConstructor.thrownGround(root,decoded.stack());
        loaded.nativeReadCandidate=loaded.nativeLidCandidate&&!gravity;
        var target=StockLockedMapDelivery.explorerTarget(decoded.stack());
        if(target!=null)loaded.explorerOrigin=new ExplorerOriginReceipt(target);
        return Optional.of(loaded);
    }
    private static int maximum(CompoundTag tag) {
        var decoded=StockItemData.fromOwnedStockPlay(tag);
        return decoded.stack()==null ? 1 : maximum(decoded.stack());
    }
    private static int maximum(Stack stack) {
        return ScalarItemStacks.builtin().effective(stack,Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
    }
    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z())
                && Math.abs(v.x())<=30_000_000 && Math.abs(v.z())<=30_000_000 && Math.abs(v.y())<=20_000_000;
    }
    private static ChunkPos columnOf(Vec3 p) { return ChunkPos.containing(p.x(),p.z()); }
    private static Aabb box(Vec3 p) { return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125); }
    private static boolean near(Vec3 a,Vec3 b,double xz,double y) {
        return Math.abs(a.x()-b.x())<xz && Math.abs(a.z()-b.z())<xz && Math.abs(a.y()-b.y())<y;
    }
    private static ListTag vector(Vec3 v) {
        return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));
    }
    static Vec3 strictSavedVector(Tag tag) {
        if (!(tag instanceof ListTag l) || l.elementType()!=6 || l.elements().size()!=3) return null;
        var v=new Vec3(((DoubleTag)l.elements().get(0)).value(),((DoubleTag)l.elements().get(1)).value(),
                ((DoubleTag)l.elements().get(2)).value());
        return finite(v)?v:null;
    }
    /** Body.load accepts numeric arrays as well as the canonical saved double list. */
    static Vec3 savedPosition(Tag tag) {
        Vec3 pos = switch (tag) {
            case ByteArrayTag array -> {
                byte[] axes = array.value();
                yield axes.length < 3 ? null : new Vec3(axes[0],axes[1],axes[2]);
            }
            case IntArrayTag array -> {
                int[] axes = array.value();
                yield axes.length < 3 ? null : new Vec3(axes[0],axes[1],axes[2]);
            }
            case LongArrayTag array -> {
                long[] axes = array.value();
                yield axes.length < 3 ? null : new Vec3(axes[0],axes[1],axes[2]);
            }
            case null, default -> strictSavedVector(tag);
        };
        return pos != null && finite(pos) ? pos : null;
    }

    static Vec3 savedMotion(Tag tag) {
        return SavedBodyMotion.load(tag,SavedBodyMotion.REST);
    }

    static IntArrayTag uuidTag(UUID id) {
        long a=id.getMostSignificantBits(), b=id.getLeastSignificantBits();
        return new IntArrayTag(new int[]{(int)(a>>32),(int)a,(int)(b>>32),(int)b});
    }
    static UUID uuid(Tag tag) {
        if (!(tag instanceof IntArrayTag a) || a.value().length!=4) return null;
        int[] n=a.value();
        return new UUID((long)n[0]<<32|Integer.toUnsignedLong(n[1]),(long)n[2]<<32|Integer.toUnsignedLong(n[3]));
    }
}

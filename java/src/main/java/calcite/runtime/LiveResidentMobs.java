package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AnimalGrowth;
import calcite.game.BlockPos;
import calcite.game.CombatRules;
import calcite.game.MobEffects.Kind;
import calcite.game.EntityNumbers;
import calcite.game.SheepGrazing;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.PlayEquipmentPackets;
import calcite.world.StockItemData;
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
    record Type(double width,double height,float health,boolean flying,double babyWidth,double babyHeight,int trackingChunks) {
        Type(double width,double height,float health,boolean flying,double babyWidth,double babyHeight) {
            this(width,height,health,flying,babyWidth,babyHeight,10);
        }
        Type(double width,double height,float health,boolean flying,int trackingChunks) {
            this(width,height,health,flying,width,height,trackingChunks);
        }
        boolean visible(Vec3 p,Vec3 viewer,int viewChunks){
            int reach=Math.min(trackingChunks,viewChunks)*16;
            double dx=viewer.x()-p.x(),dz=viewer.z()-p.z();
            return viewChunks>=0&&dx*dx+dz*dz<=reach*reach;
        }
    }
    private static final Map<String,Type> TYPES=Map.of(
            "minecraft:cow",new Type(.9f,1.4f,10,false,.45f,.7f),
            "minecraft:mooshroom",new Type(.9f,1.4f,10,false,.45f,.7f),
            "minecraft:pig",new Type(.9f,.9f,10,false,.45f,.45f),
            "minecraft:sheep",new Type(.9f,1.3f,8,false,.45f,.65f),
            "minecraft:chicken",new Type(.4f,.7f,4,false,.3f,.4f),
            "minecraft:zombie",new Type(.6f,1.95f,20,false,.49f,.98f,8),
            "minecraft:blaze",new Type(.6f,1.8f,20,true,8));
    record RabbitView(int type,float width,float height,float eyes) {}
    record View(int entity,UUID uuid,String type,Vec3 position,Vec3 velocity,float yaw,float pitch,float headYaw,boolean ground,
                float health,boolean noGravity,byte flags,byte sharedFlags,int color,boolean sheared,boolean ageLocked,boolean baby,long hearts,long grazing,
                long growthSequence,List<AnimalGrowth.Particle> growthParticles,
                long eggSequence,LiveItemEntities.ResidentSound eggSound,long hurtSequence,
                Appearance appearance,Presentation presentation,boolean charged,int mushroomType,RabbitView rabbit,int slimeSize,List<calcite.wire.PlayEquipmentPackets.Slot> equipment,
                ResidentDamageEffects.EffectView effects,long sunWearSequence,long sunBreakSequence,
                List<PlayEquipmentPackets.Slot> beforeSunWear,int air,long drownSequence,long drownDamageSequence,int frozenTicks,long groundSwingSequence) {}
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
            return passiveItemName(name);
        }
        private static Tag passiveItemName(Tag name) {
            var styled=StockItemLabel.project(name);
            if(styled==null||styled.error()!=null||styled.tag()==null)return null;
            // Reuse the stock item codec's native component map order,
            // including on hydration; semantic tag equality alone is
            // not enough for exact metadata bytes.
            try{return new StockItemLabel(styled.tag()).saved();}
            catch(IllegalArgumentException outside){return null;}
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
    record Target(int entity,UUID uuid,String type,Vec3 position,Aabb box,float health,int color,boolean sheared,
                  boolean baby) {}
    enum HitKind { ORDINARY, FALL, VOID, ON_FIRE, HOT_FLOOR, DROWN, CACTUS, FREEZE, MAGIC, WITHER, SNOWBALL, CREATIVE_SNOWBALL, FIREBALL, CREATIVE_FIREBALL;
        boolean environmental(){return this==FALL||this==VOID||this==ON_FIRE||this==HOT_FLOOR||this==DROWN||this==CACTUS||this==FREEZE||this==MAGIC||this==WITHER;}
        boolean fireball(){return this==FIREBALL||this==CREATIVE_FIREBALL;}
        boolean thrown(){return this==SNOWBALL||this==CREATIVE_SNOWBALL||fireball();}
        boolean creative(){return this==CREATIVE_SNOWBALL||this==CREATIVE_FIREBALL;}
    }
    record Strike(Target target,float incoming,float offered,float accepted,double push,float dealt,CombatRules.HitResult timing,
                  HitKind kind,boolean recentPlayer,boolean jockey,int nextFire,float absorptionAfter) {boolean burning(){return nextFire>0;}}
    record Attack(long serial,int attacker,UUID target,Vec3 position,float damage,int fireTicks,int directEntity,
                  UUID residentAttacker,Vec3 projectileMotion) {}
    private record ResidentAttack(int target,Vec3 source,float damage) {}
    record Death(int entity,UUID uuid) {}
    record Spawn(int entity,UUID uuid,String type,Vec3 position,float yaw,int color,boolean baby,String variant,boolean ground,
                 calcite.world.StockFarmSpawn farm, calcite.world.StockZombieSpawn zombie, calcite.world.StockMobSpawn blaze,ResidentBodyRandom birth) {
        Spawn(int entity,UUID uuid,String type,Vec3 position,float yaw,int color,boolean baby,String variant,boolean ground,
                 calcite.world.StockFarmSpawn farm,calcite.world.StockZombieSpawn zombie,calcite.world.StockMobSpawn blaze){
            this(entity,uuid,type,position,yaw,color,baby,variant,ground,farm,zombie,blaze,null);
        }
        Spawn(int entity,UUID uuid,String type,Vec3 position,float yaw,int color,boolean baby,String variant,boolean ground){
            this(entity,uuid,type,position,yaw,color,baby,variant,ground,null,null,null);
        }
    }
    record Player(int entity,Vec3 position,Aabb box,int mainHand,int offHand,float eyes,ResidentHostileSight sight,
                  String scoreboardName,boolean inLevel) {}
    record SpawnDensity(String type,Vec3 position) {}
    private static final class Mob {
        // Identity established on actual admission, not re-created for a turn.
        MobSlot slot;
        final int id;final UUID uuid;final String name;final Type type;final CompoundTag original;
        // Tag tests are read-only today. Lazily validate the immutable
        // saved membership once for a selected body, not every command.
        private Set<String> selectorTags;
        private boolean selectorTagsMalformed;
        Set<String> selectorTags(){
            if(selectorTags!=null||selectorTagsMalformed)return selectorTags;
            var raw=original.children().get("Tags");
            if(raw==null)return selectorTags=Set.of();
            if(!(raw instanceof ListTag list)||list.elements().size()>1024){selectorTagsMalformed=true;return null;}
            var tags=new HashSet<String>();
            for(var entry:list.elements()){
                if(!(entry instanceof StringTag text)){selectorTagsMalformed=true;return null;}
                tags.add(text.value());
            }
            return selectorTags=tags;
        }
        int color;boolean sheared;
        final ResidentCombatAttributes.Absorption absorption;
        int mushroomType;
        StockSavedSlime slime;
        StockSavedRabbit rabbit;
        int lastLightningBolt=-1;
        Tag mushroomStewEffects;
        final AnimalGrowth growth;
        final boolean zombieBaby;
        List<calcite.wire.PlayEquipmentPackets.Slot> equipment;
        Set<String> droppedSlots=Set.of();
        // Fully projected ordinary saved head armor only. Unknown/legacy head content
        // remains protected and untouched, rather than writing a partial item projection.
        Stack sunHead;
        boolean headCovered,sunHeadChanged;
        CompoundTag sunHeadSaved;
        long sunWearSequence,sunBreakSequence;
        List<PlayEquipmentPackets.Slot> beforeSunWear;
        final java.util.random.RandomGenerator growthRandom;
        ResidentLookControl look;
        final java.util.random.RandomGenerator despawnRandom;
        final boolean nativeBodyRandom;
        final SheepGrazing grazing;
        final Appearance appearance;
        Presentation presentation;
        boolean namedPersistent,visualFireShown;
        final String chickenEgg;
        final boolean jockey,noGravity,invulnerable;
        final byte flags;
        WorldgenRandom.Legacy sheepRandom;
        Vec3 pos,velocity;float yaw,pitch,health;boolean ground;int age,death,hurtTime,invulnerableTime,wander,noAction,mateTicks,eggTime;
        int damageCooldown,fireTicks,portalCooldown;
        WorldgenRandom.Legacy voidRandom;
        ResidentIdleAmbient voidAmbient;
        ResidentIdleAmbient.Kind voidVoice;
        boolean voidStriking;
        // The canonical short saved fire lane can never reach an on_fire
        // damage pulse. Any different incoming fire or unknown turn retires
        // its private constructor/ambient stream before new side effects.
        int shortBurnExpected=-1,extinguishCooldown;
        boolean shortBurnTurn,lateRainFireShown;
        // Native dry ground-zombie ignite_for_ticks runs after the
        // shared ON_FIRE flag was settled in Entity.baseTick.
        boolean lateGroundZombieSunIgnition;
        final ResidentDamageEffects wards;
        final ResidentMotionEffects motionEffects;
        boolean motionEffectsLost;
        ResidentDamageEffects.EffectView effects=ResidentDamageEffects.EffectView.NONE;
        ResidentProtection protection;
        double fallDistance;final ResidentAttributes.Fall landing;
        // Native Living movement emission is transient; never restart a clock after an unproved move.
        float moveEmissionDistance,nextEmissionStep=1F;
        boolean movementEmissionLost;
        boolean nativeShallowWater,nativeCorpseWater;float shallowWaterDistance,corpseWaterDistance;
        int air=300;boolean airObserved;
        long drownSequence,drownDamageSequence;
        WorldgenRandom.Legacy breathingRandom;
        ResidentIdleAmbient breathingAmbient;ResidentIdleAmbient.Kind breathingKind;
        boolean breathingWet,breathingTurn,breathingStriking,breathingBubble,dryBreathingSource;
        void retireBreathing(){breathingRandom=null;breathingTurn=false;}
        WorldgenRandom.Legacy cactusRandom;
        ResidentIdleAmbient cactusAmbient;
        ResidentIdleAmbient.Kind cactusKind;
        float cactusExpectedHealth;
        boolean cactusStriking;
        void retireCactus(){cactusRandom=null;}
        WorldgenRandom.Legacy hotFloorRandom;
        ResidentIdleAmbient hotFloorAmbient;
        ResidentIdleAmbient.Kind hotFloorKind;
        float hotFloorExpectedHealth;
        boolean hotFloorStriking;
        void retireHotFloor(){hotFloorRandom=null;}
        WorldgenRandom.Legacy oreStepRandom;
        ResidentIdleAmbient oreStepAmbient;
        ResidentIdleAmbient.Kind oreStepKind;
        void retireOreStep(){oreStepRandom=null;}
        int frozenTicks;boolean frozenObserved;
        WorldgenRandom.Legacy freezeRandom;
        ResidentIdleAmbient freezeAmbient;ResidentIdleAmbient.Kind freezeKind;
        float freezeExpectedHealth;
        boolean freezeStriking;
        void retireFreeze(){freezeRandom=null;}

        long pushAdmission;
        Vec3 pendingLid=new Vec3(0,0,0);
        boolean pendingLidMove;
        long pistonTime=Long.MIN_VALUE;
        Vec3 pistonDeltas=new Vec3(0,0,0);
        // Body.stuck is transient; native body NBT never retains this multiplier.
        LiveItemEntities.ResidentStuck stuck=LiveItemEntities.ResidentStuck.NONE;
        ResidentCombatAttributes.Defense equippedDefense,defense;
        final double followRange,temptRange;
        final float attackDamage;
        final ResidentMeleeReach meleeReach;
        final StockLanding.Impulse impulse;
        float lastHurt;
        UUID lastPlayer,lastLivingAttacker;int playerMemory,ticksSinceAttack;
        long hearts,grazes,growthSequence,eggSequence,hurtSequence;UUID mate;
        List<AnimalGrowth.Particle> growthParticles=List.of();
        LiveItemEntities.ResidentSound eggSound;
        double dx,dz;
        UUID target;
        final calcite.world.StockMobHome home;
        int retaliationStamp;
        boolean retaliating;
        // A native alert's setTarget is not the start of a TargetGoal.
        boolean externallyAlerted;
        // A player selected by the existing ordinary zombie nearest goal,
        // not a target merely assigned by hurt-by or an ally's alert.
        boolean nearestPlayerGoal;
        ResidentIdleAmbient ambient;
        ResidentIdleAmbient.Kind ambientKind;
        // Selected production receipt only for the continuous canonical
        // saved idle baseTick. Never use it for AI, growth, death, shearing
        // or any of the existing unproved legacy body random consumers.
        WorldgenRandom.Legacy savedAmbientRandom;
        Vec3 stockChickenGiftAt;
        WorldgenRandom.Legacy.State terminalFarmDeathRandom;
        StockFloatGoal.State floatGoal;
        boolean floatWet,floatBoundary;
        BlockPos floatSupport;
        Vec3 floatSupportAnchor;
        FarmBankSupport farmBank;
        StockDryStroll.State dryStroll;
        StockSheepEat.State sheepEat;
        StockSheepTravel sheepTravel;
        StockPigStroll.State pigStroll; // shared ordinary dry farm Stroll; historical field name
        FarmLookRoster farmLookRoster,motionObserver;
        boolean farmTempt; // exact shared lower goals after a true current-player temptation transition
        StockFollowParent nativeParent;
        List<ParentTerracePeer> parentTerracePeers;
        StockAirBreed airBreed;
        StockGroundBreed groundBreed;
        StockChickenTravel chickenTravel;
        void retireFloat(){
            if(floatGoal!=null&&floatGoal.navigation()!=null){path.clear();pathTarget=null;nativeGroundEntityPath=false;stockEntityPath=false;}
            floatGoal=null;floatWet=false;floatBoundary=false;floatSupport=null;floatSupportAnchor=null;
        }
        void retireSavedAmbient(){
            retireFloat();dryStroll=null;farmBank=null;
            if(groundZombie!=null){
                attackDelay=Math.max(attackDelay,groundZombie.untilAttack()+1);groundZombie=null;
                ambientUnproved=true;path.clear();pathTarget=null;nativeGroundEntityPath=false;stockEntityPath=false;
            }
            if(sheepEat!=null){sheepEat=null;ambientUnproved=true;}
            if(sheepTravel!=null){sheepTravel=null;farmStrollJump=StockGroundMotion.Jump.REST;ambientUnproved=true;path.clear();pathTarget=null;nativeGroundEntityPath=false;stockEntityPath=false;}
            if(pigStroll!=null){pigStroll=null;farmStrollJump=StockGroundMotion.Jump.REST;farmTempt=false;ambientUnproved=true;path.clear();nativeGroundEntityPath=false;stockEntityPath=false;pathTarget=null;}
            if(nativeParent!=null){nativeParent=null;parentTerracePeers=null;farmStrollJump=StockGroundMotion.Jump.REST;ambientUnproved=true;path.clear();nativeGroundEntityPath=false;stockEntityPath=false;pathTarget=null;}
            if(airBreed!=null){airBreed=null;ambientUnproved=true;}
            if(groundBreed!=null){groundBreed=null;ambientUnproved=true;path.clear();nativeGroundEntityPath=false;stockEntityPath=false;pathTarget=null;}
            if(blazeGround!=null){blazeGround=null;ambientUnproved=true;path.clear();nativeGroundEntityPath=false;stockEntityPath=false;pathTarget=null;}
            if(chickenTravel!=null){chickenTravel=null;farmStrollJump=StockGroundMotion.Jump.REST;ambientUnproved=true;path.clear();pathTarget=null;nativeGroundEntityPath=false;stockEntityPath=false;}
            if(savedAmbientRandom!=null){savedAmbientRandom=null;ambientUnproved=true;}
            shortBurnExpected=-1;shortBurnTurn=false;
        }
        // A body whose previous alive turn was outside the proven idle
        // scope may not restart a partly unknown native timer/RNG stream.
        boolean ambientUnproved;
        UUID alert; Vec3 alertAt;
        ResidentAttack pendingResidentAttack;
        int repath,attackDelay;
        StockZombieMeleeGoal airborneMelee;
        boolean airborneMeleeLost;
        StockGroundZombieChase.State groundZombie;
        long groundSwingSequence;
        final LiveBlazeBehavior blaze;
        StockBlazeAir.State blazeAir;
        StockBlazeGround.State blazeGround;
        boolean blazeRunning;
        WorldgenRandom.Legacy aiRandom;
        int panicTicks, targetScan, unseen;
        UUID parent;
        int parentRecalc;
        long parentRequests;
        BlockPos pathTarget;
        boolean stockEntityPath,nativeGroundEntityPath;
        StockGroundFollow groundFollow;
        StockGroundFollow.Fence groundFollowFence;
        StockGroundMotion.Voice groundMotion;
        StockGroundMotion.Jump groundJump=StockGroundMotion.Jump.REST;
        StockGroundMotion.Jump farmStrollJump=StockGroundMotion.Jump.REST;
        float groundMotionEntryYaw;
        final ResidentTemptGoal tempt;
        Vec3 wanderTarget,panicTarget;
        ArrayDeque<calcite.game.BlockPos> path=new ArrayDeque<>();
        Mob(int id,UUID uuid,String name,Type type,CompoundTag original,Vec3 pos,Vec3 velocity,float health,int color,ResidentBodyRandom birth){
            this.id=id;this.uuid=uuid;this.name=name;this.type=type;this.original=original;
            this.pos=pos;this.velocity=velocity;this.color=color;
            if(original.children().get("Air") instanceof ShortTag a&&a.value()>=-19&&a.value()<=300)air=a.value();
            home=hostile()?calcite.world.StockMobHome.read(original):null;
            growth=StockSavedRabbit.ID.equals(name)?StockSavedRabbit.growth(original.children()):AnimalGrowth.readFields(original).orElse(null);
            tempt=growth==null?null:new ResidentTemptGoal(name.equals("minecraft:pig"));
            zombieBaby=name.equals("minecraft:zombie")&&EntityNumbers.byteOr(original.children().get("IsBaby"),0)!=0;
            equipment=readEquipment(original);
            if(name.equals("minecraft:zombie")){
                headCovered=savedHeadCover(original);
                for(var slot:equipment)if(slot.kind()==Equipment.HEAD&&stockSunHelmet(slot.stack()))sunHead=slot.stack();
            }
            protection=ResidentProtection.read(original);
            meleeReach=name.equals("minecraft:zombie")?ResidentMeleeReach.from(original):ResidentMeleeReach.DEFAULT;
            nativeBodyRandom=birth!=null;
            var shared=birth==null?null:WorldgenRandom.Legacy.fromState(birth.state());
            growthRandom=growth==null?null:shared!=null?shared:new Random(uuid.getMostSignificantBits());
            despawnRandom=shared!=null?shared:growthRandom==null?new Random(uuid.getMostSignificantBits()):growthRandom;
            grazing=name.equals("minecraft:sheep")?new SheepGrazing():null;
            if(grazing!=null)sheepRandom=shared!=null?shared:new WorldgenRandom.Legacy(uuid.getLeastSignificantBits());
            sheared=grazing!=null&&EntityNumbers.byteOr(original.children().get("Sheared"),0)!=0;
            var fields=original.children();
            mushroomType=name.equals("minecraft:mooshroom")&&fields.get("Type") instanceof StringTag t
                    &&t.value().equals("brown")?1:0;
            mushroomStewEffects=name.equals("minecraft:mooshroom")
                    ?calcite.world.SavedMooshroomStew.read(fields.get("stew_effects")):null;
            flags=(byte)((EntityNumbers.byteOr(fields.get("NoAI"),0)!=0?1:0)
                    |(EntityNumbers.byteOr(fields.get("LeftHanded"),0)!=0?2:0));
            hurtTime=EntityNumbers.shortOr(fields.get("HurtTime"),0);
            lastPlayer=calcite.game.EntityUuids.read(fields.get("last_hurt_by_player"));
            playerMemory=EntityNumbers.intOr(fields.get("last_hurt_by_player_memory_time"),0);
            lastLivingAttacker=calcite.game.EntityUuids.read(fields.get("last_hurt_by_mob"));
            ticksSinceAttack=EntityNumbers.intOr(fields.get("ticks_since_last_hurt_by_mob"),0);
            var impactAt=SavedBodyMotion.vector(fields.get("current_explosion_impact_pos"));
            int impulseGrace=EntityNumbers.intOr(fields.get("current_impulse_context_reset_grace_time"),0);
            impulse=impactAt!=null||impulseGrace!=0?new StockLanding.Impulse(impactAt,impulseGrace):null;
            boolean blazeType=name.equals("minecraft:blaze");
            var attributes=ResidentCombatAttributes.read(original,name,type.health());
            absorption=attributes.absorption();
            followRange=attributes.follow();temptRange=attributes.tempt();attackDamage=(float)attributes.damage();
            equippedDefense=attributes.equipped();defense=attributes.beforeGear();
            landing=ResidentAttributes.fall(original);
            fallDistance=switch(fields.get("fall_distance")){
                case DoubleTag n->n.value();case FloatTag n->n.value();case LongTag n->n.value();
                case null, default->EntityNumbers.intOr(fields.get("fall_distance"),0);
            };
            noGravity=EntityNumbers.byteOr(fields.get("NoGravity"),0)!=0;
            invulnerable=EntityNumbers.byteOr(fields.get("Invulnerable"),0)!=0;
            invulnerableTime=EntityNumbers.intOr(fields.get("invulnerable_time"),0);
            portalCooldown=ResidentBodyTimers.portal(original);
            fireTicks=Math.max(0,EntityNumbers.shortOr(fields.get("Fire"),0));
            frozenTicks=fields.get("TicksFrozen") instanceof IntTag ft&&ft.value()>=0&&ft.value()<=140?ft.value():0;
            wards=ResidentDamageEffects.read(fields.get("active_effects"));
            motionEffects=ResidentMotionEffects.read(fields.get("active_effects"));
            if(wards!=null)effects=wards.effectView();
            appearance=Appearance.load(name,fields);
            chickenEgg=appearance==null?null:appearance.egg();
            jockey=chickenEgg!=null&&EntityNumbers.byteOr(fields.get("IsChickenJockey"),0)!=0;
            presentation=Presentation.load(fields);
            blaze=name.equals("minecraft:blaze")?new LiveBlazeBehavior():null;
            aiRandom=shared!=null?shared:new WorldgenRandom.Legacy(uuid.getLeastSignificantBits() ^ uuid.getMostSignificantBits());
            float cap=(float)defense.maxHealth();
            this.health=SavedPlayerPosition.number(fields.get("Health"))==null?cap:Math.min(health,cap);
            if(chickenEgg!=null)eggTime=EntityNumbers.intOr(fields.get("EggLayTime"),birth!=null?birth.eggTime():6000+growthRandom.nextInt(6000));
        }
        private ChunkPos currentColumn;
        ChunkPos column(){
            int x=((int)Math.floor(pos.x()))>>4,z=((int)Math.floor(pos.z()))>>4;
            if(currentColumn==null||currentColumn.x()!=x||currentColumn.z()!=z)currentColumn=new ChunkPos(x,z);
            return currentColumn;
        }
        void endTurn(){if(impulse!=null)impulse.endTick();health=Math.min(health,(float)defense.maxHealth());if(absorption!=null)absorption.keep();}
        boolean hostile(){return slime!=null||name.equals("minecraft:zombie")||name.equals("minecraft:blaze");}
        boolean noAi(){return (flags&1)!=0;}
        boolean protectsFromOrdinaryDamage(){return invulnerable||invulnerableTime>0;}
        boolean baby(){return zombieBaby||growth!=null&&growth.baby();}
        static List<calcite.wire.PlayEquipmentPackets.Slot> readEquipment(CompoundTag saved){
            if(!(saved.children().get("equipment") instanceof CompoundTag gear))return List.of();
            var out=new ArrayList<calcite.wire.PlayEquipmentPackets.Slot>();
            for(var slot:calcite.game.PlayerInventory.Equipment.values())
                if(gear.children().get(slot.saveKey()) instanceof CompoundTag item){
                    var read=calcite.world.StockItemData.fromOwnedStockPlay(item);
                    if(read.stack()!=null&&!read.partial())out.add(new calcite.wire.PlayEquipmentPackets.Slot(slot,read.stack()));
                }
            return List.copyOf(out);
        }
        boolean canBreed(){return health>0&&growth!=null&&growth.age()==0&&growth.inLove()>0;}
        double width(){return baby()?type.babyWidth():type.width();}
        double height(){return baby()?type.babyHeight():type.height();}
        void rotation(float y,float x){
            yaw=y;pitch=x;
            if(growth!=null)look=new ResidentLookControl(y);
        }
        float eyeHeight(){
            boolean young=baby();
            return switch(name){
                case "minecraft:cow","minecraft:mooshroom" -> young?.69f:1.3f;
                case "minecraft:pig" -> young?.40625f:.9f*.85f;
                case "minecraft:chicken" -> young?.28125f:.644f;
                case "minecraft:sheep" -> young?.65625f:1.235f;
                case "minecraft:zombie" -> zombieBaby?.775F:1.74F;
                case "minecraft:blaze" -> 1.53F;
                case StockSavedRabbit.ID -> StockSavedRabbit.eyes(young);
                case StockSavedSlime.ID -> slime.eyes();
                default -> throw new IllegalStateException("unknown resident");
            };
        }
        boolean persistent(){
            var f=original.children();
            return namedPersistent||(growth!=null?growth.persistent():EntityNumbers.byteOr(f.get("PersistenceRequired"),0)!=0)
                    ||f.containsKey("Leash")||f.containsKey("leash")||f.containsKey("Vehicle");
        }
        private Vec3 boundsPosition;
        private boolean boundsBaby;
        private Aabb bounds;
        Aabb box(){
            boolean baby=baby();
            if(boundsPosition!=pos||boundsBaby!=baby){
                double half=(baby?type.babyWidth():type.width())/2;
                double height=baby?type.babyHeight():type.height();
                bounds=new Aabb(pos.x()-half,pos.y(),pos.z()-half,pos.x()+half,pos.y()+height,pos.z()+half);
                boundsPosition=pos;
                boundsBaby=baby;
            }
            return bounds;
        }
        View view(){return new View(id,uuid,name,pos,velocity,yaw,pitch,look==null?yaw:look.head(),ground,health,noGravity,(byte)(flags|(groundZombie!=null&&groundZombie.arms()>=5&&groundZombie.untilAttack()<10?4:0)),
                (byte)((presentation.glowing()?64:0)|(effects.invisible()?32:0)|(visualFireShown||lateRainFireShown||fireTicks>0&&!lateGroundZombieSunIgnition?1:0)),color,sheared,
                growth!=null&&growth.locked(),baby(),hearts,grazes,growthSequence,growthParticles,eggSequence,eggSound,
                hurtSequence,appearance,presentation,blaze!=null&&blaze.charged(),mushroomType,rabbit==null?null:new RabbitView(rabbit.variant,(float)width(),(float)height(),eyeHeight()),slime==null?0:slime.size,equipment,effects,sunWearSequence,sunBreakSequence,beforeSunWear,air,drownSequence,drownDamageSequence,frozenTicks,groundSwingSequence);}
        CompoundTag save(){
            var f=new LinkedHashMap<String,Tag>(original.children());
            if(sunHeadChanged)writeHead(f,sunHeadSaved);
            if(!droppedSlots.isEmpty()&&f.get("equipment") instanceof CompoundTag gear){
                var remaining=new LinkedHashMap<>(gear.children());droppedSlots.forEach(remaining::remove);
                if(remaining.isEmpty())f.remove("equipment");else f.put("equipment",new CompoundTag(remaining));
            }
            f.put("Pos",vector(pos));f.put("Motion",vector(velocity));
            f.put("fall_distance",new DoubleTag(fallDistance));
            if(impulse!=null&&impulse.at!=null)f.put("current_explosion_impact_pos",vector(impulse.at));else f.remove("current_explosion_impact_pos");
            f.put("current_impulse_context_reset_grace_time",new IntTag(impulse==null?0:impulse.grace));
            f.put("Rotation",new ResidentRotation(yaw,pitch).save());
            if(airObserved)f.put("Air",new ShortTag((short)air));
            if(frozenObserved){if(frozenTicks>0)f.put("TicksFrozen",new IntTag(frozenTicks));else f.remove("TicksFrozen");}
            f.put("Health",new FloatTag(health));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
            f.put("DeathTime",new ShortTag((short)death));f.put("HurtTime",new ShortTag((short)hurtTime));
            if(wards!=null)wards.save(f);
            if(motionEffects!=null)motionEffects.save(f);
            if(absorption!=null)absorption.save(f);
            if(fireTicks>0||f.containsKey("Fire"))f.put("Fire",new ShortTag((short)fireTicks));
            if(lastLivingAttacker!=null){
                f.put("last_hurt_by_mob",LiveItemEntities.uuidTag(lastLivingAttacker));
                f.put("ticks_since_last_hurt_by_mob",new IntTag(ticksSinceAttack));
            }else{
                f.remove("last_hurt_by_mob");f.remove("ticks_since_last_hurt_by_mob");
            }
            if(lastPlayer!=null){
                f.put("last_hurt_by_player",LiveItemEntities.uuidTag(lastPlayer));
                f.put("last_hurt_by_player_memory_time",new IntTag(playerMemory));
            }else{
                f.remove("last_hurt_by_player");f.remove("last_hurt_by_player_memory_time");
            }
            if(noAi())f.put("NoAI",new ByteTag((byte)1));else f.remove("NoAI");
            if(noGravity)f.put("NoGravity",new ByteTag((byte)1));else f.remove("NoGravity");
            f.put("Invulnerable",new ByteTag((byte)(invulnerable?1:0)));
            ResidentBodyTimers.save(f,portalCooldown,invulnerableTime);
            if(name.equals("minecraft:sheep")){
                f.put("Sheared",new ByteTag((byte)(sheared?1:0)));f.put("Color",new ByteTag((byte)color));
            }
            if(name.equals("minecraft:mooshroom")){
                f.put("Type",new StringTag(mushroomType==1?"brown":"red"));
                if(mushroomStewEffects!=null)f.put("stew_effects",mushroomStewEffects);
                else f.remove("stew_effects");
            }
            if(growth!=null)growth.saveFields(f);
            if(slime!=null)slime.save(f);
            if(rabbit!=null)rabbit.save(f);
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
    private final NaturalMobDistance.PlayerIndex despawnPlayers=new NaturalMobDistance.PlayerIndex();
    private final IntSupplier ids;
    private final java.util.function.Supplier<UUID> uuids;
    private final Set<ChunkPos> dirty;
    /** The unique live body location. All long-lived membership/order
     * indexes retain this identity slot, not a second mutable Mob alias.
     * A coordinator loan owns the real transient body until its post
     * continuation settles. Local callbacks still see that same body. */
    private static final class MobSlot {
        final int id;final UUID uuid;
        private Mob parked;
        private PreparedMobTurn loan;
        MobSlot(Mob body){id=body.id;uuid=body.uuid;parked=body;}
        Mob read(){
            if(parked!=null)return parked;
            var borrowed=loan;
            if(borrowed==null||borrowed.coordinator!=Thread.currentThread()||borrowed.body==null)
                throw new IllegalStateException("resident body is outside its coordinator loan");
            return borrowed.body;
        }
        Mob take(PreparedMobTurn turn){
            if(parked==null||loan!=null||turn.coordinator!=Thread.currentThread())
                throw new IllegalStateException("resident body already lent");
            var body=parked;parked=null;loan=turn;return body;
        }
        void giveBack(PreparedMobTurn turn){
            if(loan!=turn||parked!=null||turn.coordinator!=Thread.currentThread()||turn.body.slot!=this)
                throw new IllegalStateException("foreign resident body receipt");
            // A retired slot is no longer indexed. Returning the same
            // captured identity there never re-admits it to the dimension.
            parked=turn.body;loan=null;
        }
        ChunkPos column(){return read().column();}
        boolean partitionable(){
            var m=read();return m.rabbit==null&&!m.jockey&&LiveItemEntities.unlinkedResidentRoot(m.original);
        }
    }
    private static final class MobRoster extends AbstractMap<UUID,Mob> {
        final LinkedHashMap<UUID,MobSlot> slots=new LinkedHashMap<>();
        @Override public Mob get(Object id){var slot=slots.get(id);return slot==null?null:slot.read();}
        @Override public boolean containsKey(Object id){return slots.containsKey(id);}
        @Override public boolean isEmpty(){return slots.isEmpty();}
        @Override public int size(){return slots.size();}
        private final Collection<Mob> values=new AbstractCollection<>(){
            @Override public int size(){return slots.size();}
            @Override public Spliterator<Mob> spliterator(){
                return Spliterators.spliterator(iterator(),size(),Spliterator.ORDERED);
            }
            @Override public Iterator<Mob> iterator(){
                var it=slots.values().iterator();
                return new Iterator<>(){
                    @Override public boolean hasNext(){return it.hasNext();}
                    @Override public Mob next(){return it.next().read();}
                };
            }
        };
        @Override public Collection<Mob> values(){return values;}
        @Override public Set<Map.Entry<UUID,Mob>> entrySet(){
            return new AbstractSet<>(){
                @Override public int size(){return slots.size();}
                @Override public Iterator<Map.Entry<UUID,Mob>> iterator(){
                    var it=slots.entrySet().iterator();
                    return new Iterator<>(){
                        @Override public boolean hasNext(){return it.hasNext();}
                        @Override public Map.Entry<UUID,Mob> next(){var e=it.next();return Map.entry(e.getKey(),e.getValue().read());}
                    };
                }
            };
        }
        void add(MobSlot slot){slots.put(slot.uuid,slot);}
        void remove(MobSlot slot){slots.remove(slot.uuid,slot);}
    }
    private final MobRoster mobs=new MobRoster();
    private final ResidentOwnerStore<Integer,MobSlot> byId=new ResidentOwnerStore<>(s->s.id,MobSlot::column,MobSlot::partitionable);
    private Mob bodyById(int id){var slot=byId.get(id);return slot==null?null:slot.read();}
    void homeBarrier(RegionLayout.Snapshot layout,int dim){byId.barrier(layout,dim);}
    long homeOf(int id){return byId.owner(id);}
    boolean bodyLent(int entity){var slot=byId.get(entity);return slot!=null&&slot.loan!=null;}
    private final Map<String,KinSections> kinSections=new HashMap<>();
    // Same live section rows used for kin admission/removal; all seven
    // admitted resident types are represented for local carry isolation.
    private final KinSections carrySections=new KinSections();
    private int uncertainCarryPeers;
    private final ResidentTurns<MobSlot> turns=new ResidentTurns<>();
    private final ArrayDeque<Death> deaths=new ArrayDeque<>();
    private record FarmLookRoster(UUID who,int entity,Vec3 position,long presence){}
    // The ordinary follower maps below are rebuilt each entity tick.
    // This private incarnation witness survives that expected snapshot
    // clear, not an actual absent/dead/other-level/forgotten player.
    private UUID farmPlayerPresent;
    private int farmPlayerEntity;
    private long playerPresence;
    private final Map<UUID,Player> players=new LinkedHashMap<>();
    private final Map<UUID,Player> nearbyPlayers=new LinkedHashMap<>();
    // Native level_players/SpawnState/nearest_player_spawn and the
    // followers used by Mob.checkDespawn retain a non-spectating dead player
    // until it is removed from the level. Combat/tempt/peer movement keep
    // their separate Alive-only observations.
    private record NaturalPlayer(int entity,Vec3 position,Aabb box){}
    private final Map<UUID,NaturalPlayer> naturalPlayers=new LinkedHashMap<>();
    private final ArrayDeque<Attack> attacks=new ArrayDeque<>();
    private final LiveMobNavigation navigation;
    private final LiveBlazeFireballs fireballs;
    // Detached owner fixtures can observe the legacy sun sample; production binds the dimension rule.
    private java.util.function.ToDoubleFunction<BlockPos> sunlight=ignored->0;
    private java.util.function.BooleanSupplier sunBurning;
    private java.util.function.Predicate<BlockPos> rain=ignored->false;
    private IntSupplier magicDarkening=()->0;
    private float ambientLight;
    private java.util.function.Predicate<LiveItemEntities.NaturalSpawn> breedingGate=ignored->true;
    private StockSheepColors sheepColors=StockSheepColors.stock();
    private java.util.function.BooleanSupplier sheepLevelRandom;
    private java.util.function.DoubleSupplier sunWearRandom;
    void sunWearRandom(java.util.function.DoubleSupplier levelRandom){sunWearRandom=Objects.requireNonNull(levelRandom);}
    private float nextSunWearFloat(){
        if(sunWearRandom==null)sunWearRandom=new Random()::nextFloat;
        return (float)sunWearRandom.getAsDouble();
    }
    void sheepColors(StockSheepColors colors,java.util.function.BooleanSupplier levelRandom){
        sheepColors=Objects.requireNonNull(colors);sheepLevelRandom=Objects.requireNonNull(levelRandom);
    }
    private boolean nextSheepColor(){
        // Detached levels, like the simulation's unbound level, own their own stream.
        // It is never the parent's body stream.
        if(sheepLevelRandom==null)sheepLevelRandom=new Random()::nextBoolean;
        return sheepLevelRandom.getAsBoolean();
    }
    private java.util.function.BooleanSupplier universalAnger=()->false;
    void universalAnger(java.util.function.BooleanSupplier rule){universalAnger=Objects.requireNonNull(rule);}
    private long serial;
    private boolean stockSlimeDeathLoot;
    void bindStockSlimeDeathLoot(){if(!mobs.isEmpty())throw new IllegalStateException("slime loot after admission");stockSlimeDeathLoot=true;}
    private java.util.function.IntToLongFunction bodySeeds;
    void bindBodySeeds(java.util.function.IntToLongFunction seeds){
        if(bodySeeds!=null||savedAmbientSeeds!=null||!mobs.isEmpty())throw new IllegalStateException("body seed source already in use");
        Objects.requireNonNull(seeds);fireballs.bindBodySeeds(seeds);bodySeeds=seeds;
    }
    private java.util.function.IntFunction<java.util.OptionalLong> savedAmbientSeeds;
    void bindSavedAmbientSeeds(java.util.function.IntFunction<java.util.OptionalLong> seeds){
        if(savedAmbientSeeds!=null||bodySeeds!=null||!mobs.isEmpty())throw new IllegalStateException("saved ambient source already in use");
        savedAmbientSeeds=Objects.requireNonNull(seeds);
        fireballs.bindSavedSplashSeeds(seeds);
    }
    Optional<WorldgenRandom.Legacy.State> savedAmbientRandomState(UUID uuid){
        var mob=mobs.get(uuid);return mob==null||mob.savedAmbientRandom==null?Optional.empty():Optional.of(mob.savedAmbientRandom.snapshot());
    }
    void retireSavedAmbient(Target target){
        var mob=mobs.get(target.uuid());if(mob!=null&&mob.id==target.entity())mob.retireSavedAmbient();
    }
    Optional<WorldgenRandom.Legacy.State> bodyRandomState(UUID uuid){
        var mob=mobs.get(uuid);if(mob!=null&&mob.groundMotion!=null)return Optional.of(mob.groundMotion.random());
        if(mob!=null&&mob.sheepEat!=null)return Optional.of(mob.sheepEat.voice().random());
        if(mob!=null&&mob.sheepTravel!=null)return Optional.of(mob.sheepTravel.stroll().voice().random());
        if(mob!=null&&mob.pigStroll!=null)return Optional.of(mob.pigStroll.voice().random());
        if(mob!=null&&mob.nativeParent!=null)return Optional.of(mob.nativeParent.stroll().voice().random());
        if(mob!=null&&mob.airBreed!=null)return Optional.of(mob.airBreed.voice().random());
        if(mob!=null&&mob.groundBreed!=null)return Optional.of(mob.groundBreed.stroll().voice().random());
        if(mob!=null&&mob.chickenTravel!=null)return Optional.of(mob.chickenTravel.stroll().voice().random());
        if(mob!=null&&mob.blazeAir!=null)return Optional.of(mob.blazeAir.random());
        if(mob!=null&&mob.blazeGround!=null)return Optional.of(mob.blazeGround.voice().random());
        if(mob!=null&&mob.groundZombie!=null)return Optional.of(mob.groundZombie.random());
        if(mob!=null&&mob.voidRandom!=null)return Optional.of(mob.voidRandom.snapshot());
        if(mob!=null&&mob.breathingRandom!=null)return Optional.of(mob.breathingRandom.snapshot());
        if(mob!=null&&mob.cactusRandom!=null)return Optional.of(mob.cactusRandom.snapshot());
        if(mob!=null&&mob.hotFloorRandom!=null)return Optional.of(mob.hotFloorRandom.snapshot());
        if(mob!=null&&mob.oreStepRandom!=null)return Optional.of(mob.oreStepRandom.snapshot());
        if(mob!=null&&mob.freezeRandom!=null)return Optional.of(mob.freezeRandom.snapshot());
        if(mob!=null&&mob.dryStroll!=null)return Optional.of(mob.dryStroll.random());
        if(mob!=null&&mob.terminalFarmDeathRandom!=null&&mob.death==0)return Optional.of(mob.terminalFarmDeathRandom);
        if(mob!=null&&mob.nativeBodyRandom)return Optional.of(mob.aiRandom.snapshot());
        return fireballs.bodyRandomState(uuid);
    }
    private long localPushAdmission;
    private java.util.function.LongSupplier pushAdmission=()->++localPushAdmission;
    void bindPushAdmission(java.util.function.LongSupplier source){pushAdmission=Objects.requireNonNull(source);fireballs.bindPushAdmission(source);}
    LiveResidentMobs(LiveItemEntities.World world,IntSupplier ids,java.util.function.Supplier<UUID> uuids,Set<ChunkPos> dirty){
        this.world=world;this.ids=ids;this.uuids=uuids;this.dirty=dirty;this.navigation=new LiveMobNavigation(world);
        this.fireballs=new LiveBlazeFireballs(world,ids,uuids,dirty,this);
    }
    static Type type(String name){return TYPES.get(name);}
    private static final Type SLIME_TRACKING=new Type(.52F,.52F,1,false,10);
    // A held saved slime can be paired, but cannot be constructed by spawn/commands.
    static Type trackingType(String name){return StockSavedSlime.ID.equals(name)?SLIME_TRACKING:StockSavedRabbit.ID.equals(name)?StockSavedRabbit.TYPE:type(name);}
    Spawn reserve(String name,Vec3 pos,float yaw,int color)throws IOException{
        return reserve(name,pos,yaw,color,false);
    }
    Spawn reserve(String name,Vec3 pos,float yaw,int color,boolean baby)throws IOException{
        return reserve(name,pos,yaw,color,baby,null,true);
    }
    private Spawn reserve(String name,Vec3 pos,float yaw,int color,boolean baby,String variant,boolean ground)throws IOException{
        var identity=constructor(name);
        return identity==null?null:new Spawn(identity.entity(),identity.uuid(),name,pos,yaw,color,baby,variant,ground,null,null,null,identity.birth());
    }
    record NaturalMob(int entity,UUID uuid,String type,ResidentBodyRandom birth){
        NaturalMob(int entity,UUID uuid,String type){this(entity,uuid,type,null);}
        Spawn finish(Vec3 pos,float yaw,calcite.world.StockFarmSpawn farm,calcite.world.StockZombieSpawn zombie,
                     calcite.world.StockMobSpawn blaze){
            boolean baby=farm!=null?farm.baby():zombie!=null&&zombie.baby();
            return new Spawn(entity,uuid,type,pos,yaw,farm==null?0:farm.color(),baby,
                    farm==null?null:farm.variant(),false,farm,zombie,blaze,birth);
        }
    }
    NaturalMob constructor(String name)throws IOException{return constructor(name,null,null);}
    NaturalMob constructor(String name,StockNaturalAudit audit,StockNaturalAudit.Site site)throws IOException{
        if(type(name)==null)return null;
        if(bodySeeds!=null){int id=ids.getAsInt();long seed=bodySeeds.applyAsLong(id);var r=new WorldgenRandom.Legacy(seed);
            var uuid=ResidentBodyRandom.uuid(r);
            if(audit!=null)audit.allocation(site,id,uuid,java.util.OptionalLong.of(seed));
            return checkedIdentity(name,id,uuid,ResidentBodyRandom.afterUuid(name,r.snapshot()));}
        UUID uuid=audit==null?uuids.get():audit.uuid(site,uuids);int id=ids.getAsInt();
        if(audit!=null)audit.allocation(site,id,uuid,java.util.OptionalLong.empty());
        return checkedIdentity(name,id,uuid,null);
    }
    /** Regional constructor draws IDs/seeds in its own stride even if later rejected. */
    NaturalMob constructor(String name,RegionalSpawnDraws.Slot draws)throws IOException{
        if(type(name)==null)return null;
        var identity=draws.take();return checkedIdentity(name,identity.entity(),identity.uuid(),ResidentBodyRandom.afterUuid(name,identity.afterUuid()));
    }
    private NaturalMob checkedIdentity(String name,int id,UUID uuid,ResidentBodyRandom birth)throws IOException{
        if(uuid==null||id<0||mobs.containsKey(uuid)||byId.containsKey(id))throw new IOException("invalid spawned mob identity");
        return new NaturalMob(id,uuid,name,birth);
    }
    /** Native plain summon: constructor UUID/body draws from an exact reserved seed,
     * then load_empty resets pose yaw to zero. Never substitute the natural-spawn yaw roll. */
    NaturalMob summonConstructor(String name,int id,long seed)throws IOException{
        var random=new WorldgenRandom.Legacy(seed);
        return checkedIdentity(name,id,ResidentBodyRandom.uuid(random),ResidentBodyRandom.afterUuid(name,random.snapshot()));
    }
    boolean chickenNear(Vec3 p){
        var near=new Aabb(p.x()-.49F/2-5,p.y()-3,p.z()-.49F/2-5,p.x()+.49F/2+5,p.y()+.98F+3,p.z()+.49F/2+5);
        for(var mob:mobs.values())if(mob.name.equals("minecraft:chicken")&&near.intersects(mob.box()))return true;
        return false;
    }
    /** A regional generation mob has an exact reserved constructor but does
     * not enter the live roster: its save row is handed to FULL publication. */
    CompoundTag generatedFarm(StockGenerationFarm.Animal animal,int id,long seed)throws IOException{
        var random=new WorldgenRandom.Legacy(seed);
        var identity=checkedIdentity(animal.type(),id,ResidentBodyRandom.uuid(random),
                ResidentBodyRandom.afterUuid(animal.type(),random.snapshot()));
        return materialize(identity.finish(animal.position(),animal.yaw(),animal.traits(),null,null)).save();
    }
    boolean spawn(Spawn spawn){
        var mob=materialize(spawn);
        add(mob);dirty.add(mob.column());return true;
    }
    private Mob materialize(Spawn spawn){
        String name=spawn.type();Vec3 pos=spawn.position();float yaw=spawn.yaw();int color=spawn.color();
        UUID uuid=spawn.uuid();int id=spawn.entity();var type=type(name);
        if(type==null||mobs.containsKey(uuid)||byId.containsKey(id))throw new IllegalStateException("reserved mob changed");
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag(name));fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",vector(pos));fields.put("Motion",vector(new Vec3(0,0,0)));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))));
        fields.put("Health",new FloatTag(type.health()));fields.put("PersistenceRequired",new ByteTag((byte)0));
        fields.put("OnGround",new ByteTag((byte)(spawn.ground()?1:0)));
        if(!name.equals("minecraft:zombie")&&!name.equals("minecraft:blaze"))fields.put("Age",new IntTag(spawn.baby()?-24000:0));
        if(name.equals("minecraft:sheep"))fields.put("Color",new ByteTag((byte)color));
        if(name.equals("minecraft:mooshroom"))
            fields.put("Type",new StringTag("brown".equals(spawn.variant())?"brown":"red"));
        else if(spawn.variant()!=null)fields.put("variant",new StringTag(spawn.variant()));
        if(spawn.farm()!=null){
            var farm=spawn.farm();
            if(farm.sound()!=null)fields.put("sound_variant",new StringTag(farm.sound()));
            spawnTraits(fields,16,farm.followBonus(),farm.leftHanded());
        }
        if(spawn.blaze()!=null)spawnTraits(fields,48,spawn.blaze().followBonus(),spawn.blaze().leftHanded());
        var birth=spawn.birth();
        if(spawn.zombie()!=null){
            var z=spawn.zombie();
            fields.put("IsBaby",new ByteTag((byte)(z.baby()?1:0)));
            fields.put("CanPickUpLoot",new ByteTag((byte)0));fields.put("CanBreakDoors",new ByteTag((byte)0));
            var body=birth!=null&&name.equals("minecraft:zombie")?birth.finalizeEasyZombie():null;
            spawnTraits(fields,35,z.followBonus(),z.leftHanded(),body);
            if(body!=null)birth=body.after();
            var slots=new LinkedHashMap<String,Tag>();
            if(z.weapon()!=null)slots.put("mainhand",new CompoundTag(Map.of("id",new StringTag(z.weapon()),"count",new IntTag(1))));
            if(z.head()!=null){
                slots.put("head",new CompoundTag(Map.of("id",new StringTag(z.head()),"count",new IntTag(1))));
                fields.put("drop_chances",new CompoundTag(Map.of("head",new FloatTag(0))));
            }
            if(!slots.isEmpty())fields.put("equipment",new CompoundTag(slots));
        }
        var m=new Mob(id,uuid,name,type,new CompoundTag(fields),pos,new Vec3(0,0,0),type.health(),color,birth);
        m.rotation(yaw,0);m.ground=spawn.ground();
        return m;
    }
    private static void spawnTraits(Map<String,Tag> fields,double base,double followBonus,boolean left){
        spawnTraits(fields,base,followBonus,left,null);
    }
    private static void spawnTraits(Map<String,Tag> fields,double base,double followBonus,boolean left,ResidentBodyRandom.EasyZombie body){
        fields.put("LeftHanded",new ByteTag((byte)(left?1:0)));
        var modifier=new CompoundTag(Map.of("id",new StringTag("minecraft:random_spawn_bonus"),
                "amount",new DoubleTag(followBonus),"operation",new StringTag("add_multiplied_base")));
        var follow=new CompoundTag(Map.of("id",new StringTag("minecraft:follow_range"),
                "base",new DoubleTag(base),"modifiers",new ListTag(10,List.of(modifier))));
        if(body==null){fields.put("attributes",new ListTag(10,List.of(follow)));return;}
        var reinforcements=new CompoundTag(Map.of("id",new StringTag("minecraft:spawn_reinforcements"),
                "base",new DoubleTag(body.reinforcementBase())));
        var bonus=new CompoundTag(Map.of("id",new StringTag("minecraft:random_spawn_bonus"),
                "amount",new DoubleTag(body.resistance()),"operation",new StringTag("add_value")));
        var resistance=new CompoundTag(Map.of("id",new StringTag("minecraft:knockback_resistance"),
                "base",new DoubleTag(0),"modifiers",new ListTag(10,List.of(bonus))));
        fields.put("attributes",new ListTag(10,List.of(follow,reinforcements,resistance)));
    }
    /** The exact already-admitted persistent stock zombie body named by
     * a held trial row. Absence, another species and withdrawn ownership
     * are not treated as native death/removal. */
    record TrialResident(Vec3 position,boolean alive){}
    TrialResident trackedTrialZombie(UUID uuid){
        var mob=mobs.get(uuid);
        if(mob==null||!mob.name.equals("minecraft:zombie")||
                !new ByteTag((byte)1).equals(mob.original.children().get("PersistenceRequired"))||
                !world.available(mob.column()))return null;
        return new TrialResident(mob.pos,mob.health>0);
    }
    List<Vec3> playerPositions(){return naturalPlayers.values().stream().map(NaturalPlayer::position).toList();}
    // Native Entities.counted/count_batched excludes removed bodies and
    // persistence, not isAlive. A resident death animation still occupies
    // global/local natural caps and its spawn-cost observation until the
    // owner actually removes its row. This is independent of selectors,
    // hit targets and collision queries, which do test Alive.
    List<Vec3> population(String category,StockSpawnSettings settings){
        return population(category,settings,null);
    }
    List<Vec3> population(String category,StockSpawnSettings settings,Set<ChunkPos> fullCut){
        return mobs.values().stream().filter(m->(fullCut==null||fullCut.contains(m.column()))
                &&category.equals(settings.category(m.name))&&!m.persistent()).map(m->m.pos).toList();
    }
    List<SpawnDensity> spawnDensity(){return spawnDensity(null);}
    List<SpawnDensity> spawnDensity(Set<ChunkPos> fullCut){
        return mobs.values().stream().filter(m->(fullCut==null||fullCut.contains(m.column()))&&!m.persistent())
                .map(m->new SpawnDensity(m.name,m.pos)).toList();
    }
    void sunlight(java.util.function.ToDoubleFunction<BlockPos> source){sunlight=Objects.requireNonNull(source);}
    void sunBurning(java.util.function.BooleanSupplier source){sunBurning=Objects.requireNonNull(source);}
    void rain(java.util.function.Predicate<BlockPos> source){rain=Objects.requireNonNull(source);}
    void magicDarkening(IntSupplier source){magicDarkening=Objects.requireNonNull(source);}
    void ambientLight(float ambient){
        if(!Float.isFinite(ambient)||ambient<0||ambient>1)throw new IllegalArgumentException("mob ambient light");
        ambientLight=ambient;
    }
    static float magicBrightness(int raw,float ambient){
        float v=raw/15F,curved=v/(4F-3F*v);return curved+ambient*(1F-curved);
    }
    private float magicLight(BlockPos eyes,int darkening){
        if(!world.available(new ChunkPos(eyes.x()>>4,eyes.z()>>4)))return 0F;
        int raw=eyes.x() < -30000000||eyes.z() < -30000000||eyes.x()>=30000000||eyes.z()>=30000000
                ?15:Math.max(world.light(eyes,false),world.light(eyes,true)-darkening);
        return magicBrightness(raw,ambientLight);
    }
    private static void brightIdle(Mob mob){mob.noAction=Math.min(mob.noAction,Integer.MAX_VALUE-2)+2;}
    int idleTicks(UUID uuid){var mob=mobs.get(uuid);return mob==null?-1:mob.noAction;}
    int damageCooldown(UUID uuid){var mob=mobs.get(uuid);return mob==null?-1:mob.damageCooldown;}
    boolean overlapsSpawn(Vec3 at,double width,double height){return overlapsSpawn(at,width,height,null);}
    boolean overlapsSpawn(Vec3 at,double width,double height,Set<ChunkPos> fullCut){
        double r=width/2;
        var box=new Aabb(at.x()-r,at.y(),at.z()-r,at.x()+r,at.y()+height,at.z()+r);
        // Native blocksBuilding/unobstructed_in is not isAlive. An
        // ordinary admitted corpse blocks natural spawning until its
        // actual removal, and withdrawn holders are not accessible.
        for(var mob:mobs.values())if((fullCut==null||fullCut.contains(mob.column()))&&box.intersects(mob.box()))return true;
        // Native level_making uses non-removed, non-spectator player
        // boxes, including dead players; not the physical peer/AI roster.
        for(var player:naturalPlayers.values())if(box.intersects(player.box()))return true;
        return false;
    }
    java.util.OptionalLong selectorFireballs(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){return fireballs.selectorCount(accessible,tests,area);}
    int count(){return mobs.size();}
    int fireballCount(){return fireballs.count();}
    LiveBlazeFireballs fireballTurnOwner(){return fireballs;}
    List<LiveBlazeFireballs.PushCandidate> nativeFireballPushCandidates(Aabb area){return fireballs.nativePushCandidates(area);}
    boolean pushNativeFireballLid(LiveItemEntities owner,BlockPos source,int id,Vec3 wanted){return fireballs.pushNativeLid(owner,source,id,wanted);}
    boolean pushNativeFireballPiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape moving,List<Aabb> faces,int id,int axis,int sign,long now){
        return fireballs.pushNativePiston(owner,source,moving,faces,id,axis,sign,now);
    }
    List<LiveBlazeFireballs.View> fireballViews(){return fireballs.views();}
    List<LiveBlazeFireballs.Shot> fireballShots(){return fireballs.shots();}
    boolean physicalFireballGoneContact(UUID source,UUID owner,Vec3 point,long gameTime,boolean entityOnly){
        return fireballs.physicalGoneContact(source,owner,point,gameTime,entityOnly);
    }
    boolean pendingPhysicalFireballLandAt(ChunkPos column){return fireballs.pendingPhysicalLandAt(column);}
    void finishPendingPhysicalFireballLand()throws IOException{fireballs.finishPendingPhysicalLand();}
    List<LiveBlazeFireballs.ResponsibleSource> responsibleFireballSources(long gameTime,Set<UUID> online){
        return fireballs.responsibleSources(gameTime,online);
    }
    int entityId(UUID uuid){var mob=mobs.get(uuid);return mob==null?-1:mob.id;}
    Aabb ownerBox(UUID uuid){var mob=mobs.get(uuid);return mob==null?null:mob.box();}
    /** Native plate element kinds, not a damage/isAlive query: ordinary
     * admitted dying residents count until their section removes them. */
    int plateCount(Aabb box,java.util.function.Predicate<ChunkPos> listed){
        int count=0;
        for(var mob:mobs.values())if(listed.test(mob.column())&&box.intersects(mob.box()))count++;
        return count;
    }
    void forEachPlateBody(java.util.function.Predicate<ChunkPos> active,java.util.function.Consumer<Aabb> visit){
        // A retained corpse contributes to the count, but a stationary dying
        // body is not invented as the initiating entry.
        for(var mob:mobs.values())if(mob.health>0&&active.test(mob.column()))visit.accept(mob.box());
    }
    void hurtBy(UUID victim,UUID attacker,boolean player){
        var mob=mobs.get(victim);
        if(mob==null||attacker==null)return;
        mob.retireSavedAmbient();
        mob.lastLivingAttacker=attacker;mob.ticksSinceAttack=0;
        if(!player)return;
        mob.lastPlayer=attacker;mob.playerMemory=100;
    }
    static boolean fullTargetTurn(int tick,int id){return tick<=1||((tick+id)&1)==0;}
    private static Aabb alertBox(Vec3 p,double range){
        return new Aabb(p.x()-range,p.y()-10,p.z()-range,p.x()+1+range,p.y()+11,p.z()+1+range);
    }
    // The existing zombie and blaze goals accept a resident hurt-by target as well as a player.
    // Other species remain outside the supported ordinary hostile owner.
    private Mob residentTarget(Mob mob,UUID target){
        if((!mob.name.equals("minecraft:zombie")&&mob.blaze==null)||target==null)return null;
        Mob resident=mobs.get(target);
        // Native follower_at_prey marks a living body with the permanent
        // entity Invulnerable flag as not an enemy; valid_target and
        // HurtByTargetGoal both require enemy. A transient damage cooldown
        // is not that flag and must not suppress the target.
        return resident!=null&&resident!=mob&&resident.health>0&&!resident.invulnerable?resident:null;
    }
    UUID goalTarget(UUID who){var mob=mobs.get(who);return mob==null?null:mob.target;}
    private final ResidentTeamMembership teams=new ResidentTeamMembership();
    private java.util.function.Consumer<ResidentIdleAmbient.Sound> ambientSounds;
    void bindIdleAmbient(java.util.function.Consumer<ResidentIdleAmbient.Sound> sink){
        if(ambientSounds!=null||!mobs.isEmpty())throw new IllegalStateException("bind ambient before resident admission");
        ambientSounds=Objects.requireNonNull(sink);
    }
    void bindResidentTeams(calcite.world.SavedWorldStart.StockScoreboardSave save){teams.bind(save);}
    void bindStockMobTeamConversions(StockScoreboardCommands board,java.util.function.Consumer<List<byte[]>> publish){teams.bindConversions(board,publish);}
    boolean hasDestroyedHolder(UUID id){return teams.hasDestroyedHolder(id);}
    void finishDestroyedHolder(UUID id)throws IOException{teams.finishDestroyedHolder(id);}
    void bindDestroyedBodies(java.util.function.Consumer<UUID> destroyed){fireballs.bindDestroyedBodies(destroyed);}

    private boolean mayTarget(Mob mob,UUID target,Player player){
        return teams.allows(mob.uuid,target,player!=null,player==null?null:player.scoreboardName());
    }
    private void finishAlert(Mob mob)throws IOException{
        if(mob.alert==null)return;
        // A settled attack or callback before this boundary may have killed
        // the hurter or committed a team edit in this very turn.
        teams.refresh();
        var hurter=players.get(mob.alert);
        var residentHurter=hurter==null?residentTarget(mob,mob.alert):null;
        var near=alertBox(mob.alertAt,mob.followRange);
        // CAL-3171: refresh the hurter's and every ally's existing living
        // target. Do not replace a valid target; do not call an ally of
        // the hurter or set a dead/missing hurter as a new target.
        if(hurter!=null||residentHurter!=null)
            for(var ally:mobs.values())if(ally!=mob&&ally.name.equals(mob.name)&&ally.health>0
                    &&!players.containsKey(ally.target)&&residentTarget(ally,ally.target)==null
                    &&mayTarget(ally,mob.alert,hurter)&&near.intersects(ally.box())
                    // Native found/scan_found_section visits accessible
                    // entity sections only. A retained late-flush row is
                    // not an alert recipient once its holder withdraws.
                    &&world.residentSearchAccessible(ally.column())){
                boolean unowned=!ally.retaliating&&(ally.target==null||ally.externallyAlerted);
                // Native alertOther sets a replacement for an invalid
                // target, not a replacement goal. An already-running
                // ordinary zombie NearestAttackableTargetGoal owns its
                // own accumulated sight clock (even if the new target
                // is a resident instead of the player it selected).
                boolean nearest=ally.name.equals("minecraft:zombie")&&ally.nearestPlayerGoal&&!ally.retaliating;
                int unseen=ally.unseen;
                retarget(ally,mob.alert);ally.externallyAlerted=unowned;
                if(nearest){ally.nearestPlayerGoal=true;ally.externallyAlerted=false;ally.unseen=unseen;}
            }
        mob.alert=null;mob.alertAt=null;
    }
    private void finishResidentAttack(Mob mob,LiveItemEntities owner)throws IOException{
        var attack=mob.pendingResidentAttack;mob.pendingResidentAttack=null;
        if(attack!=null)owner.residentMobMelee(attack.target(),attack.source(),attack.damage(),mob.uuid,mob.id);
    }
    private static void retarget(Mob mob,UUID attacker){
        mob.target=attacker;mob.externallyAlerted=false;mob.nearestPlayerGoal=false;mob.unseen=0;mob.repath=0;mob.path.clear();mob.wanderTarget=null;
    }
    record PushCandidate(int entity,long order,Vec3 feet){}
    List<PushCandidate> nativePushCandidates(Aabb area){
        var out=new ArrayList<PushCandidate>();
        for(var mob:mobs.values())if(mob.box().intersects(area))out.add(new PushCandidate(mob.id,mob.pushAdmission,mob.pos));
        return out;
    }
    boolean nativePushEligible(LiveItemEntities owner,BlockPos source,int entity){
        var m=bodyById(entity);
        return m!=null&&m.health>0&&m.death==0&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                &&simpleVerticalBody(m,owner,m.column())&&knownCarryPeer(m)&&m.invulnerableTime==0
                &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0
                &&new ChunkPos(source.x()>>4,source.z()>>4).equals(m.column());
    }
    boolean pushNativeLid(LiveItemEntities owner,BlockPos source,int entity,Vec3 wanted){
        Mob m=bodyById(entity);
        if(m==null||m.health<=0||m.death!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!simpleVerticalBody(m,owner,m.column())||!knownCarryPeer(m)||m.invulnerableTime!=0
                ||!Double.isFinite(m.fallDistance)||m.fallDistance<0
                ||!new ChunkPos(source.x()>>4,source.z()>>4).equals(m.column())
                ||!owner.simpleCarryResidents(m.box(),wanted)||!isolatedDryCarry(m,wanted))return false;
        var old=m.pos;var moved=world.moveResidentByLid(source,old,m.velocity,wanted,m.width(),m.height());
        if(moved==null||!m.column().equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        retireGroundFollow(m);relocate(m,moved.position());m.velocity=moved.velocity();m.ground=moved.onGround();
        m.pendingLid=new Vec3(m.pendingLid.x()+(m.pos.x()-old.x()),m.pendingLid.y()+(m.pos.y()-old.y()),m.pendingLid.z()+(m.pos.z()-old.z()));
        m.pendingLidMove=true;dirty.add(m.column());
        return true;
    }
    /** Existing ordinary resident body; piston effects consume this movement
     * immediately, separately from the next own Mob.inside_walk. */
    boolean pushNativePiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape piston,List<Aabb> faces,int entity,int axis,int sign,long now){
        Mob m=bodyById(entity);
        if(m==null||m.health<=0||m.death!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!simpleVerticalBody(m,owner,m.column())||!knownCarryPeer(m)||m.invulnerableTime!=0
                ||!Double.isFinite(m.fallDistance)||m.fallDistance<0
                ||!new ChunkPos(source.x()>>4,source.z()>>4).equals(m.column()))return false;
        var body=m.box();double delta=0;
        for(var face:faces)if(face.intersects(body))delta=Math.max(delta,sign>0?face.hi(axis)-body.lo(axis):body.hi(axis)-face.lo(axis));
        if(delta<=0)return false;
        double amount=sign*(Math.min(delta,.5)+.01);
        var prior=m.pistonTime==now?m.pistonDeltas:new Vec3(0,0,0);
        double had=axis==0?prior.x():axis==1?prior.y():prior.z();
        double most=Math.clamp(had+amount,-.51,.51),limited=most-had;
        var next=axis==0?new Vec3(most,prior.y(),prior.z()):axis==1?new Vec3(prior.x(),most,prior.z()):new Vec3(prior.x(),prior.y(),most);
        var asked=axis==0?new Vec3(limited,0,0):axis==1?new Vec3(0,limited,0):new Vec3(0,0,limited);
        if(!owner.simpleCarryResidents(body,asked)||!isolatedDryCarry(m,asked))return false;
        boolean noMove=Math.abs(limited)<=(double)1e-5F;
        var old=m.pos;var moved=world.moveResidentByPiston(source,piston,old,m.velocity,asked,m.width(),m.height());
        if(moved==null||!m.column().equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        m.pistonTime=now;m.pistonDeltas=next;
        if(!noMove){
            retireGroundFollow(m);relocate(m,moved.position());m.velocity=moved.velocity();m.ground=moved.onGround();
        }
        var actual=new Vec3(m.pos.x()-old.x(),m.pos.y()-old.y(),m.pos.z()-old.z());
        // The collision scope has proved an ordinary dry inert sweep.
        // Use the same living fallOn path as own travel: compute damage
        // at original landing pose, then soil draw/lift, then hurt.
        var fall=calcite.game.BodyKinematics.fall(m.fallDistance,actual.y(),false,false,m.ground);
        m.fallDistance=fall.pendingDistance();dirty.add(m.column());
        if(fall.landedDistance().isPresent()){
            double distance=fall.landedDistance().getAsDouble();
            int damage=m.landing==null||StockLanding.immuneResident(m.name)?0:
                    world.landingDamage(m.box(),m.pos,actual,distance,m.landing.safe(),m.landing.multiplier());
            if(knownCarryPeer(m))world.askNativeHitGround(m.uuid,m.box(),m.pos,actual,(float)m.height(),false);
            try{
                world.mobFarmlandLanded(m.box(),m.pos,actual,distance,(float)m.width(),(float)m.height());
                if(damage>0&&!m.protectsFromOrdinaryDamage())owner.mobLanded(targetRow(m),damage);
            }catch(IOException e){throw new java.io.UncheckedIOException(e);}
            world.finishNativeHitGround();
        }
        return true;
    }
    void pushUp(BlockPos pos){
        double top=pos.y()+1;
        var slab=new Aabb(pos.x(),top-1.0/16,pos.z(),pos.x()+1,top,pos.z()+1);
        for(var mob:mobs.values()){
            if(mob.rabbit!=null||!mob.box().intersects(slab))continue;
            double rise=Math.min(1.0/16,top-mob.pos.y());
            if(rise<=0)continue;
            retireGroundFollow(mob);relocate(mob,new Vec3(mob.pos.x(),mob.pos.y()+rise,mob.pos.z()));
            dirty.add(mob.column());
        }
    }
    boolean load(CompoundTag root,ChunkPos column)throws IOException{return load(root,column,false);}
    boolean load(CompoundTag root,ChunkPos column,boolean singleSeededRoot)throws IOException{
        if(fireballs.load(root,column))return true;
        var f=root.children();
        if(!(f.get("id") instanceof StringTag name))return false;
        Type type=TYPES.get(name.value());
        StockSavedSlime slime=null;StockSavedRabbit rabbit=null;
        if(type==null){
            if(!singleSeededRoot||ambientSounds==null)return false;
            if(StockSavedRabbit.ID.equals(name.value())){
                rabbit=StockSavedRabbit.read(f);
                if(rabbit==null||!mobs.isEmpty()||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                        ||!world.headlessFrameAudienceFree())return false;
                type=StockSavedRabbit.TYPE;
            }else{
                if(!name.value().equals(StockSavedSlime.ID))return false;
                slime=StockSavedSlime.read(f);
                if(slime==null||!StockSavedSlime.flag(f,"Invulnerable")&&world.mobDrops()&&!stockSlimeDeathLoot)return false;
                type=slime.type();
            }
        }
        if(EntityNumbers.byteOr(f.get("IsBaby"),0)!=0
                &&(name.value().equals("minecraft:blaze")||name.value().equals("minecraft:zombie")
                &&(f.containsKey("Passengers")||f.containsKey("Vehicle"))))return false;
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));var vel=LiveItemEntities.savedMotion(f.get("Motion"));
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(pos==null||vel==null||uuid==null||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        if(rabbit!=null&&!StockSavedRabbit.held(world,pos,((IntTag)f.get("Age")).value()<0))return false;
        if(slime!=null&&!slime.held(world,pos,StockSavedSlime.flag(f,"OnGround"))
                &&!(slime.active&&((FloatTag)f.get("Health")).value()>0&&mobs.isEmpty()&&players.isEmpty()
                    &&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty()&&world.nativeGroundSlimeHeld(pos,slime.width(),StockSavedSlime.flag(f,"OnGround"))))return false;
        var value=SavedPlayerPosition.number(f.get("Health"));
        float health=value==null?type.health():value.floatValue();
        var shield=SavedPlayerPosition.number(f.get("AbsorptionAmount"));
        if(!Float.isFinite(health)||shield!=null&&!Float.isFinite(shield.floatValue())||health<=0&&!plainLifecycle(f))return false;
        if(health<0)health=0;
        var rotation=ResidentRotation.load(f.get("Rotation"));
        if(rotation==null)return false;
        int id=ids.getAsInt();if(id<0||mobs.containsKey(uuid)||byId.containsKey(id))throw new IOException("duplicate resident mob");
        int color=(byte)EntityNumbers.intOr(f.get("Color"),0);
        if(color<0||color>=16)color=0;
        ResidentBodyRandom birth=bodySeeds==null?null:ResidentBodyRandom.fromSeed(name.value(),bodySeeds.applyAsLong(id));
        if((slime!=null||rabbit!=null)&&birth==null)birth=ResidentBodyRandom.fromSeed(name.value(),savedAmbientSeeds.apply(id).orElseThrow());
        var mob=new Mob(id,uuid,name.value(),type,root,pos,vel,health,color,birth);
        mob.slime=slime;mob.rabbit=rabbit;
        if(slime!=null&&!mob.noAi())slime.ai=new StockSlimeAi(birth.constructorYaw());
        mob.rotation(rotation.yaw(),rotation.pitch());
        mob.ground=f.get("OnGround") instanceof ByteTag g&&g.value()!=0;
        mob.death=EntityNumbers.shortOr(f.get("DeathTime"),0);
        if(rabbit!=null){add(mob);return true;}
        // Only an actual precise stock saved constructor can supply
        // the continuous voice/body stream; no resumed active AI is guessed.
        if(ambientSounds!=null&&canonicalChickenTravel(mob)&&(!mob.baby()||!mob.ground)&&(world.simpleDryAir(mob.pos,mob.width(),mob.height(),SavedBodyMotion.REST)!=null
                ||world.simpleDryFloor(mob.pos,mob.width(),mob.height(),SavedBodyMotion.REST,mob.ground)!=null
                // The exact same currently admitted adult and constructor
                // may stand beside an uneven neutral floor. Prove its
                // complete held static body shell with the actual native
                // full-cube collider rather than requiring a flat plane.
                ||!mob.baby()&&!mob.noGravity&&world.nativeFarmShapeCarry(
                    mob.pos,mob.width(),mob.height(),SavedBodyMotion.REST,mob.ground,false)!=null)){
            if(birth==null&&savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())birth=ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong());
            }
            if(birth!=null){
                if(!f.containsKey("EggLayTime"))mob.eggTime=birth.eggTime();
                mob.chickenTravel=StockChickenTravel.initial(birth.state(),mob.baby());
                add(mob);return true;
            }
        }
        if(ambientSounds!=null&&canonicalGroundBreed(mob)&&mob.growth.inLove()>0){
            if(birth!=null)mob.groundBreed=StockGroundBreed.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.groundBreed=StockGroundBreed.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.groundBreed==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&canonicalGroundMotion(mob)){
            if(birth!=null)mob.groundMotion=StockGroundMotion.Voice.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.groundMotion=StockGroundMotion.Voice.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.groundMotion==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&canonicalAirBreedBody(mob)&&mob.growth.age()==0&&mob.growth.inLove()>0){
            if(birth!=null)mob.airBreed=StockAirBreed.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.airBreed=StockAirBreed.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.airBreed==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&mob.baby()&&canonicalParentBody(mob)){
            if(birth!=null)mob.nativeParent=StockFollowParent.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.nativeParent=StockFollowParent.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.nativeParent==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&canonicalFarmStroll(mob)&&(mob.ground
                ||world.simpleDryAir(mob.pos,mob.width(),mob.height(),SavedBodyMotion.REST)!=null
                ||world.simpleDryFloor(mob.pos,mob.width(),mob.height(),SavedBodyMotion.REST,false)!=null)){
            if(birth!=null)mob.pigStroll=StockPigStroll.State.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.pigStroll=StockPigStroll.State.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.pigStroll==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&canonicalSheepTravel(mob)&&world.nativeSheepTravelStart(mob.pos,(float)mob.width(),(float)mob.height(),mob.ground)){
            if(birth!=null)mob.sheepTravel=StockSheepTravel.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.sheepTravel=StockSheepTravel.initial(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.sheepTravel==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(ambientSounds!=null&&canonicalSheepEat(mob)){
            if(birth!=null)mob.sheepEat=StockSheepEat.State.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.sheepEat=StockSheepEat.State.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.sheepEat==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        // A continuous exact seeded stock Blaze can take a private
        // ground or dry-air selector only from this actual saved constructor.
        if(canonicalBlazeGround(mob)&&ambientSounds!=null){
            if(birth!=null)mob.blazeGround=StockBlazeGround.State.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.blazeGround=StockBlazeGround.State.initial(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.blazeGround!=null){add(mob);return true;}
        }
        if(canonicalBlazeAir(mob)&&ambientSounds!=null){
            if(birth!=null)mob.blazeAir=StockBlazeAir.State.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.blazeAir=StockBlazeAir.State.initial(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.blazeAir==null)mob.ambientUnproved=true;
            add(mob);return true;
        }
        if(canonicalGroundZombie(mob)&&ambientSounds!=null){
            if(birth!=null)mob.groundZombie=StockGroundZombieChase.State.initial(birth.state());
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.groundZombie=StockGroundZombieChase.State.initial(
                        ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.groundZombie!=null){add(mob);return true;}
        }
        // The no-travel, below-world ordinary body has the complete
        // base/voice/death owner independent of the dry terrain witness.
        if(canonicalSavedVoid(mob)&&!world.mobDrops()&&ambientSounds!=null){
            if(birth!=null)mob.voidRandom=mob.aiRandom;
            else if(savedAmbientSeeds!=null){
                var seed=savedAmbientSeeds.apply(id);
                if(seed.isPresent())mob.voidRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
            }
            if(mob.voidRandom!=null){
                mob.voidAmbient=new ResidentIdleAmbient();
                mob.voidVoice=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
            }else mob.ambientUnproved=true;
            // A precise or uncertain constructor receipt is consumed once;
            // do not attempt to claim it again in the ordinary idle lane.
            add(mob);return true;
        }
        boolean canonicalBreathing=canonicalSavedBreathing(mob);
        boolean breathing=canonicalBreathing&&(mob.air<300||world.residentInWater(mob.box()));
        boolean cactus=savedAmbientSeeds!=null&&canonicalBreathing&&!breathing&&mob.noGravity&&mob.air==300&&!mob.ground
                &&world.nativeStillCactus(mob.box(),mob.pos,(float)mob.width(),(float)mob.height(),true)>0;
        boolean hotFloor=savedAmbientSeeds!=null&&canonicalBreathing&&!breathing&&mob.noGravity&&mob.air==300&&mob.ground
                &&mob.fallDistance==0&&world.nativeStillMagma(mob.box(),mob.pos,(float)mob.width(),(float)mob.height(),true);
        boolean oreStep=savedAmbientSeeds!=null&&canonicalBreathing&&!breathing&&mob.noGravity&&mob.air==300&&mob.ground
                &&mob.fallDistance==0&&world.nativeStillOre(mob.box(),mob.pos,(float)mob.width(),(float)mob.height(),true);
        boolean freezing=false;
        if(savedAmbientSeeds!=null&&canonicalSavedBreathing(mob,true)&&mob.noGravity&&mob.air==300&&!mob.ground
                &&Math.abs(mob.velocity.x())<.003&&Math.abs(mob.velocity.z())<.003){
            var contact=world.nativeStillPowderSnow(mob.box(),mob.pos,(float)mob.width(),(float)mob.height(),mob.fallDistance,true);
            freezing=contact!=null&&(contact!=LiveItemEntities.PowderSnowContact.AIR||mob.frozenTicks>0);
        }
        if(savedAmbientSeeds!=null&&freezing){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                mob.freezeRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
                mob.freezeAmbient=new ResidentIdleAmbient();mob.freezeKind=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
                mob.freezeExpectedHealth=mob.health;
            }
        }else if(savedAmbientSeeds!=null&&hotFloor){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                mob.hotFloorRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
                mob.hotFloorKind=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
                mob.hotFloorAmbient=new ResidentIdleAmbient();mob.hotFloorExpectedHealth=mob.health;
            }
        }else if(savedAmbientSeeds!=null&&oreStep){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                mob.oreStepRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
                mob.oreStepKind=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
                mob.oreStepAmbient=new ResidentIdleAmbient();
            }
        }else if(savedAmbientSeeds!=null&&cactus){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                mob.cactusRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
                mob.cactusKind=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
                mob.cactusAmbient=new ResidentIdleAmbient();mob.cactusExpectedHealth=mob.health;
            }
        }else if(savedAmbientSeeds!=null&&breathing){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                mob.breathingRandom=WorldgenRandom.Legacy.fromState(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state());
                mob.breathingKind=ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound());
                mob.breathingAmbient=new ResidentIdleAmbient();
            }
        }else if(savedAmbientSeeds!=null&&(canonicalSavedAmbient(mob,false)
                ||world.stockSlimeRainSupported()&&canonicalSavedAmbient(mob,true))){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent()){
                var nativeBirth=ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong());
                // Chicken's constructor draws EggLayTime after yaw, even
                // when the canonical save subsequently supplies a timer.
                // A missing field keeps precisely that constructor value.
                if(mob.chickenEgg!=null&&!f.containsKey("EggLayTime"))mob.eggTime=nativeBirth.eggTime();
                mob.savedAmbientRandom=WorldgenRandom.Legacy.fromState(nativeBirth.state());
                mob.dryBreathingSource=canonicalBreathing&&mob.fireTicks==0;
                if(mob.fireTicks>0)mob.shortBurnExpected=mob.fireTicks;
            }
        }else if(savedAmbientSeeds!=null&&canonicalSavedFloat(mob)&&world.residentInWater(mob.box())){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent())mob.floatGoal=new StockFloatGoal.State(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state(),false,0);
        }else if(savedAmbientSeeds!=null&&canonicalSavedFloat(mob)&&mob.noGravity&&mob.frozenTicks==0
                &&Math.abs(mob.velocity.y())<=.025&&!world.residentInLava(mob.box())
                &&world.headlessFrameAudienceFree()&&world.simpleDryAir(mob.pos,mob.width(),mob.height(),new Vec3(0,0,0))!=null){
            var seed=savedAmbientSeeds.apply(id);
            if(seed.isPresent())mob.dryStroll=new StockDryStroll.State(ResidentBodyRandom.fromSeed(mob.name,seed.getAsLong()).state(),0,null,false,null);
        }
        add(mob);return true;
    }
    // Source Mob.made: cow/pig/sheep/mooshroom have Body UUID and the
    // Living yaw draw, no Brain or extra constructor draw; chicken adds
    // the next_int_below(6000) constructor timer. Its private receipt
    // ends before a lay, as general fresh-drop RNG is still unproved.
    private static final Set<String> SAVED_AMBIENT_FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","Health",
            "NoAI","NoGravity","PersistenceRequired","OnGround","Silent","variant","sound_variant","Type","Color","Sheared",
            "Age","ForcedAge","InLove","AgeLocked","DeathTime","HurtTime","Fire","Invulnerable","fall_distance",
            "current_impulse_context_reset_grace_time","Air","PortalCooldown","EggLayTime","IsChickenJockey");
    /** Existing ordinary adult cooldown is a late age step, not a
     * distinct skeleton/dimension/selector lifetime. Keep the restored
     * closed stock cooldown in the same headless grounded body stream,
     * including the expiry turn and subsequent uninterrupted movement. */
    private boolean ordinaryFarmAdultClock(Mob m){
        if(m.growth==null)return false;
        var saved=m.original.children();
        if(!(saved.get("Age") instanceof IntTag age)||age.value()<=0)
            return m.growth.age()==0;
        var state=m.growth.saved();
        // Positive saved age is the existing ordinary breeding cooldown.
        // It grants neither a new Breed/Tempt authority nor an extension
        // to player-facing, terrain-changing or novel movement owners.
        return age.value()<=6000&&state.age()>=0&&state.age()<=age.value()
                &&state.forcedAge()==0&&state.inLove()==0&&state.loveCause()==null
                &&savedAmbientDefault(saved.get("ForcedAge"),new IntTag(0))
                &&savedAmbientDefault(saved.get("InLove"),new IntTag(0))&&!saved.containsKey("LoveCause")
                &&m.ground&&!m.noGravity&&m.fallDistance==0&&m.equipment.isEmpty()
                &&plainLifecycle(saved)&&!m.farmTempt&&m.farmLookRoster==null
                &&players.isEmpty()&&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty()
                &&world.headlessFrameAudienceFree()
                &&(!m.name.equals("minecraft:sheep")||!world.mobGriefing());
    }
    private boolean canonicalChickenTravel(Mob m){
        var fields=m.original.children();
        return m.name.equals("minecraft:chicken")&&m.appearance!=null&&m.appearance.sound().equals("minecraft:classic")
                &&(!fields.containsKey("sound_variant")||fields.get("sound_variant") instanceof StringTag
                &&m.appearance.sound().equals(Appearance.key(fields.get("sound_variant"),"")))
                &&stockEggVariant(m)&&m.persistent()&&!m.noAi()&&!m.jockey&&m.eggTime>1
                &&m.growth!=null&&(m.baby()?m.growth.age()<-1&&m.followRange==16&&m.growth.saved().forcedAge()==0
                        &&m.growth.saved().loveCause()==null&&!fields.containsKey("LoveCause"):ordinaryFarmAdultClock(m))
                &&!m.growth.locked()&&m.growth.inLove()==0
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                &&m.health==m.type.health()&&m.hurtTime==0&&m.damageCooldown==0&&m.death==0&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)&&m.equipment.isEmpty()
                &&LiveItemEntities.boundedDryCarry(m.velocity)&&Double.isFinite(m.fallDistance)&&m.fallDistance>=0
                &&plainLifecycle(fields)&&world.headlessFrameAudienceFree()&&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
    }
    private boolean canonicalGroundMotion(Mob m){
        // The motion receipt starts from a real ordinary persistent adult
        // on a neutral floor. Subsequent actual body sweeps prove the
        // held terrain; no other goal or damage RNG is inferred.
        if(!m.name.equals("minecraft:cow")&&!m.name.equals("minecraft:mooshroom"))return false;
        var fields=m.original.children();
        if(m.appearance!=null){
            if(!m.appearance.sound().equals("minecraft:classic"))return false;
            if(fields.containsKey("variant")&&(!(fields.get("variant") instanceof StringTag)
                    ||!m.appearance.variant().equals(Appearance.key(fields.get("variant"),""))))return false;
            if(fields.containsKey("sound_variant")&&(!(fields.get("sound_variant") instanceof StringTag)
                    ||!m.appearance.sound().equals(Appearance.key(fields.get("sound_variant"),""))))return false;
        }else if(fields.containsKey("variant")||fields.containsKey("sound_variant")
                ||fields.containsKey("Type")&&(!(fields.get("Type") instanceof StringTag type)
                ||!Set.of("red","brown").contains(type.value())))return false;
        return groundFollowBody(m)&&m.persistent()&&m.ground&&!m.noGravity
                &&Double.doubleToRawLongBits(m.fallDistance)==0&&m.hurtTime==0&&m.death==0&&m.damageCooldown==0
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0&&!m.growth.locked()
                &&Math.abs(m.velocity.x())<.5&&Math.abs(m.velocity.z())<.5&&m.velocity.y()<=0
                &&ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound())!=null;
    }
    private boolean canonicalAirBreedBody(Mob m){
        var fields=m.original.children();
        return m.name.equals("minecraft:cow")&&m.appearance!=null&&m.appearance.sound().equals("minecraft:classic")
                &&(!fields.containsKey("sound_variant")||fields.get("sound_variant") instanceof StringTag
                &&m.appearance.sound().equals(Appearance.key(fields.get("sound_variant"),"")))
                &&(!fields.containsKey("variant")||fields.get("variant") instanceof StringTag
                &&m.appearance.variant().equals(Appearance.key(fields.get("variant"),"")))
                &&m.persistent()&&!m.ground&&!m.noAi()&&m.noGravity&&m.followRange==16
                &&m.growth!=null&&!m.baby()&&!m.growth.locked()&&m.growth.saved().loveCause()==null
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                &&m.health==m.type.health()&&m.hurtTime==0&&m.damageCooldown==0&&m.death==0&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&m.velocity.equals(SavedBodyMotion.REST)&&Double.doubleToRawLongBits(m.fallDistance)==0
                &&world.headlessFrameAudienceFree()&&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
    }
    private boolean canonicalParentBody(Mob m){return canonicalParentBody(m,false);}
    private boolean canonicalParentBody(Mob m,boolean terraceContinuation){
        var fields=m.original.children();
        boolean family=switch(m.name){
            case "minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep","minecraft:chicken" -> true;
            default -> false;
        };
        if(!family)return false;
        if(m.appearance!=null){
            if(!m.appearance.sound().equals("minecraft:classic")
                    ||fields.containsKey("sound_variant")&&(!(fields.get("sound_variant") instanceof StringTag)
                    ||!m.appearance.sound().equals(Appearance.key(fields.get("sound_variant"),"")))
                    ||fields.containsKey("variant")&&(!(fields.get("variant") instanceof StringTag)
                    ||!m.appearance.variant().equals(Appearance.key(fields.get("variant"),""))))return false;
        }else if(fields.containsKey("variant")||fields.containsKey("sound_variant"))return false;
        if(m.name.equals("minecraft:mooshroom")){
            if(fields.containsKey("Type")&&(!(fields.get("Type") instanceof StringTag t)||!Set.of("red","brown").contains(t.value())))return false;
        }else if(fields.containsKey("Type"))return false;
        if(m.name.equals("minecraft:sheep")&&(!savedAmbientBoolean(fields.get("Sheared"))
                ||fields.containsKey("Color")&&(!(fields.get("Color") instanceof ByteTag color)||color.value()<0||color.value()>15)))return false;
        if(m.name.equals("minecraft:chicken")&&(!stockEggVariant(m)||m.jockey||m.eggTime<=1))return false;
        return !fields.containsKey("Saddle")&&!fields.containsKey("saddle")&&!fields.containsKey("saddle_item")
                &&m.persistent()&&(m.ground||terraceContinuation)&&!m.noAi()&&!m.noGravity&&m.followRange==16
                &&m.growth!=null&&m.growth.age()<=0&&!m.growth.locked()&&m.growth.inLove()==0
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                &&m.health==m.type.health()&&m.hurtTime==0&&m.damageCooldown==0&&m.death==0&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&(terraceContinuation?LiveItemEntities.boundedDryCarry(m.velocity)&&Double.isFinite(m.fallDistance)
                    &&m.fallDistance>=0&&m.fallDistance<=3:Math.abs(m.velocity.x())<.5&&Math.abs(m.velocity.z())<.5
                    &&m.velocity.y()<0&&m.velocity.y()>=-.2&&Double.doubleToRawLongBits(m.fallDistance)==0)
                &&world.headlessFrameAudienceFree()
                &&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
    }
    private boolean ordinaryStillParent(Mob child,Mob adult){return ordinaryStillParent(child,adult,true);}
    private boolean ordinaryStillParent(Mob child,Mob adult,boolean sameHeight){
        return adult.name.equals(child.name)&&adult.growth!=null&&adult.growth.age()>=0
                &&(!adult.name.equals("minecraft:chicken")||stockEggVariant(adult)&&!adult.jockey&&adult.eggTime>1)
                &&adult.growth.inLove()==0&&adult.health==adult.type.health()&&adult.noAi()&&adult.noGravity&&adult.persistent()
                &&adult.velocity.equals(SavedBodyMotion.REST)&&(!sameHeight||adult.pos.y()==child.pos.y())
                &&adult.column().equals(child.column())&&world.residentSearchAccessible(adult.column())
                &&adult.fireTicks==0&&adult.air==300&&adult.frozenTicks==0&&adult.fallDistance==0
                &&adult.hurtTime==0&&adult.damageCooldown==0&&adult.death==0&&adult.impulse==null
                &&adult.stuck==LiveItemEntities.ResidentStuck.NONE&&!adult.pendingLidMove&&knownCarryPeer(adult);
    }
    private boolean canonicalFarmStroll(Mob m){
        return (m.name.equals("minecraft:cow")||m.name.equals("minecraft:mooshroom")||m.name.equals("minecraft:pig"))
                &&canonicalOrdinaryFarmTravel(m);
    }
    private boolean canonicalSheepTravel(Mob m){
        var fields=m.original.children();
        return m.name.equals("minecraft:sheep")&&!fields.containsKey("Type")
                &&(!fields.containsKey("Color")||fields.get("Color") instanceof ByteTag color&&color.value()>=0&&color.value()<16)
                &&savedAmbientBoolean(fields.get("Sheared"))&&canonicalOrdinaryFarmTravel(m);
    }
    private boolean canonicalGroundBreed(Mob m){
        return m.name.equals("minecraft:cow")&&m.ground&&!m.noGravity&&canonicalOrdinaryFarmTravel(m,true)
                &&m.growth.saved().loveCause()==null&&plainLifecycle(m.original.children())&&m.equipment.isEmpty()
                &&Double.doubleToRawLongBits(m.fallDistance)==0&&m.panicTicks==0
                &&Math.abs(m.velocity.x())<.5&&Math.abs(m.velocity.z())<.5&&m.velocity.y()<0&&m.velocity.y()>=-.2;
    }
    private boolean canonicalOrdinaryFarmTravel(Mob m){return canonicalOrdinaryFarmTravel(m,false);}
    private boolean canonicalOrdinaryFarmTravel(Mob m,boolean allowLove){
        var fields=m.original.children();
        if(m.appearance!=null){
            if(!m.appearance.sound().equals("minecraft:classic")
                    ||fields.containsKey("sound_variant")&&(!(fields.get("sound_variant") instanceof StringTag)
                    ||!m.appearance.sound().equals(Appearance.key(fields.get("sound_variant"),"")))
                    ||fields.containsKey("variant")&&(!(fields.get("variant") instanceof StringTag)
                    ||!m.appearance.variant().equals(Appearance.key(fields.get("variant"),""))))return false;
        }else if(fields.containsKey("variant")||fields.containsKey("sound_variant")
                ||fields.containsKey("Type")&&(!(fields.get("Type") instanceof StringTag type)
                ||!Set.of("red","brown").contains(type.value())))return false;
        return !fields.containsKey("Saddle")&&!fields.containsKey("saddle")&&!fields.containsKey("saddle_item")
                &&m.persistent()&&!m.noAi()&&m.followRange==16
                &&m.growth!=null&&(allowLove?m.growth.age()==0:ordinaryFarmAdultClock(m))&&!m.growth.locked()&&(allowLove||m.growth.inLove()==0)
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                &&m.health==m.type.health()&&m.hurtTime==0&&m.damageCooldown==0&&m.death==0&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&LiveItemEntities.boundedDryCarry(m.velocity)&&Double.isFinite(m.fallDistance)&&m.fallDistance>=0
                &&world.headlessFrameAudienceFree()&&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
    }
    private boolean canonicalSheepEat(Mob m){
        return m.name.equals("minecraft:sheep")&&m.ground&&m.persistent()&&!m.noAi()&&!m.noGravity
                &&m.growth!=null&&m.growth.age()==0&&!m.growth.locked()&&m.growth.inLove()==0
                &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                &&m.health==m.type.health()&&m.hurtTime==0&&m.damageCooldown==0&&m.death==0&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&m.velocity.x()==0&&m.velocity.z()==0&&m.velocity.y()<0&&m.velocity.y()>=-.2
                &&Double.doubleToRawLongBits(m.fallDistance)==0
                &&world.nativeSheepFood(m.pos)!=null;
    }
    private boolean canonicalGroundZombie(Mob m){
        return m.name.equals("minecraft:zombie")&&!m.noAi()&&!m.baby()&&m.ground&&!m.noGravity&&m.persistent()
                &&m.health==m.type.health()&&m.home==null&&m.fireTicks==0&&m.followRange==35
                &&m.air==300&&m.frozenTicks==0&&m.death==0&&m.hurtTime==0&&m.damageCooldown==0
                &&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.fallDistance==0&&LiveItemEntities.boundedDryCarry(m.velocity)&&knownCarryPeer(m)&&m.equipment.isEmpty()
                &&plainLifecycle(m.original.children())&&!m.pendingLidMove&&m.stuck==LiveItemEntities.ResidentStuck.NONE;
    }
    private boolean canonicalBlazeGround(Mob m){
        return m.blaze!=null&&m.ground&&!m.noAi()&&!m.noGravity&&m.persistent()&&m.followRange==48
                &&m.health==m.type.health()&&m.home==null&&m.fireTicks==0&&m.air==300&&m.frozenTicks==0
                &&m.death==0&&m.hurtTime==0&&m.damageCooldown==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.equipment.isEmpty()&&Double.doubleToRawLongBits(m.fallDistance)==0&&knownCarryPeer(m)
                &&Math.abs(m.velocity.x())<.5&&Math.abs(m.velocity.z())<.5&&m.velocity.y()<=0&&m.velocity.y()>=-.2
                &&plainLifecycle(m.original.children())&&!m.pendingLidMove&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                &&world.headlessFrameAudienceFree()&&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
    }
    private boolean canonicalBlazeAir(Mob m){
        return m.blaze!=null&&!m.noAi()&&!m.ground&&m.health==m.type.health()&&m.home==null&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.death==0&&m.hurtTime==0&&m.damageCooldown==0
                &&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.velocity.x()==0&&m.velocity.z()==0&&LiveItemEntities.boundedDryCarry(m.velocity)
                &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0&&knownCarryPeer(m)
                &&plainLifecycle(m.original.children())&&!m.pendingLidMove&&m.stuck==LiveItemEntities.ResidentStuck.NONE;
    }
    private boolean canonicalSavedVoid(Mob m){
        if(m.slime!=null||m.pos.y()>world.minY()-64||!m.noAi()||!m.noGravity||m.ground||m.baby()||m.jockey
                ||m.fireTicks!=0||m.air!=300||m.fallDistance!=0||!m.velocity.equals(SavedBodyMotion.REST)
                ||!m.equipment.isEmpty()||m.protection!=null||m.impulse!=null||m.lastLivingAttacker!=null||m.lastPlayer!=null
                ||m.growth!=null&&(m.growth.age()!=0||m.growth.locked()||m.growth.inLove()!=0||m.growth.forcedAgeTimer()!=0)
                ||m.chickenEgg!=null&&(!stockEggVariant(m)||m.eggTime<=1))return false;
        var f=m.original.children();
        if(!plainLifecycle(f)||f.containsKey("RootVehicle")||f.containsKey("NoPhysics")
                ||!savedAmbientDefault(f.get("FallFlying"),new ByteTag((byte)0))
                ||f.containsKey("attributes")&&(!(f.get("attributes") instanceof ListTag attrs)||!attrs.elements().isEmpty())
                ||f.containsKey("ArmorItems")||f.containsKey("HandItems")||f.containsKey("equipment")
                ||f.containsKey("Pose")||f.containsKey("Scale")||f.containsKey("scale"))return false;
        if(m.appearance!=null){
            if(f.containsKey("variant")&&!m.appearance.variant().equals(Appearance.key(f.get("variant"),"")))return false;
            if(f.containsKey("sound_variant")&&!m.appearance.sound().equals(Appearance.key(f.get("sound_variant"),"")))return false;
        }
        // Resistance's stock timed state is already owned; this damage's
        // native tags bypass it. No other active effect is claimed here.
        if(f.containsKey("active_effects")&&(m.wards==null||!(f.get("active_effects") instanceof ListTag effects)
                ||effects.elements().size()!=1||m.wards.amplifier(Kind.RESISTANCE)<0))return false;
        return ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound())!=null;
    }
    private static boolean canonicalSavedBreathing(Mob mob){return canonicalSavedBreathing(mob,false);}
    private static boolean canonicalSavedBreathing(Mob mob,boolean freezing){
        if(!(mob.name.equals("minecraft:cow")||mob.name.equals("minecraft:mooshroom")||mob.name.equals("minecraft:pig")||mob.name.equals("minecraft:sheep"))
                ||!mob.noAi()||mob.growth==null||!mob.growth.persistent()||mob.growth.age()!=0||mob.growth.locked()
                ||mob.health<=2||mob.health>mob.type.health()||!knownCarryPeer(mob))return false;
        var f=mob.original.children();
        if(freezing&&f.containsKey("TicksFrozen")&&(!(f.get("TicksFrozen") instanceof IntTag t)||t.value()<0||t.value()>140))return false;
        if(!f.keySet().stream().allMatch(k->SAVED_AMBIENT_FIELDS.contains(k)||freezing&&k.equals("TicksFrozen"))
                ||!(f.get("Air") instanceof ShortTag air)||air.value()<-19||air.value()>300
                ||!(f.get("Health") instanceof FloatTag)||LiveItemEntities.strictSavedVector(f.get("Pos"))==null
                ||LiveItemEntities.strictSavedVector(f.get("Motion"))==null||!LiveItemEntities.boundedDryCarry(mob.velocity)
                ||!(f.get("Rotation") instanceof ListTag r)||r.elementType()!=5||r.elements().size()!=2
                ||!new ByteTag((byte)1).equals(f.get("NoAI"))||!savedAmbientBoolean(f.get("NoGravity"))
                ||!new ByteTag((byte)1).equals(f.get("PersistenceRequired")))return false;
        for(String key:List.of("Age","ForcedAge","InLove","current_impulse_context_reset_grace_time","PortalCooldown"))
            if(!savedAmbientDefault(f.get(key),new IntTag(0)))return false;
        if(!savedAmbientDefault(f.get("AgeLocked"),new ByteTag((byte)0))||!savedAmbientBoolean(f.get("OnGround")))return false;
        for(String key:List.of("DeathTime","Fire"))if(!savedAmbientDefault(f.get(key),new ShortTag((short)0)))return false;
        if(f.containsKey("HurtTime")&&(!(f.get("HurtTime") instanceof ShortTag h)||h.value()<0||h.value()>10))return false;
        if(!savedAmbientBoolean(f.get("Silent"))||!savedAmbientBoolean(f.get("Invulnerable")))return false;
        if(!(f.get("fall_distance") instanceof DoubleTag fall)||!Double.isFinite(fall.value())||fall.value()<0)return false;
        if(f.containsKey("EggLayTime")||f.containsKey("IsChickenJockey"))return false;
        if(mob.appearance!=null){
            if(f.containsKey("variant")&&!(f.get("variant") instanceof StringTag t&&Set.of("minecraft:temperate","minecraft:warm","minecraft:cold").contains(t.value())))return false;
            if(f.containsKey("sound_variant")&&!(f.get("sound_variant") instanceof StringTag t&&t.value().equals(mob.appearance.sound())))return false;
        }else if(f.containsKey("variant")||f.containsKey("sound_variant"))return false;
        if(mob.name.equals("minecraft:sheep")){
            if(f.containsKey("Color")&&!(f.get("Color") instanceof ByteTag t&&t.value()>=0&&t.value()<16))return false;
            if(!savedAmbientBoolean(f.get("Sheared")))return false;
        }else if(f.containsKey("Color")||f.containsKey("Sheared"))return false;
        if(mob.name.equals("minecraft:mooshroom")){
            if(f.containsKey("Type")&&!(f.get("Type") instanceof StringTag t&&Set.of("red","brown").contains(t.value())))return false;
        }else if(f.containsKey("Type"))return false;
        return ResidentIdleAmbient.stock(mob.name,mob.appearance==null?"minecraft:classic":mob.appearance.sound())!=null;
    }
    // The supported active farm animals use these same native goals,
    // excluding Sheep's extra EatBlock and Chicken's flight/egg clocks.
    private static boolean canonicalSavedFloat(Mob mob){
        if(!(mob.name.equals("minecraft:cow")||mob.name.equals("minecraft:mooshroom")||mob.name.equals("minecraft:pig"))
                ||mob.noAi()||mob.ground||mob.growth==null||!mob.growth.persistent()||mob.growth.age()!=0||mob.growth.locked()
                ||mob.health!=mob.type.health()||!knownCarryPeer(mob))return false;
        var f=mob.original.children();
        if(!SAVED_AMBIENT_FIELDS.containsAll(f.keySet())||!(f.get("Health") instanceof FloatTag)
                ||LiveItemEntities.strictSavedVector(f.get("Pos"))==null||LiveItemEntities.strictSavedVector(f.get("Motion"))==null
                ||Double.doubleToRawLongBits(mob.velocity.x())!=0||Double.doubleToRawLongBits(mob.velocity.z())!=0
                ||!Double.isFinite(mob.velocity.y())||Math.abs(mob.velocity.y())>.25
                ||!(f.get("Rotation") instanceof ListTag r)||r.elementType()!=5||r.elements().size()!=2
                ||!new FloatTag(0).equals(r.elements().get(0))||!new FloatTag(0).equals(r.elements().get(1))
                ||!savedAmbientDefault(f.get("NoAI"),new ByteTag((byte)0))||!savedAmbientBoolean(f.get("NoGravity"))
                ||!new ByteTag((byte)1).equals(f.get("PersistenceRequired")))return false;
        for(String key:List.of("Age","ForcedAge","InLove","current_impulse_context_reset_grace_time","PortalCooldown"))
            if(!savedAmbientDefault(f.get(key),new IntTag(0)))return false;
        for(String key:List.of("AgeLocked","Invulnerable","OnGround"))
            if(!savedAmbientDefault(f.get(key),new ByteTag((byte)0)))return false;
        for(String key:List.of("DeathTime","HurtTime","Fire"))if(!savedAmbientDefault(f.get(key),new ShortTag((short)0)))return false;
        if(!savedAmbientDefault(f.get("Air"),new ShortTag((short)300))||!savedAmbientBoolean(f.get("Silent"))
                ||!(f.get("fall_distance") instanceof DoubleTag d)||!Double.isFinite(d.value())||d.value()<0
                ||f.containsKey("Color")||f.containsKey("Sheared")||f.containsKey("EggLayTime")||f.containsKey("IsChickenJockey"))return false;
        if(mob.appearance!=null){
            if(f.containsKey("variant")&&!(f.get("variant") instanceof StringTag t&&Set.of("minecraft:temperate","minecraft:warm","minecraft:cold").contains(t.value())))return false;
            if(f.containsKey("sound_variant")&&!(f.get("sound_variant") instanceof StringTag t&&t.value().equals(mob.appearance.sound())))return false;
        }else if(f.containsKey("variant")||f.containsKey("sound_variant"))return false;
        if(mob.name.equals("minecraft:mooshroom")){
            if(f.containsKey("Type")&&!(f.get("Type") instanceof StringTag t&&Set.of("red","brown").contains(t.value())))return false;
        }else if(f.containsKey("Type"))return false;
        return true;
    }
    private static boolean canonicalSavedAmbient(Mob mob,boolean shortBurn){
        if(!(mob.name.equals("minecraft:cow")||mob.name.equals("minecraft:mooshroom")||
                mob.name.equals("minecraft:pig")||mob.name.equals("minecraft:sheep")||mob.name.equals("minecraft:chicken")))return false;
        if(!mob.noAi()||!mob.noGravity||mob.growth==null||!mob.growth.persistent()||mob.growth.age()!=0||mob.growth.locked())return false;
        var f=mob.original.children();
        if(!SAVED_AMBIENT_FIELDS.containsAll(f.keySet())||!(f.get("UUID") instanceof IntArrayTag u)||u.length()!=4||
                !(f.get("Pos") instanceof ListTag p)||p.elementType()!=6||p.elements().size()!=3||
                !(f.get("Motion") instanceof ListTag v)||v.elementType()!=6||v.elements().size()!=3||
                !(f.get("Rotation") instanceof ListTag r)||r.elementType()!=5||r.elements().size()!=2||
                (f.get("Health")!=null&&!(f.get("Health") instanceof FloatTag h&&h.value()==mob.type.health()))||
                !new ByteTag((byte)1).equals(f.get("NoAI"))||!new ByteTag((byte)1).equals(f.get("NoGravity"))||
                !new ByteTag((byte)1).equals(f.get("PersistenceRequired"))||mob.ground||mob.health!=mob.type.health()||
                !mob.velocity.equals(new Vec3(0,0,0)))return false;
        // The ordinary motion decoder normalizes signed zero; the private
        // constructor receipt admits only the canonical raw saved zeros.
        for(var entry:v.elements())if(!(entry instanceof DoubleTag d)||Double.doubleToRawLongBits(d.value())!=0)return false;
        for(String key:List.of("Age","ForcedAge","InLove","current_impulse_context_reset_grace_time","PortalCooldown"))
            if(!savedAmbientDefault(f.get(key),new IntTag(0)))return false;
        for(String key:List.of("AgeLocked","Invulnerable","OnGround"))
            if(!savedAmbientDefault(f.get(key),new ByteTag((byte)0)))return false;
        for(String key:List.of("DeathTime","HurtTime"))
            if(!savedAmbientDefault(f.get(key),new ShortTag((short)0)))return false;
        if(shortBurn){
            // Fire ticks below 20 can only decrease to zero on this ordinary
            // saved adult. The established damage and all chicken/slime/AI
            // paths are separate; no clock is guessed after a damage pulse.
            if(mob.chickenEgg!=null||!(f.get("Fire") instanceof ShortTag t&&t.value()>0&&t.value()<20))return false;
        }else if(!savedAmbientDefault(f.get("Fire"),new ShortTag((short)0)))return false;
        if(!savedAmbientDefault(f.get("fall_distance"),new DoubleTag(0)))return false;
        if(!savedAmbientDefault(f.get("Air"),new ShortTag((short)300)))return false;
        if(!savedAmbientBoolean(f.get("Silent")))return false;
        if(mob.chickenEgg!=null){
            // Only normal saved adult unmounted chickens before their
            // first due lay. Do not accept arbitrary or malformed timers.
            if(!savedAmbientDefault(f.get("IsChickenJockey"),new ByteTag((byte)0))||mob.jockey||
                    f.containsKey("EggLayTime")&&!(f.get("EggLayTime") instanceof IntTag t&&t.value()>=1&&t.value()<=11999))return false;
        }else if(f.containsKey("EggLayTime")||f.containsKey("IsChickenJockey"))return false;
        if(mob.appearance!=null){
            if(f.containsKey("variant")&&!(f.get("variant") instanceof StringTag t&&Set.of("minecraft:temperate","minecraft:warm","minecraft:cold").contains(t.value())))return false;
            if(f.containsKey("sound_variant")&&!(f.get("sound_variant") instanceof StringTag t&&t.value().equals(mob.appearance.sound())
                    &&ResidentIdleAmbient.stock(mob.name,t.value())!=null))return false;
        }else if(f.containsKey("variant")||f.containsKey("sound_variant"))return false;
        if(mob.name.equals("minecraft:sheep")){
            if(f.containsKey("Color")&&!(f.get("Color") instanceof ByteTag t&&t.value()>=0&&t.value()<16))return false;
            if(!savedAmbientBoolean(f.get("Sheared")))return false;
        }else if(f.containsKey("Color")||f.containsKey("Sheared"))return false;
        if(mob.name.equals("minecraft:mooshroom")){
            if(f.containsKey("Type")&&!(f.get("Type") instanceof StringTag t&&Set.of("red","brown").contains(t.value())))return false;
        }else if(f.containsKey("Type"))return false;
        return true;
    }
    private static boolean savedAmbientBoolean(Tag value){return value==null||value instanceof ByteTag b&&(b.value()==0||b.value()==1);}
    private static boolean savedAmbientDefault(Tag actual,Tag expected){return actual==null||expected.equals(actual);}
    private static boolean plainLifecycle(Map<String,Tag> fields){
        if(fields.containsKey("Passengers")||fields.containsKey("Vehicle")||fields.containsKey("Leash")
                ||fields.containsKey("leash")||fields.containsKey("sleeping_pos"))return false;
        return ResidentDamageEffects.handlesAll(fields.get("active_effects"));
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player){
        follow(id,entity,player,-1,-1);
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand){
        follow(id,entity,player,mainHand,offHand,ResidentHostileSight.PLAIN);
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,ResidentHostileSight sight){
        follow(id,entity,player,mainHand,offHand,sight,null);
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,ResidentHostileSight sight,String scoreboardName){
        follow(id,entity,player,mainHand,offHand,sight,scoreboardName,true);
    }
    void follow(UUID id,int entity,calcite.game.AuthoritativeMovement.Snapshot player,int mainHand,int offHand,
                ResidentHostileSight sight,String scoreboardName,boolean naturalInLevel){
        var mode=player.profile().mode();
        // A removed death-animation player can still have a loaded
        // motion snapshot. Its actual session entity-presence flag, not
        // the load/respawn posture, owns this natural cut.
        boolean inLevel=naturalInLevel&&player.loaded()&&!player.profile().posture().changingDimension()
                &&mode!=calcite.game.AuthoritativeMovement.Mode.SPECTATOR;
        boolean current=inLevel&&player.profile().body().alive()&&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE;
        if(current){
            if(!id.equals(farmPlayerPresent)||farmPlayerEntity!=entity){
                farmPlayerPresent=id;farmPlayerEntity=entity;playerPresence++;
            }
        }else if(id.equals(farmPlayerPresent)){farmPlayerPresent=null;playerPresence++;}
        if(inLevel){
            var before=naturalPlayers.put(id,new NaturalPlayer(entity,player.position(),player.box()));
            if(before==null||!before.position().equals(player.position()))despawnPlayers.clear();
        }else if(naturalPlayers.remove(id)!=null)despawnPlayers.clear();
        if(!player.loaded()||!player.profile().body().alive()
                ||mode==calcite.game.AuthoritativeMovement.Mode.SPECTATOR){
            nearbyPlayers.remove(id);
            players.remove(id);return;
        }
        var body=player.profile().body();
        var seen=new Player(entity,player.position(),player.box(),mainHand,offHand,(float)body.pose().eyeHeight(body.scale()),sight,scoreboardName,inLevel);
        nearbyPlayers.put(id,seen);
        // Native players_in_order excludes removed/other-level players,
        // even if their last motion sample still described a living body.
        // Keep the existing Alive peer/tempt roster separate from hostile
        // target admission; do not invent a new player permission.
        if(!inLevel||mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE)players.remove(id);
        else players.put(id,seen);
    }
    void forgetPlayer(int entity){
        if(farmPlayerPresent!=null&&farmPlayerEntity==entity){farmPlayerPresent=null;playerPresence++;}
        players.values().removeIf(player->player.entity()==entity);
        if(naturalPlayers.values().removeIf(player->player.entity()==entity))despawnPlayers.clear();
        nearbyPlayers.values().removeIf(player->player.entity()==entity);
    }
    List<Attack> attacks(){return List.copyOf(attacks);}
    List<Death> deaths(){return List.copyOf(deaths);}
    void breedingSpawn(java.util.function.Predicate<LiveItemEntities.NaturalSpawn> gate){
        breedingGate=Objects.requireNonNull(gate);
    }
    boolean name(Target target,StringTag name){return name(target,(Tag)name);}
    boolean name(Target target,Tag name){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.health<=0)return false;
        // The existing passive literal item component projection is the
        // boundary. Native named_by copies that component to CustomName
        // and metadata; don't introduce interactive/world-resolved text.
        var projected=Presentation.passiveItemName(name);
        if(projected==null)return false;
        mob.retireSavedAmbient();
        var old=mob.presentation;
        mob.presentation=new Presentation(projected,old.visible(),old.silent(),old.glowing(),old.visualFire());
        mob.namedPersistent=true;dirty.add(mob.column());return true;
    }
    AnimalGrowth.Feeding feed(Target target,int item,UUID player){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.growth==null)return AnimalGrowth.Feeding.PASS;
        var fed=mob.growth.feed(mob.health>0,food(mob.name,item),true,player);
        if(fed!=AnimalGrowth.Feeding.PASS)mob.retireSavedAmbient();
        if(fed==AnimalGrowth.Feeding.STARTED_LOVE)mob.hearts++;
        if(fed!=AnimalGrowth.Feeding.PASS)dirty.add(mob.column());
        return fed;
    }
    AnimalGrowth.Lock useGoldenDandelion(Target target){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.growth==null)return AnimalGrowth.Lock.PASS;
        var lock=mob.growth.useGoldenDandelion(mob.health>0,false);
        if(lock!=AnimalGrowth.Lock.PASS){mob.retireSavedAmbient();dirty.add(mob.column());}
        return lock;
    }
    boolean dye(Target target,int color){
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||!mob.name.equals("minecraft:sheep")||mob.health<=0
                ||mob.sheared||mob.color==color)return false;
        mob.retireSavedAmbient();mob.color=color;dirty.add(mob.column());return true;
    }
    record MooshroomBody(Vec3 position,float height,boolean silent){}
    MooshroomBody mooshroomBody(Target target){
        var mob=mobs.get(target.uuid());
        return mob!=null&&mob.id==target.entity()&&mob.health>0&&!mob.baby()&&mob.name.equals("minecraft:mooshroom")
                ?new MooshroomBody(mob.pos,(float)mob.height(),mob.presentation.silent()):null;
    }
    record MooshroomConversion(Target target,CompoundTag source,int variant,float height){}
    MooshroomConversion mooshroomConversion(Target target)throws IOException{
        var m=mobs.get(target.uuid());
        if(m==null||!target.equals(targetRow(m))||!m.name.equals("minecraft:mooshroom")||m.health<=0||m.baby()
                ||m.growth==null||m.death!=0||m.fireTicks>0||m.impulse!=null||m.frozenTicks!=0
                ||m.lastLivingAttacker!=null||m.lastPlayer!=null||m.pendingLidMove||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!plainLifecycle(m.original.children())||!world.available(m.column())||!world.residentSearchAccessible(m.column())
                ||world.residentInWater(m.box())||world.residentInLava(m.box()))return null;
        teams.refresh();if(!teams.ordinary(m.uuid))return null;
        var row=m.save();
        if(!StockMooshroomShear.ordinary(row.children()))return null;
        return new MooshroomConversion(target,row,m.mushroomType,(float)m.height());
    }
    View convertMooshroom(MooshroomConversion cut,NaturalMob identity,Runnable addMushrooms)throws IOException{
        if(!Objects.equals(cut,mooshroomConversion(cut.target()))||!identity.type().equals("minecraft:cow")||identity.birth()==null)return null;
        var old=mobs.get(cut.target().uuid());
        var row=StockMooshroomShear.cow(cut.source(),identity.uuid());
        var cow=new Mob(identity.entity(),identity.uuid(),identity.type(),type(identity.type()),row,old.pos,old.velocity,10,0,identity.birth());
        cow.rotation(old.yaw,old.pitch);cow.ground=old.ground;
        // Native snap_to changes body position/yaw/pitch but not the fresh
        // constructor head yaw. converted_from carries its old body rot.
        cow.look=new ResidentLookControl(identity.birth().constructorYaw(),old.look==null?old.yaw:old.look.bodyYaw());
        if(!teams.finishSplit(old.uuid,List.of(cow.uuid)))return null;
        addMushrooms.run();add(cow);remove(old);dirty.add(old.column());return cow.view();
    }
    boolean currentConvertedCow(View cow){
        var current=mobs.get(cow.uuid());
        return current!=null&&current.name.equals("minecraft:cow")&&cow.equals(current.view());
    }
    boolean ordinaryMushroomStew(Target target){
        var mob=mobs.get(target.uuid());
        return mob!=null&&mob.id==target.entity()&&mob.health>0&&!mob.baby()
                &&mob.name.equals("minecraft:mooshroom")&&mob.mushroomStewEffects==null;
    }
    /** Calx MushroomCow.thunderHit ignores repeated hits from the same bolt. */
    boolean mooshroomLightning(UUID uuid,int bolt) {
        var mob=mobs.get(uuid);
        if(mob==null||mob.health<=0||!mob.name.equals("minecraft:mooshroom")||mob.lastLightningBolt==bolt)return false;
        mob.retireSavedAmbient();mob.lastLightningBolt=bolt;
        mob.mushroomType=1-mob.mushroomType;
        dirty.add(mob.column());
        return true;
    }
    enum FlowerFeed { PASS, FED, ALREADY_FULL }
    /** The caller consumes the flower and emits the corresponding particles and sound on FED. */
    FlowerFeed feedMooshroomFlower(Target target,int item) {
        var mob=mobs.get(target.uuid());
        if(mob==null||mob.id!=target.entity()||mob.health<=0||mob.baby()
                ||!mob.name.equals("minecraft:mooshroom")||mob.mushroomType!=1)return FlowerFeed.PASS;
        String flower=calcite.world.StockItemData.name(item);
        String effect;
        int duration;
        switch(flower){
            case "minecraft:dandelion","minecraft:golden_dandelion","minecraft:blue_orchid" -> {effect="saturation";duration=7;}
            case "minecraft:torchflower","minecraft:poppy" -> {effect="night_vision";duration=100;}
            case "minecraft:allium" -> {effect="fire_resistance";duration=60;}
            case "minecraft:azure_bluet","minecraft:open_eyeblossom" -> {effect="blindness";duration=220;}
            case "minecraft:red_tulip","minecraft:orange_tulip","minecraft:white_tulip","minecraft:pink_tulip" -> {effect="weakness";duration=140;}
            case "minecraft:oxeye_daisy" -> {effect="regeneration";duration=140;}
            case "minecraft:cornflower" -> {effect="jump_boost";duration=100;}
            case "minecraft:wither_rose" -> {effect="wither";duration=140;}
            case "minecraft:lily_of_the_valley" -> {effect="poison";duration=220;}
            case "minecraft:closed_eyeblossom" -> {effect="nausea";duration=140;}
            default -> {return FlowerFeed.PASS;}
        }
        if(mob.mushroomStewEffects!=null)return FlowerFeed.ALREADY_FULL;
        // The same stock canonical saved field, including NBT key order,
        // is retained at the point this ordinary flower supplies it.
        mob.retireSavedAmbient();mob.mushroomStewEffects=calcite.world.SavedMooshroomStew.read(new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:"+effect),"duration",new IntTag(duration))))));
        dirty.add(mob.column());
        return FlowerFeed.FED;
    }
    /** Read before reserving a suspicious stew result, then clear only after its exchange commits. */
    Tag mooshroomStewEffects(Target target) {
        var mob=mobs.get(target.uuid());
        return mob!=null&&mob.id==target.entity()&&mob.health>0&&!mob.baby()
                &&mob.name.equals("minecraft:mooshroom")?mob.mushroomStewEffects:null;
    }
    boolean clearMooshroomStewEffects(Target target,Tag observed) {
        var mob=mobs.get(target.uuid());
        if(observed==null||mob==null||mob.id!=target.entity()||!Objects.equals(mob.mushroomStewEffects,observed))return false;
        mob.retireSavedAmbient();mob.mushroomStewEffects=null;dirty.add(mob.column());return true;
    }
    Optional<WorldgenRandom.Legacy> shearingRandom(Target target){
        var mob=shearable(target);
        if(mob==null)return Optional.empty();
        return Optional.of(WorldgenRandom.Legacy.fromState(mob.sheepRandom.snapshot()));
    }
    void shear(Target target,WorldgenRandom.Legacy random){
        var mob=shearable(target);
        if(mob==null)throw new IllegalStateException("reserved sheep is no longer shearable");
        mob.retireSavedAmbient();
        if(mob.nativeBodyRandom)mob.sheepRandom.restore(random.snapshot());else mob.sheepRandom=random;
        mob.sheared=true;dirty.add(mob.column());
    }
    private Mob shearable(Target target){
        var mob=mobs.get(target.uuid());
        return mob!=null&&mob.id==target.entity()&&mob.name.equals("minecraft:sheep")&&mob.health>0
                &&!mob.baby()&&!mob.sheared?mob:null;
    }
    private static boolean food(String type,int item){
        String name=calcite.world.StockItemData.name(item);
        return switch(type){
            case "minecraft:cow","minecraft:mooshroom","minecraft:sheep" -> name.equals("minecraft:wheat");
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
        tick(active,relisted,Set.of(),activate,difficulty,owner);
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,Set<ChunkPos> listed,
              LiveExperienceOrbs.Activate activate,int difficulty,LiveItemEntities owner)throws IOException{
        tick(active,relisted,listed,activate,difficulty,owner,0);
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,Set<ChunkPos> listed,
              LiveExperienceOrbs.Activate activate,int difficulty,LiveItemEntities owner,long gameTime)throws IOException{
        tick(active,relisted,listed,activate,difficulty,owner,gameTime,true);
    }
    void tick(Collection<ChunkPos> active,List<ChunkPos> relisted,Set<ChunkPos> listed,
              LiveExperienceOrbs.Activate activate,int difficulty,LiveItemEntities owner,long gameTime,boolean includeFireballs)throws IOException{
        // The native raw path cache is level/Entities-owned, not
        // regenerated on each Stroll request. Only the uninterrupted
        // sole witnessed Float stream may own its otherwise unknown
        // history; no new actor or held owner is admitted here.
        if(world.nativeFloatPathCacheKnown()){
            if(owner==null||mobs.size()>1||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                    ||!owner.completeFloatPathCacheRoster())
                world.nativeFloatPathCacheUnproved();
            else if(mobs.size()==1){
                var m=mobs.values().iterator().next();
                if(m.floatGoal==null||m.groundZombie!=null||m.blazeGround!=null||m.blazeAir!=null
                        ||m.chickenTravel!=null||m.airBreed!=null||m.groundBreed!=null||m.nativeParent!=null
                        ||m.groundMotion!=null||m.pigStroll!=null||m.sheepTravel!=null||m.sheepEat!=null||m.dryStroll!=null)
                    world.nativeFloatPathCacheUnproved();
            }
        }
        var phase=new ResidentPhase(Set.copyOf(active),listed,activate,difficulty,owner,gameTime);
        var ticking=phase.ticking;
        var prepared=new PreparedMobTurn(phase);
        // A living phase can follow item merges and natural admissions:
        // capture its actual roster here, never at the earlier item phase.
        var residentTurn=turns.snapshot(mobs.slots,relisted,MobSlot::column,slot->ResidentTurns.section(slot.read().pos.y()));
        for(var slot:byId.phaseTurns(residentTurn)){
            var m=slot.read();
            m.growthParticles=List.of();
            m.eggSound=null;
            m.stockChickenGiftAt=null;
            var from=m.column();
            if(m.rabbit!=null){
                if(!ticking.contains(from))continue;
                if(!tickStaticRabbit(m,owner,from)){owner.returnSavedResident(from,m.save());remove(m);}
                continue;
            }
            prepared.open(slot,from);
            try{
                if(prepareMob(prepared))startPreparedMob(prepared);
                // Body stages yield an owned outcome. Reduce it at this
                // exact source turn before visiting another local body.
                applyBodyEffects(prepared);
                prepared.require(BodyStage.SETTLED);
            }finally{
                // Even an existing failed callback leaves the same mutated
                // body available for the owner's established failure handling,
                // never an empty live slot or a newly constructed actor.
                prepared.release();
            }
        }
        if(includeFireballs)fireballs.tick(ticking,relisted,activate,owner,gameTime);
        phase.publishEffects();
        if(farmPlayerPresent!=null&&(players.size()!=1||!players.containsKey(farmPlayerPresent))){farmPlayerPresent=null;playerPresence++;}
        players.clear();nearbyPlayers.clear();naturalPlayers.clear();despawnPlayers.clear();
    }

    /** Native prepare/lend/run/publication boundaries, still all on this
     * coordinator. Only already admitted bodies may enter this continuation.
     * Retain the actual body and its transient RNG/AI/impulse state, never
     * round-trip through NBT or lend the live world to another thread. */
    private static final class ResidentPhase {
        final Set<ChunkPos> ticking,listed;
        final LiveExperienceOrbs.Activate activate;
        final int difficulty;
        final LiveItemEntities owner;
        final long gameTime;
        int darkening=Integer.MIN_VALUE; // actual lazy level place.darken observation
        Boolean burns;
        ArrayList<MobSlot> visibilityChanged;
        ResidentPhase(Set<ChunkPos> ticking,Set<ChunkPos> listed,LiveExperienceOrbs.Activate activate,
                      int difficulty,LiveItemEntities owner,long gameTime){
            this.ticking=ticking;this.listed=listed;this.activate=activate;this.difficulty=difficulty;this.owner=owner;this.gameTime=gameTime;
        }
        void effectsChanged(MobSlot slot){
            if(visibilityChanged==null)visibilityChanged=new ArrayList<>();
            visibilityChanged.add(slot);
        }
        void publishEffects(){
            // Native updateDirtyEffects is after the body phases, not a
            // mid-turn visibility change. Retain the actual deferred body.
            if(visibilityChanged!=null)for(var slot:visibilityChanged){var mob=slot.read();mob.effects=mob.wards.effectView();}
        }
    }
    private enum BodyStage { CLOSED, PREPARING, BASE, TRAVEL, YIELDED, REDUCING, SETTLED }
    // Native yield_turn/apply_turn keep the completion separate from the
    // borrowed body. Refused and retired turns are outcomes too, not a
    // second worker mutation of the live roster.
    private enum BodyPost { PARK, SAVE, DESPAWN, BODY, GROUND, GROUND_MOVED }
    private enum BodyTerminal { NONE, DEATH, VOID_SLIME_CHECK }

    // Scalar, immutable facts obtained at the actual post-base read boundary.
    // Other body geometry/goal queries stay on the existing live owner.
    private record TravelCut(boolean blazeWet,boolean sunDue,boolean wetAtEntry,
                             Aabb sunEntry,double fallAtEntry,int darkening){}
    private static final class PreparedMobTurn {
        final ResidentPhase phase;
        final Thread coordinator=Thread.currentThread();
        MobSlot slot;Mob body;ChunkPos from;
        BodyStage stage=BodyStage.CLOSED;
        // Reusable, typed owner receipt. Not a history or queue of
        // mutable callbacks. No allocation per body, no foreign handles.
        BodyPost post;
        BodyTerminal terminal=BodyTerminal.NONE;
        ChunkPos destination;
        boolean visibilityChanged;
        PreparedMobTurn(ResidentPhase phase){this.phase=phase;}
        void open(MobSlot source,ChunkPos column){
            require(BodyStage.CLOSED);slot=source;body=source.take(this);from=column;stage=BodyStage.PREPARING;
        }
        void require(BodyStage expected){
            if(stage!=expected)throw new IllegalStateException("resident body continuation is "+stage+", expected "+expected);
        }
        void prepared(){require(BodyStage.PREPARING);stage=BodyStage.BASE;}
        void travel(){require(BodyStage.BASE);stage=BodyStage.TRAVEL;}
        void stop(BodyPost result){
            if((stage!=BodyStage.PREPARING&&stage!=BodyStage.BASE)
                    ||(result!=BodyPost.PARK&&result!=BodyPost.SAVE&&result!=BodyPost.DESPAWN))
                throw new IllegalStateException("body already yielded or advanced");
            post=result;stage=BodyStage.YIELDED;
        }
        void complete(BodyPost result,ChunkPos at){complete(result,at,BodyTerminal.NONE);}
        void complete(BodyPost result,ChunkPos at,BodyTerminal after){
            if((stage!=BodyStage.BASE&&stage!=BodyStage.TRAVEL)
                    ||(result!=BodyPost.BODY&&result!=BodyPost.GROUND&&result!=BodyPost.GROUND_MOVED))
                throw new IllegalStateException("body completion already yielded");
            post=result;destination=Objects.requireNonNull(at);terminal=Objects.requireNonNull(after);
            stage=BodyStage.YIELDED;
        }
        void release(){
            slot.giveBack(this);slot=null;body=null;from=null;
            post=null;destination=null;terminal=BodyTerminal.NONE;visibilityChanged=false;stage=BodyStage.CLOSED;
        }
    }
    /** Native prepare_mob: source acceptance and actual follower-distance
     * despawn precede any base clocks, damage, effects or movement. */
    private boolean prepareMob(PreparedMobTurn turn)throws IOException{
        turn.require(BodyStage.PREPARING);
        var m=turn.body;var from=turn.from;
        var ticking=turn.phase.ticking;var listed=turn.phase.listed;var owner=turn.phase.owner;int difficulty=turn.phase.difficulty;
        if(!ticking.contains(from)){
            turn.stop(listed.contains(from)&&despawn(m,difficulty)?BodyPost.DESPAWN:BodyPost.PARK);
            return false;
        }
        // If the known dry body becomes unsupported, hand its last authoritative record
        // back to the held sidecar before any movement, sound or RNG mutation.
        if(m.slime!=null&&difficulty!=0&&(!m.slime.held(world,m.pos,m.ground)
                &&!(m.health>0&&m.slime.ai!=null&&mobs.size()==1&&players.isEmpty()&&nearbyPlayers.isEmpty()
                    &&naturalPlayers.isEmpty()&&world.nativeGroundSlimeHeld(m.pos,m.slime.width(),m.ground))
                ||!(m.slime.ai==null?(m.invulnerable?isolatedDryCarry(m,SavedBodyMotion.REST):isolatedIdleSlimes(m)):isolatedSlimePursuit(m,m.pos))||!owner.isolatedSavedSlime(m.box())
                ||m.slime.ai!=null&&(!heldActiveSlimeGroup(m)||!owner.noSlimeReceivers(m.pos)||(!world.stockSlimeRainSupported()||m.fireTicks>0)&&(rain.test(eyesAt(m))||rain.test(new BlockPos((int)Math.floor(m.pos.x()),(int)Math.floor(m.pos.y()),(int)Math.floor(m.pos.z()))))))){
            turn.stop(BodyPost.SAVE);return false;
        }
        // Native Entities.prepare_mob runs checkDespawn before baseTick.
        // A discarded body is already removed for every living-only
        // damage/effect/ambient check, even if it had begun dying.
        // Retire only the current admitted row, with no death event,
        // equipment/drop pulse or new constructor on this turn.
        if(despawn(m,difficulty)){
            turn.stop(BodyPost.DESPAWN);return false;
        }
        turn.prepared();
        return true;
    }
    /** Exact tick_start/base continuation; no callback is moved across the
     * preparation boundary and retired/dead routes cannot resume travel. */
    private void startPreparedMob(PreparedMobTurn turn)throws IOException{
        turn.require(BodyStage.BASE);
        var m=turn.body;var from=turn.from;var owner=turn.phase.owner;var activate=turn.phase.activate;
        m.beforeSunWear=null;
        m.visualFireShown=m.presentation.visualFire();
        m.lateRainFireShown=false;m.shortBurnTurn=false;m.lateGroundZombieSunIgnition=false;
        if(m.extinguishCooldown>0)m.extinguishCooldown--;
        if(m.shortBurnExpected>=0&&m.shortBurnExpected!=m.fireTicks)m.retireSavedAmbient();
        if(m.invulnerableTime>0)m.invulnerableTime--;
        if(m.portalCooldown>0)m.portalCooldown--;
        if(m.fireTicks>0){
            if(m.blaze!=null)m.fireTicks=0;
            else{
                boolean pulse=m.fireTicks--%20==0;
                if(pulse&&m.health>0&&!world.residentInLava(m.box()))owner.mobBurned(targetRow(m));
            }
        }
        if(m.shortBurnExpected>=0)m.shortBurnExpected=m.fireTicks;
        // Native Mob.base_tick_to_air tests the entry feet below
        // min_y−64, after fire and before living timers/air. There is
        // no instant discard at the end of travel for an ordinary mob.
        if(m.voidRandom!=null&&(!canonicalSavedVoid(m)||world.mobDrops()||ambientSounds==null
                ||owner==null||!isolatedDryCarry(m,SavedBodyMotion.REST)||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST))){
            m.voidRandom=null;m.ambientUnproved=true;
        }
        if(owner!=null&&m.slime==null&&m.health>0&&m.pos.y()<world.minY()-64){
            long before=m.hurtSequence;
            m.voidStriking=true;
            try{owner.mobVoid(targetRow(m));}finally{m.voidStriking=false;}
            m.noAction=0;
            if(m.voidRandom!=null&&m.hurtSequence!=before){
                var sound=m.health>0?m.voidAmbient.hurt(m.voidVoice,m.pos,m.voidRandom,m.presentation.silent()):
                        m.voidAmbient.death(m.voidVoice,m.pos,m.voidRandom,m.presentation.silent());
                if(sound!=null)ambientSounds.accept(sound);
            }
        }
        tickNativeBreathingBase(m,owner);
        if(m.hurtTime>0)m.hurtTime--;
        if(m.damageCooldown>0)m.damageCooldown--;
        // baseTick forgets the player on the turn after the counter reaches zero.
        if(m.playerMemory>0)m.playerMemory--;else m.lastPlayer=null;
        if(m.lastLivingAttacker!=null){
            m.ticksSinceAttack++;
            var player=owner.projectilePlayers.get(m.lastLivingAttacker);
            var resident=player==null?mobs.get(m.lastLivingAttacker):null;
            // An unloaded attacker keeps its UUID, even past the usual expiry.
            if(player!=null||resident!=null){
                boolean alive=player!=null?player.alive():resident.health>0;
                if(!alive||m.ticksSinceAttack>100)m.lastLivingAttacker=null;
            }
        }
        boolean alreadyDying=m.health<=0;
        if(m.wards!=null){
            m.wards.tick(m.age+1,m.id,owner);
            if(m.effects!=m.wards.effectView()){
                turn.visibilityChanged=true;
            }
        }
        if(m.health<=0){
            if(alreadyDying&&++m.death>=20){
                if(m.slime!=null&&!splitSlime(m,owner)){
                    m.death=19;turn.stop(BodyPost.SAVE);return;
                }
                turn.complete(BodyPost.BODY,from,BodyTerminal.DEATH);
                return;
            }
            // isImmobile disables AI input, not ordinary residual motion. The
            // dead body's living-only inside/landing effects remain skipped.
            if(m.slime!=null){
                if(m.slime.ai==null){
                    // NoAI still suppresses travel even when dying.
                    m.velocity=new Vec3(snapSmall(m.velocity.x()),snapSmall(m.velocity.y()),snapSmall(m.velocity.z()));
                }else if(!tickActiveSlime(m,owner,true)){
                    turn.stop(BodyPost.SAVE);return;
                }
            }else corpseTravel(m,from,activate,owner);
            // Native tick_thinking_on still enters aiStep on a retained
            // dying ordinary animal; immobile only suppresses its AI.
            // Age progression is alive-only, but the late forced-age
            // and lock particle clocks (and Animal.step love) still run
            // until baseTick actually removes the body at deathTime 20.
            tickAnimalGrowth(m,activate);
            turn.complete(BodyPost.BODY,from);
            return;
        }
        if(m.slime!=null&&m.slime.ai!=null){
            if(!tickActiveSlime(m,owner,false)){
                turn.stop(BodyPost.SAVE);return;
            }
            pushActiveSlime(m);
            turn.complete(BodyPost.GROUND,from);return;
        }
        var facts=prepareTravelCut(turn);
        turn.travel();
        resumePreparedMob(turn,facts);
    }
    private TravelCut prepareTravelCut(PreparedMobTurn turn)throws IOException{
        turn.require(BodyStage.BASE);
        var m=turn.body;
        // Body.update_fluids is a base-turn observation, not a test of the endpoint.
        boolean blazeWet=m.blaze!=null&&world.residentInWater(m.box());
        // detectEquipmentUpdates runs after baseTick effects, before AI and movement.
        m.defense=m.equippedDefense;if(m.absorption!=null)m.absorption.equip();
        boolean sunDue=false,wetAtEntry=false;
        Aabb sunEntry=null;double fallAtEntry=0;
        if(m.name.equals("minecraft:zombie")){
            var eyes=eyesAt(m);
            if(sunBurning==null){
                float light=(float)sunlight.applyAsDouble(eyes);
                if(sunRoll(m,light)&&world.fluid(m.pos)!=LiveItemEntities.Fluid.WATER&&!sunProtected(m))
                    m.fireTicks=Math.max(m.fireTicks,m.defense.burning(160));
            }else{
                if(turn.phase.burns==null)turn.phase.burns=sunBurning.getAsBoolean();
                sunDue=turn.phase.burns;
                if(sunDue){
                    sunEntry=m.box();fallAtEntry=m.fallDistance;
                    wetAtEntry=world.residentInWater(sunEntry);
                }
            }
            if(turn.phase.darkening==Integer.MIN_VALUE)turn.phase.darkening=magicDarkening.getAsInt();
            if(magicLight(eyes,turn.phase.darkening)>.5F)brightIdle(m);
        }else if(m.blaze!=null){
            // Blaze.getLightLevelDependentMagicValue is always one, even in darkness.
            brightIdle(m);
        }
        return new TravelCut(blazeWet,sunDue,wetAtEntry,sunEntry,fallAtEntry,turn.phase.darkening);
    }
    /** The existing AI/physics and callbacks consume the same transient
     * body once under its coordinator. No worker may perform these reads. */
    private void resumePreparedMob(PreparedMobTurn turn,TravelCut cut)throws IOException{
        turn.require(BodyStage.TRAVEL);
        var m=turn.body;var from=turn.from;var owner=turn.phase.owner;var activate=turn.phase.activate;
        int difficulty=turn.phase.difficulty;long gameTime=turn.phase.gameTime;
        boolean blazeWet=cut.blazeWet,sunDue=cut.sunDue,wetAtEntry=cut.wetAtEntry;
        Aabb sunEntry=cut.sunEntry;double fallAtEntry=cut.fallAtEntry;int darkening=cut.darkening;
        if(m.groundZombie!=null){
            if(tickNativeGroundZombie(m,from,owner,gameTime,difficulty,sunDue,darkening)){
                finishResidentAttack(m,owner);finishAlert(m);turn.complete(BodyPost.GROUND,from);return;
            }
            // An unproved turn may run other goals. Do not restart a
            // partial navigation or deliver a duplicate goal strike.
            m.attackDelay=Math.max(m.attackDelay,m.groundZombie.untilAttack()+1);
            m.groundZombie=null;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.blazeGround!=null){
            if(tickNativeBlazeGround(m,from,owner,blazeWet,gameTime)){
                turn.complete(BodyPost.GROUND,from);return;
            }
            m.blazeGround=null;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.blazeAir!=null){
            if(tickNativeBlazeAir(m,from,owner,blazeWet)){
                finishResidentAttack(m,owner);finishAlert(m);turn.complete(BodyPost.GROUND,from);return;
            }
            m.blazeAir=null;m.ambientUnproved=true;
        }
        if(m.chickenTravel!=null){
            if(tickNativeChickenTravel(m,from,owner,gameTime)){
                // Adult movement already decrements its egg clock;
                // a young body's egg clock stays frozen. Run the
                // independent late age owner, never a second chicken tick.
                if(m.baby()||m.growth.age()>0)tickAnimalGrowth(m,activate);
                turn.complete(BodyPost.GROUND,from);return;
            }
            m.chickenTravel=null;m.farmStrollJump=StockGroundMotion.Jump.REST;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.airBreed!=null){
            if(tickNativeAirBreed(m,from,owner,gameTime)){
                turn.complete(BodyPost.GROUND,from);return;
            }
            m.airBreed=null;m.ambientUnproved=true;
        }
        if(m.groundBreed!=null){
            if(tickNativeGroundBreed(m,from,owner,gameTime)){
                turn.complete(BodyPost.GROUND,from);return;
            }
            m.groundBreed=null;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.nativeParent!=null){
            if(tickNativeFollowParent(m,from,owner,gameTime)){
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            m.nativeParent=null;m.parentTerracePeers=null;m.farmStrollJump=StockGroundMotion.Jump.REST;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        transferFarmTempt(m);
        // The grounded cow constructor was reserved for the earlier
        // player Tempt owner; the actual first empty or ordinary
        // nontempting stationary roster instead selects Stroll/Look
        // from that same untouched stream. Never restart partial Tempt.
        if(m.groundMotion!=null&&m.age==0&&m.groundMotion.quiet()==0&&canonicalFarmStroll(m)
                &&(players.isEmpty()&&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty()||currentFarmLook(m)!=null)){
            m.pigStroll=StockPigStroll.State.initial(m.groundMotion.random());m.groundMotion=null;
        }
        if(m.pigStroll!=null){
            if(tickNativeFarmStroll(m,from,owner,gameTime)){
                tickAnimal(m,owner,activate);
                var destination=m.column();turn.complete(from.equals(destination)?BodyPost.GROUND:BodyPost.GROUND_MOVED,destination);return;
            }
            m.pigStroll=null;m.farmBank=null;m.farmStrollJump=StockGroundMotion.Jump.REST;m.farmTempt=false;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.sheepTravel!=null){
            if(tickNativeFarmStroll(m,from,owner,gameTime)){
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            m.sheepTravel=null;m.farmStrollJump=StockGroundMotion.Jump.REST;m.ambientUnproved=true;m.path.clear();m.pathTarget=null;
            m.nativeGroundEntityPath=false;m.stockEntityPath=false;
        }
        if(m.sheepEat!=null){
            if(tickNativeSheepEat(m,from,owner)){
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            m.sheepEat=null;m.ambientUnproved=true;
        }
        // The complete owned native zero-input float turn is a
        // separate route. No approximate wandering/float random is
        // consumed if its actual held physical candidate succeeds.
        if(m.dryStroll!=null){
            if(tickNativeDryStroll(m,owner)){
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            m.dryStroll=null;
        }
        if(m.floatGoal!=null){
            boolean transferred=tryNativeFloatDryHandoff(m,from,owner,gameTime);
            if(transferred)world.nativeFloatPathCacheUnproved();
            boolean floated=false;
            if(!transferred){
                world.beginNativeFloatPathCacheTurn();
                try{floated=tickNativeFloatGoal(m,owner,gameTime);}
                finally{world.endNativeFloatPathCacheTurn();}
            }
            if(transferred||floated){
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);
                return;
            }
            world.nativeFloatPathCacheUnproved();
            m.retireFloat(); // unproved movement/look/peer, never restart a partial stream
        }
        world.nativeFloatPathCacheUnproved();
        // Native Mob.base_tick_end is before AI and before the zombie's
        // later burn roll. Only the continuously witnessed seeded idle
        // body subset opts in; legacy and unsupported turns keep their
        // previous random streams.
        var freezeContact=nativeFreezeContact(m,owner);
        int cactusContacts=nativeCactusContacts(m,owner);
        boolean magmaContact=nativeMagmaContact(m,owner);
        boolean oreContact=nativeOreContact(m,owner);
        if(freezeContact!=null){
            var sound=m.freezeAmbient.tick(m.freezeKind,m.pos,m.freezeRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(cactusContacts>0){
            var sound=m.cactusAmbient.tick(m.cactusKind,m.pos,m.cactusRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(magmaContact){
            var sound=m.hotFloorAmbient.tick(m.hotFloorKind,m.pos,m.hotFloorRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(oreContact){
            var sound=m.oreStepAmbient.tick(m.oreStepKind,m.pos,m.oreStepRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(m.breathingTurn){
            var sound=m.breathingAmbient.tick(m.breathingKind,m.pos,m.breathingRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(m.slime!=null)m.slime.ambient(m.aiRandom);
        else if(m.voidRandom!=null){
            var sound=m.voidAmbient.tick(m.voidVoice,m.pos,m.voidRandom,m.presentation.silent());
            if(sound!=null)ambientSounds.accept(sound);
        }else if(m.groundMotion==null)tickIdleAmbient(m,owner,sunDue);
        // Monster.updateNoActionTime runs before the NoAI/immobile thinking gate.
        boolean pursuing=false,eating=false;
        if(!m.noAi()){
            if(m.noAction<Integer.MAX_VALUE)m.noAction++;
            boolean stationary=stationaryAlertObserver(m,owner);
            boolean movingAlert=m.externallyAlerted&&ordinaryMovingAlertObserver(m,owner);
            pursuing=m.hostile()&&difficulty>0&&pursue(m,stationary,movingAlert,gameTime,owner);
            if(m.growth!=null){
                if(m.panicTicks>0){pursuing=panicMovement(m);if(runsOrdinaryGoals(m))m.tempt.stop();}
                else{
                    pursuing=breedMovement(m,activate,owner);
                    if(pursuing&&runsOrdinaryGoals(m))m.tempt.stop();
                    if(!pursuing)pursuing=temptMovement(m);
                }
                // Native FollowParentGoal has no controls. It can run
                // after the higher-priority movement goals, not only
                // while their flags are idle.
                if(followParent(m,pursuing))pursuing=true;
            }
            if(m.groundFollow!=null){
                if(m.tempt.player()==null||!groundFollowBody(m)||!tickGroundFollow(m,gameTime)){
                    retireGroundFollow(m);
                    var p=nearbyPlayers.get(m.tempt.player());
                    if(p!=null)steerPath(m,p.position(),.10,false);
                }
            }
            eating=grazing(m,pursuing,activate);
            if(!pursuing&&!eating)wanderMovement(m);
            else m.wanderTarget=null;
            // Native think_after runs Animal.animal_step after the
            // goals, before travel and the late age change. In particular
            // an animal actually thinking at age -1 or +1 cannot carry
            // an old love timer across the transition to age zero.
            // NoAI skips this early step; tickAnimal still does the
            // independent late step after the natural age change.
            if(m.growth!=null&&m.growth.age()!=0)m.growth.resetLove();
            // Only the dry, isolated, zero-speed attribute witness.
            // Native MoveControl sets speed from the actual attribute,
            // not Java's legacy hard-coded navigation speed.
            if(stationary){m.dx=m.dz=0;m.path.clear();}
        }else{
            m.dx=m.dz=0;
            var v=m.velocity;
            double vy=m.blaze!=null&&!m.ground&&v.y()<0?v.y()*.6:v.y();
            m.velocity=new Vec3(snapSmall(v.x()),snapSmall(vy),snapSmall(v.z()));
            if(freezeContact!=null){
                finishNativeFreeze(m,owner,freezeContact);
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            if(cactusContacts>0){
                finishNativeCactus(m,owner,cactusContacts);
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            if(magmaContact){
                finishNativeMagma(m,owner);
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            if(oreContact){
                if(!world.queueNativeOreStep(m.uuid,m.pos))throw new IOException("lost native ore step");
                finishOrdinaryBodyRain(m,true);
                tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
            }
            if(m.motionEffects!=null&&!m.motionEffectsLost){
                if(tickNativeMotionEffects(m,from,owner,true)){
                    tickAnimal(m,owner,activate);turn.complete(BodyPost.GROUND,from);return;
                }
                m.motionEffectsLost=true;
            }
            // Native NoAI skips travel, not finish_moves/inside_walk.
            // Witness the dry stationary, nonlanding ordinary body.
            var still=new Vec3(0,0,0);
            LiveItemEntities.LivingFall inside=null;
            world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,false);
            boolean lid=m.pendingLidMove;
            LiveItemEntities.NativeLivingHoney honey=null;
            if(!lid&&!m.ground&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&ambientSounds!=null&&simpleStillLivingBody(m,owner,still)&&simpleVerticalBody(m,owner,from)){
                honey=world.nativeLivingHoney(m.box(),m.pos,(float)m.width(),(float)m.height(),m.velocity,m.fallDistance,m.noGravity,true);
            }
            if(honey!=null){
                m.velocity=honey.velocity();m.fallDistance=honey.fall();finishLivingHoney(m,honey);
                finishOrdinaryBodyRain(m,true);
            }
            if(lid)inside=world.residentLivingEffectsWithLid(m.box(),m.pos,(float)m.width(),(float)m.height(),still,still,m.fallDistance,m.ground,m.pendingLid.y());
            if(honey==null&&inside==null&&m.breathingTurn&&m.breathingWet){
                if(m.breathingBubble){
                    var bubble=world.nativeNoAiBubble(m.pos,(float)m.width(),(float)m.height(),m.velocity);
                    // The earlier complete current owner already accepted
                    // these same held ordinary submerged cells this turn.
                    if(bubble==null)throw new IllegalStateException("lost native submerged bubble contact");
                    m.velocity=bubble;
                }
                inside=world.residentLivingEffects(m.box(),m.pos,(float)m.width(),(float)m.height(),still,still,m.fallDistance,m.ground);
            }
            if(honey==null&&inside==null&&(!m.ground||m.fallDistance>0)){
                // At the actual NoAI continuation: earlier damage, ambient,
                // receiver and RNG callbacks have already completed. Use the
                // current owner read cut, not a turn-wide stale copy.
                inside=stillOwnerContact(turn,still);
            }
            // Preserve the previously admitted vertical witness on
            // worlds/owners that cannot certify the expanded still cut.
            if(honey==null&&inside==null&&!m.ground&&simpleVerticalBody(m,owner,from)&&owner.simpleCarryResidents(m.box(),still)
                    &&world.simpleDryVertical(m.pos,m.width(),m.height(),0)!=null){
                inside=world.residentLivingEffects(m.box(),m.pos,(float)m.width(),(float)m.height(),still,still,m.fallDistance,false);
            }
            if(inside!=null){
                boolean accepted=world.acceptNativeResidentReads(null,m.pos,(float)m.width(),(float)m.height(),still,still);
                m.fallDistance=inside.fall().pendingDistance();
                // No self move consumes the native one-use Body.stuck;
                // a later air-only still turn must not erase it.
                if(inside.stuck()!=LiveItemEntities.ResidentStuck.NONE)m.stuck=inside.stuck();
                if(lid){
                    var pushed=m.pendingLid;m.pendingLid=new Vec3(0,0,0);m.pendingLidMove=false;
                    finishLivingLanding(m,owner,inside.fall(),pushed);
                }
                if(!lid)finishOrdinaryBodyRain(m,accepted);
                else if(m.shortBurnTurn)m.retireSavedAmbient();
            }else if(m.shortBurnTurn)m.retireSavedAmbient();
            world.discardNativeResidentReads();
            if(m.slime!=null){
                var sound=m.slime.finish(m.ground,m.presentation.silent(),m.pos,m.aiRandom);
                if(sound!=null)ambientSounds.accept(sound);
            }
            if(m.blaze!=null)blazeWaterHurt(m,blazeWet,owner);
            else if(sunDue)burnUndead(m,darkening,wetAtEntry,sunEntry,fallAtEntry);
            tickAnimal(m,owner,activate);
            turn.complete(BodyPost.GROUND,from,BodyTerminal.VOID_SLIME_CHECK);
            return;
        }
        if(m.groundMotion!=null){
            if(pursuing&&!eating&&m.groundFollow!=null&&tickNativeGroundMotion(m,from,owner)){
                tickAnimal(m,owner,activate);finishResidentAttack(m,owner);finishAlert(m);
                turn.complete(BodyPost.GROUND,from);return;
            }
            retireGroundMotion(m);
        }
        if(m.look!=null)m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());
        if(m.motionEffects!=null&&!m.motionEffectsLost){
            if(!pursuing&&!eating&&m.dx==0&&m.dz==0&&m.wanderTarget==null&&m.path.isEmpty()&&m.target==null
                    &&m.mate==null&&tickNativeMotionEffects(m,from,owner,false)){
                tickAnimal(m,owner,activate);finishResidentAttack(m,owner);finishAlert(m);
                turn.complete(BodyPost.GROUND,from);return;
            }
            m.motionEffectsLost=true;
        }
        var v=m.velocity;
        double vy;
        if(m.blaze!=null){
            Player aim=players.get(m.target);
            Mob residentAim=aim==null?residentTarget(m,m.target):null;
            Double aimEye=aim!=null?Double.valueOf(aim.position().y()+aim.eyes()):
                    residentAim==null?null:Double.valueOf(residentAim.pos.y()+residentAim.eyeHeight());
            vy=m.blaze.hover(v.y()*.91,m.pos.y()+m.eyeHeight(),aimEye,m.aiRandom);
        }else vy=v.y()-(m.noGravity?0:.08);
        if(!pursuing&&!eating&&m.dx==0&&m.dz==0&&m.wanderTarget==null&&m.path.isEmpty()&&m.target==null
                &&m.mate==null&&tickNativeLivingSlimeFloor(m,from,owner)){
            tickAnimal(m,owner,activate);finishResidentAttack(m,owner);finishAlert(m);
            turn.complete(BodyPost.GROUND,from);return;
        }
        LiveItemEntities.NativeLivingWater wetCarry=null;
        // This continuous shallow lane starts where the actual loaded
        // body's first native base tick is already wet (no splash).
        // A deeper/unsupported/nonzero-input turn permanently retires
        // it: the general FloatGoal and living splash RNG owner remains
        // outside this receipt.
        if((m.age==0||m.nativeShallowWater)&&!m.noAi()&&!pursuing&&!eating&&m.dx==0&&m.dz==0
                &&m.wanderTarget==null&&m.path.isEmpty()&&m.target==null&&m.panicTicks==0
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&simpleVerticalBody(m,owner,from)&&EntityNumbers.intOr(m.original.children().get("Air"),300)==300){
            wetCarry=world.nativeShallowWaterTravel(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),v,m.noGravity,
                    m.shallowWaterDistance,wanted->isolatedDryCarry(m,wanted)&&owner.simpleCarryResidents(m.box(),wanted));
            if(wetCarry!=null)m.shallowWaterDistance=wetCarry.movedDistance();
        }
        m.nativeShallowWater=wetCarry!=null;
        var fluid=wetCarry!=null?LiveItemEntities.Fluid.WATER:world.fluid(m.pos);
        if(wetCarry==null&&fluid!=LiveItemEntities.Fluid.NONE&&m.aiRandom.nextFloat()<.8)
            vy+=.04;
        if(pursuing&&m.ground&&!m.path.isEmpty()&&m.path.getFirst().y()>Math.floor(m.pos.y()+.01))vy=.42;
        var ask=wetCarry!=null?wetCarry.wanted():new Vec3(v.x()*.5+m.dx,vy,v.z()*.5+m.dz);
        // Native ai_start_as clamps existing motion, and a zero-input
        // move_relative adds positive zero on each axis. Movement runs
        // before default gravity and air drag. The horizontal carry
        // witnesses exclude sticking, peers and unknown colliders.
        LiveItemEntities.Move nativeMove=null;
        LiveItemEntities.DryFloor nativeFloor=null;
        LiveItemEntities.DryInside nativeInside=null;
        LiveItemEntities.NativeLivingHoney nativeHoney=null;
        boolean nativeClimbExit=false;
        boolean nativeCollision=false;
        boolean entryGround=m.ground;
        var plainAsk=new Vec3(snapSmall(v.x())+0.0,snapSmall(v.y())+0.0,snapSmall(v.z())+0.0);
        if(fluid==LiveItemEntities.Fluid.NONE&&!pursuing&&!eating&&m.dx==0&&m.dz==0
                &&simpleVerticalBody(m,owner,from)
                &&m.wanderTarget==null&&m.path.isEmpty()&&m.target==null&&m.panicTicks==0){
            world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
            // Native climb_clamp resets fall and caps the current
            // zero-input carry on a stock climbable before self travel.
            // Only unblocked airborne exits into air are proved (no
            // jump, sticking, climb step sound, ground or wing effects).
            if(!entryGround&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0){
                double most=(double).15F;
                var clamped=new Vec3(Math.clamp(plainAsk.x(),-most,most),Math.max(plainAsk.y(),-most),
                        Math.clamp(plainAsk.z(),-most,most));
                var climb=world.simpleDryClimbExit(m.pos,m.width(),m.height(),clamped);
                if(climb!=null&&knownCarryPeer(m)&&isolatedDryCarry(m,clamped)&&owner.simpleCarryResidents(m.box(),clamped)){
                    nativeMove=climb;plainAsk=clamped;nativeClimbExit=true;
                }
            }
            if(nativeMove==null&&!entryGround&&!m.pendingLidMove&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&ambientSounds!=null&&knownCarryPeer(m)&&isolatedDryCarry(m,plainAsk)&&owner.simpleCarryResidents(m.box(),plainAsk)){
                nativeHoney=world.nativeLivingHoney(m.box(),m.pos,(float)m.width(),(float)m.height(),plainAsk,m.fallDistance,m.noGravity,false);
                if(nativeHoney!=null){
                    nativeMove=nativeHoney.move();
                    nativeInside=new LiveItemEntities.DryInside(nativeMove,new LiveItemEntities.LivingFall(
                            new calcite.game.BodyKinematics.Fall(nativeHoney.fall(),java.util.OptionalDouble.empty()),LiveItemEntities.ResidentStuck.NONE));
                }
            }
            if(nativeMove==null&&plainAsk.x()==0&&plainAsk.z()==0){
                var request=m.stuck==LiveItemEntities.ResidentStuck.NONE?plainAsk:m.stuck.scale(plainAsk);
                if(owner.simpleCarryResidents(m.box(),request)){
                    if(!m.ground)nativeMove=world.simpleDryVertical(m.pos,m.width(),m.height(),request.y());
                    if(nativeMove==null)nativeFloor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),request,entryGround);
                }
            }else if(nativeMove==null&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&isolatedDryCarry(m,plainAsk)&&owner.simpleCarryResidents(m.box(),plainAsk)){
                if(!entryGround)nativeMove=world.simpleDryAir(m.pos,m.width(),m.height(),plainAsk);
                if(nativeMove==null)nativeFloor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),plainAsk,entryGround);
            }
            if(nativeMove==null&&nativeFloor==null&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0&&knownCarryPeer(m)
                    &&isolatedDryCarry(m,plainAsk)&&owner.simpleCarryResidents(m.box(),plainAsk)){
                nativeFloor=world.simpleDryNeutralShapeCarry(m.pos,m.width(),m.height(),plainAsk,entryGround);
                nativeCollision=nativeFloor!=null;
            }
            if(nativeFloor!=null&&nativeFloor.honey()){
                // HoneyBlock's side slide requires feet below its top,
                // already excluded by the collision witness. The separate
                // positive-fall honey sound/event 54 is not owned here:
                // admit only honey landings with zero accumulated and
                // actual downward fall, and no pending sticky multiplier.
                var onHoney=nativeFloor.move();
                if(m.stuck!=LiveItemEntities.ResidentStuck.NONE
                        ||(onHoney.onGround()&&(m.fallDistance!=0.0||onHoney.position().y()<m.pos.y())))nativeFloor=null;
            }
            if(nativeFloor!=null)nativeMove=nativeFloor.move();
            if(nativeMove==null&&!entryGround&&knownCarryPeer(m)){
                boolean consuming=m.stuck!=LiveItemEntities.ResidentStuck.NONE;
                var wanted=consuming?m.stuck.scale(plainAsk):plainAsk;
                if(isolatedDryCarry(m,wanted)&&owner.simpleCarryResidents(m.box(),wanted)){
                    nativeInside=world.simpleDryInside(m.box(),m.pos,(float)m.width(),(float)m.height(),wanted,m.fallDistance,consuming);
                    if(nativeInside!=null)nativeMove=nativeInside.move();
                }
            }
            if(nativeMove==null&&!entryGround&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                    &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0&&knownCarryPeer(m)
                    &&isolatedDryCarry(m,plainAsk)&&owner.simpleCarryResidents(m.box(),plainAsk)){
                nativeMove=world.simpleDryCollision(m.pos,m.width(),m.height(),plainAsk);
                nativeCollision=nativeMove!=null;
            }
            if(nativeMove!=null)ask=plainAsk;
        }
        boolean nativeDryCarry=nativeMove!=null;
        // Native unstuck_move consumes the multiplier and sets delta
        // movement to zero before collision. Use the witnessed native
        // dry carry lane or the existing dry no-gravity lane;
        // other legacy Java gravity/fluid travel is still incomplete.
        boolean dryNoGravity=m.noGravity&&m.blaze==null&&fluid==LiveItemEntities.Fluid.NONE
                &&!world.residentInWater(m.box())&&!world.residentInLava(m.box());
        boolean unstuck=(nativeDryCarry||dryNoGravity)&&m.stuck!=LiveItemEntities.ResidentStuck.NONE;
        if(unstuck)ask=m.stuck.scale(ask);
        m.stuck=LiveItemEntities.ResidentStuck.NONE;
        if(!nativeDryCarry)world.discardNativeResidentReads();
        var moved=wetCarry!=null?wetCarry.move():nativeDryCarry?nativeMove:world.moveBody(m.pos,ask,m.width(),m.height());
        var to=ChunkPos.containing(moved.position().x(),moved.position().z());
        if(!world.available(to)){world.discardNativeResidentReads();m.velocity=new Vec3(0,0,0);if(m.blaze!=null)blazeWaterHurt(m,blazeWet,owner);else if(sunDue)burnUndead(m,darkening,wetAtEntry,sunEntry,fallAtEntry);tickAnimal(m,owner,activate);finishResidentAttack(m,owner);finishAlert(m);turn.complete(BodyPost.BODY,from);return;}
        if(!from.equals(to))activate.at(to);
        if(m.look!=null)m.look.body(m.pos,moved.position(),m.yaw);
        var next=moved.position();
        var delta=new Vec3(next.x()-m.pos.x(),next.y()-m.pos.y(),next.z()-m.pos.z());
        boolean lid=m.pendingLidMove;
        var landingDelta=lid?new Vec3(m.pendingLid.x()+delta.x(),m.pendingLid.y()+delta.y(),m.pendingLid.z()+delta.z()):delta;
        var inside=lid?world.residentLivingEffectsWithLid(m.box(),m.pos,(float)m.width(),(float)m.height(),ask,delta,
                nativeClimbExit?0:m.fallDistance,moved.onGround()&&m.blaze==null,m.pendingLid.y()):nativeInside!=null?nativeInside.contact():
                world.residentLivingEffects(m.box(),m.pos,(float)m.width(),(float)m.height(),ask,delta,
                        nativeClimbExit?0:m.fallDistance,moved.onGround()&&m.blaze==null);
        var fall=inside.fall();
        boolean emissionAsked=false;
        if(!m.movementEmissionLost){
            boolean plainEmission=nativeDryCarry&&!nativeClimbExit&&nativeInside==null&&!nativeCollision&&!unstuck&&!lid
                    &&knownCarryPeer(m)&&ambientSounds!=null&&world.headlessFrameAudienceFree()
                    &&(nativeFloor==null?!moved.onGround():!nativeFloor.honey()&&nativeFloor.friction()==.6F&&nativeFloor.speed()==1F);
            if(!plainEmission)m.movementEmissionLost=true;
            else{
                // Native Living.emit uses the resolved horizontal movement,
                // not a recomputed position difference. This witness has
                // no horizontal clipping; preserve the f32 accumulation.
                float gone=(float)(Math.sqrt(ask.x()*ask.x()+ask.z()*ask.z())*(double).6F);
                m.moveEmissionDistance+=gone;
                if(moved.onGround()&&m.moveEmissionDistance>m.nextEmissionStep){
                    var sound=neutralAdultStep(m,next);
                    if(sound!=null&&owner.noSlimeReceivers(next)&&world.acceptNativeNeutralMovementEvents(m.uuid,moved,m.pos,
                            (float)m.width(),(float)m.height(),ask,true,fall.landedDistance().isPresent())){
                        emissionAsked=true;m.nextEmissionStep=(float)((int)m.moveEmissionDistance+1L);
                        if(!m.presentation.silent())ambientSounds.accept(sound);
                    }else m.movementEmissionLost=true;
                }
            }
        }
        boolean acceptedBodyReads=emissionAsked||nativeHoney!=null;
        if(nativeDryCarry&&!acceptedBodyReads)acceptedBodyReads=world.acceptNativeResidentReads(moved,m.pos,(float)m.width(),(float)m.height(),ask,delta);
        else world.discardNativeResidentReads();
        m.fallDistance=fall.pendingDistance();
        if(lid){m.pendingLidMove=false;m.pendingLid=new Vec3(0,0,0);}
        if(nativeDryCarry||dryNoGravity)m.stuck=inside.stuck();
        relocate(m,next);m.ground=moved.onGround();
        var mv=moved.velocity();
        if(wetCarry!=null)m.velocity=wetCarry.velocity();
        else if(nativeDryCarry){
            // Native Body.restitute stops carried Y on a neutral floor.
            // Otherwise carry the unclipped snap (or unstuck_move's reset).
            // Living.travel_in_air adds gravity *after* that restitution,
            // then modified_friction(0.98f32, 1.0f32), promoted to f64.
            float drag=1F-(1F-.98F)*1F;
            // NoGravity changes gravity_now to zero, not the pre-move
            // snap, the neutral restitution, or the f32 air drag.
            double gravity=m.noGravity?0:.08;
            // travel_in_air samples friction at entry, before the move.
            // Landing from air does not apply the ground factor until the
            // next turn; leaving the proven floor still applies it once.
            float friction=entryGround&&nativeFloor!=null?1F-(1F-nativeFloor.friction())*1F:1F;
            float across=friction*(1F-(1F-.91F)*1F);
            // Body.slow_by_block acts at the resolved feet before
            // living air drag. All four admitted unmodified adults
            // have zero movement_efficiency, hence the stock factor.
            double speed=nativeFloor!=null?(double)nativeFloor.speed():1.0;
            // For the neutral airborne collision lane, the real
            // collector already resolved Body.restitute, including
            // the signed zero of a blocked positive component.
            if(nativeCollision){
                m.velocity=new Vec3((mv.x()*speed)*(double)across,
                        (mv.y()-gravity)*(double)drag,(mv.z()*speed)*(double)across);
            }else m.velocity=new Vec3(unstuck?0:(plainAsk.x()*speed)*(double)across,
                    ((unstuck||moved.onGround()?0:plainAsk.y())-gravity)*(double)drag,
                    unstuck?0:(plainAsk.z()*speed)*(double)across);
        }else m.velocity=unstuck?new Vec3(0,0,0):new Vec3(mv.x()*.91,m.ground?0:mv.y()*.98,mv.z()*.91);
        if(nativeHoney!=null){m.velocity=nativeHoney.velocity();finishLivingHoney(m,nativeHoney);}
        finishLivingLanding(m,owner,fall,landingDelta,emissionAsked);
        if(!lid)finishOrdinaryBodyRain(m,acceptedBodyReads);
        if(m.blaze!=null)blazeWaterHurt(m,blazeWet,owner);
        else if(sunDue)burnUndead(m,darkening,wetAtEntry,sunEntry,fallAtEntry);
        tickAnimal(m,owner,activate);
        finishResidentAttack(m,owner);finishAlert(m);
        turn.complete(BodyPost.GROUND_MOVED,to,BodyTerminal.VOID_SLIME_CHECK);
    }
    /** Native publish/apply boundary for the remaining exact stock post.
     * Keep the same borrowed body visible to coordinator callbacks.
     * Every effect must finish before a later source turn; no read or
     * random draw that previously followed a callback is moved ahead of it. */
    private void applyBodyEffects(PreparedMobTurn turn)throws IOException{
        turn.require(BodyStage.YIELDED);
        turn.stage=BodyStage.REDUCING; // cannot apply a receipt twice
        var m=turn.body;var owner=turn.phase.owner;
        if(turn.visibilityChanged)turn.phase.effectsChanged(turn.slot);
        switch(turn.post){
            case PARK -> {}
            case SAVE -> {owner.returnSavedResident(turn.from,m.save());remove(m);}
            case DESPAWN -> {owner.destroyedStockBody(m.uuid);remove(m);dirty.add(turn.from);}
            case BODY,GROUND,GROUND_MOVED -> {
                if(turn.post!=BodyPost.BODY)world.finishNativeHitGround();
                m.endTurn();m.age++;dirty.add(turn.from);
                if(turn.post==BodyPost.GROUND_MOVED)dirty.add(turn.destination);
                switch(turn.terminal){
                    case NONE -> {}
                    case DEATH -> {
                        if(m.slime==null)owner.destroyedStockBody(m.uuid);
                        remove(m);deaths.addLast(new Death(m.id,m.uuid));
                        if(deaths.size()>4096)deaths.removeFirst();
                    }
                    // This live minY/read and retirement always follow
                    // hit-ground publication (including its callbacks).
                    case VOID_SLIME_CHECK -> {
                        if(m.slime!=null&&m.pos.y()<world.minY()-64){owner.destroyedStockBody(m.uuid);remove(m);}
                    }
                }
            }
        }
        turn.stage=BodyStage.SETTLED;
    }
    private boolean tickNativeLivingSlimeFloor(Mob m,ChunkPos from,LiveItemEntities owner)throws IOException{
        if(!world.headlessFrameAudienceFree()||ambientSounds==null||!simpleVerticalBody(m,owner,from)||!knownCarryPeer(m)
                ||m.pendingLidMove||m.stuck!=LiveItemEntities.ResidentStuck.NONE)return false;
        var want=new Vec3(snapSmall(m.velocity.x())+0.0,snapSmall(m.velocity.y())+0.0,snapSmall(m.velocity.z())+0.0);
        int layer=world.nativeLivingSlimeLayer(m.pos,want);
        if(layer==Integer.MIN_VALUE||!isolatedDryCarry(m,want)||!owner.simpleCarryResidents(m.box(),want))return false;
        // Even a vertical landing can have a due STEP from prior horizontal
        // air travel. Keep the existing continuous emission witness.
        if(m.movementEmissionLost||neutralAdultStep(m,m.pos)==null)return false;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
        try{
            var rebound=world.nativeLivingSlimeFloor(m.uuid,m.pos,(float)m.width(),(float)m.height(),want,m.ground,m.noGravity,
                    m.fallDistance,m.moveEmissionDistance,m.nextEmissionStep,layer);
            if(rebound==null)return false;
            var move=rebound.move();
            if(m.look!=null)m.look.body(m.pos,move.position(),m.yaw);
            relocate(m,move.position());m.ground=move.onGround();m.velocity=rebound.velocity();m.fallDistance=rebound.fall();
            m.moveEmissionDistance=rebound.distance();
            if(rebound.stepped()){
                m.nextEmissionStep=(float)((int)m.moveEmissionDistance+1L);
                if(!m.presentation.silent())ambientSounds.accept(neutralAdultStep(m,m.pos));
            }
            // Slime fallOn's damage multiplier is zero; no gear/passengers,
            // soil, or public dust audience are admitted. Fall reset and the
            // real BOUNCE/STEP/HIT_GROUND receipts have already been accepted.
            finishOrdinaryBodyRain(m,true);
            return true;
        }finally{world.discardNativeResidentReads();}
    }
    /** D515: only a vertical stock adult air move (or stationary NoAI
     * turn), with the effect countdown committed before its exact travel.
     * Do not make these effect-bearing bodies generic known peers. */
    private boolean tickNativeMotionEffects(Mob m,ChunkPos from,LiveItemEntities owner,boolean still)throws IOException{
        if(owner==null||!world.headlessFrameAudienceFree()||m.ground||m.baby()||m.growth==null||m.growth.age()!=0
                ||m.growth.inLove()!=0||m.wards!=null||m.impulse!=null||m.fireTicks!=0||m.protection!=null
                ||!m.equipment.isEmpty()||m.stuck!=LiveItemEntities.ResidentStuck.NONE||m.pendingLidMove||m.hurtTime!=0
                ||m.lastLivingAttacker!=null||m.lastPlayer!=null||m.panicTicks!=0||!Double.isFinite(m.fallDistance)||m.fallDistance<0
                ||!(m.name.equals("minecraft:cow")||m.name.equals("minecraft:pig")||m.name.equals("minecraft:sheep")||m.name.equals("minecraft:mooshroom")))return false;
        var fields=m.original.children();
        for(String excluded:List.of("attributes","equipment","ArmorItems","HandItems","Scale","scale","Pose","Passengers","RootVehicle","Vehicle",
                "sleeping_pos","SleepingX","Leash","leash","NoPhysics","FallFlying"))if(fields.containsKey(excluded))return false;
        var snapped=new Vec3(snapSmall(m.velocity.x())+0.0,snapSmall(m.velocity.y())+0.0,snapSmall(m.velocity.z())+0.0);
        if(!still&&(snapped.x()!=0||snapped.z()!=0))return false;
        var wanted=still?new Vec3(0,0,0):snapped;
        if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,false,!still);
        try{
            var moved=world.simpleDryAir(m.pos,m.width(),m.height(),wanted);
            if(moved==null||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
            var actual=new Vec3(moved.position().x()-m.pos.x(),moved.position().y()-m.pos.y(),moved.position().z()-m.pos.z());
            if(!world.acceptNativeResidentReads(still?null:moved,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            var next=m.motionEffects.advance();
            // Native effect_end happens before ai_rest: an effect expiring
            // now no longer changes this turn, a hidden successor does.
            double fall=next.resetsFall()?0:m.fallDistance;
            if(actual.y()<0)fall-=actual.y();
            var velocity=snapped;
            if(!still){
                double my=wanted.y();
                int levitation=next.amplifier(Kind.LEVITATION);
                if(levitation>=0)my=my+(.05*(double)(levitation+1)-my)*.2;
                else{
                    double gravity=m.noGravity?0:(next.amplifier(Kind.SLOW_FALLING)>=0&&my<=0?.01:.08);
                    my-=gravity;
                }
                velocity=new Vec3(0,my*(double)(1F-(1F-.98F)*1F),0);
                if(m.look!=null)m.look.body(m.pos,moved.position(),m.yaw);
            }
            m.motionEffects.commit(next);m.effects=next.effectView();
            relocate(m,moved.position());m.velocity=velocity;m.ground=false;m.fallDistance=fall;dirty.add(from);
            // Same existing ordinary rain key; these effect-only bodies are
            // deliberately excluded from the generic knownCarryPeer gate.
            world.acceptNativeSlimeRain(m.pos,(float)m.height(),false);
            return true;
        }finally{world.discardNativeResidentReads();}
    }
    boolean nativeGroundMotion(UUID id){var m=mobs.get(id);return m!=null&&m.groundMotion!=null;}
    private boolean tickNativeGroundMotion(Mob m,ChunkPos from,LiveItemEntities owner)throws IOException{
        if(owner==null||ambientSounds==null||m.look==null||!groundFollowBody(m)||m.movementEmissionLost
                ||m.noGravity||!Double.isFinite(m.fallDistance)||m.fallDistance<0||m.fallDistance>3
                ||inRain(m)||m.tempt.player()==null
                ||m.hurtTime!=0||m.damageCooldown!=0||m.growth.locked()
                ||m.growth.forcedAgeTimer()!=0||m.growth.lockParticleTicks()!=0)return false;
        var entryObserver=world.headlessFrameAudienceFree()&&m.ground?ordinaryFarmObserver(m):m.motionObserver;
        var control=StockGroundMotion.control(m.pos,m.velocity,m.groundMotionEntryYaw,m.ground,
                m.groundFollow.wanted(),m.groundFollow.moveSpeed(),m.groundJump);
        if(control==null)return false;
        // The new elevated movement receipt owns physical headless
        // motion, not MoveControl's additional jump synchronization to
        // a connected peer. The previous flat lane remains unchanged.
        if((!m.ground||control.lifted()||m.groundJump.moving())&&!world.headlessFrameAudienceFree())return false;
        var wanted=control.wanted();
        if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        if(voice==null)return false;
        var ambient=StockGroundMotion.ambient(m.groundMotion,voice,m.pos,m.presentation.silent());
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
        try{
            var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,m.ground);
            LiveItemEntities.Move moved;
            Vec3 resolved;
            if(floor!=null){
                if(floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
                moved=floor.move();resolved=wanted;
            }else{
                if(!world.headlessFrameAudienceFree())return false;
                var carry=world.nativeGroundAnimalCarry(m.pos,m.width(),m.height(),wanted,m.ground,control.lifted());
                if(carry==null)return false;
                moved=carry.move();resolved=carry.displacement();
            }
            var at=moved.position();
            if(!from.equals(ChunkPos.containing(at.x(),at.z())))return false;
            var actual=new Vec3(at.x()-m.pos.x(),at.y()-m.pos.y(),at.z()-m.pos.z());
            double fall=m.fallDistance;
            if(actual.y()<0)fall-=actual.y();
            // Do not admit fall damage as an implicit neutral movement
            // effect. The actual ordinary safe-fall threshold is three.
            if(fall>3)return false;
            boolean landed=moved.onGround()&&fall>0;
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.z()*resolved.z())*(double).6F);
            boolean step=moved.onGround()&&distance>m.nextEmissionStep;
            ResidentIdleAmbient.Sound sound=step?neutralAdultStep(m,at):null;
            if(step||landed){
                if(step&&sound==null||!owner.noSlimeReceivers(at)||!world.acceptNativeNeutralMovementEvents(m.uuid,moved,m.pos,
                        (float)m.width(),(float)m.height(),wanted,step,landed))return false;
            }else if(!world.acceptNativeResidentReads(moved,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            // All physical movement and the existing step/read authority
            // are established before modifying the actual resident body.
            if(ambient.sound()!=null)ambientSounds.accept(ambient.sound());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            m.yaw=control.yaw();m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());
            m.look.body(m.pos,at,m.yaw);
            var carried=moved.velocity();
            if(floor!=null&&moved.onGround())carried=new Vec3(carried.x(),0,carried.z());
            m.velocity=StockGroundMotion.velocity(carried,m.ground,m.noGravity);
            m.fallDistance=moved.onGround()?0:fall;m.groundJump=control.jump();
            relocate(m,at);m.ground=moved.onGround();m.groundMotion=ambient.next();
            // The accepted ordinary observer remains a witness through
            // dry flight only when its current identity, presence and
            // feet still equal that actual grounded observation. A
            // moving actor keeps its old continuous-motion owner.
            var witness=world.headlessFrameAudienceFree()?ordinaryFarmObserver(m,entryObserver!=null):null;
            if(m.ground&&!m.groundJump.moving())m.motionObserver=witness;
            else m.motionObserver=java.util.Objects.equals(entryObserver,witness)?entryObserver:null;
            if(m.nativeBodyRandom)m.aiRandom.restore(m.groundMotion.random());
            return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockGroundFollow.View nativeGroundFollow(UUID id){
        var m=mobs.get(id);return m==null||m.groundFollow==null?null:m.groundFollow.view();
    }
    private static void retireGroundMotion(Mob m){
        if(m.groundMotion!=null){m.groundMotion=null;m.motionObserver=null;m.ambientUnproved=true;}
    }
    private static void retireGroundFollow(Mob m){m.groundFollow=null;m.groundFollowFence=null;retireGroundMotion(m);}
    private boolean groundFollowBody(Mob m){
        // Same ordinary TemptGoal/GroundPathNavigation owner for the
        // remaining stock farm species. Pig riding, chicken jockeys and
        // nonstock movement attributes cannot use the detached receipt.
        boolean eligible=switch(m.name){
            case "minecraft:cow","minecraft:mooshroom" -> true;
            case "minecraft:pig","minecraft:sheep","minecraft:chicken" -> {
                var fields=m.original.children();
                yield !m.jockey&&!fields.containsKey("Saddle")&&!fields.containsKey("saddle")
                        &&!fields.containsKey("saddle_item")&&!fields.containsKey("boost_time")
                        &&plainLifecycle(fields)&&m.equipment.isEmpty();
            }
            default -> false;
        };
        return eligible&&m.growth!=null&&m.growth.age()==0&&m.growth.inLove()==0&&m.panicTicks==0
                &&m.followRange==16&&!m.noAi()&&m.health==m.type.health()&&m.fireTicks==0
                &&m.air==300&&m.frozenTicks==0&&m.impulse==null&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove&&knownCarryPeer(m)
                &&!world.residentInWater(m.box())&&!world.residentInLava(m.box())
                &&world.fluid(m.pos)==LiveItemEntities.Fluid.NONE;
    }
    // Native registerGoals supplies these distinct stock modifiers;
    // the speed register is the stock attribute, not legacy steering.
    private static double groundTemptModifier(Mob m){
        return switch(m.name){
            case "minecraft:pig" -> 1.2;
            case "minecraft:sheep" -> 1.1;
            case "minecraft:chicken" -> 1.0;
            default -> 1.25;
        };
    }
    private static double groundTemptBase(Mob m){
        return switch(m.name){
            case "minecraft:pig","minecraft:chicken" -> .25;
            case "minecraft:sheep" -> (double).23F;
            default -> .2;
        };
    }
    private boolean requestGroundFollow(Mob m,Vec3 target){
        if(m.groundFollow==null){
            // Native lifetime clocks are not reconstructible after a
            // partially simulated past. Begin at the actual constructor.
            if(m.age!=0||!m.ground||!groundFollowBody(m)||!world.stockGroundFollow())return false;
            m.groundFollowFence=world.nativeGroundFollowFence(m.pos);
            if(m.groundFollowFence==null)return false;
            m.groundFollow=new StockGroundFollow();
        }
        if(!groundFollowBody(m)){retireGroundFollow(m);return false;}
        var nav=m.groundFollow;
        var goal=world.groundNavigationTarget(navTarget(target));
        if(goal==null){retireGroundFollow(m);return false;}
        if(m.ground){
            if(nav.needsSearch(goal)){
                if(!world.nativeGroundFollowCurrent(m.groundFollowFence)){retireGroundFollow(m);return false;}
                var nativePath=world.nativeGroundAnimalPath(m.pos,goal,(float)m.width(),(float)m.height());
                if(nativePath==null){retireGroundFollow(m);return false;}
                var fence=world.nativeGroundFollowFence(m.pos);
                if(fence==null){retireGroundFollow(m);return false;}
                m.groundFollowFence=fence;nav.request(nativePath,m.pos,groundTemptModifier(m));
            }else nav.request(null,m.pos,groundTemptModifier(m));
        }
        m.nativeGroundEntityPath=true;m.stockEntityPath=true;
        return true;
    }
    private boolean tickGroundFollow(Mob m,long gameTime){
        if(!world.nativeGroundFollowCurrent(m.groundFollowFence))return false;
        var candidate=m.groundFollow.copy();
        var wanted=candidate.tick(m.pos,(float)m.width(),m.ground,gameTime);
        if(wanted!=null){
            Double y=world.nativeGroundFollowY(wanted,(float)m.height());if(y==null)return false;
            candidate.groundedWanted(y);
        }
        // Track MoveControl's source stock species speed for the
        // next native stuck/timeout check. The existing actual movement,
        // collision and publication owner stays intact.
        candidate.controls(m.pos,groundTemptBase(m));m.groundFollow=candidate;
        candidate.publishRemaining(m.path);m.pathTarget=candidate.target();
        m.nativeGroundEntityPath=true;m.stockEntityPath=true;
        m.groundMotionEntryYaw=m.yaw;
        if(wanted==null){m.dx=m.dz=0;return true;}
        double dx=wanted.x()-m.pos.x(),dz=wanted.z()-m.pos.z(),length=Math.hypot(dx,dz);
        m.dx=length<1e-6?0:dx/length*.10;m.dz=length<1e-6?0:dz/length*.10;
        if(length>=1e-6)m.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        return true;
    }
    List<BlockPos> nativeGroundEntityPath(UUID id){
        var m=mobs.get(id);return m==null||!m.nativeGroundEntityPath?null:List.copyOf(m.path);
    }
    LiveBlazeBehavior.View blazeAirView(UUID id){
        var m=mobs.get(id);return m==null||m.blazeAir==null?null:m.blaze.view(m.blazeAir.attacking());
    }
    StockGroundZombieChase.View nativeGroundZombie(UUID id){
        var m=mobs.get(id);return m==null||m.groundZombie==null?null:StockGroundZombieChase.view(m.groundZombie);
    }
    /** Native ordinary player Follower with an actual current, standing
     * peer in both published rosters. Unknown postures and extra unknown
     * presence are not a reason to skip a collision or target candidate. */
    private boolean knownOrdinaryStandingPlayer(UUID who,Player player){
        var nearby=nearbyPlayers.get(who);var present=naturalPlayers.get(who);
        if(nearby==null||present==null||!player.equals(nearby)||!nearby.inLevel()
                ||present.entity()!=player.entity()||!present.position().equals(player.position())||!present.box().equals(player.box())
                ||!player.sight().equals(ResidentHostileSight.PLAIN))return false;
        var p=player.position();double r=(double).6F/2.0;
        var standing=new Aabb(p.x()-r,p.y(),p.z()-r,p.x()+r,p.y()+(double)1.8F,p.z()+r);
        return standing.equals(player.box())&&player.eyes()==1.62F;
    }
    /** Native mob push checks the current occupied body itself. The complete
     * held/opaque body shell proof is unchanged; all explicitly witnessed
     * ordinary standing players must remain disjoint from its sweep. */
    private boolean isolatedGroundZombieChase(Mob m,Vec3 wanted,LiveItemEntities owner){
        var body=m.box();
        if(!owner.simpleCarryResidents(body,wanted)||!LiveItemEntities.boundedDryCarry(wanted))return false;
        if(isolatedDryCarry(m,wanted))return true;
        if(mobs.size()!=1||uncertainCarryPeers!=0)return false;
        var sweep=body.sweep(wanted.x(),wanted.y(),wanted.z()).inflate(1e-7,1e-7,1e-7);
        for(var player:players.values())if(sweep.intersects(player.box()))return false;
        return true;
    }
    private boolean tickNativeGroundZombie(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime,int difficulty,
                                           boolean sunDue,int darkening)throws IOException{
        if(owner==null||ambientSounds==null||!canonicalGroundZombie(m)||m.movementEmissionLost||inRain(m)
                ||sunBurning==null||sunDue&&!world.stockZombieDrySun(m.pos,(float)m.height())
                ||!world.stockGroundNavigation()||m.wanderTarget!=null||m.retaliating||m.externallyAlerted
                ||!Objects.equals(m.target,m.groundZombie.target())||!world.residentSearchAccessible(from)
                ||world.residentInWater(m.box())||world.residentInLava(m.box())
                ||world.fluid(m.pos)!=LiveItemEntities.Fluid.NONE||players.isEmpty()||mobs.size()!=1
                ||players.size()!=nearbyPlayers.size()||players.size()!=naturalPlayers.size())return false;
        for(var entry:players.entrySet())if(!knownOrdinaryStandingPlayer(entry.getKey(),entry.getValue()))return false;
        teams.refresh();
        var eye=new Vec3(m.pos.x(),m.pos.y()+m.eyeHeight(),m.pos.z());
        UUID chosen=m.target;Player target=players.get(chosen);Boolean visible=null;
        if(chosen==null){
            // Same nearest_enemy source comparison: feet range first,
            // then squared distance from our eye to their feet; among
            // visible candidates choose a strict minimum. We do not
            // synthesize native players_in_order for equal scores.
            double best=Double.POSITIVE_INFINITY;boolean tied=false;
            for(var entry:players.entrySet()){
                var p=entry.getValue();if(!mayTarget(m,entry.getKey(),p))continue;
                double score=p.sight().score(false,m.pos,eye.y(),p.position(),m.followRange);
                if(!Double.isFinite(score)||score>best)continue;
                Boolean seen=world.stockSlimeSight(eye,new Vec3(p.position().x(),p.position().y()+p.eyes(),p.position().z()));
                if(seen==null)return false;
                if(!seen)continue;
                if(score==best){tied=true;continue;}
                best=score;chosen=entry.getKey();target=p;visible=true;tied=false;
            }
            if(tied||chosen==null)return false;
        }else{
            // An active native TargetGoal retains its actual current
            // target even if a new, closer player enters the roster.
            // Range continuation is consulted only by its full turn.
            if(target==null||!mayTarget(m,chosen,target))return false;
            visible=world.stockSlimeSight(eye,new Vec3(target.position().x(),target.position().y()+target.eyes(),target.position().z()));
            if(visible==null)return false;
        }
        final UUID who=chosen;final Player player=target;
        // Native Mob.getMaxFallDistance with its selected target, stock max
        // health and the world's actual difficulty (not the farm's 3).
        int maxFall=3+Math.max(0,(int)(m.health-m.type.health()*.33F)-(3-difficulty)*4);
        var step=StockGroundZombieChase.tick(m.groundZombie,m.id,m.age+1,gameTime,m.pos,(float)m.width(),m.ground,who,
                player.position(),visible,m.meleeReach.meets(m.box(),player.box()),m.presentation.silent(),world.mobGriefing(),new StockGroundZombieChase.Search(){
                    public boolean noRemovableEgg(){return world.nativeGroundZombieNoEgg(m.pos);}
                    public BlockPos goal(Vec3 at){return world.groundNavigationTarget(navTarget(at));}
                    public calcite.game.MobPathSearch.Path find(BlockPos at){return world.nativeGroundZombiePath(m.pos,at,(float)m.width(),(float)m.height(),maxFall);}
                    public StockGroundFollow.Fence fence(){return world.nativeGroundZombieFence(m.pos);}
                    public boolean current(StockGroundFollow.Fence held){return world.nativeGroundFollowCurrent(held);}
                    public Double groundY(Vec3 wanted){return world.nativeGroundFollowY(wanted,(float)m.height());}
                });
        if(step==null)return false;
        var path=step.next().nav();
        var control=StockGroundMotion.control(m.pos,m.velocity,m.yaw,true,path.wanted(),path.moveSpeed(),StockGroundMotion.Jump.REST);
        if(control.lifted())return false;
        var wanted=control.wanted();
        if(!isolatedGroundZombieChase(m,wanted,owner))return false;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,true,true);
        try{
            var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,true);
            if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F||!floor.move().onGround())return false;
            var moved=floor.move();var at=moved.position();var before=m.pos;
            if(!from.equals(ChunkPos.containing(at.x(),at.z()))
                    ||sunDue&&!world.stockZombieDrySun(at,(float)m.height()))return false;
            var actual=new Vec3(at.x()-m.pos.x(),at.y()-m.pos.y(),at.z()-m.pos.z());
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(wanted.x()*wanted.x()+wanted.z()*wanted.z())*(double).6F);
            boolean audible=distance>m.nextEmissionStep;
            if(audible){
                if(!owner.noSlimeReceivers(at)||!world.acceptNativeNeutralMovementEvents(m.uuid,moved,m.pos,
                        (float)m.width(),(float)m.height(),wanted,true,false))return false;
            }else if(!world.acceptNativeResidentReads(moved,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            // Whole candidate physical sweep, held terrain and the
            // current peer have been checked. Only then publish its clocks.
            if(step.ambient()!=null)ambientSounds.accept(step.ambient());
            if(audible&&!m.presentation.silent())ambientSounds.accept(new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                    "minecraft:entity.zombie.step",calcite.wire.PlaySoundPackets.Source.HOSTILE,.15F,0),at,1F));
            m.moveEmissionDistance=distance;if(audible)m.nextEmissionStep=(float)((int)distance+1L);
            m.noAction++;m.target=who;m.nearestPlayerGoal=true;m.unseen=step.next().unseen();m.dx=m.dz=0;
            path.publishRemaining(m.path);m.pathTarget=path.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            if(m.look==null)m.look=new ResidentLookControl(m.yaw);
            m.look.at(player.position(),player.eyes(),30F,30F);
            m.yaw=control.yaw();m.pitch=m.look.tick(m.pos,m.eyeHeight(),!path.done());m.look.body(m.pos,at,m.yaw);
            var c=moved.velocity();m.velocity=StockGroundMotion.velocity(new Vec3(c.x(),0,c.z()),true,false);
            m.fallDistance=0;m.groundZombie=null;relocate(m,at);m.ground=true;m.groundZombie=step.next();
            if(step.strike()){
                // Native unarmed swing (main hand, default attack, six
                // ticks) precedes the actual world-owned attack receipt.
                // Native retry is at least 20 ticks; no previous swing
                // can still suppress this ordinary attack.
                m.groundSwingSequence++;
                attacks.addLast(new Attack(++serial,m.id,who,before,m.attackDamage,0,m.id,m.uuid,null));
                while(attacks.size()>4096)attacks.removeFirst();
            }
            // The already-admitted neutral physical source excludes the
            // native wet/powder/inside branches. The current held no-rain
            // stock fact certifies in_rain=false. Only now, after the
            // carried endpoint and existing goal receipts, consume the
            // native burnUndead light/roll/sky phase on this same private
            // body random; no head armor or level wear draw is introduced.
            if(sunDue){
                var eyes=eyesAt(m);
                var sun=StockGroundZombieChase.sun(m.groundZombie,magicLight(eyes,darkening),
                        ()->world.light(eyes,true)>=15);
                m.groundZombie=sun.next();
                if(sun.ignites()){
                    m.fireTicks=Math.max(m.fireTicks,m.defense.burning(160));
                    m.lateGroundZombieSunIgnition=m.fireTicks>0;
                }
            }
            if(m.nativeBodyRandom)m.aiRandom.restore(m.groundZombie.random());
            return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockBlazeGround.State nativeBlazeGround(UUID id){var m=mobs.get(id);return m==null?null:m.blazeGround;}
    private boolean tickNativeBlazeGround(Mob m,ChunkPos from,LiveItemEntities owner,boolean wet,long gameTime)throws IOException{
        if(owner==null||ambientSounds==null||wet||inRain(m)||!canonicalBlazeGround(m)
                ||mobs.size()!=1||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||m.target!=null||m.blazeRunning||m.retaliating||m.externallyAlerted||m.wanderTarget!=null
                ||m.movementEmissionLost||!world.residentSearchAccessible(from))return false;
        var before=m.blazeGround;
        if(before.fence()!=null&&!world.nativeGroundFollowCurrent(before.fence()))return false;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,true,true);
        try{
            var turn=StockBlazeGround.step(before,m.id,m.age+1,m.noAction+1,m.pos,m.eyeHeight(),m.velocity.y(),m.presentation.silent(),nativeFarmSearch(m));
            if(turn==null)return false;
            var selected=turn.next();var nav=selected.nav();var fence=selected.fence();
            if(turn.started()){
                var goal=selected.target();
                if(goal==null||goal.y()!=m.pos.y())return false;
                var path=world.nativeGroundBlazePath(m.pos,goal,(float)m.width(),(float)m.height());
                if(path==null||path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                fence=world.nativeGroundBlazeFence(m.pos);if(fence==null)return false;
                nav.request(path,m.pos,1.0);
            }
            var waypoint=nav.tick(m.pos,(float)m.width(),true,gameTime);
            if(waypoint!=null){
                Double y=world.nativeGroundFollowY(waypoint,(float)m.height());
                if(y==null||y!=m.pos.y())return false;
                nav.groundedWanted(y);
            }
            nav.controls(m.pos,(double).23F);
            var entry=new Vec3(m.velocity.x(),turn.wantedY(),m.velocity.z());
            var control=StockGroundMotion.control(m.pos,entry,m.yaw,true,nav.wanted(),nav.moveSpeed(),StockGroundMotion.Jump.REST);
            if(control.lifted()||control.jump().moving())return false;
            var wanted=control.wanted();
            if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
            var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,true);
            if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
            var move=floor.move();var at=move.position();
            if(!move.onGround()||at.y()!=m.pos.y()||!from.equals(ChunkPos.containing(at.x(),at.z())))return false;
            var actual=new Vec3(at.x()-m.pos.x(),0,at.z()-m.pos.z());
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(wanted.x()*wanted.x()+wanted.z()*wanted.z())*(double).6F);
            boolean step=distance>m.nextEmissionStep;ResidentIdleAmbient.Sound sound=null;
            if(step){
                var block=world.stockSlimeStep(at);
                if(block==null||!owner.noSlimeReceivers(at)||!world.noSlimeReceivers(at)
                        ||!world.acceptNativeNeutralMovementEvents(m.uuid,move,m.pos,(float)m.width(),(float)m.height(),wanted,true,false))return false;
                sound=new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:"+block,calcite.wire.PlaySoundPackets.Source.HOSTILE,.15F,0),at,1F);
            }else if(!world.acceptNativeResidentReads(move,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.noAction++;m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            if(m.look==null)m.look=new ResidentLookControl(m.yaw);
            m.yaw=control.yaw();var idle=selected.idle();
            if(idle!=null)m.look.at(new Vec3(m.pos.x()+idle.relX(),m.pos.y(),m.pos.z()+idle.relZ()),m.eyeHeight(),10F);
            nav.publishRemaining(m.path);m.pathTarget=nav.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());m.look.body(m.pos,at,m.yaw);
            m.velocity=StockGroundMotion.velocity(new Vec3(wanted.x(),0,wanted.z()),true,false);
            m.blazeGround=null;relocate(m,at);m.ground=true;m.blaze.restore(selected.behavior());
            m.blazeGround=new StockBlazeGround.State(selected.voice(),idle,selected.strolling(),selected.target(),nav,fence,selected.behavior());
            if(m.nativeBodyRandom)m.aiRandom.restore(selected.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    private boolean tickNativeBlazeAir(Mob m,ChunkPos from,LiveItemEntities owner,boolean wet)throws IOException{
        if(owner==null||ambientSounds==null||wet||inRain(m)||!canonicalBlazeAir(m)
                ||!m.path.isEmpty()||m.wanderTarget!=null||m.retaliating||m.externallyAlerted
                ||!Objects.equals(m.target,m.blazeAir.target())||!world.residentSearchAccessible(from))return false;
        // LookAtPlayer has no candidate in this entire ordinary roster;
        // the selected hostile players can still be in native follow range.
        for(var p:nearbyPlayers.values())if(distanceSquared(m.pos,p.position())<=64)return false;
        teams.refresh();
        // The existing strict held-collider sight witness is shared by
        // stock slime contacts. A missing/custom/unreadable ray is not
        // evidence that a potential player is absent from the native search.
        var sight=new HashMap<UUID,Boolean>();
        var eye=new Vec3(m.pos.x(),m.pos.y()+m.eyeHeight(),m.pos.z());
        for(var e:players.entrySet()){
            var p=e.getValue();if(!mayTarget(m,e.getKey(),p))continue;
            if(!Objects.equals(e.getKey(),m.target)&&!Double.isFinite(p.sight().score(true,m.pos,eye.y(),p.position(),m.followRange)))continue;
            if(!p.sight().equals(ResidentHostileSight.PLAIN))return false;
            Boolean visible=world.stockSlimeSight(eye,new Vec3(p.position().x(),p.position().y()+p.eyes(),p.position().z()));
            if(visible==null)return false;
            sight.put(e.getKey(),visible);
        }
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        var step=StockBlazeAir.step(m.blazeAir,m.id,m.age+1,m.noAction+1,m.pos,m.eyeHeight(),m.velocity.y(),m.followRange,
                voice,m.presentation.silent(),new StockBlazeAir.Search(){
                    public StockBlazeAir.Aim existing(UUID id){
                        var p=players.get(id);return p!=null&&mayTarget(m,id,p)
                                ?new StockBlazeAir.Aim(id,p.position(),p.eyes(),Boolean.TRUE.equals(sight.get(id))):null;
                    }
                    public StockBlazeAir.Aim nearest(){
                        double best=Double.POSITIVE_INFINITY;StockBlazeAir.Aim found=null;
                        for(var e:players.entrySet()){
                            var p=e.getValue();if(!mayTarget(m,e.getKey(),p))continue;
                            double d=p.sight().score(true,m.pos,m.pos.y()+m.eyeHeight(),p.position(),m.followRange);
                            if(d<best&&Boolean.TRUE.equals(sight.get(e.getKey()))){best=d;found=new StockBlazeAir.Aim(e.getKey(),p.position(),p.eyes(),true);}
                        }
                        return found;
                    }
                    public boolean allLandUnsupported(List<BlockPos> trials){return world.nativeBlazeLandUnsupported(trials);}
                });
        if(step==null)return false;
        var wanted=new Vec3(0,step.wantedY(),0);
        if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
        var moved=world.simpleDryAir(m.pos,m.width(),m.height(),wanted);
        if(moved==null||moved.onGround()||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        // Commit only after candidate RNG, selection and the actual held
        // body sweep prove the whole turn.
        if(step.ambient()!=null)ambientSounds.accept(step.ambient());
        m.noAction++;m.target=step.next().target();m.nearestPlayerGoal=m.target!=null;
        m.unseen=step.next().unseen();m.blazeRunning=step.next().attacking();m.blaze.restore(step.next().behavior());
        m.dx=m.dz=0;
        if(m.look==null)m.look=new ResidentLookControl(m.yaw);
        if(step.aim()!=null)m.look.at(step.aim().at(),step.aim().eyes(),10F,10F);
        else if(step.idleLook()!=null){
            var look=step.idleLook();m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
        }
        m.pitch=m.look.tick(m.pos,m.eyeHeight(),false);m.look.body(m.pos,moved.position(),m.yaw);
        double dy=moved.position().y()-m.pos.y();
        if(dy<0)m.fallDistance-=dy;
        relocate(m,moved.position());m.ground=false;
        m.velocity=new Vec3(0,(wanted.y()-(m.noGravity?0:.08))*(double)(1F-(1F-.98F)*1F),0);
        m.blazeAir=step.next();
        if(m.nativeBodyRandom)m.aiRandom.restore(m.blazeAir.random());
        return true;
    }
    StockAirBreed nativeAirBreed(UUID id){var m=mobs.get(id);return m==null?null:m.airBreed;}
    private boolean tickNativeAirBreed(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime)throws IOException{
        if(owner==null||ambientSounds==null||m.look==null||!canonicalAirBreedBody(m)||mobs.size()<2||mobs.size()>3
                ||!nearbyPlayers.isEmpty()||!players.isEmpty()||!naturalPlayers.isEmpty()||m.panicTicks!=0
                ||m.target!=null||m.parent!=null||m.tempt.player()!=null||m.wanderTarget!=null||!m.path.isEmpty()
                ||inRain(m)||!owner.noSlimeReceivers(m.pos))return false;
        var before=m.airBreed;
        boolean terminal=before.terminalTick()==gameTime;
        if(before.terminalTick()>=0&&!terminal||!terminal&&m.growth.age()!=0)return false;
        // Only the actual second ordinary, exact-seeded body, and the
        // very same newborn if its owner's turn remains this tick.
        Mob peer=null;
        for(var other:mobs.values())if(other!=m){
            if(terminal&&other.uuid.equals(before.baby())){
                if(!other.name.equals(m.name)||!other.baby()||!other.velocity.equals(SavedBodyMotion.REST)
                        ||other.growth.age()!=-24000||!other.column().equals(from))return false;
                continue;
            }
            if(peer!=null||other.airBreed==null||!canonicalAirBreedBody(other)
                    ||!other.column().equals(from)||other.pos.y()!=m.pos.y()||!world.residentSearchAccessible(other.column()))return false;
            peer=other;
        }
        if(peer==null||!isolatedDryCarry(m,SavedBodyMotion.REST)||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST))return false;
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        var ambient=StockGroundMotion.ambient(before.voice(),voice,m.pos,m.presentation.silent());
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        UUID partner=before.partner();int loveTime=before.loveTime();var idleLook=before.idleLook();
        boolean full=runsOrdinaryGoals(m),breed=false,lookAtPartner=false;
        if(full){
            // BreedGoal owns MOVE|LOOK. STOP clears only its own partner
            // and timer, after its source continuation test.
            if(partner!=null&&(!partner.equals(peer.uuid)||peer.health<=0||peer.growth.inLove()==0
                    ||peer.panicTicks>0||loveTime>=60)){partner=null;loveTime=0;}
            if(partner==null&&m.growth.inLove()>0){
                var nearest=nearestKin(m,true);if(nearest!=null){partner=nearest.uuid;idleLook=null;}
            }
            if(partner!=null){
                if(!partner.equals(peer.uuid))return false;
                lookAtPartner=true;loveTime++;
                breed=loveTime>=30&&distanceSquared(m.pos,peer.pos)<9;
            }else{
                if(idleLook!=null&&idleLook.time()<0)idleLook=null;
                // Do not infer the different real Stroll target/path.
                if(m.noAction+1<100&&random.nextInt(60)==0)return false;
                random.nextFloat();
                if(idleLook==null&&random.nextFloat()<.02F){
                    double angle=6.283185307179586*random.nextDouble();
                    idleLook=new StockFloatGoal.Look(StrictMath.cos(angle),StrictMath.sin(angle),20+random.nextInt(20));
                }
            }
        }
        if(idleLook!=null)idleLook=idleLook.tick();
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,false,true);
        try{
            if(lookAtPartner&&!world.nativeAirBreedTarget(peer.pos))return false;
            var still=world.simpleDryAir(m.pos,m.width(),m.height(),SavedBodyMotion.REST);
            if(still==null||still.onGround()||!still.position().equals(m.pos)
                    ||!world.acceptNativeResidentReads(still,m.pos,(float)m.width(),(float)m.height(),SavedBodyMotion.REST,SavedBodyMotion.REST))return false;
            if(breed){
                // This is the already existing ordinary stock birth gate:
                // choose the native inherited coat, then the native one
                // orb value, reserve the precise child before the orb.
                if(!owner.nativeAirBreedBirthReady(m.pos))return false;
                String variant=(random.nextBoolean()?m.appearance:peer.appearance).variant();
                int amount=world.mobDrops()?1+random.nextInt(7):0;
                var identity=owner.reserveNativeAirBreedChild(m.pos);
                var child=new Spawn(identity.entity(),identity.uuid(),m.name,m.pos,0,0,true,variant,false,
                        null,null,null,identity.birth());
                var peerBefore=peer.airBreed;var peerAt=peer.pos;
                var ownGrowth=m.growth.saved();var peerGrowth=peer.growth.saved();
                boolean accepted=breedingGate.test(new LiveItemEntities.NaturalSpawn(child.entity(),child.uuid(),child.type(),
                        child.position(),child.yaw(),m.type.health(),true));
                // A callback must not turn the exact held candidate into
                // a different birth after its constructor reservation.
                if(mobs.get(m.uuid)!=m||mobs.get(peer.uuid)!=peer||m.airBreed!=before||peer.airBreed!=peerBefore
                        ||!m.pos.equals(child.position())||!peer.pos.equals(peerAt)||!ownGrowth.equals(m.growth.saved())
                        ||!peerGrowth.equals(peer.growth.saved())||!canonicalAirBreedBody(m)||!canonicalAirBreedBody(peer)
                        ||accepted&&!owner.nativeAirBreedBirthReady(m.pos))
                    throw new IOException("stock breeding gate changed its held body authority");
                Runnable xp=accepted&&amount>0?owner.prepareNativeAirBreedOrb(m.pos,amount,child.uuid()):()->{};
                if(ambient.sound()!=null)ambientSounds.accept(ambient.sound());
                m.growth.finishBreeding();peer.growth.finishBreeding();
                UUID baby=accepted?child.uuid():null;
                if(accepted){
                    m.hearts++;xp.run();
                    if(!spawn(child))throw new IOException("confirmed stock breeding child was not admitted");
                    owner.finishNativeAirBreedBirth(child.uuid());
                    owner.residentBred(m.growth.saved().loveCause(),peer.growth.saved().loveCause());
                }
                before=before.terminal(gameTime,baby);peer.airBreed=peer.airBreed.terminal(gameTime,baby);
                dirty.add(peer.column());
            }else if(ambient.sound()!=null)ambientSounds.accept(ambient.sound());
            m.noAction++;
            if(lookAtPartner)m.look.at(peer.pos,peer.eyeHeight(),10F);
            else if(idleLook!=null)m.look.at(new Vec3(m.pos.x()+idleLook.relX(),m.pos.y(),m.pos.z()+idleLook.relZ()),m.eyeHeight(),10F);
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),false);m.look.body(m.pos,m.pos,m.yaw);
            // For the admitted adult, the existing late growth/love
            // owner has no resize or particle-lock clock. Its heart
            // draws use precisely the SAME body RNG, including cache.
            m.growth.tick(m.health>0,m.pos,(float)m.width(),(float)m.height(),random);
            m.mate=partner;m.mateTicks=loveTime;
            m.airBreed=new StockAirBreed(new StockGroundMotion.Voice(random.snapshot(),ambient.next().quiet()),partner,loveTime,idleLook,
                    before.terminalTick(),before.baby());
            if(m.nativeBodyRandom)m.aiRandom.restore(m.airBreed.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockGroundBreed nativeGroundBreed(UUID id){var m=mobs.get(id);return m==null?null:m.groundBreed;}
    /** Native grounded BreedGoal, only already held ordinary disjoint cows.
     * The current birth owner remains separate: no new admission or near-peer
     * collision authority is implied by a retained courting path. */
    private boolean tickNativeGroundBreed(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime)throws IOException{
        if(owner==null||ambientSounds==null||m.look==null||!canonicalGroundBreed(m)||mobs.size()>2
                ||!nearbyPlayers.isEmpty()||!players.isEmpty()||!naturalPlayers.isEmpty()||!owner.noSlimeReceivers(m.pos)
                ||m.target!=null||m.parent!=null||m.tempt.player()!=null||m.wanderTarget!=null
                ||inRain(m)||m.movementEmissionLost)return false;
        for(var other:mobs.values())if(other!=m&&(other.groundBreed==null||!canonicalGroundBreed(other)
                ||!other.column().equals(from)||other.pos.y()!=m.pos.y()||!world.residentSearchAccessible(other.column())))return false;
        var before=m.groundBreed;var lower=before.stroll();
        if(lower.fence()!=null&&!world.nativeGroundFollowCurrent(lower.fence()))return false;
        var partner=before.partner();int loveTime=before.loveTime();var peer=mobs.get(partner);
        boolean full=runsOrdinaryGoals(m),preempt=false;
        if(full){
            // CONTINUE reads the retained actual kin, not whether the
            // current body remains in love. STOP leaves navigation alone.
            if(partner!=null&&(peer==null||peer.health<=0||peer.growth.inLove()==0||peer.panicTicks>0||loveTime>=60)){
                partner=null;peer=null;loveTime=0;
            }
            if(partner==null&&m.growth.inLove()>0){
                peer=nearestKin(m,true);
                if(peer!=null){partner=peer.uuid;preempt=true;}
            }
        }
        boolean toward=full&&partner!=null;
        if(toward&&++loveTime>=30&&distanceSquared(m.pos,peer.pos)<9)return false;
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        boolean active=partner!=null,started=preempt;
        // Only a displaced running Stroll STOP cancels navigation.
        // Native Breed START itself does not stop a retained old path.
        StockPigStroll.Priority priority=random->new StockPigStroll.PriorityTurn(active,started,started&&lower.running());
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,true,true);
        try{
            var turn=StockPigStroll.step(lower,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),
                    1F,nativeFarmSearch(m),priority);
            if(turn==null)return false;
            var nav=turn.nav();var fence=turn.fence();
            if(turn.started()){
                var goal=turn.target();
                if(goal==null||goal.y()!=m.pos.y())return false;
                var path=world.nativeGroundAnimalPath(m.pos,goal,(float)m.width(),(float)m.height());
                if(path==null||path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                fence=world.nativeGroundFollowFence(m.pos);if(fence==null)return false;
                nav.request(path,m.pos,1);
            }
            if(toward){
                var goal=world.nativeParentTarget(peer.pos,(float)m.height());
                if(goal==null||goal.y()!=m.pos.y())return false;
                if(nav.needsSearch(goal)){
                    var path=world.nativeGroundAnimalPath(m.pos,goal,(float)m.width(),(float)m.height());
                    if(path==null||path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                    fence=world.nativeGroundFollowFence(m.pos);if(fence==null)return false;
                    nav.request(path,m.pos,1);
                }else nav.request(null,m.pos,1);
            }
            var waypoint=nav.tick(m.pos,(float)m.width(),true,gameTime);
            if(waypoint!=null){
                Double y=world.nativeGroundFollowY(waypoint,(float)m.height());
                if(y==null||y!=m.pos.y())return false;
                nav.groundedWanted(y);
            }
            nav.controls(m.pos,groundTemptBase(m));
            var control=StockGroundMotion.control(m.pos,m.velocity,m.yaw,true,nav.wanted(),nav.moveSpeed(),StockGroundMotion.Jump.REST);
            if(control.lifted()||control.jump().moving())return false;
            var wanted=control.wanted();
            if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
            var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,true);
            if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
            var move=floor.move();var at=move.position();
            if(!move.onGround()||at.y()!=m.pos.y()||!from.equals(ChunkPos.containing(at.x(),at.z())))return false;
            var actual=new Vec3(at.x()-m.pos.x(),0,at.z()-m.pos.z());
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(wanted.x()*wanted.x()+wanted.z()*wanted.z())*(double).6F);
            boolean step=distance>m.nextEmissionStep;var sound=step?neutralAdultStep(m,at):null;
            if(step){
                if(sound==null||!world.acceptNativeNeutralMovementEvents(m.uuid,move,m.pos,
                        (float)m.width(),(float)m.height(),wanted,true,false))return false;
            }else if(!world.acceptNativeResidentReads(move,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            // Commit movement and the same native late Animal/love RNG only
            // after the complete current held path and collider proof.
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.noAction++;m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            m.yaw=control.yaw();
            var look=turn.look();
            if(toward)m.look.at(peer.pos,peer.eyeHeight(),10F);
            else if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
            nav.publishRemaining(m.path);m.pathTarget=nav.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());m.look.body(m.pos,at,m.yaw);
            m.velocity=StockGroundMotion.velocity(new Vec3(wanted.x(),0,wanted.z()),true,false);
            var random=WorldgenRandom.Legacy.fromState(turn.voice().random());
            m.groundBreed=null;relocate(m,at);
            var growth=m.growth.tick(m.health>0,m.pos,(float)m.width(),(float)m.height(),random);
            m.growthParticles=growth.particles();if(!m.growthParticles.isEmpty())m.growthSequence++;
            m.mate=partner;m.mateTicks=loveTime;
            var nextVoice=new StockGroundMotion.Voice(random.snapshot(),turn.voice().quiet());
            m.groundBreed=new StockGroundBreed(new StockPigStroll.State(nextVoice,look,turn.running(),turn.target(),nav,fence),partner,loveTime);
            if(m.nativeBodyRandom)m.aiRandom.restore(nextVoice.random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockFollowParent nativeFollowParent(UUID id){var m=mobs.get(id);return m==null?null:m.nativeParent;}
    private record ParentTerracePeer(UUID who,int entity,Vec3 feet){}
    /** Freeze only the existing initially same-height stationary kin
     * cohort. A current different-height or changed peer never starts
     * this lane; every turn rechecks the real same ordinary actor body. */
    private List<ParentTerracePeer> parentTerraceRoster(Mob child){
        if(child.growth.age()>=-1||child.name.equals("minecraft:sheep")&&child.growth.age()>=-1201
                ||child.name.equals("minecraft:chicken")||mobs.size()<2||mobs.size()>3)return null;
        var before=child.parentTerracePeers;
        if(before==null){
            if(child.age!=0||!child.ground)return null;
            var rows=new ArrayList<ParentTerracePeer>(mobs.size()-1);
            for(var other:mobs.values())if(other!=child){
                if(!ordinaryStillParent(child,other))return null;
                rows.add(new ParentTerracePeer(other.uuid,other.id,other.pos));
            }
            return List.copyOf(rows);
        }
        if(before.size()!=mobs.size()-1)return null;
        for(var row:before){
            var other=mobs.get(row.who());
            if(other==null||other==child||other.id!=row.entity()||!other.pos.equals(row.feet())
                    ||!ordinaryStillParent(child,other,false))return null;
        }
        return before;
    }
    private boolean tickNativeFollowParent(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime)throws IOException{
        var terraceRoster=parentTerraceRoster(m);
        boolean terrace=terraceRoster!=null;
        if(m.parentTerracePeers!=null&&!terrace){
            // Size-boundary turns remain on the previous exact flat
            // owner, only with the original actual same-height roster
            // and no pending terrace jump. A changed actor is not a
            // reason to infer a new family.
            boolean boundary=m.growth.age()>=-1||m.name.equals("minecraft:sheep")&&m.growth.age()>=-1201;
            if(!boundary||!m.ground||!m.farmStrollJump.equals(StockGroundMotion.Jump.REST)
                    ||m.parentTerracePeers.size()!=mobs.size()-1)return false;
            for(var row:m.parentTerracePeers){
                var peer=mobs.get(row.who());
                if(peer==null||peer.id!=row.entity()||!peer.pos.equals(row.feet())||!ordinaryStillParent(m,peer))return false;
            }
        }
        if(owner==null||ambientSounds==null||m.look==null||!canonicalParentBody(m,terrace)||mobs.size()>5
                ||!nearbyPlayers.isEmpty()||!players.isEmpty()||!naturalPlayers.isEmpty()||!owner.noSlimeReceivers(m.pos)
                ||m.panicTicks!=0||m.target!=null||m.mate!=null||m.tempt.player()!=null||m.wanderTarget!=null
                ||inRain(m)||m.movementEmissionLost)return false;
        boolean mixed=!terrace&&mobs.size()>1&&ordinaryFarmCohort(m,from,owner);
        if(!mixed&&!terrace){
            if(mobs.size()>3)return false;
            for(var other:mobs.values())if(other!=m&&!ordinaryStillParent(m,other))return false;
        }
        var before=m.nativeParent;var swarm=before.stroll();
        if(swarm.fence()!=null&&!world.nativeGroundFollowCurrent(swarm.fence()))return false;
        var parent=before.parent();int recalc=before.recalc();long requests=before.requests();boolean due=false;
        var adult=mobs.get(parent);boolean full=runsOrdinaryGoals(m);
        if(full){
            // Native FollowParent has no flags. STOP only clears the
            // parent, never the Navigation path it previously requested.
            double range=adult==null?Double.POSITIVE_INFINITY:distanceSquared(m.pos,adult.pos);
            if(!m.baby()||adult==null||adult.health<=0||range<9||range>256){parent=null;adult=null;}
            if(parent==null&&m.baby()){
                adult=nearestKin(m,false);
                if(adult!=null&&distanceSquared(m.pos,adult.pos)>=9){parent=adult.uuid;recalc=0;}
                else adult=null;
            }
            if(parent!=null&&--recalc<=0){recalc=5;requests++;due=true;}
        }
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        // Native stock variants select distinct baby pig/chicken sound
        // sets; cows and mooshrooms keep their adult sound names.
        String babyVoice=m.baby()?switch(m.name){
            case "minecraft:pig" -> "minecraft:entity.baby_pig.";
            case "minecraft:chicken" -> "minecraft:entity.baby_chicken.";
            default -> null;
        }:null;
        if(babyVoice!=null)voice=new ResidentIdleAmbient.Kind(babyVoice+"ambient",voice.source(),voice.volume(),voice.interval());
        boolean sheep=m.name.equals("minecraft:sheep");
        var eat=sheep?new StockFollowParent.Eat(before,m.baby(),meal->world.nativeSheepTravelFood(m.pos,meal)):null;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
        try{
            // Lower Stroll still runs with FollowParent active: its
            // START path precedes the actual full-pass parent TICK.
            var turn=StockPigStroll.step(swarm,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),
                    m.baby()?1.5F:1F,terrace?nativeFarmTerraceSearch(m):nativeFarmSearch(m),eat);
            if(turn==null)return false;
            var nav=turn.nav();var fence=turn.fence();
            if(turn.started()&&m.ground){
                var goal=turn.target();
                if(goal==null||!terrace&&goal.y()!=m.pos.y())return false;
                var path=nativeFarmTerracePath(m,goal,terrace);
                if(path==null||!terrace&&path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                fence=world.nativePassiveFarmFollowFence(m.pos);if(fence==null)return false;
                nav.request(path,m.pos,1);
            }else if(turn.started()&&terrace){
                // Stroll's positional move_to(null) releases the path on
                // a dry airborne creation refusal. FollowParent's
                // entity move_to below instead retains the old path.
                nav.stop();if(!nav.waiting())fence=null;
            }
            double parentSpeed=m.name.equals("minecraft:cow")||m.name.equals("minecraft:mooshroom")?1.25:1.1;
            if(due){
                var goal=world.nativeParentTarget(adult.pos,(float)m.height());
                if(goal==null||!terrace&&goal.y()!=m.pos.y())return false;
                if(m.ground){
                    if(nav.needsSearch(goal)){
                        var path=nativeFarmTerracePath(m,goal,terrace);
                        if(path==null||!terrace&&path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                        fence=world.nativePassiveFarmFollowFence(m.pos);if(fence==null)return false;
                        nav.request(path,m.pos,parentSpeed);
                    }else nav.request(null,m.pos,parentSpeed);
                }else if(!terrace)return false;
            }
            var meal=eat!=null&&full?eat.tick():StockSheepEat.Food.NONE;
            // EAT is posted before ageUp(60,false). Native refreshSize
            // already changes dimensions when Navigation ticks, and
            // settles the growth before travel. Only the isolated, still
            // sheared lamb with no path and no change of supported feet
            // has this additional neutral growth receipt.
            if(meal==null||meal!=StockSheepEat.Food.NONE&&(world.mobGriefing()
                    ||!owner.noSlimeReceivers(m.pos)))return false;
            boolean grows=meal!=StockSheepEat.Food.NONE&&m.baby()&&m.growth.age()>=-1200;
            // Group meal growth remains outside the existing single-lamb
            // receipt, including age -1201 which would grow in the late step.
            if(mixed&&meal!=StockSheepEat.Food.NONE&&m.baby()&&m.growth.age()>=-1201)return false;
            boolean lateGrowth=mixed&&m.growth.age()==-1;
            // Terrace roster requires a growth horizon beyond this
            // ordinary meal; the existing isolated room proof owns all
            // size-boundary turns.
            float oldW=(float)m.width(),oldH=(float)m.height();
            float width=oldW,height=oldH;
            if(grows){
                if(!sheep||!m.sheared||mobs.size()!=1||m.growth.saved().forcedAge()!=0
                        ||parent!=null||!nav.done()||fence!=null||turn.running()||turn.started()
                        ||turn.look()!=null||m.velocity.x()!=0||m.velocity.z()!=0)return false;
                width=(float)m.type.width();height=(float)m.type.height();
            }
            if(nav.waiting()){
                if(grows)return false;
                fence=passiveFarmDelay(m,nav,fence,gameTime);if(fence==null)return false;
            }
            var waypoint=nav.tick(m.pos,width,m.ground,gameTime);
            if(waypoint!=null){
                Double y=terrace?world.nativeFarmShapeY(waypoint,height):world.nativeGroundFollowY(waypoint,height);
                if(y==null||!terrace&&(y!=m.pos.y()||!m.ground))return false;
                nav.groundedWanted(y);
            }
            nav.controls(m.pos,groundTemptBase(m));
            var control=nativeFarmTerraceControl(m,nav,terrace);if(control==null)return false;
            if(!terrace&&(control.lifted()||control.jump().moving()))return false;
            var wanted=control.wanted();
            var body=m.box();
            if(grows){
                if(wanted.x()!=0||wanted.z()!=0)return false;
                var half=width/2.0;
                body=new Aabb(m.pos.x()-half,m.pos.y(),m.pos.z()-half,m.pos.x()+half,m.pos.y()+height,m.pos.z()+half);
                // The grown floor proof covers the entire refresh-size
                // search and its collider shell, inside the same already
                // read FULL column. No new cross-column cache key or
                // dynamic shape/path proof is inferred from the old box.
                var shell=LiveItemEntities.dryCarryShell(body.sweep(wanted.x(),wanted.y(),wanted.z()));
                if(!from.equals(ChunkPos.containing(shell.minX(),shell.minZ()))
                        ||!from.equals(ChunkPos.containing(shell.maxX(),shell.maxZ())))return false;
            }
            if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(body,wanted))return false;
            Vec3 grownEnd=null;
            if(lateGrowth){
                // AgeableMob's natural age step happens after travel and
                // before the native push search. Prove the larger body's
                // neutral supported footprint and unshifted growth room
                // against the CURRENT peer roster before any commitment.
                // The actual smaller-body travel proof follows and is the
                // sole accepted read/movement receipt.
                float adultW=(float)m.type.width(),adultH=(float)m.type.height();
                double half=adultW/2.0;
                var grown=new Aabb(m.pos.x()-half,m.pos.y(),m.pos.z()-half,m.pos.x()+half,m.pos.y()+adultH,m.pos.z()+half);
                var shell=LiveItemEntities.dryCarryShell(grown.sweep(wanted.x(),wanted.y(),wanted.z())).inflate(0,1,0);
                if(!from.equals(ChunkPos.containing(shell.minX(),shell.minZ()))
                        ||!from.equals(ChunkPos.containing(shell.maxX(),shell.maxZ()))
                        ||!owner.simpleCarryResidents(grown,wanted))return false;
                for(var peer:mobs.values())if(peer!=m&&shell.intersects(peer.box()))return false;
                var adultFloor=world.simpleDryFloorCarry(m.pos,adultW,adultH,wanted,true);
                if(adultFloor==null||adultFloor.honey()||adultFloor.friction()!=.6F||adultFloor.speed()!=1F
                        ||!adultFloor.move().onGround())return false;
                grownEnd=adultFloor.move().position();
                if(!grownEnd.equals(world.residentGrowth(grownEnd,oldW,oldH,adultW,adultH)))return false;
            }
            var resolved=wanted;Vec3 carried=new Vec3(wanted.x(),0,wanted.z());
            LiveItemEntities.Move move;
            if(terrace){
                var carry=nativeFarmTerraceCarry(m,control,sheep);
                if(carry==null)return false;
                move=carry.move();resolved=carry.resolved();carried=carry.carried();
            }else{
                var floor=world.simpleDryFloorCarry(m.pos,width,height,wanted,true);
                if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
                // Use the existing native growth room owner; never assume
                // flat support alone guarantees the same unshifted position.
                if(grows&&!m.pos.equals(world.residentGrowth(m.pos,oldW,oldH,width,height)))return false;
                move=floor.move();
            }
            var at=move.position();
            if(lateGrowth&&!at.equals(grownEnd))return false;
            if(!terrace&&(!move.onGround()||at.y()!=m.pos.y())||!from.equals(ChunkPos.containing(at.x(),at.z())))return false;
            var actual=new Vec3(at.x()-m.pos.x(),at.y()-m.pos.y(),at.z()-m.pos.z());
            var fall=calcite.game.BodyKinematics.fall(m.fallDistance,actual.y(),false,false,move.onGround());
            if(terrace&&(fall.pendingDistance()>3||fall.landedDistance().isPresent()&&fall.landedDistance().getAsDouble()>3))return false;
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.z()*resolved.z())*(double).6F);
            boolean step=move.onGround()&&distance>m.nextEmissionStep;
            if(grows&&step)return false;
            var sound=step?neutralAdultStep(m,at):null;
            if(sound!=null&&babyVoice!=null)sound=new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                    babyVoice+"step",sound.kind().source(),sound.kind().volume(),sound.kind().interval()),at,sound.pitch());
            if(step||fall.landedDistance().isPresent()){
                if(step&&sound==null||!world.acceptNativeNeutralMovementEvents(m.uuid,move,m.pos,
                        width,height,wanted,step,fall.landedDistance().isPresent()))return false;
            }else if(!world.acceptNativeResidentReads(move,m.pos,width,height,wanted,actual))return false;
            if(eat!=null){
                if(meal!=StockSheepEat.Food.NONE&&!world.nativeSheepTravelMeal(m.uuid,m.pos,oldH))
                    throw new IOException("lost checked native lamb meal");
                if(eat.started){m.grazing.start();m.grazes++;}
                if(eat.goalTick){
                    var cell=navTarget(m.pos);
                    var observed=new SheepGrazing.Terrain(){
                        public boolean edible(BlockPos p){return false;}
                        public boolean grassBlock(BlockPos p){return p.equals(cell.offset(0,-1,0))&&meal==StockSheepEat.Food.GROUND;}
                    };
                    var consumed=m.grazing.tick(cell,m.pos,observed,false,(byte)(m.color|(m.sheared?16:0)),m.growth);
                    if(consumed!=null){
                        if(consumed.reachedAdultAge()!=grows)throw new IllegalStateException("lost native lamb growth receipt");
                        m.sheared=(consumed.wool()&16)!=0;
                    }
                }
                if(m.grazing.remaining()!=eat.remaining)throw new IllegalStateException("native lamb eating clock");
            }
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.noAction++;m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            m.yaw=control.yaw();
            var look=turn.look();
            if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
            nav.publishRemaining(m.path);m.pathTarget=nav.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());m.look.body(m.pos,at,m.yaw);
            m.velocity=StockGroundMotion.velocity(carried,m.ground,false);
            if(terrace)m.farmStrollJump=control.jump();
            m.parentTerracePeers=terraceRoster;
            m.fallDistance=fall.pendingDistance();
            m.nativeParent=null;relocate(m,at);m.ground=move.onGround();
            m.parent=parent;m.parentRecalc=recalc;m.parentRequests=requests;
            m.nativeParent=new StockFollowParent(new StockPigStroll.State(turn.voice(),look,turn.running(),turn.target(),nav,fence),
                    parent,recalc,requests,eat==null?0:eat.remaining,eat!=null&&eat.running);
            if(m.nativeBodyRandom)m.aiRandom.restore(turn.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockChickenTravel nativeChickenTravel(UUID id){var m=mobs.get(id);return m==null?null:m.chickenTravel;}
    private StockPigStroll.State passiveFarmPath(Mob m){
        if(m.pigStroll!=null&&!m.farmTempt&&canonicalFarmStroll(m))return m.pigStroll;
        if(m.sheepTravel!=null&&!world.mobGriefing()&&canonicalSheepTravel(m))return m.sheepTravel.stroll();
        if(m.chickenTravel!=null&&!m.chickenTravel.young()&&canonicalChickenTravel(m))return m.chickenTravel.stroll();
        if(m.nativeParent!=null&&m.nativeParent.parent()==null&&m.nativeParent.requests()==0&&canonicalParentBody(m)
                &&(!m.name.equals("minecraft:sheep")||!world.mobGriefing()))return m.nativeParent.stroll();
        return null;
    }
    private record FarmPathUpdate(Mob mob,StockPigStroll.State state){}
    /** Native between-turn direct block send. A complete already-owned
     * passive cohort sees the real changed shape in the same holder;
     * a lost or foreign owner retains its original version refusal. */
    void passiveFarmShapeChanged(LiveItemEntities.PassiveFarmShape edit,LiveItemEntities owner){
        if(mobs.isEmpty()||mobs.size()>5||ordinaryActiveKinRoster()||uncertainCarryPeers!=0||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||!world.headlessFrameAudienceFree()||!world.beginPassiveFarmDispatch())return;
        try{
            var from=new ChunkPos(edit.at().x()>>4,edit.at().z()>>4);
            var block=new Aabb(edit.at().x(),edit.at().y(),edit.at().z(),edit.at().x()+1,edit.at().y()+1,edit.at().z()+1);
            if(mobs.size()==1){
                var m=mobs.values().iterator().next();
                if(m.floatGoal!=null&&m.floatGoal.navigation()!=null){
                    passiveFloatShapeChanged(m,owner,edit,from,block);
                    return;
                }
            }
            var next=new ArrayList<FarmPathUpdate>();
            int told=0;
            for(var m:mobs.values()){
                var prior=passiveFarmPath(m);
                if(prior==null||prior.playerLook()!=null||m.farmLookRoster!=null||!m.ground||m.noGravity||m.fallDistance!=0
                        ||!m.column().equals(from)||!ordinaryFarmCohort(m,from,owner)||!owner.noSlimeReceivers(m.pos)
                        ||m.target!=null||m.parent!=null||m.mate!=null||m.tempt.player()!=null||m.panicTicks!=0||m.wanderTarget!=null
                        ||m.movementEmissionLost||inRain(m)||LiveItemEntities.dryCarryShell(m.box()).intersects(block))return;
                if(prior.fence()==null){
                    if(!prior.nav().done()||prior.nav().waiting())return;
                    continue;
                }
                var fence=world.nativePassiveFarmAfterEdit(prior.fence(),edit);
                if(fence==null)return;
                var nav=prior.nav().copy();
                if(nav.nearChangedBlock(m.pos,edit.at())){
                    // Still unproved: two independently navigating
                    // bodies told by the same shape-change dispatch,
                    // including their combined path-search cache order.
                    if(++told>1)return;
                    if(!nav.recomputeDue(edit.time(),m.ground))nav.delayRecompute();
                    else{
                        var path=world.nativePassiveFarmRepath(m.pos,nav.target(),(float)m.width(),(float)m.height());
                        if(path==null)return;
                        fence=world.nativePassiveFarmFollowFence(m.pos);
                        if(fence==null||!fence.farmNeutral())return;
                        nav.recomputed(path,edit.time());
                    }
                }
                next.add(new FarmPathUpdate(m,new StockPigStroll.State(prior.voice(),prior.look(),prior.running(),prior.target(),nav,fence)));
            }
            if(next.isEmpty()||!world.acceptPassiveFarmDispatch())return;
            for(var changed:next){
                var m=changed.mob();var state=changed.state();
                if(m.pigStroll!=null)m.pigStroll=state;
                else if(m.sheepTravel!=null)m.sheepTravel=new StockSheepTravel(state,m.sheepTravel.remaining(),m.sheepTravel.running());
                else if(m.chickenTravel!=null)m.chickenTravel=new StockChickenTravel(state,m.chickenTravel.flight(),m.chickenTravel.nextFlap(),m.chickenTravel.speed());
                else if(m.nativeParent!=null){
                    var old=m.nativeParent;
                    m.nativeParent=new StockFollowParent(state,old.parent(),old.recalc(),old.requests(),old.eatRemaining(),old.eating());
                }
                state.nav().publishRemaining(m.path);m.pathTarget=state.nav().target();
            }
        }catch(IllegalStateException failure){
            // An optional read-only held proof may be unavailable after
            // the original command already committed. Preserve its
            // result and the original unproved-path version retirement.
            if(!(failure.getCause() instanceof IOException))throw failure;
        }finally{world.discardPassiveFarmDispatch();}
    }
    /** Direct stock shape send on the same admitted canFloat body.
     * Native recompute uses the last body's actual in-liquid latch at
     * send time. Navigation.tick retries from the next base observation. */
    private void passiveFloatShapeChanged(Mob m,LiveItemEntities owner,LiveItemEntities.PassiveFarmShape edit,
            ChunkPos from,Aabb block){
        var state=m.floatGoal;
        if(!m.floatBoundary||!nativeFarmFluidBody(m,owner,state)||!m.column().equals(from)
                ||m.movementEmissionLost||inRain(m)||!owner.noSlimeReceivers(m.pos)
                ||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST)
                // The actual fixed block cannot occupy the current body
                // or remove its known bank support. A changed cell in the
                // conservative surrounding shell alone is not contact;
                // its next body sweep must still prove the new geometry.
                ||m.box().inflate(1e-7,1e-7,1e-7).intersects(block)
                ||m.ground&&Objects.equals(m.floatSupport,edit.at()))return;
        var old=state.navigation();
        if(old.fence()==null||old.fence().farmNeutral())return;
        var fence=world.nativeFloatAfterEdit(old.fence(),edit);
        if(fence==null)return;
        var nav=old.follow().copy();
        if(nav.nearChangedBlock(m.pos,edit.at())){
            if(!nav.recomputeDue(edit.time(),m.ground||m.floatWet))nav.delayRecompute();
            else{
                var found=world.nativeFloatRepath(m.pos,nav.target(),(float)m.width(),(float)m.height(),m.floatWet);
                if(found==null)return;
                fence=found.fence();nav.recomputed(found.path(),edit.time());
            }
        }
        if(!world.acceptPassiveFarmDispatch())return;
        m.floatGoal=state.withNavigation(new StockFloatGoal.Navigation(nav,fence,old.strolling(),old.target(),old.jump()));
        nav.publishRemaining(m.path);m.pathTarget=nav.target();
    }
    /** The native delayed recompute runs at Navigation.tick, after goals
     * but before following the current node, with its original modifier. */
    private StockGroundFollow.Fence passiveFarmDelay(Mob m,StockGroundFollow nav,StockGroundFollow.Fence fence,long time){
        if(fence==null||!fence.farmNeutral()||!world.nativeGroundFollowCurrent(fence)
                ||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()||!m.ground)return null;
        if(!nav.recomputeDue(time,m.ground))return fence;
        var path=world.nativePassiveFarmRepath(m.pos,nav.target(),(float)m.width(),(float)m.height());
        if(path==null)return null;
        var current=world.nativePassiveFarmFollowFence(m.pos);
        if(current==null||!current.farmNeutral())return null;
        nav.recomputed(path,time);return current;
    }
    /**
     * Native FollowParent holds the actual same-species adult body. Its
     * current position comes from the ordinary ordered entity list, not
     * a parked target snapshot. One existing historical young stream
     * and one precise active same-species adult stream may share
     * the closed same-column cohort. The common candidate sweep still
     * checks every actual earlier/later body, not an invented push.
     */
    private boolean ordinaryActiveKinRoster(){
        if(mobs.size()!=2)return false;
        Mob child=null;
        for(var peer:mobs.values())if(peer.nativeParent!=null){
            if(child!=null)return false;
            child=peer;
        }
        if(child==null||child.growth==null||child.growth.age()>=-1)return false;
        for(var peer:mobs.values())if(!peer.name.equals(child.name))return false;
        var prior=child.nativeParent;
        if(prior.recalc()<0||prior.recalc()>5||prior.requests()<0
                ||!java.util.Objects.equals(child.parent,prior.parent())
                ||child.parentRecalc!=prior.recalc()||child.parentRequests!=prior.requests())return false;
        if(prior.parent()!=null){
            var parent=mobs.get(prior.parent());
            if(parent==null||parent==child||parent.nativeParent!=null||parent.growth==null||parent.baby()
                    ||parent.health<=0)return false;
        }
        return true;
    }
    /** A small cohort of already admitted ordinary farm bodies
     * may retain each private source stream in the existing tick-list
     * order. This proves only one current same-column, same-height
     * stock roster; the actual swept peer exclusion still runs for
     * every individual candidate, with current peer positions. */
    private boolean ordinaryFarmCohort(Mob m,ChunkPos from,LiveItemEntities owner){
        if(mobs.size()==1)return true;
        if(mobs.size()>5||uncertainCarryPeers!=0||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||!world.headlessFrameAudienceFree()||!world.residentSearchAccessible(from)
                ||!owner.simpleVerticalResidents(from)||!owner.noSlimeReceivers(m.pos)
                ||!owner.views().isEmpty()||!owner.orbViews().isEmpty()||!owner.fireworkViews().isEmpty()
                ||!owner.snowballViews().isEmpty()||!owner.blazeFireballViews().isEmpty()||!owner.embeddedArrowViews().isEmpty())return false;
        boolean mixedAge=false;
        for(var peer:mobs.values())if(peer.nativeParent!=null){mixedAge=true;break;}
        boolean activeKin=mixedAge&&ordinaryActiveKinRoster();
        int speciesSeen=0;
        for(var peer:mobs.values()){
            // A lost receipt, unknown/airborne or other-height body,
            // active kin/target or changing sheep terrain cannot share
            // the closed disjoint grounded cohort. No cooldown peer
            // admission or new roster/phase reconstruction.
            if(!peer.column().equals(from)||peer.pos.y()!=m.pos.y()||!peer.ground||peer.noGravity
                    ||peer.fallDistance!=0||peer.growth==null
                    ||!savedAmbientDefault(peer.original.children().get("CanPickUpLoot"),new ByteTag((byte)0))
                    ||peer.original.children().containsKey("LoveCause")
                    ||peer.growth.saved().forcedAge()!=0||peer.growth.saved().loveCause()!=null
                    ||peer.target!=null||peer.parent!=null&&!(activeKin&&peer.nativeParent!=null)
                    ||peer.mate!=null||peer.tempt.player()!=null
                    ||peer.panicTicks!=0||peer.wanderTarget!=null||peer.movementEmissionLost
                    ||peer.farmTempt||peer.farmLookRoster!=null||peer.look==null||inRain(peer))return false;
            // Independent mixed-age bodies still have no compatible
            // kin, unless the actual closed active-kins roster carries
            // exactly one young source and its ordinary adult stream.
            // Neither branch guesses a target or shares another path.
            if(mixedAge&&!activeKin){
                int speciesBit=switch(peer.name){
                    case "minecraft:cow" -> 1;case "minecraft:mooshroom" -> 2;
                    case "minecraft:pig" -> 4;case "minecraft:chicken" -> 8;
                    case "minecraft:sheep" -> 16;default -> 0;
                };
                if(speciesBit==0||(speciesSeen&speciesBit)!=0)return false;
                speciesSeen|=speciesBit;
            }
            if(peer.nativeParent!=null){
                if(!canonicalParentBody(peer)||!activeKin&&(peer.nativeParent.parent()!=null||peer.nativeParent.requests()!=0||peer.nativeParent.recalc()!=0)
                        ||!(peer.original.children().get("Age") instanceof IntTag young)||young.value()>=0
                        ||peer.growth.age()<young.value()||peer.growth.age()>0
                        ||peer.name.equals("minecraft:sheep")&&world.mobGriefing())return false;
                continue;
            }
            if(peer.growth.age()!=0||!savedAmbientDefault(peer.original.children().get("Age"),new IntTag(0)))return false;
            if(peer.chickenTravel!=null){if(!canonicalChickenTravel(peer))return false;}
            else if(peer.sheepTravel!=null){if(!canonicalSheepTravel(peer)||world.mobGriefing())return false;}
            else if(peer.pigStroll!=null){if(!canonicalFarmStroll(peer))return false;}
            else {
                // A later cow/mooshroom still on its untouched precise
                // constructor may take its existing first-turn transfer
                // to Stroll. Never recreate a used/withdrawn stream.
                if(peer.groundMotion==null||peer.age!=0||peer.groundMotion.quiet()!=0
                        ||peer.motionObserver!=null||peer.groundFollow!=null||!canonicalFarmStroll(peer))return false;
            }
        }
        return true;
    }
    /** The previous accepted native support of the same body after an
     * exact Float-to-dry handoff. No saved OnGround projection can make
     * this receipt. A first dry turn is needed before seam transfer. */
    private record FarmBankSupport(BlockPos support,Vec3 anchor,boolean dryWitness){}
    boolean ownsRetainedFarmBank(UUID uuid,int entity,ChunkPos from,long home){
        var m=mobs.get(uuid);
        return m!=null&&m.id==entity&&m.column().equals(from)&&byId.owner(entity)==home&&mobs.size()==1
                &&m.farmBank!=null&&m.farmBank.dryWitness()&&m.farmBank.support()!=null&&m.ground
                &&m.pigStroll!=null&&!m.pigStroll.nav().done()&&m.pigStroll.running()&&!m.farmTempt;
    }
    private record FarmTerraceCarry(LiveItemEntities.Move move,Vec3 resolved,Vec3 carried){}
    private FarmTerraceCarry nativeFarmTerraceCarry(Mob m,StockGroundMotion.Move control,boolean sheep){
        var wanted=control.wanted();
        if(!sheep&&!m.ground&&!m.farmStrollJump.moving()){
            var air=world.simpleDryAir(m.pos,m.width(),m.height(),wanted);
            if(air!=null)return new FarmTerraceCarry(air,wanted,wanted);
        }
        var floor=sheep||control.lifted()?null:world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,m.ground);
        if(floor!=null&&!floor.honey()&&floor.friction()==.6F&&floor.speed()==1F){
            var move=floor.move();double dy=move.onGround()?move.position().y()-m.pos.y():wanted.y();
            return new FarmTerraceCarry(move,new Vec3(wanted.x(),dy,wanted.z()),
                    new Vec3(wanted.x(),move.onGround()?0:wanted.y(),wanted.z()));
        }
        // The actual native neutral static sweep owns all non-flat motion:
        // horizontal clipping, lift, safe fall, and physical support.
        var carried=world.nativeFarmShapeCarry(m.pos,m.width(),m.height(),wanted,m.ground,control.lifted());
        return carried==null?null:new FarmTerraceCarry(carried.move(),carried.displacement(),carried.move().velocity());
    }
    private StockGroundMotion.Move nativeFarmTerraceControl(Mob m,StockGroundFollow nav,boolean terrace){
        var jump=terrace?m.farmStrollJump:StockGroundMotion.Jump.REST;
        Boolean inside=terrace?world.nativeFarmShapeJump(m.pos,nav.wanted(),jump.moving()):Boolean.FALSE;
        if(inside==null)return null;
        return StockGroundMotion.control(m.pos,m.velocity,m.yaw,m.ground,nav.wanted(),nav.moveSpeed(),jump,inside);
    }
    private calcite.game.MobPathSearch.Path nativeFarmTerracePath(Mob m,BlockPos goal,boolean terrace){
        return terrace?world.nativeFarmShapePath(m.pos,goal,(float)m.width(),(float)m.height()):
                world.nativeGroundAnimalPath(m.pos,goal,(float)m.width(),(float)m.height());
    }
    private StockDryStroll.Search nativeFarmTerraceSearch(Mob m){
        return (attempts,land)->{
            int darkening=magicDarkening.getAsInt();
            return world.nativeFarmTerraceStrollSelect(attempts,land,m.name,p->magicLight(p,darkening));
        };
    }
    private boolean tickNativeChickenTravel(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime)throws IOException{
        var before=m.chickenTravel;boolean young=before.young();
        if(owner==null||ambientSounds==null||m.look==null||!canonicalChickenTravel(m)||young!=m.baby()
                ||!young&&!ordinaryFarmCohort(m,from,owner)
                ||!nearbyPlayers.isEmpty()||!players.isEmpty()||!naturalPlayers.isEmpty()||m.panicTicks!=0
                ||m.target!=null||!young&&m.parent!=null||m.mate!=null||m.tempt.player()!=null||m.wanderTarget!=null
                ||inRain(m)||m.movementEmissionLost||!owner.simpleVerticalResidents(from))return false;
        // Airborne young bodies retain only a closed same-column still-kin
        // roster (or no kin). Ground-only cohorts and active peers continue
        // through the existing independent owners.
        if(young){
            if(mobs.size()>3)return false;
            for(var other:mobs.values())if(other!=m&&!ordinaryStillParent(m,other,false))return false;
        }
        boolean terrace=!young&&mobs.size()==1&&!m.noGravity;
        if(!terrace&&!m.farmStrollJump.equals(StockGroundMotion.Jump.REST))return false;
        var prior=before.stroll();
        if(prior.fence()!=null&&!world.nativeGroundFollowCurrent(prior.fence()))return false;
        var parent=m.parent;int recalc=m.parentRecalc;long requests=m.parentRequests;boolean due=false;
        var adult=mobs.get(parent);
        if(young&&runsOrdinaryGoals(m)){
            double range=adult==null?Double.POSITIVE_INFINITY:distanceSquared(m.pos,adult.pos);
            if(adult==null||adult.health<=0||range<9||range>256){parent=null;adult=null;}
            if(parent==null){
                adult=nearestKin(m,false);
                if(adult!=null&&distanceSquared(m.pos,adult.pos)>=9){parent=adult.uuid;recalc=0;}
                else adult=null;
            }
            if(parent!=null&&--recalc<=0){recalc=5;requests++;due=true;}
        }
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        if(young)voice=new ResidentIdleAmbient.Kind("minecraft:entity.baby_chicken.ambient",voice.source(),voice.volume(),voice.interval());
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
        try{
            var turn=StockPigStroll.step(prior,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),
                    young?1.5F:1F,terrace?nativeFarmTerraceSearch(m):nativeFarmSearch(m));
            if(turn==null)return false;
            var nav=turn.nav();var fence=turn.fence();
            if(turn.started()&&m.ground){
                var goal=turn.target();if(goal==null||!terrace&&goal.y()!=m.pos.y())return false;
                var path=nativeFarmTerracePath(m,goal,terrace);
                if(path==null||!terrace&&path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                fence=world.nativePassiveFarmFollowFence(m.pos);if(fence==null)return false;
                nav.request(path,m.pos,1);
            }
            // FollowParent has no flags, so its request follows the
            // Stroll START. Native create_path normalizes the adult's
            // actual target even when canUpdatePath then rejects flight.
            if(due){
                var goal=world.nativeParentTarget(adult.pos,(float)m.height());
                if(goal==null)return false;
                if(m.ground){
                    if(goal.y()!=m.pos.y())return false;
                    if(nav.needsSearch(goal)){
                        var path=nativeFarmTerracePath(m,goal,terrace);
                        if(path==null||path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                        fence=world.nativePassiveFarmFollowFence(m.pos);if(fence==null)return false;
                        nav.request(path,m.pos,1.1);
                    }else nav.request(null,m.pos,1.1);
                }else if(!nav.done())return false;
            }
            // The actual airborne selected target normalization has been
            // checked by searchDryStroll; canUpdatePath is false in dry flight.
            if(nav.waiting()){fence=passiveFarmDelay(m,nav,fence,gameTime);if(fence==null)return false;}
            var waypoint=nav.tick(m.pos,(float)m.width(),m.ground,gameTime);
            if(waypoint!=null){
                Double y=terrace?world.nativeFarmShapeY(waypoint,(float)m.height()):world.nativeGroundFollowY(waypoint,(float)m.height());
                if(y==null||!terrace&&(y!=m.pos.y()||!m.ground))return false;
                nav.groundedWanted(y);
            }
            nav.controls(m.pos,.25);
            var control=nativeFarmTerraceControl(m,nav,terrace);if(control==null)return false;
            if(!terrace&&(control.lifted()||control.jump().moving()))return false;
            var wanted=control.wanted();
            if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
            var terraceCarry=terrace?nativeFarmTerraceCarry(m,control,false):null;
            LiveItemEntities.Move move;
            if(terrace){
                if(terraceCarry==null)return false;
                move=terraceCarry.move();
            }else{
                move=m.ground?null:world.simpleDryAir(m.pos,m.width(),m.height(),wanted);
                if(move==null){
                    var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,m.ground);
                    if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
                    move=floor.move();
                }
            }
            var at=move.position();
            if(!from.equals(ChunkPos.containing(at.x(),at.z()))||!owner.noSlimeReceivers(at))return false;
            var air=world.nativeChickenStanding(move);if(air==null)return false;
            var actual=new Vec3(at.x()-m.pos.x(),at.y()-m.pos.y(),at.z()-m.pos.z());
            var carried=terrace?terraceCarry.carried():new Vec3(wanted.x(),move.onGround()?0:wanted.y(),wanted.z());
            var resolved=terrace?terraceCarry.resolved():new Vec3(wanted.x(),move.onGround()?actual.y():wanted.y(),wanted.z());
            var emission=before.emit(resolved,air);
            var fall=calcite.game.BodyKinematics.fall(m.fallDistance,actual.y(),false,false,move.onGround());
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.z()*resolved.z())*(double).6F);
            boolean step=move.onGround()&&!air&&distance>m.nextEmissionStep;
            var sound=step?neutralAdultStep(m,at):null;
            if(sound!=null&&young)sound=new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                    "minecraft:entity.baby_chicken.step",sound.kind().source(),sound.kind().volume(),sound.kind().interval()),at,sound.pitch());
            if(step&&sound==null||!world.acceptNativeChickenMovement(m.uuid,move,m.pos,(float)m.width(),(float)m.height(),
                    wanted,step,fall.landedDistance().isPresent(),emission.flap()))return false;
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.noAction++;m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            m.yaw=control.yaw();var look=turn.look();
            if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
            nav.publishRemaining(m.path);m.pathTarget=nav.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());m.look.body(m.pos,at,m.yaw);
            var velocity=StockGroundMotion.velocity(carried,m.ground,m.noGravity);
            // Chicken late aiStep dampens negative airborne delta only
            // after ordinary travel gravity/drag and movement emission.
            if(!move.onGround()&&velocity.y()<0)velocity=new Vec3(velocity.x(),velocity.y()*.6,velocity.z());
            m.velocity=velocity;m.fallDistance=fall.pendingDistance();if(!young)m.eggTime--;
            if(terrace)m.farmStrollJump=control.jump();
            m.chickenTravel=null;relocate(m,at);m.ground=move.onGround();
            m.chickenTravel=new StockChickenTravel(new StockPigStroll.State(turn.voice(),look,turn.running(),turn.target(),nav,fence),
                    emission.distance(),emission.nextFlap(),before.lateSpeed(m.ground),young);
            if(young){m.parent=parent;m.parentRecalc=recalc;m.parentRequests=requests;}
            if(m.nativeBodyRandom)m.aiRandom.restore(turn.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockPigStroll.State nativeFarmStroll(UUID id){var m=mobs.get(id);return m==null?null:m.pigStroll;}
    StockPigStroll.State nativePigStroll(UUID id){return nativeFarmStroll(id);}
    private FarmLookRoster ordinaryFarmObserver(Mob m){return ordinaryFarmObserver(m,false);}
    private FarmLookRoster ordinaryFarmObserver(Mob m,boolean retainedAir){
        if(players.size()!=1||nearbyPlayers.size()!=1||naturalPlayers.size()!=1||!m.ground&&!retainedAir)return null;
        var entry=players.entrySet().iterator().next();var p=entry.getValue();
        if(!knownOrdinaryStandingPlayer(entry.getKey(),p))return null;
        return new FarmLookRoster(entry.getKey(),p.entity(),p.position(),playerPresence);
    }
    private boolean farmTempting(Mob m,Player p){
        return tempts(m,p,ResidentTemptGoal.Kind.FOOD)
                ||m.name.equals("minecraft:pig")&&tempts(m,p,ResidentTemptGoal.Kind.STICK);
    }
    private FarmLookRoster currentFarmLook(Mob m){
        // A single actual, ordinary, continuously present stationary
        // observer with no tempting item takes the original lower-goal lane.
        var cut=ordinaryFarmObserver(m,m.farmLookRoster!=null);
        if(cut==null||farmTempting(m,players.get(cut.who())))return null;
        return m.farmLookRoster==null?m.age==0?cut:null:m.farmLookRoster.equals(cut)?cut:null;
    }
    private void transferFarmTempt(Mob m){
        if(m.farmTempt)return;
        // Lower Stroll and Look have a real continuous prior stream.
        // The same observer's new item can now select the actual higher
        // Tempt controller on its native next full pass. Do no extra
        // terrain or observer proof on the ordinary non-transition turn.
        if(m.pigStroll!=null&&m.farmLookRoster!=null){
            var player=players.get(m.farmLookRoster.who());
            if(player!=null&&farmTempting(m,player)&&m.farmLookRoster.equals(ordinaryFarmObserver(m,true))
                    &&canonicalFarmStroll(m))m.farmTempt=true;
            return;
        }
        // The preceding exact Tempt body already established the current
        // path, look and voice clocks. Transfer before its first real
        // full-pass STOP following the same observer's food withdrawal.
        // A continuously retained stationary observer also transfers
        // the actual in-flight MoveControl operation. The uninterrupted
        // moving-player owner remains independent.
        if(m.groundMotion==null||m.groundFollow==null||m.groundFollowFence==null
                ||m.motionObserver==null||m.tempt.player()==null||!runsOrdinaryGoals(m))return;
        var player=players.get(m.motionObserver.who());var running=m.tempt.running();
        if(player==null||running==null||tempts(m,player,running))return;
        var cut=ordinaryFarmObserver(m,true);
        if(!m.motionObserver.equals(cut)||!cut.who().equals(m.tempt.player())||!canonicalFarmStroll(m))return;
        m.pigStroll=new StockPigStroll.State(m.groundMotion,null,false,null,m.groundFollow,m.groundFollowFence);
        m.farmTempt=true;m.farmLookRoster=cut;
        m.farmStrollJump=m.groundJump;m.groundJump=StockGroundMotion.Jump.REST;
        m.groundMotion=null;m.motionObserver=null;m.groundFollow=null;m.groundFollowFence=null;
    }
    ResidentTemptGoal.View nativeFarmTemptView(UUID id){var m=mobs.get(id);return m==null||m.tempt==null?null:m.tempt.view();}
    private boolean tickNativeFarmStroll(Mob m,ChunkPos from,LiveItemEntities owner,long gameTime)throws IOException{
        var sheepBefore=m.sheepTravel;boolean sheep=sheepBefore!=null;
        boolean noPlayers=players.isEmpty()&&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty();
        var observer=noPlayers||sheep?null:m.farmTempt?ordinaryFarmObserver(m,m.farmLookRoster!=null):currentFarmLook(m);
        if(m.farmTempt&&(observer==null||!observer.equals(m.farmLookRoster))
                ||m.farmLookRoster!=null&&observer==null||!noPlayers&&observer==null)return false;
        if(owner==null||ambientSounds==null||m.look==null||!(sheep?canonicalSheepTravel(m):canonicalFarmStroll(m))
                ||!ordinaryFarmCohort(m,from,owner)||!owner.simpleVerticalResidents(from)
                ||m.panicTicks!=0||m.target!=null||m.parent!=null||m.mate!=null||!m.farmTempt&&m.tempt.player()!=null
                ||m.wanderTarget!=null||inRain(m)||m.movementEmissionLost)return false;
        // All already admitted solitary adult dry farm bodies share the
        // same terrain path and ongoing MoveControl jump operation.
        // The previous single ordinary stationary observer may keep
        // its actual path; new peers and active cohorts remain fenced.
        boolean terrace=(noPlayers||!sheep&&observer!=null)&&mobs.size()==1&&!m.noGravity;
        if(!terrace&&!m.farmStrollJump.equals(StockGroundMotion.Jump.REST))return false;
        var before=sheep?sheepBefore.stroll():m.pigStroll;
        StockPigStroll.LookInput lookInput=null;
        if(observer!=null){
            var player=players.get(observer.who());
            var eye=new Vec3(m.pos.x(),m.pos.y()+m.eyeHeight(),m.pos.z());
            var eyes=new Vec3(player.position().x(),player.position().y()+player.eyes(),player.position().z());
            lookInput=new StockPigStroll.LookInput(observer.who(),player.entity(),player.position(),player.eyes(),()->world.stockSlimeSight(eye,eyes));
        }
        if(before.fence()!=null&&!world.nativeGroundFollowCurrent(before.fence()))return false;
        var bank=!sheep&&noPlayers&&terrace&&!m.farmTempt&&before.fence()!=null&&before.fence().farmNeutral()
                &&!before.nav().done()&&before.running()?m.farmBank:null;
        boolean bankSupport=bank!=null&&bank.dryWitness()&&bank.support()!=null&&bank.anchor()!=null&&m.ground;
        double bankHalf=(float)m.width()/2F;
        boolean bankSeamReads=bankSupport&&(!ChunkPos.containing(m.pos.x()-bankHalf,m.pos.z()-bankHalf)
                .equals(ChunkPos.containing(m.pos.x()+bankHalf,m.pos.z()+bankHalf)));
        ResidentTemptGoal temptCandidate=null;StockPigStroll.Priority temptPriority=null;
        boolean temptTick=false;
        if(m.farmTempt){
            // Candidate selector state is detached from the actual held
            // body until every native path, collider and event guard passes.
            temptCandidate=m.tempt.copy();
            if(runsOrdinaryGoals(m)){
                var old=temptCandidate.view();
                var pass=temptCandidate.full(kind->nearestTempt(m,kind));
                boolean active=pass.player()!=null,started=active&&(old.player()==null||pass.stopped());
                boolean stop=pass.stopped()||started&&before.running();
                boolean preempt=pass.stopped()||started;
                temptPriority=random->new StockPigStroll.PriorityTurn(active,preempt,stop);
                temptTick=active;
            }
        }
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        // The native selected adult has no new path/receiver authority.
        // In dry flight with no retained path it can touch absent rows
        // while its own center stays in the already admitted column.
        var edgeAsk=StockGroundMotion.control(m.pos,m.velocity,m.yaw,false,null,0,StockGroundMotion.Jump.REST).wanted();
        boolean edge=noPlayers&&!m.ground&&before.nav().done()&&before.fence()==null
                &&owner.missingReadResidents(m.box(),edgeAsk)&&isolatedDryCarry(m,edgeAsk);
        if(edge){
            if(!world.beginNativeLivingEdgeReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),edgeAsk))return false;
        }else if(bankSeamReads){
            if(!world.beginNativeBankResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),bank.support(),bank.anchor()))return false;
        }else world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,m.ground,true);
        try{
            var upper=sheep?StockSheepTravel.step(sheepBefore,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),
                    terrace?nativeFarmTerraceSearch(m):nativeFarmSearch(m),meal->world.nativeSheepTravelFood(m.pos,meal)):null;
            var turn=sheep?(upper==null?null:upper.stroll()):StockPigStroll.step(before,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),
                    1F,terrace?nativeFarmTerraceSearch(m):nativeFarmSearch(m),temptPriority,lookInput);
            if(turn==null||sheep&&upper.meal()!=StockSheepEat.Food.NONE&&!owner.noSlimeReceivers(m.pos))return false;
            var nav=turn.nav();var fence=turn.fence();
            if(turn.started()&&m.ground){
                // The held Stroll choice already proved air over the
                // neutral surface, including a prior solid-rise scan
                // for this passive body. Normalize via the same prefix.
                var goal=turn.target();
                if(goal==null||!terrace&&goal.y()!=m.pos.y())return false;
                var path=nativeFarmTerracePath(m,goal,terrace);
                // The selected grounded place requires its actual native
                // path, not an invented failed search or detour.
                if(path==null||!terrace&&path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                fence=noPlayers?world.nativePassiveFarmFollowFence(m.pos):world.nativeGroundFollowFence(m.pos);
                if(fence==null)return false;
                nav.request(path,m.pos,1.0);
            }else if(turn.started()&&terrace){
                nav.stop();if(!nav.waiting())fence=null;
            }
            if(temptTick){
                var target=players.get(temptCandidate.player());
                if(target==null||!target.position().equals(observer.position()))return false;
                if(distanceSquared(m.pos,target.position())<6.25){nav.stop();fence=null;}
                else{
                    var goal=world.nativeParentTarget(target.position(),(float)m.height());
                    if(goal==null||!terrace&&goal.y()!=m.pos.y())return false;
                    double speed=groundTemptModifier(m);
                    if(m.ground){
                        if(nav.needsSearch(goal)){
                            var path=nativeFarmTerracePath(m,goal,terrace);
                            if(path==null||!terrace&&path.nodes().stream().anyMatch(n->n.pos().y()!=m.pos.y()))return false;
                            fence=world.nativeGroundFollowFence(m.pos);if(fence==null)return false;
                            nav.request(path,m.pos,speed);
                        }else nav.request(null,m.pos,speed);
                    }else if(!terrace)return false;
                }
            }
            // GroundPathNavigation cannot create a dry airborne route.
            // Its target normalization was actually observed by the shared
            // ten-choice selector; the retained path stays absent.
            if(nav.waiting()){
                if(!noPlayers)return false;
                fence=passiveFarmDelay(m,nav,fence,gameTime);if(fence==null)return false;
            }
            var waypoint=nav.tick(m.pos,(float)m.width(),m.ground,gameTime);
            if(waypoint!=null){
                Double y=terrace?world.nativeFarmShapeY(waypoint,(float)m.height()):world.nativeGroundFollowY(waypoint,(float)m.height());
                if(y==null||!terrace&&(y!=m.pos.y()||!m.ground))return false;
                nav.groundedWanted(y);
            }
            nav.controls(m.pos,sheep?(double).23F:m.name.equals("minecraft:pig")?.25:(double).2F);
            var control=nativeFarmTerraceControl(m,nav,terrace);if(control==null)return false;
            if(!terrace&&(control.lifted()||control.jump().moving()||m.farmTempt&&!m.ground))return false;
            var wanted=control.wanted();
            if(!isolatedDryCarry(m,wanted))return false;
            LiveItemEntities.Move move;
            var resolved=wanted;
            Vec3 carriedVelocity=null;
            if(edge){
                // A new path/control or a movement beyond the accepted
                // held-center air witness cannot consume this prefix.
                if(!wanted.equals(edgeAsk)||!nav.done()||turn.started()
                        ||!owner.missingReadResidents(m.box(),wanted))return false;
                move=world.simpleDryLivingEdge(m.pos,(float)m.width(),(float)m.height(),wanted);
                if(move==null)return false;
            }else if(!owner.simpleCarryResidents(m.box(),wanted))return false;
            else if(terrace){
                var carry=nativeFarmTerraceCarry(m,control,sheep);
                if(carry==null)return false;
                move=carry.move();resolved=carry.resolved();carriedVelocity=carry.carried();
            }else if(sheep){
                // Sheep may eat its grass into a real dirt cell. The
                // already owned neutral full-cube collector proves the
                // complete mixed floor sweep, not a uniform-plane guess.
                var carried=world.nativeGroundAnimalCarry(m.pos,m.width(),m.height(),wanted,m.ground,false);
                if(carried==null||carried.displacement().x()!=wanted.x()||carried.displacement().z()!=wanted.z())return false;
                move=carried.move();
                if(!move.onGround()&&carried.displacement().y()!=wanted.y())return false;
            }else move=m.ground?null:world.simpleDryAir(m.pos,m.width(),m.height(),wanted);
            if(move==null){
                var floor=world.simpleDryFloorCarry(m.pos,m.width(),m.height(),wanted,m.ground);
                if(floor==null||floor.honey()||floor.friction()!=.6F||floor.speed()!=1F)return false;
                move=floor.move();
            }
            var at=move.position();
            if(!terrace&&m.farmTempt&&(!move.onGround()||at.y()!=m.pos.y()))return false;
            var destination=ChunkPos.containing(at.x(),at.z());
            LiveItemEntities.FarmBankTransfer transfer=null;
            if(!from.equals(destination)){
                // Only the continuous known dry bank on its existing
                // unfinished native route. The existing same-region
                // listed FULL/resident owner must already hold both
                // physical columns; no activation or new admission.
                if(!bankSupport||turn.started()||!turn.running()||nav.done()||nav.waiting()
                        ||!move.onGround()||!move.supportKnown()||move.support()==null||at.y()!=m.pos.y())return false;
                transfer=owner.prepareFarmBankTransfer(m.uuid,m.id,from,destination,byId.owner(m.id),m.box(),wanted,fence);
                if(transfer==null)return false;
            }
            var actual=new Vec3(at.x()-m.pos.x(),at.y()-m.pos.y(),at.z()-m.pos.z());
            var fall=calcite.game.BodyKinematics.fall(m.fallDistance,actual.y(),false,false,move.onGround());
            // The ordinary non-damaging native fall is owned here; no
            // unproved late health, dust or damage/drop sequence is guessed.
            if(terrace&&fall.pendingDistance()>3||fall.landedDistance().isPresent()&&fall.landedDistance().getAsDouble()>3)return false;
            float distance=m.moveEmissionDistance+(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.z()*resolved.z())*(double).6F);
            boolean step=move.onGround()&&distance>m.nextEmissionStep;
            var sound=step?neutralAdultStep(m,at):null;
            // A cross-column rehome here owns the quiet already-held
            // body move only. Keep the original event/receiver proof.
            if(transfer!=null&&(step||fall.landedDistance().isPresent()||turn.ambient()!=null))return false;
            if(step||fall.landedDistance().isPresent()){
                if(step&&sound==null||!owner.noSlimeReceivers(at)||!world.acceptNativeNeutralMovementEvents(m.uuid,move,m.pos,
                        (float)m.width(),(float)m.height(),wanted,step,fall.landedDistance().isPresent()))return false;
            }else if(!world.acceptNativeResidentReads(move,m.pos,(float)m.width(),(float)m.height(),wanted,actual))return false;
            if(sheep){
                // The actual food reads and its event receipt came from
                // the upper selector BEFORE travel. Publish its authorized
                // terrain mutation only after the complete candidate held.
                if(upper.meal()!=StockSheepEat.Food.NONE&&!world.nativeSheepTravelMeal(m.uuid,m.pos,(float)m.height()))
                    throw new IOException("lost checked native sheep meal");
                if(upper.started()){m.grazing.start();m.grazes++;}
                if(upper.goalTick()){
                    var cell=navTarget(m.pos);
                    var observed=new SheepGrazing.Terrain(){
                        public boolean edible(BlockPos b){return false;}
                        public boolean grassBlock(BlockPos b){return b.equals(cell.offset(0,-1,0))&&upper.meal()==StockSheepEat.Food.GROUND;}
                    };
                    var meal=m.grazing.tick(cell,m.pos,observed,false,(byte)(m.color|(m.sheared?16:0)),m.growth);
                    if(meal!=null)m.sheared=(meal.wool()&16)!=0;
                }
                if(m.grazing.remaining()!=upper.remaining())throw new IllegalStateException("shared native sheep goal clock lost");
            }
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            if(sound!=null&&!m.presentation.silent())ambientSounds.accept(sound);
            m.noAction++;m.moveEmissionDistance=distance;if(step)m.nextEmissionStep=(float)((int)distance+1L);
            m.yaw=control.yaw();
            var look=turn.look();
            if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
            var gaze=turn.playerTick();
            if(gaze!=null)m.look.at(gaze.at(),gaze.eyes(),10F);
            if(temptTick){var player=players.get(temptCandidate.player());m.look.at(player.position(),player.eyes(),95F);}
            nav.publishRemaining(m.path);m.pathTarget=nav.target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),!m.path.isEmpty());m.look.body(m.pos,at,m.yaw);
            m.velocity=StockGroundMotion.velocity(carriedVelocity!=null?carriedVelocity:new Vec3(wanted.x(),move.onGround()?0:wanted.y(),wanted.z()),m.ground,m.noGravity);
            if(terrace)m.farmStrollJump=control.jump();
            m.fallDistance=fall.pendingDistance();
            // The authoritative self-move alone continues this private
            // history. Generic/foreign relocation still retires it.
            var anchor=m.pos;
            m.pigStroll=null;m.sheepTravel=null;relocate(m,at);m.ground=move.onGround();
            var next=new StockPigStroll.State(turn.voice(),look,turn.running(),turn.target(),nav,fence,turn.playerLook());
            m.farmLookRoster=observer;
            if(temptCandidate!=null)m.tempt.restore(temptCandidate);
            if(sheep)m.sheepTravel=new StockSheepTravel(next,upper.remaining(),upper.running());
            else m.pigStroll=next;
            if(bank!=null&&!nav.done()&&turn.running())
                m.farmBank=new FarmBankSupport(move.onGround()&&move.supportKnown()?move.support():null,anchor,true);
            if(transfer!=null)owner.commitFarmBankTransfer(transfer);
            if(m.nativeBodyRandom)m.aiRandom.restore(next.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    StockSheepTravel nativeSheepTravel(UUID id){var m=mobs.get(id);return m==null?null:m.sheepTravel;}
    StockSheepEat.State nativeSheepEat(UUID id){
        var m=mobs.get(id);if(m==null)return null;
        var travel=m.sheepTravel;
        return travel==null?m.sheepEat:new StockSheepEat.State(travel.stroll().voice(),travel.remaining(),travel.running(),travel.stroll().look());
    }
    private StockDryStroll.Search nativeFarmSearch(Mob m){
        return (attempts,land)->{
            int darkening=magicDarkening.getAsInt();
            return world.nativeDryFarmStrollSelect(attempts,land,m.name,p->magicLight(p,darkening));
        };
    }
    private boolean tickNativeSheepEat(Mob m,ChunkPos from,LiveItemEntities owner)throws IOException{
        if(owner==null||ambientSounds==null||m.look==null||!canonicalSheepEat(m)||mobs.size()!=1
                ||!nearbyPlayers.isEmpty()||!players.isEmpty()||!naturalPlayers.isEmpty()
                ||m.panicTicks!=0||m.target!=null||m.parent!=null||m.mate!=null||m.tempt.player()!=null
                ||!m.path.isEmpty()||m.wanderTarget!=null||inRain(m))return false;
        var food=world.nativeSheepFood(m.pos);
        if(food==null)return false;
        var voice=ResidentIdleAmbient.stock(m.name,"minecraft:classic");
        var turn=StockSheepEat.step(m.sheepEat,m.id,m.age+1,m.noAction+1,food,voice,m.pos,m.presentation.silent());
        if(turn==null)return false;
        var wanted=new Vec3(0,m.velocity.y(),0);
        if(!isolatedDryCarry(m,wanted)||!owner.simpleCarryResidents(m.box(),wanted))return false;
        world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),true,true,true);
        try{
            var carried=world.nativeSheepStill(m.pos,m.width(),m.height(),wanted,food,turn);
            if(carried==null)return false;
            var move=carried.move();
            if(!move.onGround()||!move.position().equals(m.pos)||!from.equals(ChunkPos.containing(move.position().x(),move.position().z()))
                    ||!world.acceptNativeResidentReads(move,m.pos,(float)m.width(),(float)m.height(),wanted,SavedBodyMotion.REST))return false;
            if(turn.meal()!=StockSheepEat.Food.NONE&&
                    (!owner.noSlimeReceivers(m.pos)||!world.nativeSheepMeal(m.uuid,m.pos,(float)m.height(),turn.meal())))return false;
            // All actual terrain/body/event authority is accepted. Carry
            // the existing public goal counter and wool state forward.
            if(turn.ambient()!=null)ambientSounds.accept(turn.ambient());
            m.noAction++;
            if(turn.started()){m.grazing.start();m.grazes++;}
            if(turn.goalTick()){
                var at=navTarget(m.pos);
                // The real food observation precedes the level mutation;
                // the adult's existing goal clock still advances once.
                var observed=new SheepGrazing.Terrain(){
                    public boolean edible(BlockPos b){return b.equals(at)&&food==StockSheepEat.Food.PLANT;}
                    public boolean grassBlock(BlockPos b){return b.equals(at.offset(0,-1,0))&&food==StockSheepEat.Food.GROUND;}
                };
                var meal=m.grazing.tick(at,m.pos,observed,false,(byte)(m.color|(m.sheared?16:0)),m.growth);
                if(meal!=null)m.sheared=(meal.wool()&16)!=0;
            }
            if(m.grazing.remaining()!=turn.next().remaining())throw new IllegalStateException("stock sheep goal clock lost");
            var look=turn.next().look();
            if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
            m.pitch=m.look.tick(m.pos,m.eyeHeight(),false);m.look.body(m.pos,move.position(),m.yaw);
            m.velocity=StockGroundMotion.velocity(move.velocity(),true,false);
            m.sheepEat=turn.next();if(m.nativeBodyRandom)m.aiRandom.restore(m.sheepEat.voice().random());
            finishOrdinaryBodyRain(m,true);return true;
        }finally{world.discardNativeResidentReads();}
    }
    private boolean tickNativeDryStroll(Mob m,LiveItemEntities owner){
        if(owner==null||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||ambientSounds==null||m.ground||m.noAi()||!m.noGravity||m.health!=m.type.health()||m.fireTicks!=0||m.air!=300
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE||m.pendingLidMove||m.wanderTarget!=null
                ||!m.path.isEmpty()||m.target!=null||m.mate!=null||m.nativeBodyRandom||m.yaw!=0||!Float.isFinite(m.pitch)
                ||m.look==null||!knownCarryPeer(m)||!simpleVerticalBody(m,owner,m.column()))return false;
        var snapped=new Vec3(snapSmall(m.velocity.x())+0.0,snapSmall(m.velocity.y())+0.0,snapSmall(m.velocity.z())+0.0);
        if(snapped.x()!=0||snapped.z()!=0||!isolatedDryCarry(m,snapped)||!owner.simpleCarryResidents(m.box(),snapped))return false;
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        if(voice==null)return false;
        var turn=world.nativeDryStroll(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),snapped,m.fallDistance,
                search->StockDryStroll.step(m.dryStroll,m.id,m.age+1,m.noAction+1,voice,m.pos,m.presentation.silent(),search));
        if(turn==null)return false;
        if(turn.goal().ambient()!=null)ambientSounds.accept(turn.goal().ambient());
        m.noAction++;
        var look=turn.goal().next().look();
        if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
        m.pitch=m.look.tick(m.pos,m.eyeHeight(),false);
        m.look.body(m.pos,turn.move().position(),m.yaw);
        relocate(m,turn.move().position());m.velocity=turn.velocity();m.ground=false;m.fallDistance=turn.fall();
        m.dryStroll=turn.goal().next();
        finishOrdinaryBodyRain(m,true);return true;
    }
    private boolean tickNativeFloatGoal(Mob m,LiveItemEntities owner,long gameTime){
        if(m.floatBoundary)return tickNativeFarmFluidBoundary(m,owner,m.floatGoal,m.floatWet,m.shallowWaterDistance,m.nextEmissionStep,gameTime);
        if(owner==null||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||ambientSounds==null||m.ground||m.noAi()||m.health!=m.type.health()||m.fireTicks!=0||m.air!=300
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE||m.pendingLidMove||m.wanderTarget!=null
                ||!m.path.isEmpty()||m.target!=null||m.mate!=null||m.nativeBodyRandom||m.yaw!=0||!Float.isFinite(m.pitch)
                ||m.look==null||!knownCarryPeer(m)||!simpleVerticalBody(m,owner,m.column()))return false;
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        var turn=world.nativeFloatGoalTravel(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),m.velocity,m.noGravity,
                m.shallowWaterDistance,wanted->isolatedDryCarry(m,wanted)&&owner.simpleCarryResidents(m.box(),wanted),
                (depth,search)->StockFloatGoal.step(m.floatGoal,m.id,m.age+1,m.noAction+1,depth,voice,m.pos,m.presentation.silent(),search));
        if(turn==null)return tickNativeFarmFluidBoundary(m,owner,m.floatGoal,m.floatWet,m.shallowWaterDistance,m.nextEmissionStep,gameTime);
        // The actual physical cut is one held column, no peer or outside
        // chunk admission. Publish body stream once, in body tick order.
        if(turn.goal().ambient()!=null)ambientSounds.accept(turn.goal().ambient());
        m.noAction++;var water=turn.water();m.shallowWaterDistance=water.movedDistance();
        // Native goal writes its target using the pre-move eye position.
        // The look control follows the goals, even on a partial pass or
        // its last cooldown tick. Only commit controls after the whole
        // held physical candidate has been accepted.
        var look=turn.goal().next().look();
        if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
        m.pitch=m.look.tick(m.pos,m.eyeHeight(),false);
        m.look.body(m.pos,water.move().position(),m.yaw);
        relocate(m,water.move().position());m.velocity=water.velocity();m.ground=false;m.fallDistance=0;
        // Ordinary relocation retires a private body stream. This exact
        // accepted self-travel alone legitimately carries its successor.
        m.floatGoal=turn.goal().next();m.floatWet=true;
        // The native inside tail still asks ordinary rain. Its actual
        // held source read is distinct from the fluid/body movement proof.
        finishOrdinaryBodyRain(m,true);
        return true;
    }
    /** Same actual body/selector/navigation lifetime enters the
     * already proved ordinary dry grounded owner. Neither reseeding nor
     * recreating the path (including its released-cursor history).
     * The first dry continuation must succeed before this transfer is
     * committed; otherwise the intact fluid owner may still continue. */
    private boolean tryNativeFloatDryHandoff(Mob m,ChunkPos from,LiveItemEntities owner,long time)throws IOException{
        var old=m.floatGoal;var nav=old==null?null:old.navigation();
        if(nav==null||nav.fence()==null||nav.follow().done()||nav.follow().waiting()
                ||old.running()||!nav.strolling()||!m.floatBoundary||m.floatWet||!m.ground||m.floatSupport==null
                ||m.noGravity||m.fallDistance!=0||m.noAction<100||m.movementEmissionLost||m.pigStroll!=null
                ||mobs.size()!=1||owner==null||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||!canonicalFarmStroll(m)||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST))return false;
        var fence=world.nativeFloatDryHandoffFence(m.pos,(float)m.width(),(float)m.height(),nav.fence(),nav.follow().remaining());
        if(fence==null)return false;
        float oldDistance=m.moveEmissionDistance;var oldJump=m.farmStrollJump;var oldSupport=m.floatSupport;var oldAnchor=m.floatSupportAnchor;
        m.floatGoal=null;m.floatWet=false;m.floatBoundary=false;m.floatSupport=null;m.floatSupportAnchor=null;
        m.farmBank=new FarmBankSupport(oldSupport,oldAnchor,false);
        m.moveEmissionDistance=m.shallowWaterDistance;m.farmStrollJump=nav.jump();
        m.pigStroll=new StockPigStroll.State(new StockGroundMotion.Voice(old.random(),old.ambientTime()),old.look(),
                nav.strolling(),nav.target(),nav.follow(),fence);
        if(tickNativeFarmStroll(m,from,owner,time))return true;
        // All regular pig/cow candidate effects occur only after the
        // accepted read/collision receipt; failure leaves these values
        // as the old source, not a partially started dry selector.
        m.pigStroll=null;m.farmBank=null;m.moveEmissionDistance=oldDistance;m.farmStrollJump=oldJump;
        m.floatGoal=old;m.floatBoundary=true;m.floatSupport=oldSupport;m.floatSupportAnchor=oldAnchor;
        return false;
    }
    private boolean nativeFarmFluidBody(Mob m,LiveItemEntities owner,StockFloatGoal.State state){
        return !(state==null||owner==null||mobs.size()!=1||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||ambientSounds==null||m.ground&&(state.navigation()==null||m.floatSupport==null)||m.noAi()||m.health!=m.type.health()||m.fireTicks!=0||m.air<0||m.air>300
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE||m.pendingLidMove||m.wanderTarget!=null
                ||state.navigation()==null&&(!m.path.isEmpty()||m.yaw!=0)||m.target!=null||m.mate!=null||!Float.isFinite(m.yaw)||!Float.isFinite(m.pitch)
                ||m.look==null||m.home!=null||!m.persistent()||m.panicTicks!=0||m.frozenTicks!=0||m.damageCooldown!=0
                ||m.floatGoal!=state||m.nativeBodyRandom||!knownCarryPeer(m)||!simpleVerticalBody(m,owner,m.column())
                ||!(m.name.equals("minecraft:cow")||m.name.equals("minecraft:mooshroom")||m.name.equals("minecraft:pig")));
    }
    private boolean tickNativeFarmFluidBoundary(Mob m,LiveItemEntities owner,StockFloatGoal.State state,boolean wasWet,
            float distance,float nextStep,long gameTime){
        if(!nativeFarmFluidBody(m,owner,state))return false;
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        var turn=world.nativeFarmFluidTravel(m.uuid,m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),m.velocity,
                m.noGravity,m.age==0,wasWet,m.presentation.silent(),m.air,m.fallDistance,distance,nextStep,state,m.id,m.age+1,m.noAction+1,voice,
                m.yaw,groundTemptBase(m),gameTime,m.name,p->magicLight(p,magicDarkening.getAsInt()),
                m.ground,m.floatSupport,m.floatSupportAnchor,at->neutralAdultStep(m,at),wanted->isolatedDryCarry(m,wanted)&&owner.simpleCarryResidents(m.box(),wanted));
        if(turn==null)return false;
        if(turn.splash()!=null)ambientSounds.accept(turn.splash());
        if(turn.goal().ambient()!=null)ambientSounds.accept(turn.goal().ambient());
        m.noAction++;
        var look=turn.goal().next().look();
        if(look!=null)m.look.at(new Vec3(m.pos.x()+look.relX(),m.pos.y(),m.pos.z()+look.relZ()),m.eyeHeight(),10F);
        var nav=turn.goal().next().navigation();
        m.yaw=turn.yaw();
        m.pitch=m.look.tick(m.pos,m.eyeHeight(),nav!=null&&!nav.follow().done());
        m.look.body(m.pos,turn.move().position(),m.yaw);
        if(turn.movementSound()!=null)ambientSounds.accept(turn.movementSound());
        var entry=m.pos;
        relocate(m,turn.move().position());m.velocity=turn.velocity();m.ground=turn.move().onGround();m.fallDistance=turn.fall();
        m.air=turn.air();m.airObserved=true;m.shallowWaterDistance=turn.distance();m.nextEmissionStep=turn.nextStep();
        m.floatGoal=turn.goal().next();m.floatWet=turn.wet();m.floatBoundary=true;
        m.floatSupport=m.ground?turn.move().support():null;
        m.floatSupportAnchor=m.floatSupport==null?null:entry;
        if(nav!=null){
            nav.follow().publishRemaining(m.path);m.pathTarget=nav.follow().target();m.nativeGroundEntityPath=true;m.stockEntityPath=true;
        }
        finishOrdinaryBodyRain(m,true);return true;
    }
    private void tickIdleAmbient(Mob m,LiveItemEntities owner,boolean sunDue){
        if(ambientSounds==null||m.ambientUnproved){m.retireSavedAmbient();return;}
        boolean privateSaved=m.savedAmbientRandom!=null;
        if(!privateSaved&&!m.nativeBodyRandom)return;
        // Ordinary NoAI adults only, still in a proved dry, isolated
        // held body shell, with no previous unsupported active turn.
        // In particular do not omit an unknown hurt reset and restart the clock.
        var f=m.original.children();
        var zero=new Vec3(0,0,0);
        boolean shortBurn=privateSaved&&m.shortBurnExpected>0&&m.shortBurnExpected==m.fireTicks
                &&world.stockSlimeRainSupported();
        boolean plain=m.noAi()&&m.noGravity&&!m.baby()&&m.health==m.type.health()
                &&(m.fireTicks==0||shortBurn)&&m.wards==null&&m.impulse==null&&m.protection==null
                &&m.hurtTime==0&&m.lastLivingAttacker==null&&m.lastPlayer==null
                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&m.fallDistance==0
                &&m.velocity.equals(zero)&&m.panicTicks==0&&!m.jockey
                &&(m.growth==null||m.growth.age()==0&&m.growth.inLove()==0
                    &&m.growth.forcedAgeTimer()==0&&m.growth.lockParticleTicks()==0
                    &&EntityNumbers.intOr(f.get("ForcedAge"),0)==0)
                &&(m.chickenEgg==null||m.eggTime>1||m.eggTime==1&&stockEggVariant(m))
                &&(m.blaze!=null||!m.name.equals("minecraft:zombie")||sunBurning!=null&&!sunDue)
                &&knownCarryPeer(m)&&plainLifecycle(f);
        // The first exact saved timer can establish a zero-draw named
        // GIFT-data receipt independently of the ambient RNG. In particular
        // the existing private saved body still retires its ambient clock
        // on the due turn; do not re-enable sound, travel or constructors.
        if(plain&&m.chickenEgg!=null&&m.eggTime==1&&f.get("EggLayTime") instanceof IntTag due
                &&m.age==due.value()-1&&canonicalSavedAmbient(m,false)&&stockEggVariant(m)
                &&owner!=null&&owner.stockChickenGiftReady(m.pos,m.appearance.variant(),m.chickenEgg)
                &&owner.simpleCarryResidents(m.box(),zero)&&isolatedDryCarry(m,zero)
                &&world.simpleDryAir(m.pos,m.width(),m.height(),zero)!=null)m.stockChickenGiftAt=m.pos;
        if(!plain||privateSaved&&(m.ground||!m.growth.persistent()||m.growth.locked()||m.chickenEgg!=null&&m.eggTime<=1)
                ||owner==null||!owner.simpleCarryResidents(m.box(),zero)||!isolatedDryCarry(m,zero)
                ||(m.ground?world.simpleDryFloor(m.pos,m.width(),m.height(),zero,true):
                    world.simpleDryAir(m.pos,m.width(),m.height(),zero))==null){
            m.ambientUnproved=true;m.retireSavedAmbient();return;
        }
        if(m.ambient==null){
            // Only pinned stock variants already projected by the owner.
            String voice=m.appearance==null?"minecraft:classic":m.appearance.sound();
            if(m.appearance!=null&&f.containsKey("sound_variant")
                    &&(!(f.get("sound_variant") instanceof StringTag)||!voice.equals(Appearance.key(f.get("sound_variant"),"")))){
                m.ambientUnproved=true;m.retireSavedAmbient();return;
            }
            m.ambientKind=ResidentIdleAmbient.stock(m.name,voice);
            if(m.ambientKind==null){m.ambientUnproved=true;m.retireSavedAmbient();return;}
            m.ambient=new ResidentIdleAmbient();
        }
        var sound=m.ambient.tick(m.ambientKind,m.pos,privateSaved?m.savedAmbientRandom:m.aiRandom,m.presentation.silent());
        if(sound!=null)ambientSounds.accept(sound);
        m.shortBurnTurn=shortBurn;
    }
    // The pinned stock gift table can produce exactly one egg of each admitted
    // vanilla variant. Do not extend the seeded witness to a fallback/custom
    // variant; its real table may not have a matching entry.
    private static boolean stockEggVariant(Mob m){
        var tag=m.original.children().get("variant");
        return tag==null||tag instanceof StringTag&&m.appearance.variant().equals(Appearance.key(tag,""));
    }
    private boolean stillBodySource(Mob m,LiveItemEntities owner){
        // Native ordinary active body inside effects also run with NoAI
        // after its disabled travel, even for the chicken/zombie/blaze.
        if(owner==null||m.baby()||m.jockey||m.wards!=null||m.impulse!=null||!m.equipment.isEmpty()
                ||m.fireTicks!=0&&!m.shortBurnTurn||m.protection!=null||m.hurtTime!=0||m.lastLivingAttacker!=null||m.lastPlayer!=null
                ||m.panicTicks!=0||!Double.isFinite(m.fallDistance)||m.fallDistance<0)return false;
        if(m.growth!=null&&(m.growth.age()!=0||m.growth.inLove()!=0))return false;
        if(m.name.equals("minecraft:chicken")&&(m.chickenEgg==null||!stockEggVariant(m)))return false;
        return knownCarryPeer(m)&&plainLifecycle(m.original.children());
    }
    private boolean simpleStillLivingBody(Mob m,LiveItemEntities owner,Vec3 still){
        return stillBodySource(m,owner)&&isolatedDryCarry(m,still)&&owner.simpleCarryResidents(m.box(),still);
    }
    private record StillPeers(Aabb shell,List<Aabb> bodies,List<Aabb> followers){
        StillPeers{bodies=List.copyOf(bodies);followers=List.copyOf(followers);}
        boolean isolated(){
            for(var box:bodies)if(shell.intersects(box))return false;
            for(var box:followers)if(shell.intersects(box))return false;
            return true;
        }
    }
    /** The actual local region's stationary candidate geometry and follower
     * boxes. A deliberately bounded cut declines large candidate rosters to
     * the established coordinator path instead of guessing an empty query. */
    private StillPeers captureStillPeers(Mob m,Aabb shell){
        if(mobs.size()==1&&nearbyPlayers.isEmpty())return new StillPeers(shell,List.of(),List.of());
        if(uncertainCarryPeers!=0)return null;
        ArrayList<Aabb> bodies=null;
        long home=byId.owner(m.id);
        int x0=kinSection(shell.minX()),x1=kinSection(shell.maxX());
        int y0=kinSection(shell.minY()),y1=kinSection(shell.maxY());
        int z0=kinSection(shell.minZ()),z1=kinSection(shell.maxZ());
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++){
            var row=carrySections.get(kinKey(x,y,z));
            if(row==null)continue;
            for(var other:row)if(other!=m){
                if(byId.owner(other.id)!=home)return null;
                if(bodies==null)bodies=new ArrayList<>(2);
                if(bodies.size()==256)return null;
                bodies.add(other.box());
            }
        }
        if(nearbyPlayers.size()>256)return null;
        var nearby=bodies==null?List.<Aabb>of():bodies;
        if(nearbyPlayers.isEmpty())return new StillPeers(shell,nearby,List.of());
        var followers=new ArrayList<Aabb>(nearbyPlayers.size());
        for(var player:nearbyPlayers.values())followers.add(player.box());
        return new StillPeers(shell,nearby,followers);
    }
    private LiveItemEntities.LivingFall stillOwnerContact(PreparedMobTurn turn,Vec3 still){
        turn.require(BodyStage.TRAVEL);
        var m=turn.body;var owner=turn.phase.owner;
        if(!stillBodySource(m,owner))return null;
        var body=m.box();
        var shell=LiveItemEntities.dryCarryShell(body.sweep(still.x(),still.y(),still.z())).inflate(0,1,0);
        if(world instanceof LiveItemPhysics physics&&physics.stillOwnerTerrainAvailable()
                &&owner.localStillRead(byId.owner(m.id),shell)){
            var peers=captureStillPeers(m,shell);
            if(peers!=null){
                // Consume the immutable candidate geometry, then keep the
                // original complete held/opaque-roster check before terrain.
                if(!peers.isolated()||!owner.simpleCarryResidents(body,still))return null;
                var terrain=physics.prepareStillOwnerTerrain(body,m.pos,(float)m.width(),(float)m.height(),m.fallDistance,m.ground);
                return physics.consumeStillOwnerTerrain(terrain);
            }
        }
        // Existing unsupported, custom and across-owner coordinator reads.
        // No new REGION, FULL, peer, or still-contact admission.
        if(!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(body,still))return null;
        return m.ground
                ?world.stillDrySupportedReset(body,m.pos,(float)m.width(),(float)m.height(),m.fallDistance)
                :world.stillDryResidentContact(body,m.pos,(float)m.width(),(float)m.height(),m.fallDistance);
    }
    private static boolean simpleVerticalBody(Mob m,LiveItemEntities owner,ChunkPos from){
        // Detached fixtures have no held resident cut; refuse this witness.
        if(owner==null||m.baby()||m.growth==null||m.growth.age()!=0||m.growth.inLove()!=0||m.wards!=null||m.impulse!=null
                ||!m.equipment.isEmpty()||m.fireTicks!=0||m.protection!=null||m.hurtTime!=0||m.lastLivingAttacker!=null
                ||m.lastPlayer!=null||m.panicTicks!=0)return false;
        if(!(m.name.equals("minecraft:cow")||m.name.equals("minecraft:mooshroom")
                ||m.name.equals("minecraft:pig")||m.name.equals("minecraft:sheep")))return false;
        var f=m.original.children();
        if(f.containsKey("attributes")||f.containsKey("active_effects")||!plainLifecycle(f)
                ||f.containsKey("RootVehicle")||f.containsKey("NoPhysics")||f.containsKey("FallFlying"))return false;
        return owner.simpleVerticalResidents(from);
    }
    private void corpseTravel(Mob m,ChunkPos from,LiveExperienceOrbs.Activate activate,LiveItemEntities owner)throws IOException{
        if(m.voidRandom!=null&&m.noAi()&&m.velocity.equals(SavedBodyMotion.REST))return;
        boolean chicken=m.name.equals("minecraft:chicken"),blaze=m.blaze!=null;
        // These two ordinary retained bodies have a witnessed NO_AI-only
        // phase. Active flyer travel/flapping and rider effects remain out.
        boolean stillWings=m.noAi()&&(blaze||chicken&&m.chickenEgg!=null&&stockEggVariant(m)&&!m.jockey)
                &&knownCarryPeer(m)&&LiveItemEntities.boundedDryCarry(m.velocity);
        if((m.type.flying()||chicken)&&!stillWings||m.wards!=null||!m.equipment.isEmpty())return;
        var fields=m.original.children();
        if(fields.containsKey("attributes")||fields.containsKey("Passengers")||fields.containsKey("RootVehicle"))return;
        var v=m.velocity;
        // Native Blaze.aiStep scales a downward airborne retained delta
        // BEFORE Living.ai_start_as snaps its small components.
        double vy=blaze&&!m.ground&&v.y()<0?v.y()*.6:v.y();
        var clipped=new Vec3(snapSmall(v.x()),snapSmall(vy),snapSmall(v.z()));
        boolean knownReadSpecies=m.name.equals("minecraft:cow")||m.name.equals("minecraft:pig")||m.name.equals("minecraft:sheep")
                ||m.name.equals("minecraft:mooshroom")||m.name.equals("minecraft:zombie")||m.noAi()&&(chicken||blaze);
        boolean ownReads=knownReadSpecies&&owner!=null&&knownCarryPeer(m)&&plainLifecycle(fields)&&m.fireTicks==0;
        // Continuous retained dying stock bodies have no FloatGoal or
        // breathing. The base fluid current still precedes ai_start_as,
        // and the fall accumulator observes water even with NoAI/no move.
        // No later re-entry/splash, floor collision, wing, special fluid,
        // or unproved peer owner can enter this restricted receipt.
        if(ownReads&&!chicken&&!blaze&&!m.baby()&&!m.ground&&(m.age==0||m.nativeCorpseWater)
                &&(m.growth==null||m.growth.age()==0&&m.growth.inLove()==0)
                &&m.impulse==null&&m.stuck==LiveItemEntities.ResidentStuck.NONE&&!m.pendingLidMove
                &&Double.isFinite(m.fallDistance)&&m.fallDistance>=0){
            var wet=world.nativeCorpseWaterTravel(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),v,m.noGravity,m.noAi(),
                    m.corpseWaterDistance,wanted->isolatedDryCarry(m,wanted)&&owner.simpleCarryResidents(m.box(),wanted));
            if(wet!=null){
                m.nativeCorpseWater=true;m.corpseWaterDistance=wet.movedDistance();
                var next=new LiveItemEntities.Move(wet.move().position(),wet.velocity(),false);
                finishCorpseTravel(m,from,activate,next,0);return;
            }
        }
        m.nativeCorpseWater=false;
        if(ownReads)world.beginNativeResidentReads(m.pos,(float)m.width(),(float)m.height(),m.eyeHeight(),false,m.ground,!m.noAi());
        try{
            // Keep the established default grounded neutral-floor death path.
            if(m.ground&&!m.noGravity&&!m.noAi()){
                var old=world.corpseGroundTravel(m.pos,clipped,m.width(),m.height());
                if(old!=null){
                    boolean ready=ownReads&&world.available(ChunkPos.containing(old.position().x(),old.position().z()));
                    boolean stepAsked=false;
                    if(!m.movementEmissionLost){
                        // Living.move_self emits before the speed-factor and
                        // deferred inside walk, even if health is zero. Keep
                        // the ordinary body's existing nonpersisted f32 clock.
                        var sound=neutralAdultStep(m,old.position());
                        boolean plain=ready&&sound!=null&&m.growth!=null&&m.growth.age()==0&&m.growth.inLove()==0
                                &&!m.baby()&&m.fallDistance==0&&m.impulse==null&&!m.pendingLidMove
                                &&m.stuck==LiveItemEntities.ResidentStuck.NONE&&ambientSounds!=null&&world.headlessFrameAudienceFree()
                                &&isolatedDryCarry(m,clipped)&&owner.simpleCarryResidents(m.box(),clipped);
                        if(!plain)m.movementEmissionLost=true;
                        else {
                            float gone=(float)(Math.sqrt(clipped.x()*clipped.x()+clipped.z()*clipped.z())*(double).6F);
                            m.moveEmissionDistance+=gone;
                            if(m.moveEmissionDistance>m.nextEmissionStep){
                                if(owner.noSlimeReceivers(old.position())&&world.acceptNativeCorpseStep(m.uuid,old,m.pos,
                                        (float)m.width(),(float)m.height(),clipped)){
                                    stepAsked=true;m.nextEmissionStep=(float)((int)m.moveEmissionDistance+1L);
                                    if(!m.presentation.silent())ambientSounds.accept(sound);
                                }else m.movementEmissionLost=true;
                            }
                        }
                    }
                    boolean accepted=stepAsked||ready&&world.acceptNativeResidentReads(old,m.pos,(float)m.width(),(float)m.height(),clipped,corpseDisplacement(m,old));
                    finishCorpseTravel(m,from,activate,old,0);
                    finishOrdinaryBodyRain(m,accepted);
                    if(stepAsked)world.finishNativeHitGround();
                    return;
                }
            }
            if(owner==null)return; // no held peer/column proof for the extended lane
            // CAL-3051: immobile suppresses all AI inputs, not travel. The
            // unmodified adult zombie has these same default carry factors;
            // its native burn_undead returns before any RNG if it isn't alive.
            boolean adultAnimal=m.growth!=null&&m.growth.age()==0&&m.growth.inLove()==0
                    &&(m.name.equals("minecraft:cow")||m.name.equals("minecraft:pig")
                            ||m.name.equals("minecraft:sheep")||m.name.equals("minecraft:mooshroom")||chicken&&stillWings);
            boolean adultZombie=m.name.equals("minecraft:zombie");
            if(!(adultAnimal||adultZombie||blaze&&stillWings)||m.baby()||m.fireTicks!=0
                    ||m.impulse!=null||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                    ||!Double.isFinite(m.fallDistance)||m.fallDistance<0
                    ||fields.containsKey("active_effects")||!plainLifecycle(fields)
                    ||fields.containsKey("NoPhysics")||fields.containsKey("FallFlying"))return;
            if(m.noAi()){
                // Mob.tick_thinking_after_fox still calls ai_start_as before
                // the NoAI gate. It snaps the retained delta but tick_rest
                // disables travel, hence no gravity, drag, or ground changes.
                // check_fall_dy remains; positive grounded fallOn is excluded.
                if(m.ground&&m.fallDistance!=0)return;
                var still=new Vec3(0,0,0);
                if(!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(m.box(),still))return;
                var witness=!m.ground?world.simpleDryAir(m.pos,m.width(),m.height(),still):null;
                if(witness==null)witness=world.simpleDryFloor(m.pos,m.width(),m.height(),still,m.ground);
                if(witness==null&&!m.ground&&knownCarryPeer(m))
                    witness=world.simpleDryCorpseInside(m.pos,m.width(),m.height(),still);
                boolean vine=false;
                if(witness==null&&ownReads&&adultAnimal&&!chicken&&!m.ground){
                    witness=world.simpleDryCorpseClimb(m.pos,m.width(),m.height(),still);vine=witness!=null;
                }
                if(witness==null)return;
                boolean accepted=ownReads&&world.acceptNativeResidentReads(null,m.pos,(float)m.width(),(float)m.height(),still,still);
                if(vine&&!accepted)return;
                finishOrdinaryBodyRain(m,accepted);
                // Native Chicken.aiStep scales the falling delta only AFTER
                // the snap and (disabled here) travel. Its alive-only egg clock
                // is not entered. No path moved, so no flap travel/event.
                m.velocity=chicken&&!m.ground&&clipped.y()<0
                        ?new Vec3(clipped.x(),clipped.y()*.6,clipped.z()):clipped;
                if(m.ground)m.fallDistance=0;
                return;
            }
            var ask=new Vec3(clipped.x()+0.0,clipped.y()+0.0,clipped.z()+0.0);
            if(ownReads&&adultAnimal&&!chicken&&!m.ground&&!m.pendingLidMove&&!m.movementEmissionLost
                    &&ask.x()==0&&ask.z()==0){
                // Native climb_clamp forgets the whole prior fall before
                // travel. Dead inside_walk skips reset contacts, so the
                // later check_fall_dy sees only this turn's actual descent.
                var climbAsk=new Vec3(0,Math.max(ask.y(),-(double).15F),0);
                if(isolatedDryCarry(m,climbAsk)&&owner.simpleCarryResidents(m.box(),climbAsk)){
                    var climb=world.simpleDryCorpseClimb(m.pos,m.width(),m.height(),climbAsk);
                    if(climb!=null){
                        var sound=neutralAdultStep(m,climb.position());
                        float distance=m.moveEmissionDistance+(float)(Math.sqrt(climbAsk.y()*climbAsk.y())*(double).6F);
                        boolean step=distance>m.nextEmissionStep;
                        if(sound==null||step&&(ambientSounds==null||!owner.noSlimeReceivers(climb.position()))
                                ||!world.acceptNativeCorpseClimb(m.uuid,climb,m.pos,(float)m.width(),(float)m.height(),climbAsk,step))return;
                        m.moveEmissionDistance=distance;
                        if(step){m.nextEmissionStep=(float)((int)distance+1L);if(!m.presentation.silent())ambientSounds.accept(sound);}
                        double down=climb.position().y()-m.pos.y();
                        var carried=new Vec3(0,(climbAsk.y()-(m.noGravity?0:.08))*(double)(1F-(1F-.98F)*1F),0);
                        finishCorpseTravel(m,from,activate,new LiveItemEntities.Move(climb.position(),carried,false),down<0?-down:0);
                        finishOrdinaryBodyRain(m,true);if(step)world.finishNativeHitGround();return;
                    }
                }
            }
            // Other retained travel modes don't yet own the whole movement
            // emission clock; never infer a later step from a partial sequence.
            m.movementEmissionLost=true;
            if(!isolatedDryCarry(m,ask)||!owner.simpleCarryResidents(m.box(),ask))return;
            boolean entryGround=m.ground;
            var collision=!entryGround?world.simpleDryAir(m.pos,m.width(),m.height(),ask):null;
            if(collision==null)collision=world.simpleDryFloor(m.pos,m.width(),m.height(),ask,entryGround);
            boolean flatFloor=collision!=null&&collision.onGround();
            boolean neutralCollision=false;
            if(collision==null&&!entryGround&&knownCarryPeer(m)){
                collision=world.simpleDryCorpseInside(m.pos,m.width(),m.height(),ask);
                if(collision==null){
                    collision=world.simpleDryCollision(m.pos,m.width(),m.height(),ask);
                    neutralCollision=collision!=null;
                }
            }
            if(collision==null)return;
            double dy=collision.position().y()-m.pos.y();
            double fall=m.fallDistance;
            if(dy<0)fall-=dy;
            boolean landed=collision.onGround()&&fall>0;
            // check_fall_dy uses actual clipped displacement, not requested
            // velocity. On this neutral full floor the unmodified stock adult
            // has no fall dust, damage or sound up to its safe distance.
            if(landed&&(!ownReads||entryGround||!flatFloor||fall>3||m.pendingLidMove
                    ||!from.equals(ChunkPos.containing(collision.position().x(),collision.position().z()))))return;
            float friction=entryGround?1F-(1F-.6F)*1F:1F;
            float across=friction*(1F-(1F-.91F)*1F),up=1F-(1F-.98F)*1F;
            double gravity=m.noGravity?0:.08;
            var delta=neutralCollision?collision.velocity():ask;
            var carried=new Vec3(delta.x()*(double)across,
                    ((collision.onGround()?0:delta.y())-gravity)*(double)up,delta.z()*(double)across);
            // Dead Mob.inside_walk passes an empty contact list, but still runs
            // check_fall_dy. Pure dry air, neutral support or these empty-shape
            // sticky cells cannot reset its fall. Accumulate actual displacement.
            if(collision.onGround())fall=0;
            boolean accepted=ownReads&&world.available(ChunkPos.containing(collision.position().x(),collision.position().z()))
                    &&(landed?world.acceptNativeCorpseLanding(m.uuid,collision,m.pos,(float)m.width(),(float)m.height(),ask):
                       world.acceptNativeResidentReads(collision,m.pos,(float)m.width(),(float)m.height(),ask,corpseDisplacement(m,collision)));
            if(landed&&!accepted)return;
            finishCorpseTravel(m,from,activate,new LiveItemEntities.Move(collision.position(),carried,collision.onGround()),fall);
            finishOrdinaryBodyRain(m,accepted);
            if(landed)world.finishNativeHitGround();
        }finally{if(ownReads)world.discardNativeResidentReads();}
    }
    private static Vec3 corpseDisplacement(Mob m,LiveItemEntities.Move move){
        var end=move.position();return new Vec3(end.x()-m.pos.x(),end.y()-m.pos.y(),end.z()-m.pos.z());
    }
    private static ResidentIdleAmbient.Sound neutralAdultStep(Mob m,Vec3 at){
        // Native Mob sound sets: pig big/mini share the same adult step,
        // cow moody has its own; mooshroom uses native cow fallback.
        String sound=switch(m.name){
            case "minecraft:cow" -> "minecraft:moody".equals(m.appearance.sound())?"entity.cow_moody.step":"entity.cow.step";
            case "minecraft:mooshroom" -> "entity.cow.step";
            case "minecraft:pig" -> "entity.pig.step";
            case "minecraft:sheep" -> "entity.sheep.step";
            case "minecraft:chicken" -> "entity.chicken.step";
            default -> null;
        };
        if(sound==null)return null;
        if(m.appearance!=null&&m.original.children().containsKey("sound_variant")&&
                !m.appearance.sound().equals(Appearance.key(m.original.children().get("sound_variant"),"")))return null;
        return new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:"+sound,
                calcite.wire.PlaySoundPackets.Source.NEUTRAL,.15F,0),at,1F);
    }
    private LiveItemEntities.PowderSnowContact nativeFreezeContact(Mob m,LiveItemEntities owner){
        if(m.freezeRandom==null)return null;
        var still=new Vec3(0,0,0);
        if(owner==null||ambientSounds==null||m.freezeKind==null||!ordinaryDamageBody(m)||m.ground||m.health<=1
                ||m.health!=m.freezeExpectedHealth||m.air!=300||m.fireTicks!=0||m.impulse!=null||m.wards!=null||m.protection!=null
                ||m.growth.inLove()!=0||!m.equipment.isEmpty()||m.lastLivingAttacker!=null||m.lastPlayer!=null
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE&&m.stuck!=LiveItemEntities.ResidentStuck.POWDER_SNOW
                ||snapSmall(m.velocity.x())!=0||snapSmall(m.velocity.z())!=0
                ||!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(m.box(),still)){
            m.retireFreeze();return null;
        }
        var contact=world.nativeStillPowderSnow(m.box(),m.pos,(float)m.width(),(float)m.height(),m.fallDistance,false);
        if(contact==null||!world.acceptNativeLocalFreeze(m.pos)){m.retireFreeze();return null;}
        return contact;
    }
    private void finishNativeFreeze(Mob m,LiveItemEntities owner,LiveItemEntities.PowderSnowContact contact)throws IOException{
        // Native Collector applies FREEZE once per still movement group even
        // where several cells touch; in_snow's sticky effect is feet-only.
        if(contact==LiveItemEntities.PowderSnowContact.FEET){
            m.stuck=LiveItemEntities.ResidentStuck.POWDER_SNOW;m.fallDistance=0;
        }
        m.frozenTicks=contact==LiveItemEntities.PowderSnowContact.AIR?Math.max(0,m.frozenTicks-2):Math.min(140,m.frozenTicks+1);
        m.frozenObserved=true;
        // NoAI skips travel, so the native transient movement-speed
        // penalty does no work in this lane. General active snow AI and
        // its attribute owner deliberately remain unadmitted.
        finishOrdinaryBodyRain(m,true);
        // Living.ai_end after inside effects, on body tickCount (not
        // global time). A cold load restarts that transient counter.
        if(m.frozenTicks==140&&(m.age+1)%40==0){
            float before=m.health;long sequence=m.hurtSequence;
            m.freezeStriking=true;
            try{owner.mobFrozen(targetRow(m));}finally{m.freezeStriking=false;}
            if(m.health==before-1F){
                world.askNativeResidentDamage(m.uuid,m.pos);m.freezeExpectedHealth=m.health;
                if(m.hurtSequence!=sequence){
                    var sound=m.freezeAmbient.hurt(m.freezeKind,m.pos,m.freezeRandom,m.presentation.silent());
                    if(sound!=null)ambientSounds.accept(sound);
                }
            }
        }
    }
    private boolean nativeOreContact(Mob m,LiveItemEntities owner){
        if(m.oreStepRandom==null)return false;
        if(owner==null||ambientSounds==null||m.oreStepKind==null||!ordinaryDamageBody(m)||!m.ground||m.air!=300
                ||m.fireTicks!=0||m.impulse!=null||m.wards!=null||m.protection!=null||m.fallDistance!=0
                ||m.growth.inLove()!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE||!m.equipment.isEmpty()
                ||m.lastLivingAttacker!=null||m.lastPlayer!=null||!isolatedDryCarry(m,SavedBodyMotion.REST)
                ||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST)
                ||!world.nativeStillOre(m.box(),m.pos,(float)m.width(),(float)m.height(),false)){
            m.retireOreStep();return false;
        }
        return true;
    }
    private boolean nativeMagmaContact(Mob m,LiveItemEntities owner){
        if(m.hotFloorRandom==null)return false;
        var still=SavedBodyMotion.REST;
        if(owner==null||!owner.ordinaryHotFloorReady()||ambientSounds==null||m.hotFloorKind==null||!ordinaryDamageBody(m)||!m.ground
                ||m.health<=1||m.health!=m.hotFloorExpectedHealth||m.air!=300||m.fireTicks!=0||m.impulse!=null||m.wards!=null||m.protection!=null
                ||m.fallDistance!=0||m.growth.inLove()!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE||!m.equipment.isEmpty()
                ||m.lastLivingAttacker!=null||m.lastPlayer!=null||!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(m.box(),still)
                ||!owner.noSlimeReceivers(m.pos)||!world.nativeStillMagma(m.box(),m.pos,(float)m.width(),(float)m.height(),false)
                ||!world.acceptStillMagmaLocal(m.pos)){
            m.retireHotFloor();return false;
        }
        return true;
    }
    private void finishNativeMagma(Mob m,LiveItemEntities owner)throws IOException{
        // Native step_on precedes still inside and the fall tail. The
        // admitted bare ordinary body takes hot_floor (no knockback),
        // with the same precise cooldown and the own voice stream.
        float before=m.health;long sequence=m.hurtSequence;
        m.hotFloorStriking=true;
        try{owner.mobHotFloor(targetRow(m));}finally{m.hotFloorStriking=false;}
        if(m.health==before-1F){
            world.askNativeResidentDamage(m.uuid,m.pos);m.hotFloorExpectedHealth=m.health;
            if(m.hurtSequence!=sequence){
                var sound=m.hotFloorAmbient.hurt(m.hotFloorKind,m.pos,m.hotFloorRandom,m.presentation.silent());
                if(sound!=null)ambientSounds.accept(sound);
            }
        }
        if(!world.acceptStillMagmaLocal(m.pos))throw new IllegalStateException("lost native hot_floor owner");
        finishOrdinaryBodyRain(m,true);
    }
    private int nativeCactusContacts(Mob m,LiveItemEntities owner){
        if(m.cactusRandom==null)return 0;
        var still=new Vec3(0,0,0);
        if(owner==null||ambientSounds==null||m.cactusKind==null||!ordinaryDamageBody(m)||m.ground||m.health<=1
                ||m.health!=m.cactusExpectedHealth||m.air!=300||m.fireTicks!=0||m.impulse!=null||m.wards!=null||m.protection!=null
                ||m.growth.inLove()!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE||!m.equipment.isEmpty()||m.lastLivingAttacker!=null||m.lastPlayer!=null
                ||!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(m.box(),still)||!owner.noSlimeReceivers(m.pos)){
            m.retireCactus();return 0;
        }
        int contacts=world.nativeStillCactus(m.box(),m.pos,(float)m.width(),(float)m.height(),false);
        if(contacts<=0||!world.acceptStillCactusLocal(m.pos)){m.retireCactus();return 0;}
        return contacts;
    }
    private void finishNativeCactus(Mob m,LiveItemEntities owner,int contacts)throws IOException{
        for(int i=0;i<contacts;i++){
            // Equal successive one-point contacts obey the existing 20
            // tick damage cooldown; no lethal/drop or knockback extension.
            if(m.health<=1)break;
            float before=m.health;long sequence=m.hurtSequence;
            m.cactusStriking=true;
            try{owner.mobCactusHurt(targetRow(m));}finally{m.cactusStriking=false;}
            if(m.health==before-1F){
                world.askNativeResidentDamage(m.uuid,m.pos);m.cactusExpectedHealth=m.health;
                if(m.hurtSequence!=sequence){
                    var sound=m.cactusAmbient.hurt(m.cactusKind,m.pos,m.cactusRandom,m.presentation.silent());
                    if(sound!=null)ambientSounds.accept(sound);
                }
            }
        }
        if(!world.acceptStillCactusLocal(m.pos))throw new IllegalStateException("lost native cactus contact owner");
        finishOrdinaryBodyRain(m,true);
    }
    /** NoAI ordinary saved adult's actual base fluid, oxygen and ambient
     * owner. Oxygen bonus is zero and no effects/riders/equipment are
     * admitted; actual nonlethal environmental damage reuses combat. */
    private void tickNativeBreathingBase(Mob m,LiveItemEntities owner)throws IOException{
        m.breathingTurn=false;
        // The previously admitted stationary dry body owns precisely the
        // same native random + ambient timer. Transfer them only at an
        // actual admitted water base turn, before this turn's ambient draw.
        boolean entering=m.breathingRandom==null;
        if(entering&&(!m.dryBreathingSource||m.ambientUnproved||m.savedAmbientRandom==null
                ||m.age>0&&(m.ambient==null||m.ambientKind==null)||m.air!=300
                ||m.hurtTime!=0||m.lastLivingAttacker!=null||m.lastPlayer!=null
                ||m.panicTicks!=0||m.ground||m.fallDistance!=0||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!m.velocity.equals(SavedBodyMotion.REST)))return;
        var still=new Vec3(0,0,0);
        if(!m.noAi()||m.health<=0||m.fireTicks!=0||m.wards!=null||m.protection!=null||m.impulse!=null
                ||!m.equipment.isEmpty()||m.pendingLidMove||!knownCarryPeer(m)||ambientSounds==null
                ||!isolatedDryCarry(m,still)||!owner.simpleCarryResidents(m.box(),still)){m.retireBreathing();return;}
        boolean mayDrown=m.air>-19||m.health>2||m.invulnerable;
        var fluid=entering
                ?world.nativeNoAiWaterEntry(m.uuid,m.pos,m.velocity,(float)m.width(),(float)m.height(),m.eyeHeight(),
                    m.age==0,m.presentation.silent(),m.savedAmbientRandom,mayDrown,m.fallDistance)
                :world.nativeNoAiBreathingFluid(m.uuid,m.pos,m.velocity,(float)m.width(),(float)m.height(),m.eyeHeight(),
                    m.breathingWet,m.age==0,m.presentation.silent(),m.breathingRandom,mayDrown,m.ground,m.fallDistance);
        if(fluid==null){if(!entering)m.retireBreathing();return;}
        if(entering){
            m.breathingRandom=m.savedAmbientRandom;
            m.breathingAmbient=m.ambient!=null?m.ambient:new ResidentIdleAmbient();
            m.breathingKind=m.ambientKind!=null?m.ambientKind:
                    ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
            m.savedAmbientRandom=null;m.ambient=null;m.ambientKind=null;m.dryBreathingSource=false;m.ambientUnproved=true;
        }
        m.breathingTurn=true;m.breathingWet=fluid.wet();m.breathingBubble=fluid.submergedBubble();m.velocity=fluid.velocity();m.airObserved=true;
        if(fluid.waterEyes()){
            if(--m.air<=-20){
                m.air=0;m.drownSequence++;
                long before=m.hurtSequence;float healthBefore=m.health;
                m.breathingStriking=true;
                try{owner.mobAirDrowned(targetRow(m));}finally{m.breathingStriking=false;}
                // Living.actuallyHurt posts only after nonzero damage,
                // immediately asking the dispatcher chunks before later body
                // reads. A bubble67 or invulnerable hit is not itself damage.
                if(m.health>0&&m.health==healthBefore-2F)world.askNativeResidentDamage(m.uuid,m.pos);
                if(m.hurtSequence!=before){
                    m.drownDamageSequence++;
                    var sound=m.breathingAmbient.hurt(m.breathingKind,m.pos,m.breathingRandom,m.presentation.silent());
                    if(sound!=null)ambientSounds.accept(sound);
                }
            }
        }else if(m.air<300)m.air=Math.min(300,m.air+4);
    }
    private void finishLivingHoney(Mob m,LiveItemEntities.NativeLivingHoney honey){
        if(!honey.slid())return;
        int draws=world.drawLivingHoney();
        if((draws&1)!=0&&!m.presentation.silent())
            ambientSounds.accept(new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:block.honey_block.slide",
                    calcite.wire.PlaySoundPackets.Source.NEUTRAL,1F,0),m.pos,1F));
        // Event 53's draw is still consumed. This proof is headless:
        // no tracked player can see the entity event.
    }
    private void finishLivingLanding(Mob m,LiveItemEntities owner,calcite.game.BodyKinematics.Fall fall,Vec3 delta)throws IOException{
        finishLivingLanding(m,owner,fall,delta,false);
    }
    private void finishLivingLanding(Mob m,LiveItemEntities owner,calcite.game.BodyKinematics.Fall fall,Vec3 delta,boolean groundAlreadyAsked)throws IOException{
            if(fall.landedDistance().isPresent()){
                double distance=fall.landedDistance().getAsDouble();
                // Native fallOn records its damage using the original landing
                // pose, then tramples resolves the level draw and any soil lift
                // before the damage effect is delivered. Fall immunity alone is
                // not a reason to skip the farmland draw.
                int damage=0;
                if(m.landing!=null){
                    boolean immune=StockLanding.immuneResident(m.name);
                    boolean capped=m.impulse!=null&&m.impulse.at!=null;
                    if(!immune||capped){
                        damage=!capped?world.landingDamage(m.box(),m.pos,delta,distance,m.landing.safe(),m.landing.multiplier()):
                                world.landingDamage(m.box(),m.pos,delta,distance,m.landing.safe(),immune?0:m.landing.multiplier(),fell->m.impulse.limit(m.pos.y(),fell));
                    }
                }
                if(!groundAlreadyAsked&&knownCarryPeer(m)&&simpleVerticalBody(m,owner,m.column()))
                    world.askNativeHitGround(m.uuid,m.box(),m.pos,delta,(float)m.height(),false);
                world.mobFarmlandLanded(m.box(),m.pos,delta,distance,(float)m.width(),(float)m.height());
                if(damage>0){
                    if(m.impulse!=null)m.impulse.clear();
                    if(!m.protectsFromOrdinaryDamage())owner.mobLanded(targetRow(m),damage);
                }
            }
    }
    private void finishCorpseTravel(Mob m,ChunkPos from,LiveExperienceOrbs.Activate activate,LiveItemEntities.Move moved,double fall)throws IOException{
        var to=ChunkPos.containing(moved.position().x(),moved.position().z());
        if(!world.available(to))return;
        if(!from.equals(to))activate.at(to);
        relocate(m,moved.position());m.ground=moved.onGround();m.velocity=moved.velocity();
        m.fallDistance=fall;dirty.add(to);
    }
    // Mob.inside_walk_resolved always tests Body.in_rain after
    // check_fall_dy/fall_hurt, even for a dead body with no inside contacts.
    // Ordinary in_rain is not the no-fire fast ask_rain of loose items/slimes.
    private void finishOrdinaryBodyRain(Mob m,boolean accepted){
        if(m.shortBurnTurn){
            if(!accepted||m.savedAmbientRandom==null||m.fireTicks!=m.shortBurnExpected||!knownCarryPeer(m)
                    ||m.pendingLidMove){m.retireSavedAmbient();return;}
            var raining=world.ordinaryNativeBodyRain(m.pos,(float)m.height());
            if(raining.isEmpty()){m.retireSavedAmbient();return;}
            if(raining.orElseThrow()){
                // Body.fire_before observed the already decremented fire at
                // entry. Its normal base tick set the shared fire flag
                // before inside_walk; keep that flag until the next tick.
                m.fireTicks=0;m.shortBurnExpected=0;m.shortBurnTurn=false;m.lateRainFireShown=true;
                if(m.extinguishCooldown<=0){
                    m.extinguishCooldown=20;
                    if(!m.presentation.silent()){
                        float a=m.savedAmbientRandom.nextFloat(),b=m.savedAmbientRandom.nextFloat();
                        ambientSounds.accept(new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                                "minecraft:entity.generic.extinguish_fire",calcite.wire.PlaySoundPackets.Source.NEUTRAL,.7F,0),
                                m.pos,1.6F+(a-b)*.4F));
                    }
                }
            }
            return;
        }
        if(accepted&&m.fireTicks==0&&knownCarryPeer(m)&&!m.pendingLidMove)
            world.acceptNativeSlimeRain(m.pos,(float)m.height(),false);
    }
    private static BlockPos eyesAt(Mob m){
        var p=m.pos;
        return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()+m.eyeHeight()),(int)Math.floor(p.z()));
    }
    private boolean inRain(Mob mob){
        var p=mob.pos;int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
        return rain.test(new BlockPos(x,(int)Math.floor(p.y()),z))
                ||rain.test(new BlockPos(x,(int)Math.floor(p.y()+mob.height()),z));
    }
    private static boolean sunRoll(Mob mob,float light){
        return light>.5F&&mob.aiRandom.nextFloat()*30F<(light-.4F)*2F;
    }
    // Mob.burnUndead, after travel: draw before shelter checks; the level's
    // environment attribute owns the gate, not a hard-coded day/night cutoff.
    private void burnUndead(Mob mob,int darkening,boolean wet,Aabb entry,double fallAtEntry)throws IOException{
        if(mob.health<=0)return;
        var eyes=eyesAt(mob);
        if(!sunRoll(mob,magicLight(eyes,darkening)))return;
        if(wet||inRain(mob)||world.residentPowderEndpoint(entry,fallAtEntry)
                ||world.residentPowderEndpoint(mob.box(),mob.fallDistance))return;
        if(world.light(eyes,true)<15||sunProtected(mob))return;
        mob.fireTicks=Math.max(mob.fireTicks,mob.defense.burning(160));
    }
    // Blaze.isSensitiveToWater, after travel even when NoAI. Rain tests the block
    // of the feet and then the top of the body, not the eyes.
    private void blazeWaterHurt(Mob mob,boolean wet,LiveItemEntities owner)throws IOException{
        if(mob.health>0&&(wet||inRain(mob)))owner.mobDrowned(targetRow(mob));
    }
    private static double snapSmall(double v){return Math.abs(v)<.003?0:v;}
    private static boolean savedHeadCover(CompoundTag saved){
        var equipment=saved.children().get("equipment");
        if(equipment instanceof CompoundTag worn&&worn.children().get("head") instanceof CompoundTag head
                &&head.children().get("id") instanceof StringTag)return EntityNumbers.intOr(head.children().get("count"),1)>0;
        var armor=saved.children().get("ArmorItems");
        return armor instanceof ListTag slots&&slots.elements().size()>3
                &&slots.elements().get(3) instanceof CompoundTag head&&head.children().get("id") instanceof StringTag;
    }

    // The pinned enchantable/armor -> head_armor tag. A custom modifier or
    // a non-ordinary item in HEAD keeps the existing conservative protection.
    private static boolean stockSunHelmet(Stack item){
        if(item==null||item.count()!=1)return false;
        boolean ordinary=switch(StockItemData.name(item.item())){
            case "minecraft:leather_helmet","minecraft:copper_helmet","minecraft:chainmail_helmet",
                 "minecraft:golden_helmet","minecraft:iron_helmet","minecraft:diamond_helmet",
                 "minecraft:netherite_helmet","minecraft:turtle_helmet" -> true;
            default -> false;
        };
        return ordinary&&item.patch().stream().noneMatch(c->c.component()==Component.ATTRIBUTE_MODIFIERS);
    }
    private static void writeHead(Map<String,Tag> f,CompoundTag head){
        var worn=f.get("equipment") instanceof CompoundTag gear?new LinkedHashMap<>(gear.children()):new LinkedHashMap<String,Tag>();
        if(head==null)worn.remove("head");else worn.put("head",head);
        if(worn.isEmpty())f.remove("equipment");else f.put("equipment",new CompoundTag(worn));
    }
    // Mob.burnUndead -> Shown.Wore -> wear_mob. A breaking helmet protects this
    // turn; the next sunburn roll can ignite. Unbreaking removes one point
    // with the exact stock armor remove_binomial chance and the owning level RNG.
    private boolean sunProtected(Mob mob)throws IOException{
        if(!mob.headCovered)return false;
        Stack head=mob.sunHead;
        if(head==null)return true;
        var codec=ScalarItemStacks.builtin();
        if(!(codec.effective(head,Component.MAX_DAMAGE) instanceof NumberValue max)
                ||!(codec.effective(head,Component.DAMAGE) instanceof NumberValue wear)
                ||codec.effective(head,Component.UNBREAKABLE)!=null)return true;
        if(mob.aiRandom.nextInt(2)==0)return true;
        int unbreaking=StockEnchantments.level(head,"minecraft:unbreaking");
        if(unbreaking>0&&nextSunWearFloat()<(2F+2F*(unbreaking-1))/(10F+5F*(unbreaking-1)))return true;

        boolean broken=wear.value()>=max.value()-1;
        Stack next=null;CompoundTag saved=null;
        if(!broken){
            var patch=new LinkedHashMap<Component,Change>();
            for(var c:head.patch())patch.put(c.component(),c);
            patch.put(Component.DAMAGE,new Change(Component.DAMAGE,new NumberValue(wear.value()+1)));
            next=new Stack(head.item(),head.count(),List.copyOf(patch.values()));
            saved=StockItemData.toSavedPlay(next);
        }
        var equipment=new ArrayList<PlayEquipmentPackets.Slot>(mob.equipment.size());
        for(var slot:mob.equipment){
            if(slot.kind()!=Equipment.HEAD)equipment.add(slot);
            else if(next!=null)equipment.add(new PlayEquipmentPackets.Slot(Equipment.HEAD,next));
        }
        mob.beforeSunWear=mob.equipment;
        mob.sunHead=next;mob.sunHeadSaved=saved;mob.sunHeadChanged=true;
        mob.equipment=List.copyOf(equipment);mob.sunWearSequence++;
        if(broken){
            mob.headCovered=false;mob.sunBreakSequence++;
            // The ordinary stock head has only armor/toughness/knockback modifiers
            // (and stock enchantments). Remove them from the live defense immediately.
            var f=new LinkedHashMap<String,Tag>(mob.original.children());writeHead(f,null);
            var withoutHead=new CompoundTag(f);
            mob.equippedDefense=ResidentCombatAttributes.read(withoutHead,mob.name,mob.type.health()).equipped();
            mob.defense=mob.equippedDefense;mob.protection=ResidentProtection.read(withoutHead);
        }
        dirty.add(mob.column());
        return true;
    }

    /** Exact saved passive rabbit: native NoAI skips rabbit_step, while
     * the ordinary ambient and ageable clocks still run. The static
     * dry body and native growth center must both be held and isolated. */
    private boolean tickStaticRabbit(Mob m,LiveItemEntities owner,ChunkPos from)throws IOException{
        if(mobs.size()!=1||!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()
                ||m.health!=3F||!m.noAi()||!m.noGravity||!m.invulnerable||m.ground
                ||m.death!=0||m.hurtTime!=0||m.fireTicks!=0||m.air!=300||m.frozenTicks!=0||m.wards!=null||m.impulse!=null
                ||rain.test(eyesAt(m))||rain.test(new BlockPos((int)Math.floor(m.pos.x()),(int)Math.floor(m.pos.y()),(int)Math.floor(m.pos.z())))
                ||!m.velocity.equals(SavedBodyMotion.REST)||m.pendingLidMove||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!StockSavedRabbit.held(world,m.pos,m.baby())||!owner.isolatedSavedRabbit(m.box()))return false;
        Vec3 adult=null;
        if(m.growth.age()==-1){
            adult=world.residentGrowth(m.pos,.24F,.4F,.49F,.6F);
            if(adult==null||!adult.equals(StockSavedRabbit.adultFeet(m.pos))||
                    !from.equals(ChunkPos.containing(adult.x(),adult.z())))return false;
        }
        m.rabbit.ambient(m.aiRandom);
        var grown=m.growth.tick(true,m.pos,(float)m.width(),(float)m.height(),m.growthRandom);
        if(grown.becameAdult()){
            if(adult==null)throw new IOException("static rabbit growth source changed");
            relocate(m,adult);
        }
        m.age++;dirty.add(from);return true;
    }
    private void tickAnimalGrowth(Mob mob,LiveExperienceOrbs.Activate activate)throws IOException{
        if(mob.growth==null)return;
        float oldW=(float)mob.width(),oldH=(float)mob.height();
        // Fall or another late effect may have killed it after the early
        // death check. Age progression is alive-only; the growth helper still
        // runs its forced particle clocks in native order.
        var tick=mob.growth.tick(mob.health>0,mob.pos,oldW,oldH,mob.growthRandom);
        // Natural age-boundary growth occurs after baseTick (the first-tick flag is already clear).
        if(tick.becameAdult())settleGrowth(mob,oldW,oldH,activate);
        mob.growthParticles=tick.particles();
        if(!mob.growthParticles.isEmpty())mob.growthSequence++;
    }
    private void tickAnimal(Mob mob,LiveItemEntities owner,LiveExperienceOrbs.Activate activate)throws IOException{
        tickAnimalGrowth(mob,activate);
        if(mob.mate!=null&&!mob.canBreed())clearMate(mob);
        if(mob.chickenEgg==null)return;
        var v=mob.velocity;
        if(!mob.ground&&v.y()<0)mob.velocity=new Vec3(v.x(),v.y()*.6,v.z());
        if(mob.health<=0||mob.baby()||mob.jockey)return;
        if(mob.eggTime>0&&--mob.eggTime>0)return;
        // Only the continuously admitted explicit-seed idle body has a
        // witnessed common sound sequence. Native shown_laid runs after
        // baseTick, with its body pitch drawn after the egg is made.
        boolean sequenced=mob.ambient!=null&&!mob.ambientUnproved;
        var gift=mob.stockChickenGiftAt!=null&&mob.stockChickenGiftAt.equals(mob.pos)&&mob.fireTicks==0
                &&mob.fallDistance==0&&canonicalSavedAmbient(mob,false)?mob.appearance.variant():null;
        boolean dropped=owner.layEgg(mob.pos,mob.chickenEgg,gift);
        if(!dropped){
            // A failed owner admission is not evidence of an empty native
            // gift roll. Retain the old path, and never restart a partial
            // ambient clock after an unproved lay.
            mob.ambientUnproved=true;
            return;
        }
        float pitch=(mob.growthRandom.nextFloat()-mob.growthRandom.nextFloat())*.2f+1;
        if(!mob.presentation.silent()){
            if(sequenced)ambientSounds.accept(ResidentIdleAmbient.chickenEgg(mob.pos,pitch));
            else mob.eggSound=owner.eggSound(mob.pos,pitch);
            mob.eggSequence++;
        }
        mob.eggTime=6000+mob.growthRandom.nextInt(6000);
    }
    private void settleGrowth(Mob mob,float oldW,float oldH,LiveExperienceOrbs.Activate activate)throws IOException{
        var from=mob.column();
        var room=world.residentGrowth(mob.pos,oldW,oldH,(float)mob.width(),(float)mob.height());
        if(room==null)return;
        var to=ChunkPos.containing(room.x(),room.z());
        if(!world.available(to))return;
        if(!from.equals(to))activate.at(to);
        relocate(mob,room);dirty.add(from);dirty.add(to);
    }
    private boolean grazing(Mob mob,boolean breeding,LiveExperienceOrbs.Activate activate)throws IOException{
        var goal=mob.grazing;if(goal==null)return false;
        if(breeding){goal.stop();return false;}
        if(!runsOrdinaryGoals(mob))return goal.continuing();
        var feet=mob.pos;var at=new BlockPos((int)Math.floor(feet.x()),(int)Math.floor(feet.y()),(int)Math.floor(feet.z()));
        if(!goal.continuing()){
            if(!goal.canStart(at,world,mob.baby(),mob.sheepRandom::nextInt))return false;
            goal.start();mob.grazes++;mob.path.clear();mob.dx=mob.dz=0;mob.wander=0;
        }
        byte wool=(byte)(mob.color|(mob.sheared?16:0));
        float oldW=(float)mob.width(),oldH=(float)mob.height();
        var meal=goal.tick(at,feet,world,world.mobGriefing(),wool,mob.growth);
        if(meal!=null){
            mob.sheared=(meal.wool()&16)!=0;
            dirty.add(mob.column());
            world.graze(meal.change(),meal.food());
            // Sheep.ate advances 60 seconds; goal-driven refresh settles before travel.
            // Unlike the later natural ageing it has already changed the current body size.
            if(meal.reachedAdultAge()&&!mob.baby())settleGrowth(mob,oldW,oldH,activate);
        }
        return true;
    }
    private static boolean runsOrdinaryGoals(Mob mob){
        int ticks=mob.age+1;
        return ticks<=1||((ticks+mob.id)&1)==0;
    }
    private static BlockPos navTarget(Vec3 target){
        return new BlockPos((int)Math.floor(target.x()),(int)Math.floor(target.y()),(int)Math.floor(target.z()));
    }
    private boolean navigate(Mob mob,Vec3 target,double speed){
        if(mob.repath--<=0){
            mob.path=navigation.path(mob.pos,target,mob.width(),mob.height());mob.repath=10;
            mob.pathTarget=mob.baby()?navTarget(target):null;mob.stockEntityPath=false;mob.nativeGroundEntityPath=false;
        }
        return steerPath(mob,target,speed);
    }
    // The ordinary Tempt/Breed goals request moveTo(entity) on every full
    // goal tick, not every eleventh call. The native request is normalized
    // before its ground/update/reuse checks. This does not replace the
    // existing walking evaluator, trim, stuck handling or MoveControl.
    private boolean navigateToAnimalTarget(Mob mob,Vec3 target,double speed){
        if(!world.stockGroundNavigation()||world.residentInWater(mob.box())||world.residentInLava(mob.box())
                ||world.fluid(mob.pos)!=LiveItemEntities.Fluid.NONE)return navigate(mob,target,speed);
        var goal=world.groundNavigationTarget(navTarget(target));
        if(goal!=null&&mob.pos.y()>=world.minY()&&mob.ground){
            if(mob.path.isEmpty()||!mob.stockEntityPath||!goal.equals(mob.pathTarget)){
                var exact=mob.growth!=null&&mob.followRange==16&&knownCarryPeer(mob)
                        ?navigation.nativeGroundAnimal(mob.pos,goal,(float)mob.width(),(float)mob.height()):null;
                mob.nativeGroundEntityPath=exact!=null;
                mob.path=exact!=null?exact:navigation.path(mob.pos,new Vec3(goal.x()+.5,goal.y(),goal.z()+.5),mob.width(),mob.height());
                mob.pathTarget=goal;mob.stockEntityPath=true;mob.repath=0;
            }
        }
        // A denied request keeps an unfinished path, but cannot invent one.
        if(mob.path.isEmpty()){mob.dx=mob.dz=0;return false;}
        return steerPath(mob,target,speed,false);
    }
    private static boolean steerPath(Mob mob,Vec3 target,double speed){
        return steerPath(mob,target,speed,true);
    }
    private static boolean steerPath(Mob mob,Vec3 target,double speed,boolean directFallback){
        double dx=target.x()-mob.pos.x(),dz=target.z()-mob.pos.z(),length=Math.hypot(dx,dz);
        while(!mob.path.isEmpty()){
            var next=mob.path.getFirst();
            double nx=next.x()+.5-mob.pos.x(),nz=next.z()+.5-mob.pos.z();
            if(nx*nx+nz*nz>.18)break;
            mob.path.removeFirst();
        }
        if(!mob.path.isEmpty()){
            var next=mob.path.getFirst();dx=next.x()+.5-mob.pos.x();dz=next.z()+.5-mob.pos.z();
            length=Math.hypot(dx,dz);
        }else if(!directFallback||length>1.5){mob.dx=mob.dz=0;return false;}
        mob.dx=length<1e-6?0:dx/length*speed;mob.dz=length<1e-6?0:dz/length*speed;
        if(length>=1e-6)mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        return true;
    }
    private Vec3 randomLand(Mob mob,int radius){
        var p=mob.pos;
        for(int i=0;i<10;i++){
            int x=(int)Math.floor(p.x())+mob.aiRandom.nextInt(2*radius+1)-radius;
            int z=(int)Math.floor(p.z())+mob.aiRandom.nextInt(2*radius+1)-radius;
            int y=(int)Math.floor(p.y()+.01)+mob.aiRandom.nextInt(7)-3;
            var cell=new BlockPos(x,y,z);
            if(world.canStand(cell,mob.width(),mob.height()))return new Vec3(x+.5,y,z+.5);
        }
        return null;
    }
    private boolean panicMovement(Mob mob){
        mob.panicTicks--;
        if(mob.panicTarget==null||distanceSquared(mob.pos,mob.panicTarget)<2){
            mob.panicTarget=randomLand(mob,5);mob.repath=0;
        }
        if(mob.panicTarget==null){mob.dx=mob.dz=0;return true;}
        double speed=switch(mob.name){
            case "minecraft:cow" -> .15;
            case "minecraft:chicken" -> .12;
            default -> .10;
        };
        if(!navigate(mob,mob.panicTarget,speed))mob.panicTarget=null;
        return true;
    }
    // EntitySectionStorage keys sort signed x, then unsigned z and unsigned y.
    private static int kinSection(double v){return (int)Math.floor(v)>>4;}
    private static long kinKey(int x,int y,int z){return ((long)x&0x3fffffL)<<42|((long)z&0x3fffffL)<<20|((long)y&0xfffffL);}
    private static long kinKey(Vec3 p){return kinKey(kinSection(p.x()),kinSection(p.y()),kinSection(p.z()));}
    // Primitive packed keys avoid boxing every empty section a nearby search goes through.
    // Values are short arrival-ordered rows; null is the empty slot (including key zero).
    private static final class MobSection extends AbstractList<Mob> implements RandomAccess {
        private final ArrayList<MobSlot> slots=new ArrayList<>(2);
        @Override public int size(){return slots.size();}
        @Override public Mob get(int index){return slots.get(index).read();}
        void enter(Mob mob){slots.add(mob.slot);modCount++;}
        boolean leave(Mob mob){
            if(!slots.remove(mob.slot))return false;
            modCount++;return true;
        }
    }
    private static final class KinSections {
        private long[] keys=new long[16];
        private MobSection[] rows=new MobSection[16];
        private int size;
        private int find(long key){
            long hash=(key^(key>>>30))*0xbf58476d1ce4e5b9L;
            hash=(hash^(hash>>>27))*0x94d049bb133111ebL;
            int mask=rows.length-1,at=(int)(hash^(hash>>>31))&mask;
            while(rows[at]!=null&&keys[at]!=key)at=(at+1)&mask;
            return at;
        }
        MobSection get(long key){return rows[find(key)];}
        private void insert(long key,MobSection row){
            int at=find(key);keys[at]=key;rows[at]=row;
        }
        private void grow(){
            var oldKeys=keys;var oldRows=rows;
            keys=new long[oldKeys.length*2];rows=new MobSection[keys.length];
            for(int i=0;i<oldRows.length;i++)if(oldRows[i]!=null)insert(oldKeys[i],oldRows[i]);
        }
        void add(long key,Mob mob){
            var row=get(key);
            if(row==null){
                if((size+1)*3>rows.length*2)grow();
                row=new MobSection();insert(key,row);size++;
            }
            row.enter(mob);
        }
        void remove(long key,Mob mob){
            int at=find(key);var row=rows[at];
            if(row==null||!row.leave(mob))throw new IllegalStateException("resident missing from kin section");
            if(!row.isEmpty())return;
            rows[at]=null;size--;
            // Reinsert the cluster so an absent slot never hides another live key.
            int mask=rows.length-1;
            for(int i=(at+1)&mask;rows[i]!=null;i=(i+1)&mask){
                var next=rows[i];long nextKey=keys[i];rows[i]=null;insert(nextKey,next);
            }
        }
        boolean empty(){return size==0;}
    }
    // The stock dimensions for these projected residents are bounded by
    // .9 width and 1.95 height. Do not promote local peer separation in
    // a world containing a peer whose actual bounds may differ from that
    // projection. These properties come from immutable admission records.
    private static boolean knownCarryPeer(Mob mob){
        var f=mob.original.children();
        return mob.slime==null&&mob.rabbit==null&&mob.wards==null&&!f.containsKey("attributes")&&!f.containsKey("active_effects")
                &&!f.containsKey("equipment")&&!f.containsKey("ArmorItems")&&!f.containsKey("HandItems")
                &&!f.containsKey("Scale")&&!f.containsKey("scale")&&!f.containsKey("Pose")
                &&!f.containsKey("Passengers")&&!f.containsKey("RootVehicle")&&!f.containsKey("Vehicle")
                &&!f.containsKey("sleeping_pos")&&!f.containsKey("SleepingX")
                &&!f.containsKey("Leash")&&!f.containsKey("leash")
                &&!f.containsKey("NoPhysics")&&!f.containsKey("FallFlying")
                &&EntityNumbers.byteOr(f.get("IsChickenJockey"),0)==0;
    }
    /** Stock cube playerTouch; not a mob-AI attack and not a synthetic reach check.
     * Admission requires this actual listed/held entity and the current player
     * observation, and refuses actual push overlap until that owner is ported. */
    List<Attack> slimeContacts(UUID player,int entity,calcite.game.AuthoritativeMovement.Snapshot motion,LiveItemEntities owner){
        if(mobs.isEmpty()||mobs.size()>4)return List.of();
        var observed=players.get(player);
        if(observed==null||observed.entity()!=entity||!observed.position().equals(motion.position())
                ||!observed.box().equals(motion.box()))return List.of();
        var first=mobs.values().iterator().next();
        if(first.slime==null||first.slime.ai==null||!heldActiveSlimeGroup(first))return List.of();
        // Refuse unknown physical player-push interactions across the whole
        // contact set before offering any playerTouch damage.
        for(var mob:mobs.values())if(!isolatedSlimePursuit(mob,mob.pos))return List.of();
        var area=motion.box().inflate(1,.5,1);
        ArrayList<Attack> offers=null;
        for(var mob:mobs.values()){
            if(mob.slime==null||mob.slime.ai==null||mob.slime.size<=1||mob.health<=0
                    ||!area.intersects(mob.box())||!mob.meleeReach.meets(mob.box(),motion.box())||!teams.allowsCubeTouch(mob.uuid,player,observed.scoreboardName()))continue;
            if(!world.stockSlimeContactListed(mob.column())||!mob.slime.held(world,mob.pos,mob.ground)
                    ||!owner.isolatedSavedSlime(mob.box())||!owner.noSlimeReceivers(mob.pos))return List.of();
            var eye=new Vec3(mob.pos.x(),mob.pos.y()+mob.eyeHeight(),mob.pos.z());
            var at=motion.position();
            Boolean visible=world.stockSlimeSight(eye,new Vec3(at.x(),at.y()+observed.eyes(),at.z()));
            if(visible==null)return List.of();if(!visible)continue;
            // Mob.set_slime_size plain attack base. Section insertion order
            // matches the native query for this admitted single section.
            if(offers==null)offers=new ArrayList<>();
            offers.add(new Attack(0,mob.id,player,mob.pos,(float)mob.slime.size,0,mob.id,mob.uuid,null));
        }
        return offers==null?List.of():List.copyOf(offers);
    }
    void slimeContactAccepted(Attack receipt){
        var m=bodyById(receipt.attacker());
        if(receipt.serial()!=0||m==null||!m.uuid.equals(receipt.residentAttacker())||m.slime==null
                ||m.slime.ai==null||!m.pos.equals(receipt.position()))throw new IllegalStateException("slime contact owner changed");
        // Native cube_attacked draws both floats only after hurt_player_by
        // accepts. Silence suppresses publication, not the body RNG draws.
        float pitch=(m.aiRandom.nextFloat()-m.aiRandom.nextFloat())*.2F+1F;
        if(!m.presentation.silent())ambientSounds.accept(new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                "minecraft:entity.slime.attack",calcite.wire.PlaySoundPackets.Source.HOSTILE,1F,0),m.pos,pitch));
        dirty.add(m.column());
    }
    private boolean isolatedIdleSlimes(Mob mob){
        // Actual NoAI siblings may meet at faces but cannot overlap/push.
        for(var peer:mobs.values())if(peer!=mob&&(peer.slime==null||peer.slime.ai!=null
                ||peer.invulnerable||mob.box().intersects(peer.box())))return false;
        for(var p:nearbyPlayers.values())if(mob.box().intersects(p.box()))return false;
        for(var p:naturalPlayers.values())if(mob.box().intersects(p.box()))return false;
        return true;
    }
    int slimeSize(UUID id){var m=mobs.get(id);return m==null||m.slime==null?0:m.slime.size;}
    boolean slimeStrikeWitness(Target target,Vec3 source,UUID attacker,LiveItemEntities owner){
        var m=mobs.get(target.uuid());var peer=players.get(attacker);
        if(m==null||m.id!=target.entity()||m.health<=0||m.slime==null||m.invulnerable
                ||peer==null||!source.equals(peer.position())||world.mobDrops()&&!owner.stockSlimeRewardAvailable(m.pos,m.slime.size)||!owner.exactSlimeBirthSource()
                ||m.fireTicks!=0||m.namedPersistent||m.presentation.name()!=null||!teams.ordinary(m.uuid)||!world.stockSlimeContactListed(m.column())
                ||!owner.isolatedSavedSlime(m.box())||!owner.noSlimeReceivers(m.pos)||!world.noSlimeReceivers(m.pos)
                ||!m.slime.held(world,m.pos,m.ground)||!(m.noAi()?isolatedIdleSlimes(m):isolatedSlimePursuit(m,m.pos))||m.slime.wasGround!=m.ground)return false;
        double dx=source.x()-m.pos.x(),dz=source.z()-m.pos.z();
        // Do not enter native random knock direction fallback in this lane.
        return dx*dx+dz*dz>=1e-5F;
    }
    private boolean splitSlime(Mob parent,LiveItemEntities owner)throws IOException{
        if(parent.slime.size<=1)return teams.finishSplit(parent.uuid,List.of());
        if(parent.invulnerable||!owner.exactSlimeBirthSource()||!teams.ordinary(parent.uuid)
                ||parent.fireTicks!=0||parent.namedPersistent||parent.presentation.name()!=null||!world.stockSlimeContactListed(parent.column())||!owner.noSlimeReceivers(parent.pos)
                ||!world.noSlimeReceivers(parent.pos)||!(parent.noAi()?isolatedIdleSlimes(parent):isolatedSlimePursuit(parent,parent.pos)))return false;
        var plan=parent.slime.split(parent.pos,parent.aiRandom.snapshot());
        if(!parent.noAi()){
            int next=mobs.size()-1+plan.children().size(),limit=world.stockSlimeCramming();
            if(next>4||limit<0||limit>0&&next>limit)return false;
        }
        float width=.52F*plan.size();
        var boxes=new ArrayList<Aabb>();
        for(var child:plan.children()){
            var p=child.position();double half=width/2.0;
            var box=new Aabb(p.x()-half,p.y(),p.z()-half,p.x()+half,p.y()+width,p.z()+half);
            if(!ChunkPos.containing(p.x(),p.z()).equals(parent.column())||(world.simpleDryAir(p,width,width,SavedBodyMotion.REST)==null&&world.simpleDryFloor(p,width,width,SavedBodyMotion.REST,false)==null)
                    ||!owner.simpleCarryResidents(box,SavedBodyMotion.REST))return false;
            for(var peer:mobs.values())if(peer!=parent&&box.intersects(peer.box()))return false;
            for(var peer:nearbyPlayers.values())if(box.intersects(peer.box()))return false;
            for(var peer:naturalPlayers.values())if(box.intersects(peer.box()))return false;
            for(var prior:boxes)if(box.intersects(prior))return false;
            boxes.add(box);
        }
        // All geometry and ownership proved before the first constructor.
        var children=new ArrayList<Mob>();
        var fresh=new HashSet<UUID>();
        for(var child:plan.children()){
            int id=ids.getAsInt();
            long seed=owner.reserveSlimeBirthSeed(id);
            var draw=new WorldgenRandom.Legacy(seed);var uuid=ResidentBodyRandom.uuid(draw);
            var birth=ResidentBodyRandom.afterUuid(StockSavedSlime.ID,draw.snapshot());
            if(id<0||byId.containsKey(id)||!fresh.add(uuid)||!owner.slimeBirthIdentity(uuid,parent.column()))
                throw new IOException("invalid native split body identity");
            var f=new LinkedHashMap<String,Tag>();
            f.put("id",new StringTag(StockSavedSlime.ID));f.put("UUID",LiveItemEntities.uuidTag(uuid));
            f.put("Pos",vector(child.position()));f.put("Motion",vector(SavedBodyMotion.REST));
            f.put("Rotation",new ListTag(5,List.of(new FloatTag(child.yaw()),new FloatTag(0))));
            f.put("Health",new FloatTag(plan.size()*plan.size()));f.put("Size",new IntTag(plan.size()-1));
            if(parent.noAi())f.put("NoAI",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("wasOnGround",new ByteTag((byte)0));
            for(String k:List.of("LeftHanded","NoGravity","Silent","PersistenceRequired"))
                if(StockSavedSlime.flag(parent.original.children(),k))f.put(k,new ByteTag((byte)1));
            var stock=Objects.requireNonNull(StockSavedSlime.read(f));
            var mob=new Mob(id,uuid,StockSavedSlime.ID,stock.type(),new CompoundTag(f),child.position(),SavedBodyMotion.REST,
                    plan.size()*plan.size(),0,birth);
            mob.slime=stock;if(stock.active)stock.ai=new StockSlimeAi(birth.constructorYaw());mob.rotation(child.yaw(),0);mob.ground=false;
            children.add(mob);
        }
        if(!teams.finishSplit(parent.uuid,children.stream().map(c->c.uuid).toList()))return false;
        parent.aiRandom.restore(plan.after());
        for(var child:children)add(child);
        dirty.add(parent.column());return true;
    }
    private boolean heldActiveSlimeGroup(Mob mob){
        if(mobs.size()==1)return true;
        int limit=world.stockSlimeCramming();
        if(mobs.size()>4||limit<0||limit>0&&mobs.size()>limit)return false;
        var col=mob.column();int section=ResidentTurns.section(mob.pos.y());
        if(!heldSlimeGroupAt(mob,col,section))return false;
        for(var peer:mobs.values())if(peer.slime==null||peer.slime.ai==null||peer.invulnerable
                ||!teams.ordinary(peer.uuid)||!peer.slime.held(world,peer.pos,peer.ground))return false;
        return true;
    }
    private boolean heldSlimeGroupAt(Mob moved,ChunkPos at,int section){
        int lowX=at.x(),highX=at.x(),lowZ=at.z(),highZ=at.z();
        if(!world.stockSlimeContactListed(at))return false;
        for(var peer:mobs.values())if(peer!=moved){
            var col=peer.column();
            if(col.regionX()!=at.regionX()||col.regionZ()!=at.regionZ()
                    ||ResidentTurns.section(peer.pos.y())!=section||!world.stockSlimeContactListed(col))return false;
            lowX=Math.min(lowX,col.x());highX=Math.max(highX,col.x());
            lowZ=Math.min(lowZ,col.z());highZ=Math.max(highZ,col.z());
        }
        // Native player contact has another owner. Its same-section scope is
        // unchanged; do not broaden it to an ordered multi-column search.
        if((lowX!=highX||lowZ!=highZ)&&(!players.isEmpty()||!nearbyPlayers.isEmpty()||!naturalPlayers.isEmpty()))return false;
        return highX-lowX<=1&&highZ-lowZ<=1;
    }
    private boolean tickActiveSlime(Mob m,LiveItemEntities owner,boolean dying){
        // A normal body still has a FULL read owner when the native
        // flat-to-ask shortcut is refused. Capture the actual geometry once,
        // then accept only the source-selected trace after the body commits.
        boolean nativeReads=!dying&&players.isEmpty()&&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty();
        if(nativeReads)world.beginNativeResidentReads(m.pos,m.slime.width(),m.slime.width(),m.slime.eyes(),true,m.ground,true);
        var turn=m.slime.ai.step(m.uuid,m.id,m.age+1,m.slime.size,m.slime.movementSpeed(),m.yaw,m.pos,m.velocity,m.ground,
                m.fallDistance,m.presentation.silent(),m.aiRandom,world,owner,players,
                id->mayTarget(m,id,players.get(id)),m.followRange,to->isolatedSlimePursuit(m,to)&&slimeDestination(m,to,owner),dying,nativeReads&&mobs.size()==1);
        if(turn==null){if(nativeReads)world.discardNativeResidentReads();return false;}
        boolean fast=false;
        if(nativeReads&&!turn.scalarReadsAccepted()&&!m.noGravity&&m.hurtTime==0&&m.damageCooldown==0&&m.fireTicks<=0&&m.playerMemory==0
                &&m.lastLivingAttacker==null&&m.lastPlayer==null&&m.target==null
                &&players.isEmpty()&&nearbyPlayers.isEmpty()&&naturalPlayers.isEmpty())
            fast=world.acceptNativeFlatSlimeReads(m.pos,m.velocity,m.slime.size,m.slime.movementSpeed(),m.ground,turn);
        if(nativeReads){
            boolean accepted=fast||turn.eventsAsked()||turn.scalarReadsAccepted();
            if(accepted)world.discardNativeResidentReads();
            else accepted=world.acceptNativeResidentReads(turn.bodyMove(),m.pos,m.slime.width(),m.slime.width(),turn.wanted(),
                    new Vec3(turn.at().x()-m.pos.x(),turn.at().y()-m.pos.y(),turn.at().z()-m.pos.z()));
            if(accepted&&m.fireTicks<=0)world.acceptNativeSlimeRain(turn.at(),m.slime.width(),fast);
        }
        if(turn.jump()!=null)ambientSounds.accept(turn.jump());
        if(!dying)m.noAction++;
        m.target=turn.target();m.yaw=turn.yaw();if(!dying)m.pitch=0;
        var from=m.column();relocate(m,turn.at());m.velocity=turn.velocity();
        if(!from.equals(m.column())){owner.commitSlimeSeam(from,m.column());dirty.add(m.column());}
        m.ground=turn.ground();m.fallDistance=turn.fall();
        if(turn.step()!=null)ambientSounds.accept(turn.step());
        var squash=m.slime.finish(m.ground,m.presentation.silent(),m.pos,m.aiRandom);
        if(squash!=null)ambientSounds.accept(squash);
        return true;
    }
    /** A fast flat movement at a seam is still a real body transfer, not a
     * new column admission. Refuse before committing AI or body random if
     * the destination's held, listed, same-region owner is not exact. */
    private boolean slimeDestination(Mob mob,Vec3 to,LiveItemEntities owner){
        var from=mob.column();var at=ChunkPos.containing(to.x(),to.z());
        var delta=new Vec3(to.x()-mob.pos.x(),to.y()-mob.pos.y(),to.z()-mob.pos.z());
        if(from.equals(at))return mobs.size()==1||owner.simpleCarryResidents(mob.box(),delta);
        if(from.regionX()!=at.regionX()||from.regionZ()!=at.regionZ()
                ||mobs.size()>1&&!heldSlimeGroupAt(mob,at,ResidentTurns.section(to.y()))
                ||Math.abs(from.x()-at.x())>1||Math.abs(from.z()-at.z())>1
                ||!world.stockSlimeContactListed(from)||!world.stockSlimeContactListed(at)
                ||!owner.noSlimeReceivers(to)||!world.noSlimeReceivers(to))return false;
        return owner.simpleCarryResidents(mob.box(),delta);
    }
    private void pushActiveSlime(Mob mob){
        if(mobs.size()<=1||mob.health<=0)return;
        // Native found_over visits signed X, nonnegative then negative Z,
        // and section-insertion order. Relocation updates carrySections at
        // the actual movement turn; global resident admission order is not
        // that spatial order once a body moves through a chunk seam.
        var box=mob.box();
        int x0=kinSection(box.minX()-2),x1=kinSection(box.maxX()+2);
        int z0=kinSection(box.minZ()-2),z1=kinSection(box.maxZ()+2);
        int y=kinSection(mob.pos.y()); // the witnessed group uses one Y section
        for(int x=x0;x<=x1;x++)for(int zpass=0;zpass<2;zpass++){
            int za=zpass==0?Math.max(0,z0):z0,zb=zpass==0?z1:Math.min(-1,z1);
            for(int z=za;z<=zb;z++){
                var row=carrySections.get(kinKey(x,y,z));if(row==null)continue;
                for(var other:row){
                    if(other==mob||other.health<=0||!box.intersects(other.box()))continue;
                    double dx=mob.pos.x()-other.pos.x(),dz=mob.pos.z()-other.pos.z();
                    double d=Math.max(Math.abs(dx),Math.abs(dz));
                    if(d<(double).01F)continue;
                    d=Math.sqrt(d);dx/=d;dz/=d;
                    double pow=Math.min(1,1/d);
                    dx=dx*pow*(double).05F;dz=dz*pow*(double).05F;
                    other.velocity=new Vec3(other.velocity.x()-dx,other.velocity.y()+0.0,other.velocity.z()-dz);
                    mob.velocity=new Vec3(mob.velocity.x()+dx,mob.velocity.y()+0.0,mob.velocity.z()+dz);
                    dirty.add(other.column());
                }
            }
        }
    }
    private boolean isolatedSlimePursuit(Mob mob,Vec3 to){
        if(!heldActiveSlimeGroup(mob))return false;
        if(mobs.size()>1&&ResidentTurns.section(to.y())!=ResidentTurns.section(mob.pos.y()))return false;
        var delta=new Vec3(to.x()-mob.pos.x(),to.y()-mob.pos.y(),to.z()-mob.pos.z());
        if(!LiveItemEntities.boundedDryCarry(delta))return false;
        // Native push_entities_from takes the body's actual bounds, never the
        // playerTouch acquisition envelope. Contact without physical overlap
        // has its own owner in the player's pickup/hurt turn. Keep the swept
        // body isolated from actual overlapping push candidates.
        var shell=mob.box().sweep(delta.x(),delta.y(),delta.z()).inflate(1e-7,1e-7,1e-7);
        for(var p:nearbyPlayers.values())if(shell.intersects(p.box()))return false;
        for(var p:naturalPlayers.values())if(shell.intersects(p.box()))return false;
        return true;
    }
    private boolean isolatedDryCarry(Mob mob,Vec3 wanted){
        if(!LiveItemEntities.boundedDryCarry(wanted))return false;
        if(mobs.size()==1&&nearbyPlayers.isEmpty())return true;
        if(uncertainCarryPeers!=0)return false;
        // Native push_entities_from queries the resolved body, then
        // found_over reaches two blocks across and four below its box.
        // The larger complete sweep protects both endpoint and trajectory.
        var shell=LiveItemEntities.dryCarryShell(mob.box().sweep(wanted.x(),wanted.y(),wanted.z())).inflate(0,1,0);
        int x0=kinSection(shell.minX()),x1=kinSection(shell.maxX());
        int y0=kinSection(shell.minY()),y1=kinSection(shell.maxY());
        int z0=kinSection(shell.minZ()),z1=kinSection(shell.maxZ());
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++){
            var row=carrySections.get(kinKey(x,y,z));
            if(row==null)continue;
            for(var other:row)if(other!=mob&&shell.intersects(other.box()))return false;
        }
        // A player can have an enlarged authoritative box; do not use
        // the center-section bound for players.
        for(var player:nearbyPlayers.values())if(shell.intersects(player.box()))return false;
        return true;
    }
    private void enterKin(Mob mob,long key){
        carrySections.add(key,mob);
        if(!knownCarryPeer(mob))uncertainCarryPeers++;
        if(mob.growth!=null)kinSections.computeIfAbsent(mob.name,ignored->new KinSections()).add(key,mob);
    }
    private void leaveKin(Mob mob,long key){
        carrySections.remove(key,mob);
        if(!knownCarryPeer(mob))uncertainCarryPeers--;
        if(mob.growth==null)return;
        var species=kinSections.get(mob.name);species.remove(key,mob);
        if(species.empty())kinSections.remove(mob.name);
    }
    private void relocate(Mob mob,Vec3 at){
        if(!mob.pos.equals(at)){mob.retireSavedAmbient();mob.retireCactus();mob.retireHotFloor();mob.retireOreStep();mob.retireFreeze();mob.voidRandom=null;mob.blazeAir=null;}
        long before=kinKey(mob.pos),after=kinKey(at);
        if(before!=after){leaveKin(mob,before);enterKin(mob,after);mob.pushAdmission=pushAdmission.getAsLong();}
        if((before>>>20)!=(after>>>20))byId.moved(mob.id);
        mob.pos=at;
    }
    // CAL-2820: search only when the goal asks, through the sections and species it can see.
    // No temporary candidate list or sort; each bucket is in its section-entry order.
    private Mob nearestKin(Mob mob,boolean partner){
        var species=kinSections.get(mob.name);if(species==null)return null;
        var body=mob.box();double up=partner?8:4;
        double minX=body.minX()-8,maxX=body.maxX()+8,minZ=body.minZ()-8,maxZ=body.maxZ()+8;
        double minY=body.minY()-up,maxY=body.maxY()+up;
        int x0=kinSection(minX-2),x1=kinSection(maxX+2);
        int y0=kinSection(minY-4),y1=kinSection(maxY);
        int z0=kinSection(minZ-2),z1=kinSection(maxZ+2);
        Mob found=null;double best=Double.POSITIVE_INFINITY;
        for(int x=x0;x<=x1;x++)for(int zpass=0;zpass<2;zpass++){
            int za=zpass==0?Math.max(0,z0):z0,zb=zpass==0?z1:Math.min(-1,z1);
            columns:for(int z=za;z<=zb;z++){
                boolean checked=false;
                for(int ypass=0;ypass<2;ypass++){
                    int ya=ypass==0?Math.max(0,y0):y0,yb=ypass==0?y1:Math.min(-1,y1);
                    for(int y=ya;y<=yb;y++){
                        var section=species.get(kinKey(x,y,z));if(section==null)continue;
                        for(int i=0;i<section.size();i++){
                            var candidate=section.get(i);if(candidate==mob)continue;
                            if(partner){
                                if(!candidate.canBreed()||candidate.panicTicks>0)continue;
                            }else if(candidate.baby())continue;
                            var box=candidate.box();
                            if(!(box.minX()<maxX&&box.maxX()>minX&&box.minY()<maxY&&box.maxY()>minY
                                    &&box.minZ()<maxZ&&box.maxZ()>minZ))continue;
                            double d=distanceSquared(mob.pos,candidate.pos);
                            double range=partner?partnerRange(candidate):0;
                            if(partner?d<=range*range&&d<best:d<=best){
                                // Native accessibility is FULL, not entity-ticking status.
                                // A column with no qualifying candidate need not be looked up.
                                if(!checked){checked=true;if(!world.residentSearchAccessible(candidate.column()))continue columns;}
                                best=d;found=candidate;
                            }
                        }
                    }
                }
            }
        }
        return found;
    }
    // TargetingConditions range(8), ignoring line of sight but not invisibility.
    private static double partnerRange(Mob candidate){
        if(!candidate.effects.invisible())return 8.0;
        int count=0;
        for(var slot:candidate.equipment)switch(slot.kind()){
            case HEAD,CHEST,LEGS,FEET -> count++;
            default -> {}
        }
        float coverage=Math.max(.1F,count/4F);
        return Math.max(2.0,8.0*(.7*(double)coverage));
    }
    UUID kinTarget(UUID uuid,boolean partner){
        var mob=mobs.get(uuid);return mob==null?null:partner?mob.mate:mob.parent;
    }
    record ParentGoalView(UUID parent,int recalc,long requests){}
    ParentGoalView parentGoal(UUID uuid){
        var m=mobs.get(uuid);return m==null?null:new ParentGoalView(m.parent,m.parentRecalc,m.parentRequests);
    }
    private boolean followParent(Mob mob,boolean otherPursuit){
        // GOAL_CONTINUE/START/STOP and GOAL_TICK are full-pass only.
        // A baby which just reached adulthood keeps its goal on the
        // intervening reduced-running-goals pass.
        if(!runsOrdinaryGoals(mob))return mob.parent!=null;
        if(!mob.baby()){mob.parent=null;return false;}
        Mob adult=mobs.get(mob.parent);
        double distance=adult==null?Double.POSITIVE_INFINITY:distanceSquared(mob.pos,adult.pos);
        // CAL-2888: continuation holds the entity itself even outside the acquisition box.
        if(adult==null||adult.health<=0||distance<9||distance>256){
            if(mob.parent!=null){
                mob.parent=null;
                // Do not cancel the movement another goal already gave
                // on this pass. The unshared stop retains the old path
                // owner behavior (full native navigation lifetime pending).
                if(!otherPursuit){mob.path.clear();mob.dx=mob.dz=0;}
            }
            adult=nearestKin(mob,false);
            if(adult==null||distanceSquared(mob.pos,adult.pos)<9)return false;
            mob.parent=adult.uuid;mob.parentRecalc=0;
        }
        // FollowParent's own reduced_tick_delay(10), not the pathfinder's
        // generic 10-count throttle. A due request occurs even when
        // Tempt/Panic had already run; non-due ticks do not overwrite them.
        if(--mob.parentRecalc<=0){
            mob.parentRecalc=5;
            mob.parentRequests++;
            // Native ground navigation can only update its path on the
            // ground, in fluid or aboard another body. Stock admitted
            // ordinary roots do not support riding here.
            if(mob.pos.y()>=world.minY()&&(mob.ground||world.residentInWater(mob.box())||world.residentInLava(mob.box())
                    ||world.fluid(mob.pos)!=LiveItemEntities.Fluid.NONE)){
                var target=navTarget(adult.pos);
                if(mob.path.isEmpty()||!target.equals(mob.pathTarget)){
                    mob.path=navigation.path(mob.pos,adult.pos,mob.width(),mob.height());
                    mob.pathTarget=target;mob.stockEntityPath=false;mob.nativeGroundEntityPath=false;
                    mob.repath=0; // another goal may ask for a different target next
                }
                steerPath(mob,adult.pos,.085);
            }else if(!otherPursuit)steerPath(mob,adult.pos,.085);
        }else if(!otherPursuit)steerPath(mob,adult.pos,.085);
        return true;
    }
    UUID temptingPlayer(UUID id){var m=mobs.get(id);return m==null||m.tempt==null?null:m.tempt.player();}
    private boolean temptMovement(Mob mob){
        // Native TemptGoal does not tick on the reduced-running-goals pass.
        if(!runsOrdinaryGoals(mob))return mob.tempt.player()!=null;
        var result=mob.tempt.full(kind->nearestTempt(mob,kind));
        if(result.stopped()){mob.path.clear();mob.repath=0;mob.dx=mob.dz=0;retireGroundFollow(mob);}
        if(result.player()==null)return false;
        if(result.changed())mob.repath=0;
        var player=nearbyPlayers.get(result.player());
        if(player==null)throw new IllegalStateException("tempt observer cut changed during selection");
        mob.look.at(player.position(),player.eyes(),95);
        if(distanceSquared(mob.pos,player.position())<6.25){
            mob.dx=mob.dz=0;mob.path.clear();
            if(mob.groundFollow==null&&mob.age==0&&mob.ground&&groundFollowBody(mob)&&world.stockGroundFollow()){
                mob.groundFollowFence=world.nativeGroundFollowFence(mob.pos);
                if(mob.groundFollowFence!=null)mob.groundFollow=new StockGroundFollow();
            }
            if(mob.groundFollow!=null)mob.groundFollow.stop();
        }else if(!requestGroundFollow(mob,player.position()))navigateToAnimalTarget(mob,player.position(),.10);
        return true;
    }
    private UUID nearestTempt(Mob mob,ResidentTemptGoal.Kind kind){
        UUID nearest=null;double best=Double.POSITIVE_INFINITY;
        for(var entry:nearbyPlayers.entrySet()){
            var p=entry.getValue();
            if(!p.inLevel()||p.entity()==mob.id||!tempts(mob,p,kind))continue;
            double within=Math.max(2.0,mob.temptRange*p.sight().tempt().toward(mob.name));
            double d=distanceSquared(mob.pos,p.position());
            // Native noncombat TargetingConditions tests inclusive range
            // from feet; ties retain the first observation. No LOS test.
            if(d<=within*within&&d<best){best=d;nearest=entry.getKey();}
        }
        return nearest;
    }
    private static boolean tempts(Mob mob,Player player,ResidentTemptGoal.Kind kind){
        if(kind==ResidentTemptGoal.Kind.STICK){
            int stick=StockItemData.id("minecraft:carrot_on_a_stick");
            return player.mainHand()==stick||player.offHand()==stick;
        }
        return player.mainHand()>=0&&food(mob.name,player.mainHand())
                ||player.offHand()>=0&&food(mob.name,player.offHand());
    }
    private void wanderMovement(Mob mob){
        if(mob.wanderTarget!=null){
            if(distanceSquared(mob.pos,mob.wanderTarget)<2||!navigate(mob,mob.wanderTarget,.07)){
                mob.wanderTarget=null;mob.path.clear();mob.dx=mob.dz=0;mob.wander=0;
            }
            return;
        }
        mob.dx=mob.dz=0;
        if(!runsOrdinaryGoals(mob)||mob.aiRandom.nextInt(120)!=0)return;
        var destination=randomLand(mob,10);
        if(destination!=null){
            mob.wanderTarget=destination;mob.repath=0;navigate(mob,destination,.07);
        }
    }
    private void clearMate(Mob mob){
        mob.mate=null;mob.mateTicks=0;mob.path.clear();mob.dx=mob.dz=0;mob.wander=0;mob.repath=0;
    }
    private boolean breedMovement(Mob mob,LiveExperienceOrbs.Activate activate,
                                  LiveItemEntities owner)throws IOException{
        if(!mob.canBreed()){if(mob.mate!=null)clearMate(mob);return false;}
        if(!runsOrdinaryGoals(mob))return mob.mate!=null;
        Mob other=mobs.get(mob.mate);
        // A selected partner is retained by identity, even after leaving the acquisition box.
        if(other==null||!other.canBreed()||other.panicTicks>0||mob.mateTicks>=60){
            if(mob.mate!=null)clearMate(mob);
            other=nearestKin(mob,true);
            if(other==null)return false;
            mob.mate=other.uuid;mob.repath=0;
        }
        mob.look.at(other.pos,other.eyeHeight(),10);
        navigateToAnimalTarget(mob,other.pos,.1);
        if(++mob.mateTicks>=30&&distanceSquared(mob.pos,other.pos)<9){
            // Pick the parent's coat before the experience roll; the child keeps its default voice.
            String variant;
            if(mob.name.equals("minecraft:mooshroom")){
                int coat=mob.mushroomType;
                if(coat==other.mushroomType&&mob.growthRandom.nextInt(1024)==0)coat=1-coat;
                else if(!mob.growthRandom.nextBoolean())coat=other.mushroomType;
                variant=coat==1?"brown":"red";
            }else variant=mob.appearance==null?null:
                    (mob.growthRandom.nextBoolean()?mob.appearance:other.appearance).variant();
            int amount=world.mobDrops()?1+mob.growthRandom.nextInt(7):0;
            int color=mob.color;
            if(mob.name.equals("minecraft:sheep")){
                color=sheepColors.mix(mob.color,other.color,this::nextSheepColor);
            }
            var child=reserve(mob.name,mob.pos,0,color,true,variant,false);
            boolean accepted=child!=null&&breedingGate.test(new LiveItemEntities.NaturalSpawn(
                    child.entity(),child.uuid(),child.type(),child.position(),child.yaw(),mob.type.health(),true));
            if(accepted){
                Runnable xp=amount>0?owner.prepareExperience(mob.pos,amount):()->{};
                activate.at(mob.column());
                mob.hearts++;xp.run();
                if(spawn(child))owner.residentBred(mob.growth.saved().loveCause(),other.growth.saved().loveCause());
            }
            mob.growth.finishBreeding();other.growth.finishBreeding();
            dirty.add(mob.column());dirty.add(other.column());
            if(other.mate!=null)clearMate(other);
            clearMate(mob);return false;
        }
        return true;
    }
    private record DespawnCut(boolean peaceful,boolean friendly,boolean persistent,
                              boolean removable,int idle,double nearestSquared) {
        NaturalMobDistance.Result check(java.util.random.RandomGenerator rng){
            return NaturalMobDistance.check(peaceful,friendly,persistent,removable,idle,nearestSquared,()->rng.nextInt(800));
        }
    }
    private boolean despawn(Mob mob,int difficulty){
        // These source cases cannot change idle time or consume a draw at any distance.
        if(difficulty==0&&mob.hostile())return true;
        // entities.nearest_to and ensure_near_players_cache test only
        // spectator, not health or creative. A dead but not removed player
        // prevents distant discard just like a living player. Use the
        // level-presence cut instead of the AI/tempt/peer roster.
        if(naturalPlayers.isEmpty())return false;
        boolean persistent=mob.persistent()||mob.growth!=null&&!plainLifecycle(mob.original.children());
        boolean removable=mob.hostile()||mob.jockey;
        if(mob.noAction==0&&(persistent||!removable))return false;
        double nearest=Double.POSITIVE_INFINITY;
        if(naturalPlayers.size()>12){
            if(despawnPlayers.empty()){
                for(var player:naturalPlayers.values())despawnPlayers.add(player.position());
                despawnPlayers.sort();
            }
            nearest=despawnPlayers.bandDistance(mob.pos);
        }else for(var player:naturalPlayers.values())
            nearest=Math.min(nearest,distanceSquared(mob.pos,player.position()));
        var followers=new DespawnCut(difficulty==0,!mob.hostile(),persistent,removable,mob.noAction,nearest);
        var result=followers.check(mob.despawnRandom);
        if(result==NaturalMobDistance.Result.RESET_IDLE)mob.noAction=0;
        return result==NaturalMobDistance.Result.DISCARD;
    }
    private static boolean plainStationaryZombieAttributes(Mob m){
        if(!m.name.equals("minecraft:zombie")||m.baby()||m.wards!=null||!m.equipment.isEmpty())return false;
        var fields=m.original.children();
        if(!plainLifecycle(fields)||fields.containsKey("active_effects")||fields.containsKey("equipment")
                ||fields.containsKey("ArmorItems")||fields.containsKey("HandItems")||fields.containsKey("RootVehicle")
                ||fields.containsKey("Scale")||fields.containsKey("scale")||fields.containsKey("Pose")
                ||fields.containsKey("NoPhysics")||fields.containsKey("FallFlying")||fields.containsKey("SleepingX")
                ||EntityNumbers.byteOr(fields.get("IsChickenJockey"),0)!=0)return false;
        if(!(fields.get("attributes") instanceof ListTag list)||list.elements().size()!=2)return false;
        var names=new HashSet<String>();
        for(var row:list.elements()){
            if(!(row instanceof CompoundTag attr)||!(attr.children().get("id") instanceof StringTag id)
                    ||!Set.of("minecraft:movement_speed","minecraft:follow_range").contains(id.value())
                    ||!names.add(id.value())||!attr.children().keySet().equals(Set.of("id","base")))return false;
        }
        return ResidentAttributes.plainBase(fields,"minecraft:movement_speed",Double.NaN,0,1024)==0
                &&ResidentAttributes.plainBase(fields,"minecraft:follow_range",Double.NaN,0,2048)==1
                &&m.followRange==1;
    }
    private boolean stationaryAlertObserver(Mob m,LiveItemEntities owner){
        // CAL-3171 called: the idle zombie has follow_range=1 and
        // movement_speed=0, with no eligible ordinary prey on its cut.
        // Do not extend this to general externally assigned movers.
        if(owner==null||!plainStationaryZombieAttributes(m)||!m.noGravity||m.home!=null||m.impulse!=null||m.fireTicks!=0
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE||m.fallDistance!=0
                ||m.velocity.x()!=0||m.velocity.y()!=0||m.velocity.z()!=0)return false;
        if(!players.isEmpty()){
            // Same zero-speed observer, but its actual externally
            // assigned target is the sole present ordinary player.
            // Check the existing vision multiplier and two-block
            // minimum: no eligible personal nearest acquisition may
            // be skipped by this narrow continuation cut.
            var player=players.get(m.target);
            if(players.size()!=1||player==null||!player.inLevel()||!m.externallyAlerted||m.retaliating||m.nearestPlayerGoal
                    ||!world.residentSearchAccessible(m.column())
                    ||player.sight().score(false,m.pos,m.pos.y()+m.eyeHeight(),player.position(),m.followRange)!=Double.POSITIVE_INFINITY)
                return false;
        }
        var zero=new Vec3(0,0,0);
        if(!owner.simpleCarryResidents(m.box(),zero)||world.simpleDryFloor(m.pos,m.width(),m.height(),zero,m.ground)==null)return false;
        // The ordinary peer-size proof normally rejects any attributes.
        // Here the only extra supported peer is the same fixed-size
        // zombie with precisely movement_speed/follow_range bases.
        var shell=LiveItemEntities.dryCarryShell(m.box()).inflate(0,1,0);
        for(var peer:mobs.values())if(peer!=m){
            if(!knownCarryPeer(peer)&&!plainStationaryZombieAttributes(peer))return false;
            if(shell.intersects(peer.box()))return false;
        }
        for(var player:nearbyPlayers.values())if(shell.intersects(player.box()))return false;
        return true;
    }
    /** Native alertOther assigns setTarget, not an active TargetGoal.
     * Ordinary walking zombies with their native movement speed can keep
     * that living target beyond personal follow_range. Do not admit the
     * independently unsupported custom movement-speed or rider owner. */
    private boolean ordinaryMovingAlertObserver(Mob m,LiveItemEntities owner){
        if(owner==null||!m.name.equals("minecraft:zombie")||m.baby()||m.wards!=null||!m.equipment.isEmpty()
                ||m.home!=null||m.impulse!=null||m.fireTicks!=0||!players.isEmpty()
                ||m.stuck!=LiveItemEntities.ResidentStuck.NONE||!world.residentSearchAccessible(m.column()))return false;
        var f=m.original.children();
        if(!plainLifecycle(f)||f.containsKey("active_effects")||f.containsKey("equipment")||f.containsKey("ArmorItems")
                ||f.containsKey("HandItems")||f.containsKey("RootVehicle")||f.containsKey("Scale")||f.containsKey("scale")
                ||f.containsKey("Pose")||f.containsKey("NoPhysics")||f.containsKey("FallFlying")||f.containsKey("SleepingX")
                ||EntityNumbers.byteOr(f.get("IsChickenJockey"),0)!=0)return false;
        // The only additional attribute this exact source owner needs is
        // a plain follow range; speed stays the existing stock controller.
        if(f.containsKey("attributes")){
            if(!(f.get("attributes") instanceof ListTag attrs)||attrs.elements().size()!=1
                    ||!(attrs.elements().getFirst() instanceof CompoundTag attr)
                    ||!attr.children().keySet().equals(Set.of("id","base"))
                    ||!new StringTag("minecraft:follow_range").equals(attr.children().get("id"))
                    ||!Double.isFinite(ResidentAttributes.plainBase(f,"minecraft:follow_range",Double.NaN,0,2048)))return false;
        }
        var zero=new Vec3(0,0,0);
        return m.ground&&m.fallDistance==0&&owner.simpleCarryResidents(m.box(),zero)
                &&world.simpleDryFloor(m.pos,m.width(),m.height(),zero,true)!=null;
    }
    private boolean pursue(Mob mob,boolean stationary,boolean movingAlert,long gameTime,LiveItemEntities owner)throws IOException{
        teams.refresh();
        if(mob.attackDelay>0)mob.attackDelay--;
        int tick=mob.age+1;
        boolean full=fullTargetTurn(tick,mob.id);
        Player target=players.get(mob.target);
        Mob resident=target==null?residentTarget(mob,mob.target):null;
        boolean holdExternal=mob.externallyAlerted&&!mob.retaliating&&!mob.nearestPlayerGoal&&stationary
                &&(resident!=null&&distanceSquared(mob.pos,resident.pos)>mob.followRange*mob.followRange
                    &&!mob.meleeReach.meets(mob.box(),resident.box())&&mayTarget(mob,mob.target,null)
                ||target!=null&&distanceSquared(mob.pos,target.position())>mob.followRange*mob.followRange
                    &&!mob.meleeReach.meets(mob.box(),target.box())&&mayTarget(mob,mob.target,target));
        boolean nearest=mob.nearestPlayerGoal&&!mob.retaliating&&!mob.externallyAlerted;
        if(target!=null){
            // Keep the existing immediate player-presence/team gates.
            // Only the already selected ordinary nearest-player goal's
            // native range and sight continuation is a full selector pass.
            // Hurt-by's 300-tick memory was already reduced to 150.
            if((!mob.retaliating||full)&&!mayTarget(mob,mob.target,target))target=null;
            else if(!holdExternal&&(nearest?full:!mob.retaliating||full)){
                if(distanceSquared(mob.pos,target.position())>mob.followRange*mob.followRange)target=null;
                else if(canSee(mob,target))mob.unseen=0;
                else if(++mob.unseen>(mob.retaliating?150:nearest?30:60))target=null;
            }
        }
        boolean assigned=resident!=null&&movingAlert&&mob.externallyAlerted&&!mob.retaliating&&!mob.nearestPlayerGoal;
        if(assigned){
            // target_in resolves the current living Follower. An alert
            // recipient has no Targeting continuation to expire this ID
            // by its personal range or unseen memory.
            if(!mayTarget(mob,mob.target,null)){resident=null;assigned=false;}
        }else if(resident!=null&&!holdExternal){
            // Maintain the immediate current same-team eligibility
            // fence, but the nearest goal's own range and sight tests
            // remain full-pass only after an alert replaces its target.
            if(nearest&&!mayTarget(mob,mob.target,null))resident=null;
            else if(nearest?full:!mob.retaliating||full){
                if(!mayTarget(mob,mob.target,null)||distanceSquared(mob.pos,resident.pos)>mob.followRange*mob.followRange)resident=null;
                else if(canSee(mob,resident))mob.unseen=0;
                else if(++mob.unseen>(mob.retaliating?150:nearest?30:60))resident=null;
            }
        }
        if(target==null&&resident==null){
            mob.retaliating=false;mob.externallyAlerted=false;mob.nearestPlayerGoal=false;
            if(mob.target!=null){
                mob.target=null;mob.path.clear();mob.dx=mob.dz=0;mob.repath=0;
            }
        }
        // GoalSelector starts HurtByTargetGoal only on a full pass, even when sight is blocked.
        if(full&&!mob.retaliating&&mob.lastLivingAttacker!=null){
            var attacker=players.get(mob.lastLivingAttacker);
            var residentAttacker=attacker==null?residentTarget(mob,mob.lastLivingAttacker):null;
            Vec3 attackerPosition=attacker!=null?attacker.position():residentAttacker==null?null:residentAttacker.pos;
            int stamp=tick-mob.ticksSinceAttack;
            if(attackerPosition!=null&&(attacker==null||attacker.entity()!=mob.id)&&stamp!=mob.retaliationStamp&&(residentAttacker!=null||!universalAnger.getAsBoolean())
                    &&mayTarget(mob,mob.lastLivingAttacker,attacker)
                    &&(mob.home==null||mob.home.contains(attackerPosition))){
                retarget(mob,mob.lastLivingAttacker);target=attacker;resident=residentAttacker;holdExternal=false;assigned=false;mob.retaliating=true;mob.retaliationStamp=stamp;
                mob.alert=mob.target;mob.alertAt=mob.pos;
            }
        }
        if(target==null&&resident==null){
            if(mob.targetScan--<=0){
                mob.targetScan=10+mob.aiRandom.nextInt(10);
                double best=Double.POSITIVE_INFINITY;
                for(var entry:players.entrySet()){
                    var p=entry.getValue();
                    if(!mayTarget(mob,entry.getKey(),p))continue;
                    double d=p.sight().score(mob.blaze!=null,mob.pos,mob.pos.y()+mob.eyeHeight(),p.position(),mob.followRange);
                    if(d<best&&canSee(mob,p)){best=d;target=p;mob.target=entry.getKey();}
                }
                if(target!=null){
                    // The wider acquisition/random goal scheduler is still
                    // the existing path; this lane only owns continuation of
                    // an actual ordinary zombie or blaze player selection.
                    // Both native registrations use Nearest(Targeting{must_see:true}).
                    mob.nearestPlayerGoal=mob.name.equals("minecraft:zombie")||mob.blaze!=null;
                    mob.unseen=0;mob.repath=0;mob.path.clear();
                }
            }
        }
        // Native ZombieAttackGoal is separate from TargetGoal. In this
        // known path-refusal cut the full-pass attempt clock is still
        // consulted, even without a selected target. Existing player/team/
        // presence and resident selection gates above are unchanged.
        if(stockAirborneMelee(mob,owner)){
            if(mob.airborneMelee==null)mob.airborneMelee=new StockZombieMeleeGoal();
            var position=target!=null?target.position():resident==null?null:resident.pos;
            var box=target!=null?target.box():resident==null?null:resident.box();
            boolean seen=target!=null?canSee(mob,target):resident!=null&&canSee(mob,resident);
            boolean reaches=box!=null&&mob.meleeReach.meets(mob.box(),box);
            var step=mob.airborneMelee.step(gameTime,full,position,reaches,seen,
                    position==null?0:distanceSquared(mob.pos,position),mob.aiRandom);
            mob.dx=mob.dz=0;mob.path.clear();
            if(step.look()){
                if(mob.look==null)mob.look=new ResidentLookControl(mob.yaw);
                mob.look.at(position,target!=null?target.eyes():resident.eyeHeight(),30F,30F);
            }
            if(step.strike()){
                if(resident!=null)mob.pendingResidentAttack=new ResidentAttack(resident.id,mob.pos,mob.attackDamage);
                else{
                    attacks.addLast(new Attack(++serial,mob.id,mob.target,mob.pos,mob.attackDamage,0,mob.id,mob.uuid,null));
                    while(attacks.size()>4096)attacks.removeFirst();
                }
            }
            return true;
        }
        if(mob.airborneMelee!=null){
            // The fallback cannot deliver a duplicate strike on the very
            // turn this real owner loses its physical witness.
            mob.attackDelay=Math.max(mob.attackDelay,mob.airborneMelee.view().untilAttack());
            mob.airborneMelee=null;mob.airborneMeleeLost=true;mob.look=null;
        }
        if(holdExternal){
            // alertOther assigned a valid current target, with no active
            // TargetGoal to cancel it for range. This is not new path
            // admission: the witnessed zero-speed observer cannot translate
            // toward an out-of-reach target by ordinary movement input.
            mob.dx=mob.dz=0;mob.path.clear();return true;
        }
        if(resident!=null&&mob.blaze==null){
            double dx=resident.pos.x()-mob.pos.x(),dz=resident.pos.z()-mob.pos.z();
            if(mob.meleeReach.meets(mob.box(),resident.box())&&canSee(mob,resident)){
                mob.dx=mob.dz=0;mob.path.clear();
                mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
                if(mob.attackDelay<=0){
                    mob.attackDelay=20;
                    // Apply the resident hit on the owner at the turn's action boundary.
                    mob.pendingResidentAttack=new ResidentAttack(resident.id,mob.pos,mob.attackDamage);
                }
                return true;
            }
            if(assigned){
                // MeleeAttackGoal, unlike a TargetGoal, keeps the target
                // on a failed path and does not repath toward an unseen one.
                // Restrict new paths to the source's max follow/required
                // search range and Java's existing held 32-block evaluator.
                double limit=Math.min(32,Math.max(16,mob.followRange));
                if(!canSee(mob,resident)||distanceSquared(mob.pos,resident.pos)>limit*limit){
                    if(mob.path.isEmpty())mob.dx=mob.dz=0;
                    else steerPath(mob,resident.pos,.115,false);
                    return true;
                }
            }
            navigate(mob,resident.pos,mob.zombieBaby?.115*1.5:.115);
            return true;
        }
        if(target==null&&resident==null){
            if(mob.blazeRunning){mob.blaze.stop();mob.blazeRunning=false;}
            return false;
        }
        Vec3 targetPosition=target!=null?target.position():resident.pos;
        double dx=targetPosition.x()-mob.pos.x(),dz=targetPosition.z()-mob.pos.z();
        if(mob.blaze!=null){
            if(!mob.blazeRunning){mob.blaze.start();mob.blazeRunning=true;}
            double dist=distanceSquared(mob.pos,targetPosition);
            var goal=mob.blaze.tick(dist,mob.followRange,target!=null?canSee(mob,target):canSee(mob,resident));
            if(goal.action()==LiveBlazeBehavior.Action.MELEE){
                if(resident!=null)mob.pendingResidentAttack=new ResidentAttack(resident.id,mob.pos,mob.attackDamage);
                else attacks.addLast(new Attack(++serial,mob.id,mob.target,mob.pos,mob.attackDamage,0,mob.id,mob.uuid,null));
            }else if(goal.action()==LiveBlazeBehavior.Action.SHOOT){
                var box=target!=null?target.box():resident.box();
                var delta=new Vec3(dx,targetPosition.y()+(box.maxY()-box.minY())*.5-(mob.pos.y()+mob.height()*.5),dz);
                var direction=LiveBlazeBehavior.shotDirection(delta,dist,mob.aiRandom);
                fireballs.launch(mob.id,mob.uuid,new Vec3(mob.pos.x(),mob.pos.y()+mob.height()*.5+.5,mob.pos.z()),
                        direction,mob.yaw,mob.pitch,!mob.presentation.silent());
            }
            while(attacks.size()>4096)attacks.removeFirst();
            double length=Math.hypot(dx,dz);
            mob.dx=goal.moveToTarget()&&length>1e-6?dx/length*.13:0;
            mob.dz=goal.moveToTarget()&&length>1e-6?dz/length*.13:0;
            mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            return true;
        }
        if(mob.meleeReach.meets(mob.box(),target.box())&&canSee(mob,target)){
            mob.dx=mob.dz=0;mob.path.clear();
            mob.yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            if(mob.attackDelay<=0){
                mob.attackDelay=20;
                attacks.addLast(new Attack(++serial,mob.id,mob.target,mob.pos,mob.attackDamage,0,mob.id,mob.uuid,null));
                while(attacks.size()>4096)attacks.removeFirst();
            }
            return true;
        }
        navigate(mob,target.position(),mob.zombieBaby?.115*1.5:.115);
        return true;
    }
    private boolean stockAirborneMelee(Mob m,LiveItemEntities owner){
        if(m.airborneMeleeLost||m.age!=0&&m.airborneMelee==null||owner==null||!world.stockGroundNavigation()
                ||!m.name.equals("minecraft:zombie")||m.baby()||m.ground||!m.noGravity||m.fireTicks!=0
                ||m.health<=0||m.fallDistance!=0||m.pendingLidMove||m.stuck!=LiveItemEntities.ResidentStuck.NONE
                ||!m.velocity.equals(SavedBodyMotion.REST)||!m.path.isEmpty()||m.wanderTarget!=null
                ||!knownCarryPeer(m)||!plainLifecycle(m.original.children())
                ||!world.residentSearchAccessible(m.column())||!owner.simpleCarryResidents(m.box(),SavedBodyMotion.REST))return false;
        // The actual zero-input body is dry and unsupported, not a
        // remote/unknown navigation result. The nearby player may be in
        // attack range but no body may overlap and push our observer.
        for(var peer:mobs.values())if(peer!=m&&m.box().intersects(peer.box()))return false;
        for(var player:nearbyPlayers.values())if(m.box().intersects(player.box()))return false;
        return world.nativeAirborneMeleeSpace(m.pos,m.width(),m.height());
    }
    StockZombieMeleeGoal.View airborneMeleeView(UUID id){
        var mob=mobs.get(id);return mob==null||mob.airborneMelee==null?null:mob.airborneMelee.view();
    }
    private boolean canSee(Mob mob,Mob target){
        var from=new Vec3(mob.pos.x(),mob.pos.y()+mob.eyeHeight(),mob.pos.z());
        var to=new Vec3(target.pos.x(),target.pos.y()+target.eyeHeight(),target.pos.z());
        if(distanceSquared(from,to)>16384)return false;
        var hit=world.traceProjectile(from,to);
        return hit==null||hit.missed();
    }
    private boolean canSee(Mob mob,Player player){
        var from=new Vec3(mob.pos.x(),mob.pos.y()+mob.eyeHeight(),mob.pos.z());
        var to=new Vec3(player.position().x(),player.position().y()+player.eyes(),player.position().z());
        if(distanceSquared(from,to)>16384)return false;
        var hit=world.traceProjectile(from,to);
        return hit==null||hit.missed();
    }
    private static double distance(Vec3 a,Vec3 b){return Math.sqrt(distanceSquared(a,b));}
    private static double distanceSquared(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();
        return x*x+y*y+z*z;
    }
    private static boolean ordinaryHarmlessProjectileAnimal(String name){
        return switch(name){case "minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep"->true;default->false;};
    }
    private boolean ordinaryDamageBody(Mob m){
        return m!=null&&m.health>0&&m.noAi()&&m.noGravity&&knownCarryPeer(m)
                &&m.growth!=null&&m.growth.age()==0&&!m.pendingLidMove&&ordinaryHarmlessProjectileAnimal(m.name);
    }
    boolean ordinaryDamageSource(UUID source){return ordinaryDamageBody(mobs.get(source));}
    Target damagingFireballTarget(ResidentProjectileRay.Hit hit,boolean creative){
        if(hit==null||hit.player()||creative)return null;
        var m=bodyById(hit.entity());
        // Exact existing ordinary nonlethal five-point small-fireball path.
        // Do not acquire equipment, effects, lethality or another damage owner.
        if(!ordinaryDamageBody(m)||!m.uuid.equals(hit.uuid())||m.invulnerable||m.fireTicks!=0||m.health<=5F
                ||m.protection!=null||m.absorption!=null&&m.absorption.amount!=0||m.damageCooldown!=0)return null;
        return targetRow(m);
    }
    boolean confirmedFireballDamage(Target before){
        var m=mobs.get(before.uuid());
        return ordinaryDamageBody(m)&&m.id==before.entity()&&m.pos.equals(before.position())&&m.box().equals(before.box())
                &&m.health==before.health()-5F&&m.fireTicks==100&&m.hurtTime==10;
    }
    Target harmlessProjectileTarget(ResidentProjectileRay.Hit hit,boolean fireball,boolean creative){
        if(hit==null||hit.player())return null;
        var m=bodyById(hit.entity());
        // Existing saved ordinary, dimensionally exact resident body. A
        // snowball's zero damage does not post ENTITY_DAMAGE. A small
        // fireball must actually be refused by permanent invulnerability
        // (never a temporary hurt cooldown or a creative attack).
        if(!ordinaryDamageBody(m)||!m.uuid.equals(hit.uuid())||m.fireTicks!=0
                ||fireball&&(!m.invulnerable||creative))return null;
        return targetRow(m);
    }
    void trace(ResidentProjectileRay ray,UUID excluded){
        for(var m:mobs.values())if(m.health>0&&!m.uuid.equals(excluded))
            ray.consider(m.id,m.uuid,false,m.box());
    }
    void fireballPlayerHit(int attacker,int projectile,UUID target,Vec3 pos,UUID residentAttacker,Vec3 velocity){
        attacks.addLast(new Attack(++serial,attacker,target,pos,5,100,projectile,residentAttacker,velocity));
        while(attacks.size()>4096)attacks.removeFirst();
    }
    void igniteTarget(UUID target,int ticks) {
        var mob=mobs.get(target);
        if(mob==null||mob.health<=0||mob.blaze!=null||ticks<=0)return;
        mob.retireSavedAmbient();
        // effect_on_living scales the enchantment duration before ignite_for_ticks scales it again.
        mob.fireTicks=Math.max(mob.fireTicks,mob.defense.burning(mob.defense.burning(ticks)));
        dirty.add(mob.column());
    }
    ResidentCombatAttributes.Absorption absorption(int entity){return bodyById(entity).absorption;}
    private java.util.function.Function<LiveItemEntities.ResidentHeal,LiveItemEntities.HealDecision> healListener;
    Runnable onHeal(java.util.function.Function<LiveItemEntities.ResidentHeal,LiveItemEntities.HealDecision> listener){
        Objects.requireNonNull(listener);
        if(healListener!=null)throw new IllegalStateException("resident heal listener already bound");
        healListener=listener;
        return ()->{if(healListener==listener)healListener=null;};
    }
    void healEffect(int entity,float amount,boolean regeneration){
        var m=bodyById(entity);
        if(m==null||m.health<=0||amount<=0)return;
        if(!regeneration)m.retireSavedAmbient();
        float cap=(float)m.defense.maxHealth();
        if(healListener!=null&&m.health<cap){
            var edit=healListener.apply(new LiveItemEntities.ResidentHeal(entity,m.uuid,amount,regeneration?"regen":"magic"));
            if(edit.cancelled()||bodyById(entity)!=m||m.health<=0)return;
            amount=edit.amount();cap=(float)m.defense.maxHealth();
        }
        if(!regeneration||m.health<cap){
            float next=Math.min(cap,m.health+amount);
            if(next!=m.health){m.retireSavedAmbient();m.health=next;dirty.add(m.column());}
        }
    }
    /** Current already admitted ordinary stock primary target. No target,
     * plugin decision, enchanted gear, body-armor, slime or death lottery
     * is manufactured by this completion. Drawless direct push only. */
    private static boolean plainStockMeleeBody(Mob m){
        if(m.slime!=null||m.jockey||!m.equipment.isEmpty()||m.protection!=null||m.wards!=null||m.absorption!=null)return false;
        var f=m.original.children();
        if(!plainLifecycle(f)||f.containsKey("ArmorItems")||f.containsKey("HandItems")||f.containsKey("RootVehicle")||
                f.containsKey("NoPhysics")||f.containsKey("SleepingX")||f.containsKey("Pose")||f.containsKey("Scale")||
                f.containsKey("scale")||f.containsKey("FallFlying"))return false;
        // Unprojected saved gear/effects must not be mistaken for an empty body.
        if(f.get("equipment")!=null&&(!(f.get("equipment") instanceof CompoundTag gear)||!gear.children().isEmpty()))return false;
        if(f.get("active_effects")!=null&&(!(f.get("active_effects") instanceof ListTag effects)||!effects.elements().isEmpty()))return false;
        return true;
    }
    /** The retained private saved constructor is authoritative only
     * while its previously admitted idle path has not been retired. */
    boolean stockFarmDeathPotential(Target target){
        var m=mobs.get(target.uuid());
        return m!=null&&m.id==target.entity()&&m.savedAmbientRandom!=null&&!m.ambientUnproved
                &&m.health==target.health()&&m.health==m.type.health()&&m.noAi()&&m.noGravity&&!m.baby()
                &&m.growth!=null&&m.growth.inLove()==0&&m.damageCooldown==0&&m.hurtTime==0&&m.death==0
                &&m.lastPlayer==null&&m.lastLivingAttacker==null&&plainStockMeleeBody(m)&&m.velocity.equals(SavedBodyMotion.REST)
                &&m.air==300&&!m.ground&&m.impulse==null&&m.frozenTicks==0&&m.stuck==LiveItemEntities.ResidentStuck.NONE
                &&ambientSounds!=null&&(m.appearance==null||m.appearance.sound().equals("minecraft:classic"))&&teams.ordinary(m.uuid);
    }
    record FarmDeathPlan(Strike strike,WorldgenRandom.Legacy.State before,WorldgenRandom.Legacy.State after,
                         int reward,ResidentIdleAmbient.Sound sound){}
    FarmDeathPlan stockFarmDeathPlan(Target target,float amount,Vec3 source,UUID attacker){
        if(!stockFarmDeathPotential(target))return null;
        var m=mobs.get(target.uuid());var peer=players.get(attacker);
        if(peer==null||!peer.position().equals(source)||m.box().intersects(peer.box()))return null;
        double x=source.x()-m.pos.x(),z=source.z()-m.pos.z();
        if(x*x+z*z<(double)1e-5F)return null;
        var strike=planStrike(target,amount,HitKind.ORDINARY);
        if(strike==null||strike.timing().hit()!=CombatRules.Hit.FULL||strike.dealt()<target.health())return null;
        var voice=ResidentIdleAmbient.stock(m.name,m.appearance==null?"minecraft:classic":m.appearance.sound());
        if(voice==null)return null;
        var before=m.savedAmbientRandom.snapshot();
        var random=WorldgenRandom.Legacy.fromState(before);
        // Full lethal Living.hurt_server is drawless with this noncoincident
        // push and plain defense. Mob.hurt_as_living draws death voice first,
        // including Silent; Mob.experience_reward then draws the adult's 1..3.
        var sound=new ResidentIdleAmbient().death(voice,m.pos,random,m.presentation.silent());
        int xp=1+random.nextInt(3);
        return new FarmDeathPlan(strike,before,random.snapshot(),xp,sound);
    }
    void checkFarmDeathPlan(FarmDeathPlan plan){
        var m=mobs.get(plan.strike().target().uuid());
        if(m==null||m.savedAmbientRandom==null||!m.savedAmbientRandom.snapshot().equals(plan.before()))
            throw new IllegalStateException("stock farm death body receipt changed");
    }
    void finishStockFarmDeath(FarmDeathPlan plan){
        var m=mobs.get(plan.strike().target().uuid());
        if(m==null||m.health!=0||m.savedAmbientRandom!=null)
            throw new IllegalStateException("stock farm terminal body changed");
        m.terminalFarmDeathRandom=plan.after();
        if(plan.sound()!=null)ambientSounds.accept(plan.sound());
    }
    boolean stockPrimaryReady(Target target,Vec3 source,float amount,boolean exactFarmDeath){
        var m=mobs.get(target.uuid());
        if(m==null||m.id!=target.entity()||m.health!=target.health()||!plainStockMeleeBody(m))return false;
        double x=source.x()-m.pos.x(),z=source.z()-m.pos.z();
        if(.4F*(1-m.defense.resistance())>0&&x*x+z*z<(double)1e-5F)return false;
        var plan=planStrike(target,amount,HitKind.ORDINARY);
        return plan==null||plan.dealt()<target.health()||!world.mobDrops()||exactFarmDeath;
    }
    void resetStockStrikeIdle(Target target){
        var m=mobs.get(target.uuid());
        // Mob.hurt_as_living clears no_action_time before the living cooldown
        // decision, but not for an invulnerable or already dying body.
        if(m!=null&&m.id==target.entity()&&m.health>0&&!m.protectsFromOrdinaryDamage())m.noAction=0;
    }
    record StockStrikeBody(float health,long sequence,Vec3 velocity){}
    StockStrikeBody stockStrikeBody(Target target){
        var m=mobs.get(target.uuid());
        if(m==null||m.id!=target.entity())throw new IllegalStateException("lost already admitted resident");
        return new StockStrikeBody(m.health,m.hurtSequence,m.velocity);
    }
    /** Native sweep_living has a second, independent facing-direction push
     * after Living.hurt_server. This does not choose a new target. */
    void stockSweepPush(Target target,float yaw){
        var m=mobs.get(target.uuid());
        if(m==null||m.id!=target.entity()||!plainStockMeleeBody(m))return;
        float turn=yaw*.017453292F;
        var way=new Vec3(calcite.game.AuthoritativeMovement.tableSin(turn),0,-calcite.game.AuthoritativeMovement.tableCos(turn));
        m.velocity=CombatRules.knockMotion(new CombatRules.Knock(CombatRules.Kind.SWEEP,(double).4F,
                m.defense.resistance(),way),m.velocity,m.ground).orElse(m.velocity);
        dirty.add(m.column());
    }
    Strike planStrike(Target target,float amount,HitKind kind){
        return planStrike(target,amount,kind,Float.NaN,Double.NaN);
    }
    Strike editedStrike(Strike original,LiveItemEntities.DamageDecision edit){
        if(edit.cancelled()||!original.equals(planStrike(original.target(),original.incoming(),original.kind())))return null;
        return planStrike(original.target(),original.incoming(),original.kind(),edit.amount(),edit.knockback());
    }
    private Strike planStrike(Target target,float amount,HitKind kind,float editedAmount,double editedPush){
        var m=mobs.get(target.uuid());
        if(m==null||m.slime!=null&&(m.invulnerable||kind!=HitKind.ORDINARY)||m.id!=target.entity()||m.health<=0||m.health!=target.health()
                ||m.protectsFromOrdinaryDamage()&&!kind.creative()&&kind!=HitKind.VOID
                ||(kind.fireball()||kind==HitKind.ON_FIRE||kind==HitKind.HOT_FLOOR)&&(m.blaze!=null||m.wards!=null&&m.wards.amplifier(Kind.FIRE_RESISTANCE)>=0)
                ||kind==HitKind.FALL&&StockLanding.immuneResident(m.name)
                ||!Float.isFinite(amount)||amount<0||amount==0&&!kind.thrown()&&kind!=HitKind.MAGIC)return null;
        var timing=CombatRules.cooldown(amount,m.lastHurt,m.damageCooldown,false);
        if(timing.hit()==CombatRules.Hit.IGNORE)return null;
        float offered=timing.hit()==CombatRules.Hit.EXCESS?amount-m.lastHurt:amount;
        float accepted=Float.isNaN(editedAmount)?offered:editedAmount;
        double push=Double.isNaN(editedPush)?(timing.hit()==CombatRules.Hit.FULL&&!kind.environmental()?0.4F:0.0):editedPush;
        float dealt=accepted;
        if(!kind.environmental()||kind==HitKind.HOT_FLOOR)dealt=CombatRules.afterArmor(dealt,(float)Math.floor(m.defense.armor()),(float)m.defense.toughness());
        if(m.wards!=null&&kind!=HitKind.VOID)dealt=CombatRules.afterResistance(dealt,m.wards.amplifier(Kind.RESISTANCE));
        // Stock Protection requires damage not tagged bypasses_invulnerability.
        if(m.protection!=null&&dealt>0&&kind!=HitKind.VOID)dealt=CombatRules.afterProtection(dealt,m.protection.points(kind));
        int fire=kind.fireball()?Math.max(m.fireTicks,m.defense.burning(100)):m.fireTicks;
        float healthDamage=dealt,left=0;
        if(m.absorption!=null){
            healthDamage=Math.max(dealt-m.absorption.amount,0F);
            left=m.absorption.clamp(m.absorption.amount-(dealt-healthDamage));
            if(healthDamage!=0)left=m.absorption.clamp(left-healthDamage);
        }
        // The hit's original incoming amount owns cooldown, even when a plugin edits the
        // increment after cooldown. Only accepted goes through armor/effects/absorption.
        return new Strike(target,amount,offered,accepted,push,healthDamage,timing,kind,m.playerMemory>0,m.jockey,fire,left);
    }
    /** Existing held ordinary passive rows only. This projection never
     * returns a mutable body or lets a foreign actor observe a local object. */
    Optional<List<ResidentForeignSpatialCut.Value>> foreignPassiveRows(Set<ChunkPos> visible){
        var rows=new ArrayList<ResidentForeignSpatialCut.Value>();
        // Read the existing live native section rows (kin/carry owner),
        // not a second resident directory or a global admission census.
        for(var section:carrySections.rows)if(section!=null&&visible.contains(section.getFirst().column()))for(var m:section){
            if(!switch(m.name){case "minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep","minecraft:chicken"->true;default->false;}
                    ||m.health<=0||m.death!=0||!knownCarryPeer(m)||m.pendingLidMove||m.stuck!=LiveItemEntities.ResidentStuck.NONE)return Optional.empty();
            rows.add(new ResidentForeignSpatialCut.Value(m.id,m.uuid,m.name,ResidentForeignSpatialCut.MOBS,m.pos,m.box(),m.pushAdmission));
        }
        return Optional.of(List.copyOf(rows));
    }
    void copyEntityReads(int dimension,java.util.function.Consumer<RegionActors.EntityRead> sink){
        for(var mob:mobs.values())if(mob.rabbit==null)sink.accept(entityRead(dimension,mob));
    }
    RegionActors.EntityRead entityRead(int dimension,int id){
        var mob=bodyById(id);
        return mob==null||mob.rabbit!=null?null:entityRead(dimension,mob);
    }
    RegionActors.EntityRead entityRead(int dimension,UUID uuid){
        var mob=mobs.get(uuid);
        return mob==null||mob.rabbit!=null?null:entityRead(dimension,mob);
    }
    private static RegionActors.EntityRead entityRead(int dimension,Mob mob){
        return new RegionActors.EntityRead(dimension,mob.id,mob.uuid,mob.pos,mob.health);
    }
    LiveItemEntities.EntityState pluginState(int id){
        var m=bodyById(id);
        return m==null||m.rabbit!=null?null:new LiveItemEntities.EntityState(id,m.uuid,m.name,m.pos,m.velocity,
                m.yaw,m.pitch,m.health,64|(m.ground?1:0)|(m.fireTicks>0?8:0)|(m.presentation.glowing()?32:0));
    }

    /** #1789 selectors_in_place stock living type cases. Native passed_over tests
     * type and tags before copying Picking; Alive excludes dying bodies.
     * The stock resident has no tag mutation path, so its saved tags are
     * the authoritative immutable body membership, including the 1024 cap. */
    java.util.OptionalLong selectorLivingCount(String family,Set<ChunkPos> accessible,List<String> tests){
        return selectorLivingCount(family,accessible,tests,null);
    }
    java.util.OptionalLong selectorLivingCount(String family,Set<ChunkPos> accessible,List<String> tests,java.util.function.Predicate<UUID> scoreboard){
        if(type(family)==null)return java.util.OptionalLong.empty();
        if(accessible.isEmpty())return java.util.OptionalLong.of(0);
        var species=kinSections.get(family);
        // All admitted ordinary farm animals are ageable and indexed by
        // section; absent entries are authoritative after the outer cut.
        // Zombie/blaze use the existing living owner rows, not kin sections.
        if(species==null&&!family.equals("minecraft:zombie")&&!family.equals("minecraft:blaze"))
            return java.util.OptionalLong.of(0);
        // A very sparse table after withdrawals may have more slots than
        // live residents; keep the work bounded by the smaller scan.
        var tags=new String[tests.size()];var inverted=new boolean[tags.length];
        for(int i=0;i<tags.length;i++){
            String t=tests.get(i);inverted[i]=t.startsWith("!");tags[i]=inverted[i]?t.substring(1):t;
        }
        long count=0;
        if(species!=null&&species.rows.length<=mobs.size()){
            for(var row:species.rows)if(row!=null)
                for(int i=0;i<row.size();i++){
                    int result=selectorLiving(row.get(i),accessible,tags,inverted,scoreboard);
                    if(result<0)return java.util.OptionalLong.empty();
                    count+=result;
                }
        }else{
            for(var m:mobs.values())if(m.name.equals(family)){
                int result=selectorLiving(m,accessible,tags,inverted,scoreboard);
                if(result<0)return java.util.OptionalLong.empty();
                count+=result;
            }
        }
        return java.util.OptionalLong.of(count);
    }
    /** Bounded native section scan in signed X, unsigned Z/Y and insertion order.
     * The actual body AABB, health, local FULL and tags are still authoritative. */
    java.util.OptionalLong selectorLivingArea(String family,Set<ChunkPos> accessible,List<String> tests,StockResidentSelectorArea area){
        return selectorLivingArea(family,accessible,tests,area,null);
    }
    java.util.OptionalLong selectorLivingArea(String family,Set<ChunkPos> accessible,List<String> tests,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        if(type(family)==null)return java.util.OptionalLong.empty();
        if(accessible.isEmpty())return java.util.OptionalLong.of(0);
        var tags=new String[tests.size()];var inverted=new boolean[tags.length];
        for(int i=0;i<tags.length;i++){String t=tests.get(i);inverted[i]=t.startsWith("!");tags[i]=inverted[i]?t.substring(1):t;}
        var index=kinSections.get(family);if(index==null)index=carrySections;
        var box=area.box();long count=0;
        if(box!=null){
            int x0=kinSection(box.minX()-2),x1=kinSection(box.maxX()+2),z0=kinSection(box.minZ()-2),z1=kinSection(box.maxZ()+2);
            int y0=kinSection(box.minY()-4),y1=kinSection(box.maxY());
            long nx=(long)x1-x0+1,ny=(long)y1-y0+1,nz=(long)z1-z0+1;
            long budget=index.rows.length;
            if(nx<=budget&&ny<=budget/nx&&nz<=budget/(nx*ny)){
                for(int x=x0;x<=x1;x++)for(int zp=0;zp<2;zp++){
                    int za=zp==0?Math.max(0,z0):z0,zb=zp==0?z1:Math.min(-1,z1);
                    for(int z=za;z<=zb;z++)for(int yp=0;yp<2;yp++){
                        int ya=yp==0?Math.max(0,y0):y0,yb=yp==0?y1:Math.min(-1,y1);
                        for(int y=ya;y<=yb;y++){
                            var row=index.get(kinKey(x,y,z));if(row==null)continue;
                            for(var m:row)if(m.name.equals(family)&&area.matches(m.pos,m.box())){
                                int match=selectorLiving(m,accessible,tags,inverted,scoreboard);if(match<0)return java.util.OptionalLong.empty();count+=match;
                            }
                        }
                    }
                }
                return java.util.OptionalLong.of(count);
            }
        }
        for(var m:mobs.values())if(m.name.equals(family)&&area.matches(m.pos,m.box())){
            int match=selectorLiving(m,accessible,tags,inverted,scoreboard);if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }

    Optional<StockResidentActor> commandActor(StockResidentPick pick,Set<ChunkPos> accessible,boolean withData){
        var m=bodyById(pick.entity());
        if(m==null||!m.uuid.equals(pick.uuid())||!m.pos.equals(pick.position())||m.yaw!=pick.yaw()||m.pitch!=pick.pitch()||m.eyeHeight()!=pick.eyeHeight()||m.health<=0||!accessible.contains(m.column())
                ||type(m.name)==null||!knownCarryPeer(m))return Optional.empty();
        Tag name=m.presentation.name();
        // Plain saved custom names and stock type names have the complete
        // native removeAction/display semantics. Do not project complex ones.
        if(name!=null&&!(name instanceof StringTag)||name==null&&m.original.children().containsKey("CustomName"))return Optional.empty();
        if(name==null)name=StockResidentActor.typeName(m.name);
        CompoundTag data=null;
        if(withData){
            var fields=new LinkedHashMap<String,Tag>(m.save().children());
            fields.remove("id");data=new CompoundTag(fields);
        }
        return Optional.of(new StockResidentActor(pick,m.name,name,data));
    }
    /** Native section-order boxed identity cut; unboxed arrival requires a
     * single proved section per realm (section-entry and arrival coincide). */
    Optional<List<StockResidentPick>> selectorLivingPicks(String dimension,String family,Set<ChunkPos> accessible,List<String> tests,
            StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard){
        if(type(family)==null)return Optional.empty();
        var tags=new String[tests.size()];var inverted=new boolean[tags.length];
        for(int i=0;i<tags.length;i++){String t=tests.get(i);inverted[i]=t.startsWith("!");tags[i]=inverted[i]?t.substring(1):t;}
        var bySection=new java.util.TreeMap<Long,List<Mob>>();
        boolean boxed=area!=null&&area.box()!=null;
        // A selected body's whole physical owner and actual bounds must be
        // represented; no opaque size/pose/effect or nested rider guess.
        for(var m:mobs.values())if(m.name.equals(family)&&m.health>0&&accessible.contains(m.column())){
            if(!knownCarryPeer(m))return Optional.empty();
            if(area!=null&&!area.matches(m.pos,m.box()))continue;
            int match=selectorLiving(m,accessible,tags,inverted,scoreboard);
            if(match<0)return Optional.empty();
            if(match!=0)bySection.computeIfAbsent(kinKey(m.pos),ignored->new ArrayList<>()).add(m);
        }
        if(!boxed&&bySection.size()>1)return Optional.empty();
        var result=new ArrayList<StockResidentPick>();
        for(var entry:bySection.entrySet()){
            var row=carrySections.get(entry.getKey());if(row==null)return Optional.empty();
            var wanted=entry.getValue();var membership=new java.util.HashSet<>(wanted);var selected=new ArrayList<Mob>();
            for(var m:row)if(membership.contains(m))selected.add(m);
            // Unboxed source order may differ after a section transfer;
            // prove the current section and actual admission orders agree.
            if(selected.size()!=wanted.size()||!boxed&&!selected.equals(wanted))return Optional.empty();
            for(var m:selected)result.add(new StockResidentPick(dimension,m.id,m.uuid,m.pos,m.yaw,m.pitch,m.eyeHeight()));
        }
        return Optional.of(List.copyOf(result));
    }

    // Native passed_over applies the type/tag prefilter in place. No
    // entity projection or transient tag set is produced per query.
    private static int selectorLiving(Mob m,Set<ChunkPos> accessible,String[] tests,boolean[] inverted,java.util.function.Predicate<UUID> scoreboard){
        if(m.health<=0||!accessible.contains(m.column()))return 0;
        if(tests.length==0)return scoreboard==null||scoreboard.test(m.uuid)?1:0;
        var tags=m.selectorTags();
        if(tags==null)return -1; // Preserve uncertainty, not false/zero.
        for(int i=0;i<tests.length;i++){
            String test=tests[i];
            if((test.isEmpty()?tags.isEmpty():tags.contains(test))==inverted[i])return 0;
        }
        return scoreboard==null||scoreboard.test(m.uuid)?1:0;
    }

    void pluginStates(java.util.function.Predicate<Vec3> inside,java.util.List<LiveItemEntities.EntityState> out){
        for(var m:mobs.values())if(m.rabbit==null&&inside.test(m.pos))out.add(pluginState(m.id));
    }

    CompoundTag pluginSave(int id,UUID expected){
        var mob=bodyById(id);
        return mob==null?fireballs.pluginSave(id,expected):mob.rabbit!=null||!mob.uuid.equals(expected)?null:mob.save();
    }
    LiveItemEntities.EntityState pluginFireballState(int id){return fireballs.pluginState(id);}
    void pluginFireballStates(java.util.function.Predicate<Vec3> inside,List<LiveItemEntities.EntityState> out){
        fireballs.pluginStates(inside,out);
    }

    Optional<Target> target(int id){
        var m=bodyById(id);
        return m!=null&&m.rabbit==null&&m.health>0?Optional.of(targetRow(m)):Optional.empty();
    }
    private static Target targetRow(Mob m){
        return new Target(m.id,m.uuid,m.name,m.pos,m.box(),m.health,m.color,m.sheared,m.baby());
    }
    boolean monsterNearBed(BlockPos head){
        double x=head.x()+.5,y=head.y(),z=head.z()+.5;
        var range=new Aabb(x-8,y-5,z-8,x+8,y+5,z+8);
        // The class query sees dying mobs until their section actually removes them.
        for(var m:mobs.values())if(m.hostile()&&m.box().intersects(range))return true;
        return false;
    }
    List<Target> targetsIn(calcite.game.Aabb area) {
        return mobs.values().stream().filter(m->m.rabbit==null&&m.health>0&&m.box().intersects(area))
                .map(LiveResidentMobs::targetRow).toList();
    }
    float damage(Strike strike,Vec3 source){
        if(!strike.equals(planStrike(strike.target(),strike.incoming(),strike.kind(),strike.accepted(),strike.push())))
            throw new IllegalStateException("resident strike changed");
        var m=mobs.get(strike.target().uuid());
        m.fireTicks=strike.nextFire();
        if(m.absorption!=null)m.absorption.amount=strike.absorptionAfter();
        // Animal.actuallyHurt runs after admission even for zero, resisted or absorbed hits.
        // Rejected/cancelled/cooldown-ignored strikes never reach this settlement.
        if(m.growth!=null)m.growth.resetLove();
        recordDamage(m,strike.incoming(),strike.dealt(),strike.timing(),strike.kind()!=HitKind.FALL&&strike.kind()!=HitKind.VOID);
        m.velocity=knocked(m,strike,source,m.aiRandom);
        if(m.slime!=null&&strike.timing().hit()==CombatRules.Hit.FULL){
            var sound=m.slime.struck(m.health<=0,m.presentation.silent(),m.pos,m.aiRandom);
            if(sound!=null)ambientSounds.accept(sound);
        }
        dirty.add(m.column());return m.health;
    }
    private static Vec3 knocked(Mob m,Strike strike,Vec3 source,WorldgenRandom.Legacy random){
        if(!strike.kind().environmental()&&strike.push()>0){
            boolean thrown=strike.kind().thrown();
            double dx=thrown?-source.x():source.x()-m.pos.x(),dz=thrown?-source.z():source.z()-m.pos.z();
            double resistance=m.defense.resistance();
            if(thrown&&resistance<1){
                while(dx*dx+dz*dz<(double)1.0e-5F){
                    dx=(random.nextDouble()-random.nextDouble())*.01;
                    dz=(random.nextDouble()-random.nextDouble())*.01;
                }
            }
            if((thrown&&Double.isFinite(resistance))||(!thrown&&Math.hypot(dx,dz)>1e-5))
                return CombatRules.knockMotion(new CombatRules.Knock(CombatRules.Kind.HURT,strike.push(),resistance,new Vec3(dx,0,dz)),
                        m.velocity,m.ground).orElse(m.velocity);
        }
        return m.velocity;
    }
    ResidentDeathEquipment.Plan deathEquipment(Strike strike,Vec3 source,boolean credited,int looting){
        var m=mobs.get(strike.target().uuid());
        var witness=m.aiRandom.snapshot();long before=witness.seed();
        var rng=WorldgenRandom.Legacy.fromState(witness);
        // A vertical projectile can draw its knockback direction before the lethal drops are rolled.
        knocked(m,strike,source,rng);
        var plan=ResidentDeathEquipment.roll(m.equipment,m.original.children().get("drop_chances"),m.name,m.baby(),m.jockey,credited,looting,before,rng);
        return m.nativeBodyRandom?plan.withWitness(witness):plan;
    }
    void checkEquipmentDeath(Target target,ResidentDeathEquipment.Plan gear){
        var m=mobs.get(target.uuid());
        if(m==null||m.aiRandom.rawSeed()!=gear.before()||gear.witness()!=null&&!m.aiRandom.snapshot().equals(gear.witness()))throw new IllegalStateException("resident loot roll changed");
    }
    void applyEquipmentDeath(Target target,ResidentDeathEquipment.Plan gear){
        var m=mobs.get(target.uuid());
        if(m.nativeBodyRandom)m.aiRandom.restore(gear.random().snapshot());else m.aiRandom=gear.random();
        if(!gear.dropped().isEmpty()){
            var cleared=new HashSet<String>();for(var slot:gear.dropped())cleared.add(slot.kind().saveKey());
            m.droppedSlots=Set.copyOf(cleared);m.equipment=gear.kept();m.beforeSunWear=null;
        }
    }
    private static void recordDamage(Mob mob,float incoming,float dealt,CombatRules.HitResult timing,boolean panics){
        mob.ambientUnproved=true;mob.retireSavedAmbient();
        if(!mob.voidStriking)mob.voidRandom=null;
        mob.blazeAir=null;retireGroundFollow(mob);
        if(!mob.breathingStriking)mob.retireBreathing();
        if(!mob.cactusStriking)mob.retireCactus();
        if(!mob.hotFloorStriking)mob.retireHotFloor();
        mob.retireOreStep();
        if(!mob.freezeStriking)mob.retireFreeze();
        mob.health=Math.max(0,mob.health-dealt);
        mob.lastHurt=incoming;
        if(panics&&mob.growth!=null&&dealt>0){
            mob.panicTicks=100;mob.panicTarget=null;mob.repath=0;mob.path.clear();
        }
        if(timing.hit()==CombatRules.Hit.FULL){
            mob.damageCooldown=timing.cooldown();
            mob.hurtTime=10;mob.hurtSequence++;
        }
    }
    List<View> views(){return mobs.values().stream().map(Mob::view).toList();}
    List<View> visibleViews(Vec3 viewer,int viewChunks,java.util.function.Predicate<ChunkPos> sent){
        return mobs.values().stream().filter(m->m.type.visible(m.pos,viewer,viewChunks)
                &&(m.rabbit==null||world.headlessFrameAudienceFree())&&sent.test(m.column())&&world.available(m.column())).map(Mob::view).toList();
    }
    List<CompoundTag> save(ChunkPos pos){return save(pos,true);}
    List<CompoundTag> save(ChunkPos pos,boolean includeFireballs){
        var rows=new ArrayList<CompoundTag>();
        for(var mob:mobs.values())if(mob.column().equals(pos))rows.add(mob.save());
        if(includeFireballs)rows.addAll(fireballs.save(pos));return rows;
    }
    private void add(Mob m){
        m.pushAdmission=pushAdmission.getAsLong();var slot=new MobSlot(m);m.slot=slot;
        mobs.add(slot);byId.put(m.id,slot);enterKin(m,kinKey(m.pos));
    }
    private void remove(Mob m){leaveKin(m,kinKey(m.pos));mobs.remove(m.slot);byId.remove(m.id,m.slot);}
    void unload(ChunkPos pos){
        var it=mobs.slots.values().iterator();
        while(it.hasNext()){
            var slot=it.next();var m=slot.read();
            if(m.column().equals(pos)){leaveKin(m,kinKey(m.pos));it.remove();byId.remove(m.id,slot);}
        }
        fireballs.unload(pos);
    }
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
}

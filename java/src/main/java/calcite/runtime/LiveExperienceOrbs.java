package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.EntityNumbers;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.TreeMap;
import java.util.Comparator;
import java.util.Optional;
import java.util.Objects;
import calcite.world.WorldgenRandom.Legacy;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Experience residents sharing the loose-item entity sidecar owner. */
final class LiveExperienceOrbs {
    private java.util.function.Consumer<java.util.UUID> destroyed=ignored->{};
    void bindDestroyedBodies(java.util.function.Consumer<java.util.UUID> sink){destroyed=java.util.Objects.requireNonNull(sink);}

    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,float pitch,boolean ground,int value,boolean noGravity,
                long honeyLandings) {}
    record Pickup(long serial,UUID uuid,int entity,int collector) {}
    static final class Resident {
        final ExperienceOrb orb;final CompoundTag original;final float pitch;
        final StockSelectorTags selectorTags;
        long admission,honeyLandings,pushAdmission,tickOrder,pistonTime=Long.MIN_VALUE;
        Vec3 pistonDeltas=new Vec3(0,0,0);
        boolean nativePushCandidate,pendingLidMove,nativeReadPrefix;
        double pendingLidDy;
        boolean savedEscapeSeed,savedEscapeRetired,lavaOwner,lavaTurn,lavaObserved;
        int lavaFire,portalCooldown,unhurt;
        boolean waterOwner,waterObserved;
        LiveItemEntities.NativeProjectileFluid waterTurn;
        void retireSavedEscape(){if(savedEscapeSeed){savedEscapeSeed=false;savedEscapeRetired=true;}}
        double fallDistance;
        Resident(ExperienceOrb orb,CompoundTag original,float pitch){
            this.orb=orb;this.original=original;this.pitch=pitch;selectorTags=StockSelectorTags.read(original);
            lavaFire=EntityNumbers.shortOr(original.children().get("Fire"),0);
            portalCooldown=ResidentBodyTimers.portal(original);unhurt=ResidentBodyTimers.unhurt(original);
            fallDistance=switch(original.children().get("fall_distance")){
                case DoubleTag n->n.value();case FloatTag n->n.value();case LongTag n->n.value();
                case null,default->EntityNumbers.intOr(original.children().get("fall_distance"),0);
            };
        }
        ChunkPos column(){var p=orb.position();return ChunkPos.containing(p.x(),p.z());}
        CompoundTag save(){
            var fields=new LinkedHashMap<String,Tag>(original.children());
            orb.saveMotionFields(fields);orb.saveTickFields(fields);
            fields.put("Rotation",new ResidentRotation(orb.spin(),pitch).save());
            fields.put("OnGround",new ByteTag((byte)(orb.onGround()?1:0)));
            fields.put("fall_distance",new DoubleTag(fallDistance));
            if(waterObserved)fields.put("Fire",new ShortTag((short)0));
            if(lavaObserved)fields.put("Fire",new ShortTag((short)lavaFire));
            ResidentBodyTimers.save(fields,portalCooldown,unhurt);
            return new CompoundTag(fields);
        }
    }
    private final LiveItemEntities.World terrain;
    private final ExperienceOrb.World physics;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private final Map<UUID,Resident> orbs=new LinkedHashMap<>();
    private final Map<ChunkPos,TreeMap<Long,Resident>> byColumn=new HashMap<>();
    private long admission,localPushAdmission;
    private java.util.function.LongSupplier pushAdmission=()->++localPushAdmission;
    void bindPushAdmission(java.util.function.LongSupplier source){pushAdmission=Objects.requireNonNull(source);}
    private void movedSection(Resident r,Vec3 before){
        var after=r.orb.position();
        if((((int)Math.floor(before.x()))>>4)!=(((int)Math.floor(after.x()))>>4)
                ||(((int)Math.floor(before.z()))>>4)!=(((int)Math.floor(after.z()))>>4)
                ||ResidentTurns.section(before.y())!=ResidentTurns.section(after.y()))r.pushAdmission=pushAdmission.getAsLong();
    }
    private java.util.function.Consumer<ResidentIdleAmbient.Sound> lavaBurnSound;
    void bindLavaBurnSound(java.util.function.Consumer<ResidentIdleAmbient.Sound> sink){lavaBurnSound=Objects.requireNonNull(sink);}
    private static final ResidentIdleAmbient.Kind LAVA_BURN=new ResidentIdleAmbient.Kind("minecraft:entity.generic.burn",calcite.wire.PlaySoundPackets.Source.AMBIENT,.4F,0);
    private java.util.function.IntToLongFunction bodySeeds;
    private java.util.function.IntFunction<java.util.OptionalLong> savedBodySeeds;
    private java.util.function.Predicate<ExperienceOrb> savedEscapeOwnerGate=ignored->false;
    @FunctionalInterface interface NativeReadOwnerGate{boolean test(ExperienceOrb orb,Vec3 before,Vec3 wanted);}
    private NativeReadOwnerGate nativeReadOwnerGate=(o,b,w)->false;
    void bindNativeReadOwnerGate(NativeReadOwnerGate gate){nativeReadOwnerGate=Objects.requireNonNull(gate);}

    void bindBodySeeds(java.util.function.IntToLongFunction seeds){
        if(bodySeeds!=null||savedBodySeeds!=null||!orbs.isEmpty())throw new IllegalStateException("orb body seed source already in use");
        bodySeeds=Objects.requireNonNull(seeds);
    }
    /** Stock production receipt for canonical loaded orbs. The active
     * escape hook is separate from the constructor-only observation and
     * never affects prepareAward or the all-body fixture. */
    void bindSavedBodySeeds(java.util.function.IntFunction<java.util.OptionalLong> seeds,java.util.function.Predicate<ExperienceOrb> escapeGate){
        if(bodySeeds!=null||savedBodySeeds!=null||!orbs.isEmpty())throw new IllegalStateException("orb body seed source already in use");
        savedBodySeeds=Objects.requireNonNull(seeds);savedEscapeOwnerGate=Objects.requireNonNull(escapeGate);
    }
    Optional<Legacy.State> bodyRandomState(UUID uuid){
        var r=orbs.get(uuid);return r==null||r.savedEscapeRetired?Optional.empty():r.orb.bodyRandomState();
    }
    private void admit(Resident r){r.admission=++admission;r.pushAdmission=pushAdmission.getAsLong();r.tickOrder=r.pushAdmission;orbs.put(r.orb.uuid(),r);enter(r,r.column());}
    private void enter(Resident r,ChunkPos column){byColumn.computeIfAbsent(column,k->new TreeMap<>()).put(r.admission,r);}
    private void leave(Resident r,ChunkPos column){
        var group=byColumn.get(column);if(group==null||group.remove(r.admission)!=r)throw new IllegalStateException("orb column index changed");
        if(group.isEmpty())byColumn.remove(column);
    }
    private void remove(Resident r){destroyed.accept(r.orb.uuid());leave(r,r.column());orbs.remove(r.orb.uuid(),r);}
    /** The native query is spatial; preserve the existing whole-owner admission order here. */
    private Collection<Resident> candidates(Aabb area){
        int x0=((int)Math.floor(area.minX()-.25))>>4,x1=((int)Math.floor(area.maxX()+.25))>>4;
        int z0=((int)Math.floor(area.minZ()-.25))>>4,z1=((int)Math.floor(area.maxZ()+.25))>>4;
        if((long)(x1-x0+1)*(z1-z0+1)>64)return orbs.values();
        TreeMap<Long,Resident> only=null;ArrayList<Resident> many=null;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var group=byColumn.get(new ChunkPos(x,z));if(group==null)continue;
            if(only==null)only=group;
            else{if(many==null)many=new ArrayList<>(only.values());many.addAll(group.values());}
        }
        if(many!=null){many.sort(Comparator.comparingLong(r->r.admission));return many;}
        return only==null?List.of():only.values();
    }
    private final ResidentTurns<Resident> turns=new ResidentTurns<>();
    // Shared by the levels on one coordinator, never between servers.
    static final class Roster {
        private final Map<Integer,String> realms=new java.util.HashMap<>();
        private final Map<String,Map<Integer,ExperienceOrb.Player>> locals=new LinkedHashMap<>();
        void put(String realm,ExperienceOrb.Player player) {
            var old=realms.put(player.id(),realm);
            if(old!=null&&!realm.equals(old))locals.get(old).remove(player.id());
            locals.computeIfAbsent(realm,k->new LinkedHashMap<>()).put(player.id(),player);
        }
        void remove(String realm,int id) {
            if(realms.remove(id,realm))locals.get(realm).remove(id);
        }
        ExperienceOrb.Player retained(ExperienceOrb.Player kept) {
            var realm=realms.get(kept.id());
            var now=realm==null?null:locals.get(realm).get(kept.id());
            return now!=null&&now.object()==kept.object()?now:null;
        }
        List<ExperienceOrb.Player> in(String realm) {
            var rows=locals.get(realm);return rows==null?List.of():List.copyOf(rows.values());
        }
    }
    private Roster roster=new Roster();
    private String realm="minecraft:overworld";
    private final java.util.ArrayDeque<Pickup> collections=new java.util.ArrayDeque<>();
    private long serial;
    private final java.util.Set<ChunkPos> dirty;

    LiveExperienceOrbs(LiveItemEntities.World terrain,IntSupplier ids,Supplier<UUID> uuids,
                       java.util.Set<ChunkPos> dirty){
        this.terrain=terrain;this.ids=ids;this.uuids=uuids;this.dirty=dirty;
        if(!(terrain instanceof ExperienceOrb.World world))throw new IllegalArgumentException("missing orb physics");
        physics=world;
    }
    boolean load(CompoundTag tag,ChunkPos expected)throws IOException {
        var f=tag.children();
        if(!new StringTag("minecraft:experience_orb").equals(f.get("id")))return false;
        // Native entity_read takes both counters before ExperienceOrb.loaded can
        // reject a NaN position. A failed constructor's private RNG dies with it.
        // Keep the opaque row for repair as before; do not reserve on other kinds
        // of Java projection failure (e.g. unsupported positions or UUID shapes).
        if(bodySeeds!=null&&nativeRejectedPosition(f.get("Pos"))){
            int rejected=ids.getAsInt();if(rejected<0)throw new IOException("invalid rejected orb identity");
            bodySeeds.applyAsLong(rejected);return false;
        }
        Vec3 p=LiveItemEntities.savedPosition(f.get("Pos")),v=LiveItemEntities.savedMotion(f.get("Motion"));
        var rotation=ResidentRotation.load(f.get("Rotation"));
        UUID uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(p==null||v==null||rotation==null||uuid==null||!ChunkPos.containing(p.x(),p.z()).equals(expected))return false;
        int id=ids.getAsInt();if(id<0||orbs.containsKey(uuid))throw new IOException("duplicate or invalid orb identity");
        boolean floating=EntityNumbers.byteOr(f.get("NoGravity"),0)!=0;
        var saved=new ExperienceOrb.Saved(EntityNumbers.shortOr(f.get("Health"),5),EntityNumbers.shortOr(f.get("Age"),0),
                EntityNumbers.shortOr(f.get("Value"),0),EntityNumbers.intOr(f.get("Count"),1));
        boolean canonical=StockSavedOrbConstructor.canonical(tag);
        boolean lavaCandidate=savedBodySeeds!=null&&StockSavedOrbConstructor.canonicalLava(tag)
                &&EntityNumbers.byteOr(f.get("OnGround"),0)==0&&terrain.nativeOrbLavaShell(p,true);
        var seed=bodySeeds!=null?java.util.OptionalLong.of(bodySeeds.applyAsLong(id)):
                savedBodySeeds!=null&&(canonical||lavaCandidate)?savedBodySeeds.apply(id):java.util.OptionalLong.empty();
        // Both existing restore paths have the same position, saved UUID,
        // rotation, counts and current movement. restoreSeeded additionally
        // retains Body.made's post-UUID source for this specific constructor.
        var orb=seed.isEmpty()?ExperienceOrb.restoreAirborne(id,uuid,rotation.yaw(),p,v,saved,floating):
                ExperienceOrb.restoreSeeded(id,seed.getAsLong(),uuid,rotation.yaw(),p,v,saved,floating);
        orb.restoreGround(EntityNumbers.byteOr(f.get("OnGround"),0)!=0);
        var resident=new Resident(orb,tag,rotation.pitch());
        resident.lavaOwner=lavaCandidate&&seed.isPresent();
        var water=canonical&&savedBodySeeds!=null&&seed.isPresent()&&!resident.lavaOwner&&!orb.onGround()
                ?terrain.nativeOrbWater(p,v,true):null;
        resident.waterOwner=water!=null;
        // Do not revoke the already existing dry push candidate merely
        // because this loaded dry body has a water boundary nearby.
        resident.nativePushCandidate=canonical&&!resident.lavaOwner&&(water==null||!water.wet());
        resident.savedEscapeSeed=!resident.waterOwner&&!resident.lavaOwner&&seed.isPresent()&&savedBodySeeds!=null&&!orb.onGround()&&terrain.savedOrbEscapeCandidate(p);
        admit(resident);return true;
    }
    static boolean nativeRejectedPosition(Tag pos){
        // Numeric list partial results use the first three values. Calx's clamp
        // leaves NaN unchanged but clamps infinity. Fewer than three default
        // to the origin, so a short list never proves native rejection.
        if(!(pos instanceof ListTag list)||list.elements().size()<3
                ||list.elementType()!=5&&list.elementType()!=6)return false;
        for(int i=0;i<3;i++){
            var axis=list.elements().get(i);
            if(axis instanceof DoubleTag d&&Double.isNaN(d.value())||axis instanceof FloatTag f&&Float.isNaN(f.value()))return true;
        }
        return false;
    }
    private static Aabb awardArea(Vec3 p){return new Aabb(p.x()-.5,p.y()-.5,p.z()-.5,p.x()+.5,p.y()+.5,p.z()+.5);}
    boolean stockSlimeAwardAvailable(Vec3 position,int amount){
        var area=awardArea(position);var values=ExperienceOrb.split(amount);
        var matching=new java.util.HashSet<Long>();
        for(var holder:candidates(area)){
            var orb=holder.orb;
            if(orb.removed()||!orb.box().intersects(area)||!values.contains(orb.value()))continue;
            // Native first match is section order. In this cut a given
            // denomination and merge bucket has at most one old candidate.
            // For the repeated size-2 denomination, start with no old
            // candidate; the new first orb is the sole possible merge.
            if(java.util.Collections.frequency(values,orb.value())>1)return false;
            long key=((long)orb.value()<<32)|Integer.toUnsignedLong(Math.floorMod(orb.id(),40));
            if(!matching.add(key))return false;
        }
        return true;
    }
    void stockSlimeAward(Vec3 position,int value,int pick,java.util.function.IntToLongFunction seed,
                        java.util.function.Predicate<UUID> identity)throws IOException{
        var area=awardArea(position);
        Resident chosen=null;
        for(var holder:candidates(area)){
            var orb=holder.orb;
            if(!orb.box().intersects(area)||!orb.canMerge(pick,value))continue;
            if(chosen!=null)throw new IOException("ambiguous stock slime experience merge");
            chosen=holder;
        }
        if(chosen!=null){
            if(!chosen.orb.mergeAward(pick,value))throw new IOException("stock slime experience merge changed");
            dirty.add(chosen.column());return;
        }
        int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock slime experience ID");
        var orb=ExperienceOrb.seeded(id,seed.applyAsLong(id),position,value);
        if(!identity.test(orb.uuid()))throw new IOException("duplicate stock slime experience UUID");
        var initial=new LinkedHashMap<String,Tag>();
        initial.put("id",new StringTag("minecraft:experience_orb"));initial.put("UUID",LiveItemEntities.uuidTag(orb.uuid()));
        initial.put("Rotation",new ResidentRotation(orb.spin(),0).save());
        initial.put("Air",new ShortTag((short)300));initial.put("Fire",new ShortTag((short)-1));
        initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
        var born=new Resident(orb,new CompoundTag(initial),0);
        born.savedEscapeSeed=bodySeeds==null;
        admit(born);dirty.add(born.column());
    }
    /** Native ordinary breeding adds one new ExperienceOrb, not
     * ExperienceOrb.award's denomination split or merge. Stage this
     * exact already-owned constructor before the child publication. */
    Runnable prepareNativeBreedAward(Vec3 at,int value,java.util.function.IntToLongFunction seed,
                                    java.util.function.Predicate<UUID> identity)throws IOException{
        if(value<1||value>7)throw new IOException("invalid stock breeding experience value");
        int id=ids.getAsInt();if(id<0)throw new IOException("invalid stock breeding experience ID");
        var orb=ExperienceOrb.seeded(id,seed.applyAsLong(id),at,value);
        if(!identity.test(orb.uuid()))throw new IOException("duplicate stock breeding experience UUID");
        var initial=new LinkedHashMap<String,Tag>();
        initial.put("id",new StringTag("minecraft:experience_orb"));initial.put("UUID",LiveItemEntities.uuidTag(orb.uuid()));
        initial.put("Rotation",new ResidentRotation(orb.spin(),0).save());
        initial.put("Air",new ShortTag((short)300));initial.put("Fire",new ShortTag((short)-1));
        initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));initial.put("fall_distance",new DoubleTag(0));
        var born=new Resident(orb,new CompoundTag(initial),0);
        return ()->{admit(born);dirty.add(born.column());};
    }
    /** Stage all denominations before changing the player's inventory or life state. */
    Runnable prepareAward(Vec3 position,int amount)throws IOException {
        var at=ChunkPos.containing(position.x(),position.z());
        if(!terrain.available(at))throw new IOException("experience drop has no loaded column");
        var staged=new ArrayList<Resident>();
        var reserved=new java.util.HashSet<UUID>();
        for(int value:ExperienceOrb.split(amount)){
            int id=ids.getAsInt();UUID seed=bodySeeds==null?uuids.get():null;
            if(id<0||bodySeeds==null&&seed==null)throw new IOException("invalid orb identity");
            var orb=bodySeeds==null?new ExperienceOrb(id,seed.getLeastSignificantBits(),position,value):
                    ExperienceOrb.seeded(id,bodySeeds.applyAsLong(id),position,value);
            // The constructor owns its UUID; use that identity for the sidecar and tracking.
            UUID uuid=orb.uuid();
            if(orbs.containsKey(uuid)||!reserved.add(uuid))throw new IOException("duplicate orb UUID");
            var initial=new LinkedHashMap<String,Tag>();
            initial.put("id",new StringTag("minecraft:experience_orb"));
            initial.put("UUID",LiveItemEntities.uuidTag(uuid));
            initial.put("Rotation",new ResidentRotation(orb.spin(),0).save());
            initial.put("Air",new ShortTag((short)300));initial.put("Fire",new ShortTag((short)-1));
            initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
            initial.put("fall_distance",new DoubleTag(0));
            staged.add(new Resident(orb,new CompoundTag(initial),0));
        }
        return ()->{for(var r:staged)admit(r);if(!staged.isEmpty())dirty.add(at);};
    }
    record PushCandidate(int entity,long order,Vec3 feet,boolean eligible){}
    List<PushCandidate> nativePushCandidates(Aabb area){
        var out=new ArrayList<PushCandidate>();
        for(var r:candidates(area))if(!r.orb.removed()&&r.orb.box().intersects(area))
            out.add(new PushCandidate(r.orb.id(),r.pushAdmission,r.orb.position(),r.nativePushCandidate&&r.orb.following()==null));
        return out;
    }
    private Resident nativePushResident(int entity){
        for(var r:orbs.values())if(r.orb.id()==entity&&!r.orb.removed()&&r.nativePushCandidate&&r.orb.following()==null)return r;
        return null;
    }
    private void applyPush(Resident r,Vec3 old,Vec3 asked,LiveItemEntities.Move moved){
        var actual=moved.position().y()-old.y();
        r.orb.applyResolvedPush(moved.position(),moved.velocity(),moved.onGround(),
                moved.onGround()||Math.abs(asked.y()-actual)>1e-7,moved.support());
        movedSection(r,old);r.retireSavedEscape();dirty.add(r.column());
    }
    boolean pushNativeLid(LiveItemEntities owner,BlockPos source,int entity,Vec3 wanted){
        var r=nativePushResident(entity);if(r==null||!owner.simpleCarryResidents(r.orb.box(),wanted))return false;
        var old=r.orb.position();var from=r.column();var moved=terrain.moveResidentByLid(source,old,r.orb.velocity(),wanted,.5,.5);
        if(moved==null||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        applyPush(r,old,wanted,moved);r.pendingLidDy+=r.orb.position().y()-old.y();r.pendingLidMove=true;
        return true;
    }
    boolean pushNativePiston(LiveItemEntities owner,BlockPos source,ResidentPistonShape piston,List<Aabb> faces,int entity,int axis,int sign,long now){
        var r=nativePushResident(entity);if(r==null)return false;
        var o=r.orb;var body=o.box();double delta=0;
        for(var face:faces)if(face.intersects(body))delta=Math.max(delta,sign>0?face.hi(axis)-body.lo(axis):body.hi(axis)-face.lo(axis));
        if(delta<=0)return false;
        double amount=sign*(Math.min(delta,.5)+.01);
        var prior=r.pistonTime==now?r.pistonDeltas:new Vec3(0,0,0);
        double had=axis==0?prior.x():axis==1?prior.y():prior.z();
        double most=Math.clamp(had+amount,-.51,.51),limited=most-had;
        var next=axis==0?new Vec3(most,prior.y(),prior.z()):axis==1?new Vec3(prior.x(),most,prior.z()):new Vec3(prior.x(),prior.y(),most);
        var asked=axis==0?new Vec3(limited,0,0):axis==1?new Vec3(0,limited,0):new Vec3(0,0,limited);
        if(!owner.simpleCarryResidents(body,asked))return false;
        var old=o.position();var from=r.column();var moved=terrain.moveResidentByPiston(source,piston,old,o.velocity(),asked,.5,.5);
        if(moved==null||!from.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return false;
        r.pistonTime=now;r.pistonDeltas=next;
        if(Math.abs(limited)>(double)1e-5F)applyPush(r,old,asked,moved);
        // Separate immediate effects on the push alone, not its next own movement.
        settleFall(r,old,asked,false);terrain.finishNativeHitGround();dirty.add(from);
        return true;
    }
    private void settleFall(Resident r,Vec3 old,Vec3 requested,boolean own){
        var o=r.orb;var feet=o.position();
        var delta=new Vec3(feet.x()-old.x(),feet.y()-old.y(),feet.z()-old.z());
        boolean queued=own&&r.pendingLidMove;
        if(r.fallDistance!=0||delta.y()<0||queued){
            var body=new Aabb(old.x()-.25,old.y(),old.z()-.25,old.x()+.25,old.y()+ExperienceOrb.HEIGHT,old.z()+.25);
            var fall=queued?terrain.itemFallWithLid(body,requested,delta,r.fallDistance,o.onGround(),r.pendingLidDy,true):
                    terrain.residentFall(body,requested,delta,r.fallDistance,o.onGround());
            if(queued){r.pendingLidMove=false;r.pendingLidDy=0;}
            r.fallDistance=fall.pendingDistance();
            if(fall.landedDistance().isPresent()){
                if(r.nativePushCandidate)terrain.askNativeHitGround(o.uuid(),o.box(),feet,delta,.5F,true);
                if(physics.landed(o,EntityNumbers.intOr(r.original.children().get("Silent"),0)!=0))r.honeyLandings++;
            }
        }
    }
    void bindRoster(Roster roster,String realm){this.roster=roster;this.realm=realm;}
    void viewer(ExperienceOrb.Player player){roster.put(realm,player);}
    void forgetPlayer(int entity){roster.remove(realm,entity);}
    @FunctionalInterface interface Activate { void at(ChunkPos pos)throws IOException; }
    boolean hasResidents(){return !orbs.isEmpty();}
    Collection<Resident> residents(){return orbs.values();}
    Collection<Resident> residents(ChunkPos column){
        var rows=byColumn.get(column);return rows==null?List.of():rows.values();
    }
    // Both dispatch paths retain precisely the same captured player roster,
    // physics adapter and activation owner for one ordinary world turn.
    final class BodyTurn{
        final Set<ChunkPos> active;
        final Activate activate;
        final long gameTime;
        final List<ExperienceOrb.Player> players;
        final ExperienceOrb.World world;
        private BodyTurn(Set<ChunkPos> active,long gameTime,Activate activate){
            this.active=active;this.gameTime=gameTime;this.activate=activate;
        players=roster.in(realm);
        world=new ExperienceOrb.World(){
            public List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){return physics.blocks(area);}
            public int minimumY(){return physics.minimumY();}
            public boolean underwaterEyes(ExperienceOrb o){
                var water=orbs.get(o.uuid()).waterTurn;if(water!=null)return water.waterEyes();
                boolean wet=physics.underwaterEyes(o);if(wet){var r=orbs.get(o.uuid());if(r!=null)r.nativePushCandidate=false;}return wet;
            }
            public boolean inLavaBlock(ExperienceOrb o){
                boolean lava=physics.inLavaBlock(o);if(lava){var r=orbs.get(o.uuid());if(r!=null)r.nativePushCandidate=false;}return lava;
            }
            public float supportFriction(ExperienceOrb o,calcite.game.BlockPos p){
                float friction=physics.supportFriction(o,p);
                if(orbs.get(o.uuid()).nativeReadPrefix)terrain.finishNativeOrbReadFriction(o);
                return friction;
            }
            public float speedFactor(ExperienceOrb o,calcite.game.BlockPos p){return physics.speedFactor(o,p);}
            public float blockBounce(ExperienceOrb o,calcite.game.BlockPos p){return physics.blockBounce(o,p);}
            @Override public Vec3 savedBodyEscape(ExperienceOrb o,boolean colliding,boolean followed,Legacy random){
                var resident=orbs.get(o.uuid());if(resident==null||!resident.savedEscapeSeed)return null;
                Vec3 escape=null;
                // Native probes the moved box only after following/merges.
                // This production receipt is only the isolated, headless,
                // continuously colliding dry branch. No unsupported history
                // can later resume the same private source.
                if(colliding&&!followed&&players.isEmpty()&&savedEscapeOwnerGate.test(o)&&isolatedSavedEscape(o))
                    escape=terrain.savedOrbEscape(o,random);
                if(escape==null)resident.retireSavedEscape();
                return escape;
            }
            @Override public void applyBlockEffects(ExperienceOrb o,Vec3 old,Vec3 requested){
                physics.applyBlockEffects(o,old,requested);
                var resident=orbs.get(o.uuid());
                if(resident==null)throw new IllegalStateException("orb body is not resident");
                if(resident.lavaTurn){
                    // The full source-lava proof ensures no collision or
                    // other inside effect, and native Collector pairs one
                    // LAVA_IGNITE with one LavaHurt. Source pitch uses the
                    // actor's private constructor stream, not the bob RNG.
                    if(o.onGround()||!o.position().equals(new Vec3(old.x()+requested.x(),old.y()+requested.y(),old.z()+requested.z())))
                        throw new IllegalStateException("checked source-lava orb sweep changed");
                    resident.lavaFire=Math.max(resident.lavaFire,300);resident.lavaObserved=true;
                    boolean silent=EntityNumbers.intOr(resident.original.children().get("Silent"),0)!=0;
                    var pitch=o.nativeLavaHurt(silent);
                    if(pitch.isPresent())lavaBurnSound.accept(new ResidentIdleAmbient.Sound(LAVA_BURN,o.position(),pitch.get()));
                }
                if(resident.waterTurn!=null){
                    // Native ExperienceOrb does not record touched_water
                    // during blocks_act, unlike ItemEntity and Living.
                    // Only baseTick's entry depth clears this turn's fall,
                    // even when the actual sweep enters or exits water.
                    var end=new Vec3(old.x()+requested.x(),old.y()+requested.y(),old.z()+requested.z());
                    if(o.onGround()||resident.pendingLidMove||!end.equals(o.position()))
                        throw new IllegalStateException("changed orb water boundary sweep");
                    if(resident.waterTurn.wet())resident.fallDistance=0;
                    else{
                        double dy=o.position().y()-old.y();
                        if(dy<0)resident.fallDistance-=dy;
                    }
                    resident.waterObserved=true;return;
                }
                // Native base fluids, noCollision, move, speed and inside
                // source reads precede the existing landing event. Proof
                // uses the already resolved ordinary body; never changes it.
                resident.nativeReadPrefix=resident.nativePushCandidate&&!resident.pendingLidMove&&!resident.lavaOwner
                        &&!resident.waterOwner&&resident.lavaFire<=0&&players.isEmpty()&&o.following()==null
                        &&nativeReadOwnerGate.test(o,old,requested)&&terrain.acceptNativeOrbReadPrefix(o,old,requested,resident.fallDistance);
                // Own turn consumes any prior lid recording; piston never adds one.
                double down=Math.max(0,old.y()-o.position().y());
                boolean landed=o.onGround()&&resident.fallDistance+down>0;
                settleFall(resident,old,requested,true);
                if(resident.nativeReadPrefix&&!landed)terrain.acceptNativeSlimeRain(o.position(),.5F,false);
                // A real GroundLanding receipt already owns post-rain
                // supportFriction. Avoid a redundant source-plan allocation.
                resident.nativeReadPrefix&=!landed;
            }
            public void matchMerges(ExperienceOrb o){merge(o);}
        };
        }
        void tick(Resident r)throws IOException{
            var o=r.orb;if(o.removed()||!active.contains(r.column()))return;
            r.waterTurn=null;r.nativeReadPrefix=false;
            if(r.waterOwner){
                if(players.isEmpty()&&o.following()==null&&!o.onGround()&&!r.pendingLidMove&&savedEscapeOwnerGate.test(o)&&isolatedSavedEscape(o))
                    r.waterTurn=terrain.nativeOrbWater(o.position(),o.velocity(),false);
                // Losing the proof retires only this supplemental owner, never
                // the already-admitted ordinary orb, its merge, or player tracking.
                if(r.waterTurn==null)r.waterOwner=false;
                else{
                    if(r.waterTurn.wet()){r.fallDistance=0;r.nativePushCandidate=false;}
                    o.setVelocity(r.waterTurn.velocity());
                }
            }
            r.lavaTurn=false;
            if(r.lavaOwner){
                // No general lava, air/fire or peer transition is inferred
                // if the physical cut changes after the last certified row.
                if(lavaBurnSound==null||!players.isEmpty()||o.following()!=null||o.onGround()||o.bodyRandomState().isEmpty()
                        ||!savedEscapeOwnerGate.test(o)||!isolatedSavedEscape(o))return;
                if(!terrain.nativeOrbLavaShell(o.position(),false)){
                    // The already admitted lava owner can have exactly
                    // Health1/Fire300, including a genuine cold re-open
                    // admitted while lava is still present. What it sees
                    // now is Body.update_fluids BEFORE fire_tick and
                    // before inside effects could extinguish it. A
                    // proved non-lava shell makes this existing body
                    // expire from one on_fire pulse, never a LavaHurt
                    // or an independently admitted air/water body.
                    if(r.lavaFire==300&&o.health()==1&&r.unhurt==0&&r.portalCooldown==0&&!r.pendingLidMove
                            &&terrain.nativeOrbBurnDeparture(o.position(),o.velocity())){
                        r.lavaFire--;
                        o.nativeTerminalBurnDeparture();
                        dirty.add(r.column());
                        terrain.finishNativeHitGround();
                    }
                    return;
                }
                // Native baseTick observes source lava before fire_tick,
                // which counts down without the out-of-lava burn pulse.
                if(r.lavaFire>0)r.lavaFire--;
                r.lavaTurn=true;
            }
            var from=r.column();var before=o.position();
            // Only a real own orb tick advances the common and base ticks.
            if(r.unhurt>0)r.unhurt--;if(r.portalCooldown>0)r.portalCooldown--;
            o.tick(world,gameTime,players,roster::retained);terrain.finishNativeHitGround();var to=r.column();movedSection(r,before);
            if(!from.equals(to)){
                if(!terrain.available(to))throw new IOException("orb entered unavailable column");
                activate.at(to);leave(r,from);enter(r,to);
            }
            dirty.add(from);dirty.add(to);
        }
    }
    List<Resident> captureTurns(List<ChunkPos> relisted){
        return turns.snapshot(orbs,relisted,Resident::column,o->ResidentTurns.section(o.orb.position().y()));
    }
    BodyTurn prepareBodyTurn(Set<ChunkPos> active,long gameTime,Activate activate){
        return new BodyTurn(active,gameTime,activate);
    }
    void tick(Collection<ChunkPos> ticking,List<ChunkPos> relisted,long gameTime,Activate activate)throws IOException {
        if(orbs.isEmpty())return;
        var turn=prepareBodyTurn(Set.copyOf(ticking),gameTime,activate);
        for(var r:captureTurns(relisted))turn.tick(r);
        retireRemoved();
    }
    void retireRemoved(){
        // During an orb's turn, taking one in only marks it removed. Retire after iteration.
        var retired=orbs.values().iterator();
        while(retired.hasNext()){var r=retired.next();if(r.orb.removed()){destroyed.accept(r.orb.uuid());leave(r,r.column());retired.remove();}}
    }
    private boolean isolatedSavedEscape(ExperienceOrb orb){
        var area=orb.box().inflate(2,2,2);
        for(var r:candidates(area))if(r.orb!=orb&&!r.orb.removed()&&area.intersects(r.orb.box()))return false;
        return true;
    }
    private void retireSavedEscape(ExperienceOrb orb){var r=orbs.get(orb.uuid());if(r!=null)r.retireSavedEscape();}
    private void merge(ExperienceOrb into){
        var area=into.box().inflate(.5,.5,.5);
        for(var r:candidates(area)){
            var other=r.orb;if(other==into||other.removed()||!area.intersects(other.box()))continue;
            if(into.takeIn(other)){retireSavedEscape(into);r.retireSavedEscape();dirty.add(r.column());var p=into.position();dirty.add(ChunkPos.containing(p.x(),p.z()));}
        }
    }
    /** Take one member of a stack of orbs, as the player's contact turn does. */
    java.util.Optional<View> pickup(Aabb contact,int collector){
        var found=orbs.values().stream().filter(r->!r.orb.removed()&&contact.intersects(r.orb.box())).toList();
        if(found.isEmpty())return java.util.Optional.empty();
        var r=found.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(found.size()));
        var view=view(r);r.retireSavedEscape();r.orb.consumeOne();dirty.add(r.column());
        collections.addLast(new Pickup(++serial,view.uuid(),view.entity(),collector));
        if(collections.size()>4096)collections.removeFirst();
        if(r.orb.removed())remove(r);
        return java.util.Optional.of(view);
    }
    List<Pickup> collections(){return List.copyOf(collections);}
    private static LiveItemEntities.EntityState pluginState(Resident r){
        var o=r.orb;
        return new LiveItemEntities.EntityState(o.id(),o.uuid(),"minecraft:experience_orb",o.position(),o.velocity(),
                o.spin(),r.pitch,0,o.onGround()?1:0);
    }
    LiveItemEntities.EntityState pluginState(int id){
        for(var r:orbs.values())if(r.orb.id()==id&&!r.orb.removed())return pluginState(r);
        return null;
    }
    void pluginStates(java.util.function.Predicate<Vec3> inside,List<LiveItemEntities.EntityState> out){
        for(var r:orbs.values())if(!r.orb.removed()&&inside.test(r.orb.position()))out.add(pluginState(r));
    }
    CompoundTag pluginSave(int id,UUID expected){
        var r=orbs.get(expected);
        return r==null||r.orb.id()!=id||r.orb.removed()?null:r.save();
    }
    java.util.OptionalLong selectorCount(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        long count=0;
        var bounds=area==null?null:area.box();
        for(var r:bounds==null?orbs.values():candidates(bounds)){
            if(r.orb.removed()||!accessible.contains(r.column())||area!=null&&!area.matches(r.orb.position(),r.orb.box()))continue;
            int match=tests.match(r.selectorTags,r.orb.uuid());if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }
    List<View> views(){return orbs.values().stream().filter(r->!r.orb.removed()).map(LiveExperienceOrbs::view).toList();}
    private static View view(Resident resident){
        var o=resident.orb;
        return new View(o.id(),o.uuid(),o.position(),o.velocity(),o.spin(),resident.pitch,o.onGround(),o.value(),o.noGravity(),
                resident.honeyLandings);
    }
    List<CompoundTag> save(ChunkPos column){var group=byColumn.get(column);return group==null?List.of():group.values().stream().map(Resident::save).toList();}
    void unload(ChunkPos pos){var group=byColumn.remove(pos);if(group!=null)for(var r:group.values())orbs.remove(r.orb.uuid(),r);}
}

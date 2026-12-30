package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom.Legacy;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.IntToLongFunction;

/** Retained ordinary stationary arrows, bounded first contact and support-loss vertical flight, not general flight or pickup. */
final class LiveEmbeddedArrows {
    private java.util.function.Consumer<java.util.UUID> destroyed=ignored->{};
    void bindDestroyedBodies(java.util.function.Consumer<java.util.UUID> sink){destroyed=java.util.Objects.requireNonNull(sink);}

    private static final int LIFE=1200;
    private static final long GONE_TICKS=100;
    private static final Set<String> FIELDS=Set.of("id","UUID","Owner","HasBeenShot","LeftOwner","Pos","Motion","Rotation",
        "life","shake","inGround","inBlockState","pickup","damage","crit","PierceLevel","SoundEvent","item",
        "fall_distance","Fire","Air","OnGround","Invulnerable","PortalCooldown");
    private static final StringTag TYPE=new StringTag("minecraft:arrow");
    static final StringTag STONE=new StringTag("minecraft:stone");
    private static final CompoundTag STONE_ROW=new CompoundTag(Map.of("id",STONE));
    static boolean stoneState(Tag state){return STONE.equals(state)||STONE_ROW.equals(state);}
    private static final CompoundTag ITEM=new CompoundTag(Map.of("id",TYPE,"count",new IntTag(1)));
    record View(int entity,UUID uuid,Vec3 position,int life,int shake){}
    record Presentation(int entity,UUID uuid,UUID owner,Vec3 position,byte yaw,byte pitch,long updates){}
    record ResponsibleSource(int entity,UUID uuid,UUID owner,UUID responsible){}
    private record Gone(ResponsibleSource source,long time,Vec3 position){}
    private static final class Arrow {
        final int entity; final UUID uuid,owner;Vec3 pos,motion;CompoundTag original;final Legacy body;boolean flying,released;
        int life,shake;long trackerTurns,updates;
        double fallDistance;
        ResidentRotation rotation;
        Arrow(int entity,UUID uuid,UUID owner,Vec3 pos,CompoundTag root,int life,int shake,Legacy body,Vec3 motion,boolean flying){
            this.entity=entity;this.uuid=uuid;this.owner=owner;this.pos=pos;this.original=root;this.life=life;this.shake=shake;this.body=body;this.motion=motion;this.flying=flying;
            var turn=ResidentRotation.load(root.children().get("Rotation"));
            rotation=turn;fallDistance=((DoubleTag)root.children().get("fall_distance")).value();
        }
        ChunkPos column(){return ChunkPos.containing(pos.x(),pos.z());}
        View view(){return new View(entity,uuid,pos,life,shake);}
        Presentation presentation(){return new Presentation(entity,uuid,owner,pos,pack(rotation.yaw()),pack(rotation.pitch()),updates);}
        ResponsibleSource source(){return new ResponsibleSource(entity,uuid,owner,owner);}
        CompoundTag save(){
            var fields=new LinkedHashMap<>(original.children());
            fields.put("life",new ShortTag((short)life));fields.put("shake",new ByteTag((byte)shake));
            fields.put("fall_distance",new DoubleTag(fallDistance));
            return new CompoundTag(fields);
        }
    }
    private final LiveItemEntities.World world;
    private final IntSupplier ids;
    private final Set<ChunkPos> dirty;
    private final Map<UUID,Arrow> rows=new LinkedHashMap<>();
    private final List<Gone> gone=new ArrayList<>();
    private record Land(UUID uuid,Vec3 at,float pitch,LiveItemEntities.ArrowLandPost post){}
    private final ArrayDeque<Land> pendingLand=new ArrayDeque<>();
    private final ResidentTurns<Arrow> turns=new ResidentTurns<>();
    private IntToLongFunction seeds;
    private java.util.function.IntFunction<OptionalLong> stationarySeeds;
    LiveEmbeddedArrows(LiveItemEntities.World world,IntSupplier ids,Set<ChunkPos> dirty){
        this.world=world;this.ids=ids;this.dirty=dirty;
    }
    void bindBodySeeds(IntToLongFunction seeds){
        if(this.seeds!=null||stationarySeeds!=null||!rows.isEmpty())throw new IllegalStateException("arrow body seed source in use");
        this.seeds=Objects.requireNonNull(seeds);
    }
    /** Stationary saved roots and their positively held released vertical
     * continuation share the existing constructor receipt. General flight remains disabled. */
    void bindStationarySeeds(java.util.function.IntFunction<OptionalLong> seeds){
        if(this.seeds!=null||stationarySeeds!=null||!rows.isEmpty())throw new IllegalStateException("arrow body seed source in use");
        stationarySeeds=Objects.requireNonNull(seeds);
    }
    Optional<Legacy.State> bodyRandomState(UUID uuid){
        var row=rows.get(uuid);return row==null||row.body==null?Optional.empty():Optional.of(row.body.snapshot());
    }
    private static byte pack(float angle){return (byte)Math.floor(angle*256F/360F);}
    private static boolean byteValue(Map<String,Tag> f,String key,int n){return new ByteTag((byte)n).equals(f.get(key));}
    private static boolean optionalByte(Map<String,Tag> f,String key,int n){return !f.containsKey(key)||byteValue(f,key,n);}
    boolean load(CompoundTag root,ChunkPos column,boolean soleRoot,boolean seedOwned)throws IOException{
        var f=root.children();
        if(!TYPE.equals(f.get("id"))||!FIELDS.containsAll(f.keySet())||
                (!byteValue(f,"inGround",1)&&!byteValue(f,"inGround",0))||!byteValue(f,"HasBeenShot",1)||
                !optionalByte(f,"LeftOwner",1)||!byteValue(f,"pickup",0)||
                !byteValue(f,"crit",0)||!byteValue(f,"PierceLevel",0)||
                !new StringTag("minecraft:entity.arrow.hit").equals(f.get("SoundEvent"))||
                !ITEM.equals(f.get("item"))||!new DoubleTag(2.).equals(f.get("damage"))||
                !(f.get("life") instanceof ShortTag life)||life.value()<0||
                !(f.get("shake") instanceof ByteTag shake)||
                !byteValue(f,"OnGround",0)||!byteValue(f,"Invulnerable",0)||
                !new ShortTag((short)0).equals(f.get("Fire"))||!new ShortTag((short)300).equals(f.get("Air"))||
                !new IntTag(0).equals(f.get("PortalCooldown"))||!(f.get("fall_distance") instanceof DoubleTag fall)
                ||!Double.isFinite(fall.value())||fall.value()<0||Double.doubleToRawLongBits(fall.value())==Long.MIN_VALUE)return false; // retained ordinary source history
        var state=f.get("inBlockState");
        boolean flying=byteValue(f,"inGround",0);
        boolean stone=stoneState(state);
        boolean released=flying&&stone;
        if(flying&&!released&&fall.value()!=0)return false;
        if(flying?state!=null&&!released:state==null||!stone&&f.containsKey("Owner"))return false;
        if(!(f.get("Pos") instanceof ListTag pv)||pv.elementType()!=6||pv.elements().size()!=3||
                !(f.get("Motion") instanceof ListTag mv)||mv.elementType()!=6||mv.elements().size()!=3||
                !(f.get("Rotation") instanceof ListTag rv)||rv.elementType()!=5||rv.elements().size()!=2||
                !(rv.elements().get(0) instanceof FloatTag yaw)||!(rv.elements().get(1) instanceof FloatTag pitch)||
                !Float.isFinite(yaw.value())||Math.abs(yaw.value())>=360f||
                !Float.isFinite(pitch.value())||Math.abs(pitch.value())>90f)return false;
        var pos=LiveItemEntities.savedPosition(f.get("Pos"));
        var motion=LiveItemEntities.savedPosition(mv);
        var uuid=LiveItemEntities.uuid(f.get("UUID"));var owner=LiveItemEntities.uuid(f.get("Owner"));
        if(pos==null||motion==null||uuid==null||
                f.containsKey("Owner")&&owner==null||
                pos.y()<world.minY()||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return false;
        boolean releaseSeed=seedOwned&&(seeds!=null||stationarySeeds!=null);
        if(released){
            if(!soleRoot||!releaseSeed||life.value()!=0||Byte.toUnsignedInt(shake.value())>7||owner!=null&&!byteValue(f,"LeftOwner",1)||!world.releasedArrowAdmission(pos,motion,false))return false;
        }else if(flying){
            if(!soleRoot||seeds==null||life.value()!=0||shake.value()!=0||!byteValue(f,"LeftOwner",1)||
                    pitch.value()!=ResidentRotation.direction(motion.y(),Math.sqrt(motion.x()*motion.x()+motion.z()*motion.z()))||
                    yaw.value()!=ResidentRotation.direction(motion.x(),motion.z())||
                    world.firstArrowBlockHit(pos,motion,owner==null)==null)return false;
        }else if(motion.x()!=0.||motion.y()!=0.||motion.z()!=0.||!world.embeddedArrowContact(pos,state)
                &&!(stone&&(owner==null||byteValue(f,"LeftOwner",1))&&soleRoot&&releaseSeed&&Byte.toUnsignedInt(shake.value())<=7&&world.releasedArrowAdmission(pos,motion,true)))return false;
        int entity=ids.getAsInt();if(entity<0||rows.containsKey(uuid))throw new IOException("duplicate arrow identity");
        var seed=seeds!=null?OptionalLong.of(seeds.applyAsLong(entity)):
                (!flying||released)&&stationarySeeds!=null?stationarySeeds.apply(entity):OptionalLong.empty();
        var body=seed.isPresent()?new Legacy(seed.getAsLong()):null;
        if(body!=null)ResidentBodyRandom.uuid(body); // Native constructor UUID draw, saved UUID then replaces it.
        if(released&&body==null)throw new IllegalStateException("released arrow lost its checked constructor receipt");
        var arrow=new Arrow(entity,uuid,owner,pos,root,life.value(),Byte.toUnsignedInt(shake.value()),body,motion,flying);
        arrow.released=released;rows.put(uuid,arrow);return true;
    }
    void tick(Collection<ChunkPos> ticking,List<ChunkPos> relisted,long time,
              java.util.function.Predicate<calcite.game.BlockPos> clear,
              java.util.function.Predicate<calcite.game.BlockPos> releaseClear,
              java.util.function.Predicate<LiveItemEntities.ProjectileImpact> impactGate){
        if(rows.isEmpty())return;
        for(var arrow:turns.snapshot(rows,relisted,Arrow::column,a->ResidentTurns.section(a.pos.y()))){
            if(!ticking.contains(arrow.column()))continue;
            if(arrow.flying){
                if(arrow.released){tickReleased(arrow,time,releaseClear,impactGate);continue;}
                var hit=world.firstArrowBlockHit(arrow.pos,arrow.motion,arrow.owner==null);
                if(hit==null||!clear.test(hit.block()))continue;
                var p=hit.point();double back=(double).05F;
                var landed=new Vec3(p.x()-Math.signum(arrow.motion.x())*back,p.y()-Math.signum(arrow.motion.y())*back,
                        p.z()-Math.signum(arrow.motion.z())*back);
                var proposed=world.prepareArrowLand(hit,arrow.uuid,arrow.owner,time);
                if(proposed.isEmpty()||!world.embeddedArrowContact(landed,proposed.get().struckState())||
                        !impactGate.test(new LiveItemEntities.ProjectileImpact(arrow.entity,arrow.uuid,null,hit.block())))continue;
                // Existing native-style cancellation authority can change
                // geometry. Re-prove after the callback before mutation.
                if(!hit.equals(world.firstArrowBlockHit(arrow.pos,arrow.motion,arrow.owner==null))||!clear.test(hit.block())||
                        !world.embeddedArrowContact(landed,proposed.get().struckState()))continue;
                var post=world.prepareArrowLand(hit,arrow.uuid,arrow.owner,time);
                if(post.isEmpty()||!post.equals(proposed))continue;
                var f=new LinkedHashMap<>(arrow.original.children());
                f.put("Pos",new ListTag(6,List.of(new DoubleTag(landed.x()),new DoubleTag(landed.y()),new DoubleTag(landed.z()))));
                f.put("Motion",new ListTag(6,List.of(new DoubleTag(0.),new DoubleTag(0.),new DoubleTag(0.))));
                f.put("inGround",new ByteTag((byte)1));f.put("inBlockState",post.get().struckState());
                // Native step_acts runs to the actual ray point before
                // hit_block backs away by .05; inGround is not OnGround.
                accumulateFall(arrow,p.y()-arrow.pos.y());
                arrow.pos=landed;arrow.motion=new Vec3(0,0,0);arrow.original=new CompoundTag(f);arrow.flying=false;
                arrow.shake=7;dirty.add(arrow.column());
                float pitch=1.2F/(arrow.body.nextFloat()*.2F+.9F);
                if(!post.get().needsCommit())world.ordinaryArrowHitSound(landed,pitch);
                else pendingLand.addLast(new Land(arrow.uuid,landed,pitch,post.get()));
                // Native first hit sets shake7 after its initial shake check;
                // it does not run the in-ground lifespan branch this turn.
                arrow.trackerTurns++;arrow.updates++;
                continue;
            }
            if(!world.embeddedArrowContact(arrow.pos,arrow.original.children().get("inBlockState"))){
                // Native in-ground branch: shake counts down before
                // shouldFall; startFalling consumes three draws, resets life,
                // and returns without drag/gravity until the following tick.
                if((arrow.owner==null||byteValue(arrow.original.children(),"LeftOwner",1))&&arrow.body!=null&&arrow.shake<=7&&stoneState(arrow.original.children().get("inBlockState"))
                        &&releaseClear.test(at(arrow.pos))&&world.releasedArrowStep(arrow.pos,arrow.motion,true)!=null){
                    if(arrow.shake>0)arrow.shake--;
                    var v=arrow.motion;arrow.motion=new Vec3(v.x()*(double)(arrow.body.nextFloat()*.2F),
                            v.y()*(double)(arrow.body.nextFloat()*.2F),v.z()*(double)(arrow.body.nextFloat()*.2F));
                    arrow.life=0;arrow.flying=arrow.released=true;
                    // Entry was inGround: stationary inside/rain, no
                    // tick_end, no gravity or another fluid pass.
                    world.acceptNativeArrowBodyReads(arrow.pos,arrow.motion,null,arrow.pos,true,false);
                    storePose(arrow,false);dirty.add(arrow.column());
                }
                continue;
            }
            // AbstractArrow.tick order: shake first, then life and removal.
            if(arrow.shake>0)arrow.shake--;
            arrow.life++;dirty.add(arrow.column());
            if(stoneState(arrow.original.children().get("inBlockState"))&&releaseClear.test(at(arrow.pos)))
                world.acceptNativeArrowBodyReads(arrow.pos,arrow.motion,null,arrow.pos,true,arrow.life>=LIFE);
            if(arrow.life>=LIFE){
                destroyed.accept(arrow.uuid);rows.remove(arrow.uuid);
                if(arrow.owner!=null){
                    if(!gone.isEmpty()&&gone.getLast().time()!=time)gone.removeIf(g->time-g.time()>=GONE_TICKS);
                    gone.add(new Gone(arrow.source(),time,arrow.pos));
                }
            }else if(arrow.trackerTurns++%20==0){
                // Tracker.of_arrow always emits PosRot at an interval even
                // with zero displacement and unchanged angles.
                arrow.updates++;
            }
        }
    }
    private static calcite.game.BlockPos at(Vec3 p){return new calcite.game.BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static float lerp(float from,float to){
        while(to-from< -180F)from-=360F;
        while(to-from>=180F)from+=360F;
        return from+.2F*(to-from);
    }
    private static void accumulateFall(Arrow arrow,double dy){
        if(dy<0)arrow.fallDistance-=dy;
    }
    private static void storePose(Arrow arrow,boolean inGround){
        var f=new LinkedHashMap<>(arrow.original.children());f.put("Pos",vector(arrow.pos));f.put("Motion",vector(arrow.motion));
        f.put("Rotation",arrow.rotation.save());f.put("inGround",new ByteTag((byte)(inGround?1:0)));
        if(inGround||arrow.released&&arrow.motion.y()!=0)f.put("LeftOwner",new ByteTag((byte)1));
        arrow.original=new CompoundTag(f);
    }
    private void tickReleased(Arrow arrow,long time,java.util.function.Predicate<calcite.game.BlockPos> clear,
                              java.util.function.Predicate<LiveItemEntities.ProjectileImpact> impactGate){
        if(arrow.body==null||arrow.owner!=null&&!byteValue(arrow.original.children(),"LeftOwner",1)||!clear.test(at(arrow.pos)))return;
        var hit=world.releasedArrowStep(arrow.pos,arrow.motion,false);
        if(hit==null)return;
        LiveItemEntities.ArrowLandPost post=null;
        var v=arrow.motion;var rotation=new ResidentRotation(lerp(arrow.rotation.yaw(),ResidentRotation.direction(v.x(),v.z())),
                lerp(arrow.rotation.pitch(),ResidentRotation.direction(v.y(),Math.sqrt(v.x()*v.x()+v.z()*v.z()))));
        Vec3 next=hit.point();
        if(!hit.missed()){
            next=new Vec3(next.x()-Math.signum(v.x())*(double).05F,next.y()-Math.signum(v.y())*(double).05F,next.z()-Math.signum(v.z())*(double).05F);
            var receipt=world.prepareReleasedArrowLand(hit,arrow.uuid,arrow.owner,time);
            if(receipt.isEmpty()||receipt.get().target()!=null||!world.embeddedArrowContact(next,receipt.get().struckState())
                    ||!impactGate.test(new LiveItemEntities.ProjectileImpact(arrow.entity,arrow.uuid,null,hit.block())))return;
            if(!clear.test(hit.block())||!hit.equals(world.releasedArrowStep(arrow.pos,v,false))
                    ||!world.embeddedArrowContact(next,receipt.get().struckState())||!world.prepareReleasedArrowLand(hit,arrow.uuid,arrow.owner,time).equals(receipt))return;
            post=receipt.get();
        }
        if(arrow.shake>0)arrow.shake--;
        world.acceptNativeArrowBodyReads(arrow.pos,v,hit,next,false,false);
        accumulateFall(arrow,hit.point().y()-arrow.pos.y());
        arrow.pos=next;arrow.rotation=rotation;
        if(post!=null){
            arrow.motion=new Vec3(0,0,0);arrow.shake=7;arrow.flying=arrow.released=false;
            var f=new LinkedHashMap<>(arrow.original.children());f.put("inBlockState",post.struckState());arrow.original=new CompoundTag(f);
        }else arrow.motion=new Vec3(v.x()*(double).99F,v.y()*(double).99F-.05,v.z()*(double).99F);
        storePose(arrow,post!=null);dirty.add(arrow.column());arrow.trackerTurns++;arrow.updates++;
        if(post!=null){
            float pitch=1.2F/(arrow.body.nextFloat()*.2F+.9F);
            if(post.needsCommit())pendingLand.addLast(new Land(arrow.uuid,next,pitch,post));
            else world.ordinaryArrowHitSound(next,pitch);
        }
    }
    boolean pendingLands(){return !pendingLand.isEmpty();}
    void publishLands()throws IOException{
        while(!pendingLand.isEmpty()){
            var land=pendingLand.getFirst();var arrow=rows.get(land.uuid);
            if(arrow==null||arrow.flying||!arrow.pos.equals(land.at))
                throw new IOException("durable arrow source owner changed before its landing receipt");
            // The entity sidecar has already committed. The checked target
            // pulse or listener row writes once, before outward hit feedback.
            // A refused terrain write keeps this exact receipt.
            world.commitArrowLand(land.post);
            pendingLand.removeFirst();
            world.ordinaryArrowHitSound(land.at,land.pitch);
        }
    }
    int count(){return rows.size();}
    java.util.OptionalLong selectorCount(Set<ChunkPos> accessible,StockSelectorTags.Tests tests,StockResidentSelectorArea area){
        long count=0;
        for(var body:rows.values()){
            if(!accessible.contains(body.column()))continue;
            var p=body.pos;
            var box=new calcite.game.Aabb(p.x()-.25,p.y(),p.z()-.25,p.x()+.25,p.y()+.5,p.z()+.25);
            if(area!=null&&!area.matches(p,box))continue;
            int match=tests.match(StockSelectorTags.read(body.original),body.uuid);if(match<0)return java.util.OptionalLong.empty();count+=match;
        }
        return java.util.OptionalLong.of(count);
    }
    List<CompoundTag> save(ChunkPos column){
        return rows.values().stream().filter(a->a.column().equals(column)).map(Arrow::save).toList();
    }
    boolean pendingLandAt(ChunkPos column){
        for(var land:pendingLand)if(ChunkPos.containing(land.at.x(),land.at.z()).equals(column))return true;
        return false;
    }
    void unload(ChunkPos column){
        if(pendingLandAt(column))throw new IllegalStateException("arrow landing receipt still held");
        rows.values().removeIf(a->a.column().equals(column));
    }
    List<View> views(){return rows.values().stream().map(Arrow::view).toList();}
    List<Presentation> presentations(Vec3 viewer,double range,java.util.function.Predicate<ChunkPos> sent,
                                     java.util.function.Predicate<ChunkPos> listed){
        var out=new ArrayList<Presentation>();double limit=range*range;
        for(var a:rows.values()){
            double dx=a.pos.x()-viewer.x(),dz=a.pos.z()-viewer.z();
            var column=a.column();
            if(!a.flying&&dx*dx+dz*dz<=limit&&sent.test(column)&&listed.test(column)&&world.embeddedArrowContact(a.pos,a.original.children().get("inBlockState")))
                out.add(a.presentation());
        }
        return List.copyOf(out);
    }
    int entityId(UUID uuid){var a=rows.get(uuid);return a==null||a.flying?0:a.entity;}
    boolean sourceContact(UUID uuid,Vec3 center,long time){
        var arrow=rows.get(uuid);
        if(arrow!=null&&!arrow.flying&&world.embeddedArrowContact(arrow.pos,arrow.original.children().get("inBlockState")))return overlapsHitBlock(arrow.pos,center);
        for(var g:gone)if(g.source.uuid().equals(uuid)&&time-g.time()<GONE_TICKS)
            return overlapsHitBlock(g.position,center);
        return false;
    }
    private static boolean overlapsHitBlock(Vec3 p,Vec3 center){
        double x=Math.floor(center.x()),y=Math.floor(center.y()),z=Math.floor(center.z());
        return center.x()==x+.5&&center.y()==y+.5&&center.z()==z+.5&&
                p.x()+.06>x&&p.x()-.06<x+1.&&p.y()+.06>y&&p.y()-.06<y+1.&&
                p.z()+.06>z&&p.z()-.06<z+1.;
    }
    List<ResponsibleSource> responsibleSources(long time,Set<UUID> online){
        Objects.requireNonNull(online);
        var out=new ArrayList<ResponsibleSource>();
        for(var row:rows.values())if(!row.flying&&row.owner!=null&&online.contains(row.owner)&&world.embeddedArrowContact(row.pos,row.original.children().get("inBlockState")))out.add(row.source());
        for(var g:gone)if(time-g.time()<GONE_TICKS&&online.contains(g.source().owner()))out.add(g.source());
        return List.copyOf(out);
    }
}

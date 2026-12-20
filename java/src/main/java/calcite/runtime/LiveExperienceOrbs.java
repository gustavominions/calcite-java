package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Experience residents sharing the loose-item entity sidecar owner. */
final class LiveExperienceOrbs {
    record View(int entity,UUID uuid,Vec3 position,Vec3 velocity,float yaw,boolean ground,int value) {}
    record Pickup(long serial,UUID uuid,int entity,int collector) {}
    private record Resident(ExperienceOrb orb,CompoundTag original) {
        ChunkPos column(){var p=orb.position();return ChunkPos.containing(p.x(),p.z());}
        CompoundTag save(){
            var fields=new LinkedHashMap<String,Tag>(original.children());
            orb.saveMotionFields(fields);orb.saveTickFields(fields);
            fields.put("OnGround",new ByteTag((byte)(orb.onGround()?1:0)));
            return new CompoundTag(fields);
        }
    }
    private final LiveItemEntities.World terrain;
    private final ExperienceOrb.World physics;
    private final IntSupplier ids;
    private final Supplier<UUID> uuids;
    private final Map<UUID,Resident> orbs=new LinkedHashMap<>();
    private final ResidentTurns<Resident> turns=new ResidentTurns<>();
    private final Map<UUID,ExperienceOrb.Player> viewers=new LinkedHashMap<>();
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
        Vec3 p=LiveItemEntities.vector(f.get("Pos")),v=LiveItemEntities.vector(f.get("Motion"));
        UUID uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(p==null||v==null||uuid==null||!ChunkPos.containing(p.x(),p.z()).equals(expected))return false;
        int id=ids.getAsInt();if(id<0||orbs.containsKey(uuid))throw new IOException("duplicate or invalid orb identity");
        float yaw=f.get("Rotation") instanceof ListTag r&&!r.elements().isEmpty()
                &&r.elements().getFirst() instanceof FloatTag n?n.value():0;
        boolean floating=f.get("NoGravity") instanceof ByteTag b&&b.value()!=0;
        var orb=ExperienceOrb.restoreAirborne(id,uuid,yaw,p,v,new ExperienceOrb.Saved(
                (short)number(f.get("Health"),5),(short)number(f.get("Age"),0),
                (short)number(f.get("Value"),0),number(f.get("Count"),1)),floating);
        orb.restoreGround(f.get("OnGround") instanceof ByteTag b&&b.value()!=0);
        orbs.put(uuid,new Resident(orb,tag));return true;
    }
    /** Stage all denominations before changing the player's inventory or life state. */
    Runnable prepareAward(Vec3 position,int amount)throws IOException {
        var at=ChunkPos.containing(position.x(),position.z());
        if(!terrain.available(at))throw new IOException("experience drop has no loaded column");
        var staged=new ArrayList<Resident>();
        var reserved=new java.util.HashSet<UUID>();
        for(int value:ExperienceOrb.split(amount)){
            int id=ids.getAsInt();UUID seed=uuids.get();
            if(id<0||seed==null)throw new IOException("invalid orb identity");
            var orb=new ExperienceOrb(id,seed.getLeastSignificantBits(),position,value);
            // The constructor owns its UUID; use that identity for the sidecar and tracking.
            UUID uuid=orb.uuid();
            if(orbs.containsKey(uuid)||!reserved.add(uuid))throw new IOException("duplicate orb UUID");
            var initial=new LinkedHashMap<String,Tag>();
            initial.put("id",new StringTag("minecraft:experience_orb"));
            initial.put("UUID",LiveItemEntities.uuidTag(uuid));
            initial.put("Rotation",new ListTag(5,List.of(new FloatTag(orb.spin()),new FloatTag(0))));
            initial.put("Air",new ShortTag((short)300));initial.put("Fire",new ShortTag((short)-1));
            initial.put("Invulnerable",new ByteTag((byte)0));initial.put("PortalCooldown",new IntTag(0));
            initial.put("fall_distance",new DoubleTag(0));
            staged.add(new Resident(orb,new CompoundTag(initial)));
        }
        return ()->{for(var r:staged)orbs.put(r.orb.uuid(),r);if(!staged.isEmpty())dirty.add(at);};
    }
    void viewer(UUID key,ExperienceOrb.Player player){viewers.put(key,player);}
    void forgetPlayer(int entity){viewers.values().removeIf(player->player.id()==entity);}
    @FunctionalInterface interface Activate { void at(ChunkPos pos)throws IOException; }
    void tick(Collection<ChunkPos> ticking,List<ChunkPos> relisted,long gameTime,Activate activate)throws IOException {
        var active=java.util.Set.copyOf(ticking);
        var players=List.copyOf(viewers.values());viewers.clear();
        var world=new ExperienceOrb.World(){
            public List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){return physics.blocks(area);}
            public int minimumY(){return physics.minimumY();}
            public boolean underwaterEyes(ExperienceOrb o){return physics.underwaterEyes(o);}
            public boolean inLavaBlock(ExperienceOrb o){return physics.inLavaBlock(o);}
            public float supportFriction(ExperienceOrb o,calcite.game.BlockPos p){return physics.supportFriction(o,p);}
            public float speedFactor(ExperienceOrb o,calcite.game.BlockPos p){return physics.speedFactor(o,p);}
            public float blockBounce(ExperienceOrb o,calcite.game.BlockPos p){return physics.blockBounce(o,p);}
            public void applyBlockEffects(ExperienceOrb o,Vec3 old){physics.applyBlockEffects(o,old);}
            public void matchMerges(ExperienceOrb o){merge(o);}
        };
        for(var r:turns.snapshot(orbs,relisted,Resident::column,o->ResidentTurns.section(o.orb.position().y()))){
            var o=r.orb;if(o.removed()||!active.contains(r.column()))continue;
            var from=r.column();o.tick(world,gameTime,players,List.of());var to=r.column();
            if(!from.equals(to)){
                if(!terrain.available(to))throw new IOException("orb entered unavailable column");
                activate.at(to);
            }
            dirty.add(from);dirty.add(to);
        }
        orbs.values().removeIf(r->r.orb.removed());
    }
    private void merge(ExperienceOrb into){
        for(var r:List.copyOf(orbs.values())){
            var other=r.orb;if(other==into||other.removed()||!into.box().inflate(.5,.5,.5).intersects(other.box()))continue;
            if(into.takeIn(other)){dirty.add(r.column());var p=into.position();dirty.add(ChunkPos.containing(p.x(),p.z()));}
        }
    }
    /** Take one member of a stack of orbs, as the player's contact turn does. */
    java.util.Optional<View> pickup(Aabb contact,int collector){
        var found=orbs.values().stream().filter(r->!r.orb.removed()&&contact.intersects(r.orb.box())).toList();
        if(found.isEmpty())return java.util.Optional.empty();
        var r=found.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(found.size()));
        var view=view(r.orb);r.orb.consumeOne();dirty.add(r.column());
        collections.addLast(new Pickup(++serial,view.uuid(),view.entity(),collector));
        if(collections.size()>4096)collections.removeFirst();
        if(r.orb.removed())orbs.remove(r.orb.uuid());
        return java.util.Optional.of(view);
    }
    List<Pickup> collections(){return List.copyOf(collections);}
    List<View> views(){return orbs.values().stream().filter(r->!r.orb.removed()).map(r->view(r.orb)).toList();}
    private static View view(ExperienceOrb o){return new View(o.id(),o.uuid(),o.position(),o.velocity(),o.spin(),o.onGround(),o.value());}
    List<CompoundTag> save(ChunkPos column){return orbs.values().stream().filter(r->r.column().equals(column))
            .map(Resident::save).toList();}
    void unload(ChunkPos pos){orbs.values().removeIf(r->r.column().equals(pos));}
    private static int number(Tag t,int fallback){
        return switch(t){case ByteTag n -> n.value();case ShortTag n -> n.value();
            case IntTag n -> n.value();default -> fallback;};
    }
}

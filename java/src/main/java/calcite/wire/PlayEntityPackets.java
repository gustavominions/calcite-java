package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import calcite.wire.PackedVelocity.Vec;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned 779 entity tracking packet bodies; gameplay remains owned by the server tick. */
public final class PlayEntityPackets {
    private static final int SPAWN=id(CLIENTBOUND,"add_entity"), MOTION=id(CLIENTBOUND,"set_entity_motion"),
            IMPULSE=id(CLIENTBOUND,"add_entity_motion"), HEAD=id(CLIENTBOUND,"rotate_head"),
            POS=id(CLIENTBOUND,"move_entity_pos"), POS_ROT=id(CLIENTBOUND,"move_entity_pos_rot"),
            ROT=id(CLIENTBOUND,"move_entity_rot"), SYNC=id(CLIENTBOUND,"entity_position_sync"),
            TELEPORT=id(CLIENTBOUND,"teleport_entity"), REMOVE=id(CLIENTBOUND,"remove_entities"),
            MOUNT=id(CLIENTBOUND,"set_passengers"), LINK=id(CLIENTBOUND,"set_entity_link"),
            BUNDLE=id(CLIENTBOUND,"bundle_delimiter");
    private static final int MAX_STEPS=4096, MAX_ENTITIES=65536;
    private PlayEntityPackets() {}

    public sealed interface Packet permits Spawn,Velocity,Head,Delta,Rotation,Sync,Teleport,Remove,Passengers,EntityLink,Bundle {}
    public record Spawn(int entity,UUID uuid,int type,Vec position,Vec velocity,byte pitch,byte yaw,byte headYaw,
                        int entityData) implements Packet {
        public Spawn { Objects.requireNonNull(uuid); Objects.requireNonNull(position); Objects.requireNonNull(velocity); }
    }
    public record Velocity(int entity,boolean additive,Vec motion) implements Packet {
        public Velocity { Objects.requireNonNull(motion); }
    }
    public record Head(int entity,byte yaw) implements Packet {}
    public record PackedAngles(byte yaw,byte pitch) {}
    public record Angles(float yaw,float pitch,float headYaw) {}
    public record Offset(short x,short y,short z) {}
    public record TrackedDeltaStep(int ticks,Offset offset) {
        public TrackedDeltaStep { Objects.requireNonNull(offset); }
    }
    public sealed interface Displacement permits LinearDelta,SteppedDelta {}
    public record LinearDelta(Offset offset) implements Displacement {
        public LinearDelta { Objects.requireNonNull(offset); }
    }
    public record SteppedDelta(boolean startImmediately,List<TrackedDeltaStep> steps) implements Displacement {
        public SteppedDelta { steps=List.copyOf(steps); }
    }
    public record Delta(int entity,boolean onGround,Displacement path,Optional<PackedAngles> angles) implements Packet {
        public Delta { Objects.requireNonNull(path); Objects.requireNonNull(angles); }
    }
    public record Rotation(int entity,boolean onGround,PackedAngles angles) implements Packet {
        public Rotation { Objects.requireNonNull(angles); }
    }
    public record AbsoluteStep(Vec position,int ticks) {
        public AbsoluteStep { Objects.requireNonNull(position); }
    }
    public sealed interface PositionPath permits LinearPosition,SteppedPosition {}
    public record LinearPosition(Vec position) implements PositionPath {
        public LinearPosition { Objects.requireNonNull(position); }
    }
    public record SteppedPosition(List<AbsoluteStep> steps,boolean startImmediately) implements PositionPath {
        public SteppedPosition { steps=List.copyOf(steps); }
    }
    public record Sync(int entity,PositionPath path,Angles angles,boolean onGround) implements Packet {
        public Sync { Objects.requireNonNull(path); Objects.requireNonNull(angles); }
    }
    public record Teleport(int entity,Vec position,Vec velocity,float yaw,float pitch,int relatives,boolean onGround) implements Packet {
        public Teleport { Objects.requireNonNull(position); Objects.requireNonNull(velocity); }
    }
    public record Remove(List<Integer> entities) implements Packet { public Remove { entities=List.copyOf(entities); } }
    public record Passengers(int vehicle,List<Integer> entities) implements Packet { public Passengers { entities=List.copyOf(entities); } }
    /** A leash to the holder, or a detach when the holder is zero. */
    public record EntityLink(int entity,int holder) implements Packet {}
    public record Bundle() implements Packet {}

    /** The relationship tail of pairing an already selected entity, inside its existing bundle. */
    public static List<Packet> pairingRelationships(int entity,List<Integer> passengers,
            Optional<List<Integer>> initialPassengers,Optional<Passengers> vehicle,OptionalInt leashHolder) {
        var packets=new ArrayList<Packet>(3);
        if(!passengers.isEmpty()) packets.add(new Passengers(entity,initialPassengers.orElse(passengers)));
        vehicle.ifPresent(packets::add);
        if(leashHolder.isPresent()) packets.add(new EntityLink(entity,leashHolder.getAsInt()));
        return List.copyOf(packets);
    }

    public static byte[] write(Packet v) throws ProtocolException {
        var w=new PacketWriter();
        switch(v) {
            case Spawn p -> {
                if(p.type()<0) throw new ProtocolException("negative entity type ID");
                w.varInt(SPAWN).varInt(p.entity()).uuid(p.uuid()).varInt(p.type());
                vector(w,p.position());
                PackedVelocity.write(w,p.velocity());
                s8(w,p.pitch()); s8(w,p.yaw()); s8(w,p.headYaw()); w.varInt(p.entityData());
            }
            case Velocity p -> {
                w.varInt(p.additive()?IMPULSE:MOTION).varInt(p.entity()); PackedVelocity.write(w,p.motion());
            }
            case Head p -> { w.varInt(HEAD).varInt(p.entity()); s8(w,p.yaw()); }
            case Delta p -> {
                w.varInt(p.angles().isPresent()?POS_ROT:POS).varInt(p.entity());
                int properties=p.onGround()?1:0;
                switch(p.path()) {
                    case LinearDelta linear -> { w.varInt(properties); offset(w,linear.offset()); }
                    case SteppedDelta stepped -> {
                        int n=steps(stepped.steps().size());
                        w.varInt(properties | (n<<1)).bool(stepped.startImmediately());
                        for(var s:stepped.steps()) { w.varInt(ticks(s.ticks())); offset(w,s.offset()); }
                    }
                }
                if(p.angles().isPresent()) angles(w,p.angles().get());
            }
            case Rotation p -> {
                w.varInt(ROT).varInt(p.entity()).bool(p.onGround()); angles(w,p.angles());
            }
            case Sync p -> {
                w.varInt(SYNC).varInt(p.entity());
                switch(p.path()) {
                    case LinearPosition linear -> { w.varInt(0); vector(w,linear.position()); }
                    case SteppedPosition stepped -> {
                        w.varInt(1).varInt(steps(stepped.steps().size()));
                        for(var s:stepped.steps()) { vector(w,s.position()); w.varInt(ticks(s.ticks())); }
                        w.bool(stepped.startImmediately());
                    }
                }
                var a=p.angles();
                w.f32(a.yaw()).f32(a.pitch()).f32(a.headYaw()).bool(p.onGround());
            }
            case Teleport p -> {
                w.varInt(TELEPORT).varInt(p.entity()); vector(w,p.position()); vector(w,p.velocity());
                w.f32(p.yaw()).f32(p.pitch()).i32(p.relatives()).bool(p.onGround());
            }
            case Remove p -> { w.varInt(REMOVE); ids(w,p.entities()); }
            case Passengers p -> { w.varInt(MOUNT).varInt(p.vehicle()); ids(w,p.entities()); }
            case EntityLink p -> w.varInt(LINK).i32(p.entity()).i32(p.holder());
            case Bundle ignored -> w.varInt(BUNDLE);
        }
        return finish(w);
    }

    /** Hot tracking path: write the same linear Sync frame without building a packet tree. */
    public static byte[] writeLinearSync(int entity,double x,double y,double z,float yaw,float pitch,float headYaw,boolean onGround) throws ProtocolException {
        return finish(new PacketWriter(44).varInt(SYNC).varInt(entity).varInt(0).f64(x).f64(y).f64(z)
                .f32(yaw).f32(pitch).f32(headYaw).bool(onGround));
    }

    /** As in native write_motion, write LpVec3 into the packet's own writer. */
    public static byte[] writeMotion(int entity,boolean additive,double x,double y,double z) throws ProtocolException {
        var w=new PacketWriter(20).varInt(additive?IMPULSE:MOTION).varInt(entity);
        PackedVelocity.write(w,x,y,z);
        return finish(w);
    }

    public static Packet read(byte[] body) throws ProtocolException {
        var r=reader(body);
        int id=r.varInt();
        Packet result;
        if(id==SPAWN) {
            int entity=r.varInt(); UUID uuid=r.uuid(); int type=r.varInt();
            if(type<0) throw new ProtocolException("negative entity type ID");
            result=new Spawn(entity,uuid,type,vector(r),PackedVelocity.read(r),(byte)r.u8(),(byte)r.u8(),(byte)r.u8(),r.varInt());
        } else if(id==MOTION || id==IMPULSE) result=new Velocity(r.varInt(),id==IMPULSE,PackedVelocity.read(r));
        else if(id==HEAD) result=new Head(r.varInt(),(byte)r.u8());
        else if(id==POS || id==POS_ROT) {
            int entity=r.varInt(), properties=r.varInt(), n=properties>>>1;
            Displacement mode;
            if(n==0) mode=new LinearDelta(offset(r));
            else {
                if(n>MAX_STEPS || n>(r.remaining()-1)/7) throw new ProtocolException("invalid entity delta step count");
                boolean start=r.bool(); var entries=new ArrayList<TrackedDeltaStep>(Math.min(n,256));
                for(int i=0;i<n;i++) entries.add(new TrackedDeltaStep(ticks(r.varInt()),offset(r)));
                mode=new SteppedDelta(start,entries);
            }
            result=new Delta(entity,(properties&1)!=0,mode,id==POS_ROT?Optional.of(angles(r)):Optional.empty());
        } else if(id==ROT) result=new Rotation(r.varInt(),r.bool(),angles(r));
        else if(id==SYNC) {
            int entity=r.varInt(), kind=r.varInt(); PositionPath p;
            if(kind==0) p=new LinearPosition(vector(r));
            else if(kind==1) {
                int n=steps(count(r,MAX_STEPS,25));
                var entries=new ArrayList<AbsoluteStep>(Math.min(n,256));
                for(int i=0;i<n;i++) entries.add(new AbsoluteStep(vector(r),ticks(r.varInt())));
                p=new SteppedPosition(entries,r.bool());
            } else throw new ProtocolException("unsupported position path kind "+kind);
            result=new Sync(entity,p,new Angles(r.f32(),r.f32(),r.f32()),r.bool());
        } else if(id==TELEPORT) result=new Teleport(r.varInt(),vector(r),vector(r),r.f32(),r.f32(),r.i32(),r.bool());
        else if(id==REMOVE) result=new Remove(ids(r));
        else if(id==MOUNT) result=new Passengers(r.varInt(),ids(r));
        else if(id==LINK) result=new EntityLink(r.i32(),r.i32());
        else if(id==BUNDLE) result=new Bundle();
        else throw new ProtocolException("not a supported clientbound entity packet: "+id);
        r.finish(); return result;
    }

    private static final int FALLING_BLOCK=StockItemUseData.entityReferenceId("minecraft:falling_block");

    /** From just after an add_entity packet ID, stop at the state only for the stock falling block kind. */
    public static boolean seekStockFallingState(PacketReader r)throws ProtocolException {
        r.varInt();r.i64();r.i64();
        int kind=r.varInt();
        if(kind<0)throw new ProtocolException("negative entity type ID");
        if(kind!=FALLING_BLOCK)return false;
        r.i64();r.i64();r.i64();          // retain raw position bits in the outgoing body
        PackedVelocity.read(r);
        r.u8();r.u8();r.u8();            // pitch, yaw and head yaw
        return true;
    }

    public static byte packDegrees(float angle) {
        return (byte)(int)Math.floor(angle*256.0f/360.0f);
    }
    public static float unpackDegrees(byte value) { return value*360.0f/256.0f; }
    private static void vector(PacketWriter w,Vec p) { w.f64(p.x()).f64(p.y()).f64(p.z()); }
    private static Vec vector(PacketReader r) throws ProtocolException { return new Vec(r.f64(),r.f64(),r.f64()); }
    private static void s8(PacketWriter w,byte b) { w.u8(Byte.toUnsignedInt(b)); }
    private static void angles(PacketWriter w,PackedAngles a) { s8(w,a.yaw()); s8(w,a.pitch()); }
    private static PackedAngles angles(PacketReader r) throws ProtocolException { return new PackedAngles((byte)r.u8(),(byte)r.u8()); }
    private static void offset(PacketWriter w,Offset p) { w.i16(p.x()).i16(p.y()).i16(p.z()); }
    private static Offset offset(PacketReader r) throws ProtocolException { return new Offset(r.i16(),r.i16(),r.i16()); }
    private static int steps(int n) throws ProtocolException {
        if(n<1 || n>MAX_STEPS) throw new ProtocolException("entity path has an invalid step count");
        return n;
    }
    private static int ticks(int n) throws ProtocolException {
        if(n<0) throw new ProtocolException("negative entity step duration"); return n;
    }
    private static void ids(PacketWriter w,List<Integer> ids) throws ProtocolException {
        if(ids.size()>MAX_ENTITIES) throw new ProtocolException("too many entity IDs");
        w.varInt(ids.size()); for(int entity:ids) w.varInt(entity);
    }
    private static List<Integer> ids(PacketReader r) throws ProtocolException {
        int n=count(r,MAX_ENTITIES,1); var values=new ArrayList<Integer>(Math.min(n,256));
        for(int i=0;i<n;i++) values.add(r.varInt());
        return List.copyOf(values);
    }
}

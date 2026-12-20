package calcite.wire;

import calcite.world.BlockPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Bounded subset of the 779 SynchedEntityData serializers. */
public final class PlayEntityMetadata {
    private static final int ID=id(CLIENTBOUND,"set_entity_data");
    private static final int END=255;
    public static final int NO_GRAVITY_SLOT=5;
    public static final int EFFECT_PARTICLES_SLOT=10, EFFECT_AMBIENCE_SLOT=11;
    private static final int PARTICLES_SERIALIZER=17;
    private static final int ENTITY_EFFECT=PlayParticlePackets.Type.ENTITY_EFFECT.ordinal();

    public sealed interface Value permits Tiny,IntegerField,LongField,Decimal,Text,Component,OptionalComponent,ItemStack,
            Flag,Rotation,Position,OptionalPosition,OptionalLivingReference,EntityEffectParticles,EntityEffectParticleList {}
    public record Tiny(byte value) implements Value {}
    /** Serializers with one VarInt in this version; registry-aware callers retain the written raw ID. */
    public record IntegerField(int serializer,int value) implements Value {
        public IntegerField { if(!varIntSerializer(serializer)) throw new IllegalArgumentException("not a supported VarInt serializer"); }
    }
    public record LongField(long value) implements Value {}
    public record Decimal(float value) implements Value {}
    public record Text(String value) implements Value { public Text { Objects.requireNonNull(value); } }
    public record ItemStack(ScalarItemStacks.Stack value) implements Value {}
    public record Component(NbtCodec.Tag value) implements Value { public Component { Objects.requireNonNull(value); } }
    public record OptionalComponent(Optional<NbtCodec.Tag> value) implements Value {
        public OptionalComponent { Objects.requireNonNull(value); }
    }
    public record Flag(boolean value) implements Value {}
    /** The supported stock living-effect list: empty, or a single coloured entity_effect. */
    public record EntityEffectParticles(OptionalInt argb) implements Value {
        public EntityEffectParticles { Objects.requireNonNull(argb); }
    }
    /** Multiple coloured entity-effect particles, in the living entity's effect order. */
    public record EntityEffectParticleList(List<Integer> colors) implements Value {
        public EntityEffectParticleList {
            colors=List.copyOf(colors);
            if(colors.size()>64)throw new IllegalArgumentException("too many effect particles");
        }
    }
    public record Rotation(float x,float y,float z) implements Value {}
    public record Position(BlockPos value) implements Value { public Position { Objects.requireNonNull(value); } }
    public record OptionalPosition(Optional<BlockPos> value) implements Value { public OptionalPosition { Objects.requireNonNull(value); } }
    public record OptionalLivingReference(Optional<UUID> value) implements Value {
        public OptionalLivingReference { Objects.requireNonNull(value); }
    }
    public record Field(int slot,Value value) {
        public Field {
            if(slot<0 || slot>=END) throw new IllegalArgumentException("metadata index outside 0..254");
            Objects.requireNonNull(value);
        }
    }
    public record Update(int entity,List<Field> fields) {
        public Update { fields=List.copyOf(fields); }
    }
    private PlayEntityMetadata() {}

    public static byte[] write(Update update) throws IOException {
        if(update.fields().size()>END) throw new ProtocolException("too many metadata fields");
        var w=new PacketWriter().varInt(ID).varInt(update.entity());
        boolean[] seen=new boolean[END];
        for(var field:update.fields()) {
            step(seen,field.slot()); w.u8(field.slot());
            switch(field.value()) {
                case Tiny t -> w.varInt(0).u8(Byte.toUnsignedInt(t.value()));
                case IntegerField v -> w.varInt(v.serializer()).varInt(v.value());
                case LongField v -> w.varInt(2).varLong(v.value());
                case Decimal v -> w.varInt(3).f32(v.value());
                case Text v -> w.varInt(4).string(v.value(),MAX_STRING);
                case ItemStack v -> { w.varInt(7); ScalarItemStacks.builtin().stockMapCodec().write(w,v.value()); }
                case Component v -> component(w.varInt(5),v.value());
                case OptionalComponent v -> {
                    w.varInt(6).bool(v.value().isPresent()); if(v.value().isPresent()) component(w,v.value().get());
                }
                case Flag v -> w.varInt(8).bool(v.value());
                case Rotation v -> w.varInt(9).f32(v.x()).f32(v.y()).f32(v.z());
                case Position p -> w.varInt(10).i64(p.value().pack());
                case OptionalPosition p -> {
                    w.varInt(11).bool(p.value().isPresent()); if(p.value().isPresent()) w.i64(p.value().get().pack());
                }
                case OptionalLivingReference p -> {
                    w.varInt(13).bool(p.value().isPresent()); if(p.value().isPresent()) w.uuid(p.value().get());
                }
                case EntityEffectParticles p -> {
                    effectSlot(field.slot());
                    w.varInt(PARTICLES_SERIALIZER).varInt(p.argb().isPresent()?1:0);
                    if(p.argb().isPresent())w.varInt(ENTITY_EFFECT).i32(p.argb().getAsInt());
                }
                case EntityEffectParticleList p -> {
                    effectSlot(field.slot());w.varInt(PARTICLES_SERIALIZER).varInt(p.colors().size());
                    for(int color:p.colors())w.varInt(ENTITY_EFFECT).i32(color);
                }
            }
            if(w.size()>MAX_PAYLOAD) throw new ProtocolException("metadata exceeds wire budget");
        }
        return finish(w.u8(END));
    }

    public static Update read(byte[] bytes) throws IOException {
        var r=expect(bytes,ID); int entity=r.varInt();
        boolean[] seen=new boolean[END];
        var fields=new ArrayList<Field>();
        for(;;) {
            int index=r.u8();
            if(index==END) { r.finish(); return new Update(entity,fields); }
            step(seen,index); int serializer=r.varInt();
            Value value=switch(serializer) {
                case 0 -> new Tiny((byte)r.u8());
                case 2 -> new LongField(r.varLong());
                case 3 -> new Decimal(r.f32());
                case 4 -> new Text(r.string(MAX_STRING));
                case 5 -> new Component(component(r));
                case 6 -> new OptionalComponent(r.bool()?Optional.of(component(r)):Optional.empty());
                case 7 -> new ItemStack(ScalarItemStacks.builtin().stockMapCodec().read(r));
                case 8 -> new Flag(r.bool());
                case 9 -> new Rotation(r.f32(),r.f32(),r.f32());
                case 10 -> new Position(BlockPos.unpack(r.i64()));
                case 11 -> new OptionalPosition(r.bool()?Optional.of(BlockPos.unpack(r.i64())):Optional.empty());
                case 13 -> new OptionalLivingReference(r.bool()?Optional.of(r.uuid()):Optional.empty());
                case PARTICLES_SERIALIZER -> readEffectParticles(r,index);
                default -> {
                    if(!varIntSerializer(serializer)) throw new ProtocolException("unsupported entity metadata serializer "+serializer);
                    yield new IntegerField(serializer,r.varInt());
                }
            };
            fields.add(new Field(index,value));
        }
    }
    private static Value readEffectParticles(PacketReader r,int slot)throws ProtocolException {
        effectSlot(slot);
        int count=r.count(64);
        if(count==0)return new EntityEffectParticles(OptionalInt.empty());
        var colors=new ArrayList<Integer>(count);
        for(int i=0;i<count;i++){
            if(r.varInt()!=ENTITY_EFFECT)throw new ProtocolException("unsupported living effect particle");
            colors.add(r.i32());
        }
        return count==1?new EntityEffectParticles(OptionalInt.of(colors.getFirst())):new EntityEffectParticleList(colors);
    }
    private static void effectSlot(int slot)throws ProtocolException {
        if(slot!=EFFECT_PARTICLES_SLOT)throw new ProtocolException("unsupported effect particle metadata slot");
    }
    private static void step(boolean[] seen,int index) throws ProtocolException {
        if(seen[index]) throw new ProtocolException("duplicate entity metadata field "+index); seen[index]=true;
    }
    private static boolean varIntSerializer(int id) {
        return switch(id) {
            case 1,12,14,15,19,20,35,36,37,38,42 -> true;
            // Stock animal appearance and sound variants are single registry IDs.
            case 21,22,23,24,25,26,27,28,29,30,31,32 -> true;
            default -> false;
        };
    }
    private static void component(PacketWriter w,NbtCodec.Tag tag) throws IOException {
        w.raw(NbtCodec.writeNetwork(componentType(tag)));
    }
    private static NbtCodec.Tag component(PacketReader r) throws IOException {
        return componentType(NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS));
    }
    private static NbtCodec.Tag componentType(NbtCodec.Tag tag) throws ProtocolException {
        if(tag.type()!=8 && tag.type()!=9 && tag.type()!=10) throw new ProtocolException("not a text component");
        return tag;
    }
}

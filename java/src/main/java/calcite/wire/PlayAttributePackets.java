package calcite.wire;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Ordered 779 update_attributes snapshots. Simulation supplies bases and final modifier lists. */
public final class PlayAttributePackets {
    private static final int ID=id(CLIENTBOUND,"update_attributes");
    private static final int MAX_ATTRIBUTES=4096, MAX_MODIFIERS_PER_ATTRIBUTE=4096;
    private static final List<String> PINNED_NAMES=List.of(
            "air_drag_modifier","armor","armor_toughness","attack_damage","attack_knockback","attack_speed",
            "below_name_distance","block_break_speed","block_interaction_range","bounciness","burning_time",
            "camera_distance","explosion_knockback_resistance","entity_interaction_range","fall_damage_multiplier",
            "flying_speed","follow_range","friction_modifier","gravity","jump_strength","knockback_resistance",
            "luck","max_absorption","max_health","mining_efficiency","movement_efficiency","movement_speed",
            "name_tag_distance","oxygen_bonus","safe_fall_distance","scale","sneaking_speed","spawn_reinforcements",
            "step_height","submerged_mining_speed","sweeping_damage_ratio","tempt_range","water_movement_efficiency",
            "waypoint_transmit_range","waypoint_receive_range").stream().map(s->"minecraft:"+s).toList();
    private static final Map<String,Integer> PINNED_IDS=ids();
    private PlayAttributePackets() {}

    public enum Operation { ADD_VALUE, ADD_MULTIPLIED_BASE, ADD_MULTIPLIED_TOTAL }
    public record Modifier(String id,double amount,Operation operation) {
        public Modifier { Objects.requireNonNull(id);Objects.requireNonNull(operation); }
    }
    public record Attribute(int networkId,double base,List<Modifier> modifiers) {
        public Attribute { modifiers=List.copyOf(modifiers); }
    }
    public record Update(int entity,List<Attribute> attributes) {
        public Update { attributes=List.copyOf(attributes); }
    }

    /** Built-in server IDs, not a session's plugin-defined projection. */
    public static OptionalInt pinnedId(String name)throws ProtocolException {
        var id=PINNED_IDS.get(identifier(name));
        return id==null?OptionalInt.empty():OptionalInt.of(id);
    }
    public static Optional<String> pinnedName(int id) {
        return id>=0&&id<PINNED_NAMES.size()?Optional.of(PINNED_NAMES.get(id)):Optional.empty();
    }
    public static List<String> pinnedNames(){return PINNED_NAMES;}
    private static Map<String,Integer> ids() {
        var result=new HashMap<String,Integer>();
        for(int i=0;i<PINNED_NAMES.size();i++)result.put(PINNED_NAMES.get(i),i);
        return Map.copyOf(result);
    }

    public static byte[] write(Update value)throws ProtocolException {
        var attributes=value.attributes();
        if(attributes.size()>MAX_ATTRIBUTES)throw new ProtocolException("too many attributes");
        var w=new PacketWriter().varInt(ID).varInt(value.entity()).varInt(attributes.size());
        var attributeIds=new HashSet<Integer>();
        for(var attribute:attributes){
            uniqueAttribute(attributeIds,attribute.networkId());
            var modifiers=attribute.modifiers();
            if(modifiers.size()>MAX_MODIFIERS_PER_ATTRIBUTE)throw new ProtocolException("too many attribute modifiers");
            w.varInt(attribute.networkId()).f64(attribute.base()).varInt(modifiers.size());
            var modifierIds=modifiers.size()>1?new HashSet<String>():null;
            for(var modifier:modifiers){
                String id=identifier(modifier.id());
                uniqueModifier(modifierIds,id);
                w.string(id,MAX_STRING).f64(modifier.amount()).varInt(modifier.operation().ordinal());
                if(w.size()>MAX_PAYLOAD)throw new ProtocolException("attribute update exceeds wire budget");
            }
        }
        return finish(w);
    }
    public static Update read(byte[] body)throws ProtocolException {
        var r=expect(body,ID);
        int entity=r.varInt(), n=count(r,MAX_ATTRIBUTES,10);
        var attributes=new ArrayList<Attribute>(n);
        var attributeIds=new HashSet<Integer>();
        for(int i=0;i<n;i++){
            int attribute=r.varInt();
            uniqueAttribute(attributeIds,attribute);
            double base=r.f64();
            int k=count(r,MAX_MODIFIERS_PER_ATTRIBUTE,10);
            var modifiers=new ArrayList<Modifier>(k);
            var modifierIds=k>1?new HashSet<String>():null;
            for(int j=0;j<k;j++){
                String id=identifier(r.string(MAX_STRING));
                uniqueModifier(modifierIds,id);
                double amount=r.f64();
                var op=switch(r.varInt()){
                    case 0 -> Operation.ADD_VALUE;
                    case 1 -> Operation.ADD_MULTIPLIED_BASE;
                    case 2 -> Operation.ADD_MULTIPLIED_TOTAL;
                    default -> throw new ProtocolException("unknown attribute modifier operation");
                };
                modifiers.add(new Modifier(id,amount,op));
            }
            attributes.add(new Attribute(attribute,base,modifiers));
        }
        r.finish();return new Update(entity,attributes);
    }

    /** Applies the recipient's already authorized attribute registry projection and nothing else. */
    public static Update remap(Update source,IntUnaryOperator networkId)throws ProtocolException {
        Objects.requireNonNull(networkId);
        if(source.attributes().size()>MAX_ATTRIBUTES)throw new ProtocolException("too many attributes");
        var attrs=new ArrayList<Attribute>(source.attributes().size());
        var seen=new HashSet<Integer>();var original=new HashSet<Integer>();
        for(var a:source.attributes()){
            uniqueAttribute(original,a.networkId());
            int mapped=networkId.applyAsInt(a.networkId());
            uniqueAttribute(seen,mapped);
            attrs.add(mapped==a.networkId()?a:new Attribute(mapped,a.base(),a.modifiers()));
        }
        return new Update(source.entity(),attrs);
    }
    private static String identifier(String raw)throws ProtocolException {
        if(raw.length()>MAX_STRING)throw new ProtocolException("attribute identifier exceeds wire budget");
        String canonical=ConfigurationPackets.id(raw);
        if(canonical.length()>MAX_STRING)throw new ProtocolException("canonical attribute identifier exceeds wire budget");
        return canonical;
    }
    private static void uniqueAttribute(HashSet<Integer> seen,int id)throws ProtocolException {
        if(id<0||!seen.add(id))throw new ProtocolException("negative or duplicate attribute registry ID "+id);
    }
    private static void uniqueModifier(HashSet<String> seen,String id)throws ProtocolException {
        if(seen!=null&&!seen.add(id))throw new ProtocolException("duplicate attribute modifier "+id);
    }
}

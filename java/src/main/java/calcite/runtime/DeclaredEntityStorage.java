package calcite.runtime;

import calcite.game.EntityNumbers;
import calcite.game.Vec3;
import calcite.plugin.TypedItemEntityRegistry;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.StockItemLabel;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.CommandSnbtPrefix;
import java.io.IOException;
import java.util.*;

/**
 * Explicit local named entity-sidecar persistence for an already selected
 * immutable declaration registry. No entity is constructed, admitted, ticked or
 * sent to a client. The caller still owns its exclusive storage lane/lease.
 */
public final class DeclaredEntityStorage {
    // world.custom_entity.BODY_KEYS: the body's values, plus keys owned by
    // rider/team storage, never plugin-kept data.
    private static final Set<String> BODY_KEYS=Set.of("id","Pos","Motion","Rotation","fall_distance",
            "Fire","Air","OnGround","Invulnerable","PortalCooldown","invulnerable_time","UUID","CustomName",
            "CustomNameVisible","Silent","NoGravity","Glowing","TicksFrozen","HasVisualFire","Tags","data",
            "Passengers","Team");
    private final ItemEntityAnvil storage;
    private final TypedItemEntityRegistry registry;

    public DeclaredEntityStorage(ItemEntityAnvil storage,TypedItemEntityRegistry registry){
        this.storage=Objects.requireNonNull(storage);this.registry=Objects.requireNonNull(registry);
    }

    /** Named record, not a runtime entity or an admission handle. */
    public static final class NamedEntity {
        private final DeclaredEntityStorage owner;
        private final int type;
        private final UUID uuid;
        private final ChunkPos position;
        private final CompoundTag saved;
        private final Map<String,Tag> kept;
        private NamedEntity(DeclaredEntityStorage owner,int type,UUID uuid,ChunkPos position,
                            CompoundTag saved,Map<String,Tag> kept){
            this.owner=owner;this.type=type;this.uuid=uuid;this.position=position;this.saved=saved;
            this.kept=Collections.unmodifiableMap(new LinkedHashMap<>(kept));
        }
        public int type(){return type;}
        public String name(){return owner.registry.entityName(type);}
        public UUID uuid(){return uuid;}
        public Optional<TypedItemEntityRegistry.Entity> declaration(){
            return owner.registry.declaredEntity(type)?Optional.of(owner.registry.customEntity(type)):Optional.empty();
        }
        /** For a declared entity, non-body keys retained in the order read; stock rows are opaque. */
        public Map<String,Tag> kept(){return kept;}
        public CompoundTag saved(){return saved;}
    }

    /** Source fingerprint and decoded rows belong to this holder alone. */
    public static final class Captured {
        private final DeclaredEntityStorage owner;
        private final ItemEntityAnvil.Snapshot source;
        private final List<NamedEntity> entities;
        private Captured(DeclaredEntityStorage owner,ItemEntityAnvil.Snapshot source,List<NamedEntity> entities){
            this.owner=owner;this.source=source;this.entities=List.copyOf(entities);
        }
        public ChunkPos position(){return source.position();}
        public boolean exists(){return source.digest().isPresent();}
        public List<NamedEntity> entities(){return entities;}
    }

    public Captured capture(ChunkPos position)throws IOException{
        var source=storage.read(position);
        var rows=new ArrayList<NamedEntity>(source.entities().size());
        for(var saved:source.entities())rows.add(read(saved));
        validate(position,rows);
        return new Captured(this,source,rows);
    }

    /** Validated local saved record; cannot be used as a live entity. */
    public NamedEntity read(CompoundTag input)throws ProtocolException{
        var fields=input.children();
        if(!(fields.get("id") instanceof StringTag name))throw new ProtocolException("entity needs a named type");
        int type;
        try{type=registry.entityId(name.value());}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid entity type name");}
        if(type<0||!registry.entityName(type).equals(name.value())||name.value().equals("minecraft:player"))
            throw new ProtocolException("unknown or nonpersistent entity type");
        UUID uuid=LiveItemEntities.uuid(fields.get("UUID"));
        if(uuid==null)throw new ProtocolException("entity needs its saved UUID");
        // The detached holder has no rider owner. Never split or discard a
        // passenger tree, including an unknown type nested under a stock row.
        if(fields.containsKey("Passengers"))throw new ProtocolException("entity passenger owner is not bound");
        var rawPos=vector(fields,"Pos");
        var pos=new Vec3(clamp(rawPos.x(),-30000512,30000512),clamp(rawPos.y(),-20000000,20000000),
                clamp(rawPos.z(),-30000512,30000512));
        if(!finite(pos))throw new ProtocolException("nonfinite saved entity position");
        var column=ChunkPos.containing(pos.x(),pos.z());
        if(!registry.declaredEntity(type)){
            // Opaque stock row preserved in its original map/list order.
            if(!fields.containsKey("Pos")||!pos.equals(rawPos))throw new ProtocolException("stock entity position is unsupported");
            return new NamedEntity(this,type,uuid,column,input,Map.of());
        }
        var facts=registry.customEntity(type);
        if(!facts.saved())throw new ProtocolException("declared type is not saved with its chunk");
        if(fields.containsKey("Team"))throw new ProtocolException("entity team owner is not bound");
        var kept=new LinkedHashMap<String,Tag>();
        fields.forEach((key,value)->{if(!BODY_KEYS.contains(key))kept.put(key,value);});
        var saved=body(fields,name.value(),uuid,pos,facts);
        kept.forEach(saved::putIfAbsent);
        return new NamedEntity(this,type,uuid,column,new CompoundTag(saved),kept);
    }

    /** The source is checked by the existing owner before any publication. */
    public Captured write(Captured before,List<NamedEntity> entities,int timestamp,Runnable beginWrite)throws IOException{
        Objects.requireNonNull(before);
        if(before.owner!=this)throw new ProtocolException("entity capture belongs to another holder");
        var rows=List.copyOf(entities);
        validate(before.position(),rows);
        var tags=rows.stream().map(NamedEntity::saved).toList();
        var saved=storage.write(Map.of(before.position(),before.source),Map.of(before.position(),tags),timestamp,beginWrite);
        return new Captured(this,saved.get(before.position()),rows);
    }

    private void validate(ChunkPos at,List<NamedEntity> rows)throws ProtocolException{
        var uuids=new HashSet<UUID>();
        for(var row:rows){
            if(row.owner!=this)throw new ProtocolException("entity belongs to another holder");
            if(!at.equals(row.position))throw new ProtocolException("entity belongs to another chunk");
            if(!uuids.add(row.uuid))throw new ProtocolException("duplicate saved entity UUID");
        }
    }

    // CustomEntity.loaded uses a newly constructed common Body, then saves the
    // common fields with SaveBody::save_into. The strict profile accepts exact
    // numeric vectors and UUIDs; corrupt/partial values never fabricate a new body.
    private static Map<String,Tag> body(Map<String,Tag> fields,String name,UUID uuid,Vec3 pos,
                                       TypedItemEntityRegistry.Entity facts)throws ProtocolException{
        var out=new HashMap<String,Tag>();
        out.put("id",new StringTag(name));out.put("Pos",vector(pos));
        vector(fields,"Motion"); // reject malformed partial vectors before applying native motion rules
        out.put("Motion",vector(SavedBodyMotion.load(fields.get("Motion"),SavedBodyMotion.REST)));
        if(fields.containsKey("Rotation")){
            numericVector(fields.get("Rotation"),2);
            var raw=ResidentRotation.read(fields.get("Rotation"));
            if(raw==null||!Float.isFinite(raw.yaw())||!Float.isFinite(raw.pitch()))
                throw new ProtocolException("invalid saved entity rotation");
        }
        out.put("Rotation",ResidentRotation.load(fields.get("Rotation")).save());
        var fall=number(fields,"fall_distance");
        double distance=fall==null?0:fall.doubleValue();
        if(!Double.isFinite(distance))throw new ProtocolException("invalid saved fall distance");
        out.put("fall_distance",new DoubleTag(distance==0?0:distance));
        number(fields,"Fire");out.put("Fire",new ShortTag(EntityNumbers.shortOr(fields.get("Fire"),0)));
        number(fields,"Air");out.put("Air",new ShortTag((short)EntityNumbers.intOr(fields.get("Air"),300)));
        out.put("OnGround",flag(booleanValue(fields,"OnGround")));
        out.put("Invulnerable",flag(booleanValue(fields,"Invulnerable")));
        number(fields,"PortalCooldown");out.put("PortalCooldown",new IntTag(EntityNumbers.intOr(fields.get("PortalCooldown"),0)));
        int invulnerable=optionalPositive(fields,"invulnerable_time");
        if(invulnerable>0)out.put("invulnerable_time",new IntTag(invulnerable));
        out.put("UUID",LiveItemEntities.uuidTag(uuid));
        if(fields.containsKey("CustomName")){
            var projected=StockItemLabel.project(fields.get("CustomName"));
            if(projected==null||projected.tag()==null||projected.error()!=null)
                throw new ProtocolException("unsupported saved entity custom name");
            try{out.put("CustomName",new StockItemLabel(projected.tag()).saved());}
            catch(IllegalArgumentException unsupported){throw new ProtocolException("unsupported saved entity custom name");}
        }
        for(String key:List.of("CustomNameVisible","Silent"))if(booleanValue(fields,key))out.put(key,flag(true));
        if(booleanValue(fields,"NoGravity")||facts.noGravity())out.put("NoGravity",flag(true));
        if(booleanValue(fields,"Glowing"))out.put("Glowing",flag(true));
        int frozen=optionalPositive(fields,"TicksFrozen");
        if(frozen>0)out.put("TicksFrozen",new IntTag(frozen));
        if(booleanValue(fields,"HasVisualFire"))out.put("HasVisualFire",flag(true));
        if(fields.containsKey("Tags")){
            if(!(fields.get("Tags") instanceof ListTag list)||list.elements().size()>1024)
                throw new ProtocolException("unsupported saved entity tags");
            var tags=new HashSet<String>();
            for(var tag:list.elements()){
                if(!(tag instanceof StringTag value))throw new ProtocolException("unsupported saved entity tag");
                tags.add(value.value());
            }
            if(!tags.isEmpty())out.put("Tags",new ListTag(8,tags.stream().map(t->(Tag)new StringTag(t)).toList()));
        }
        if(fields.containsKey("data")){
            Tag data=fields.get("data");
            if(data instanceof StringTag value){
                var parsed=CommandSnbtPrefix.read(value.value(),0);
                if(parsed.isEmpty()||!value.value().substring(parsed.orElseThrow().end()).isBlank())
                    throw new ProtocolException("unsupported saved entity custom data");
                data=parsed.orElseThrow().value();
            }
            if(!(data instanceof CompoundTag compound))throw new ProtocolException("unsupported saved entity custom data");
            if(!compound.children().isEmpty())out.put("data",compound);
        }
        return out;
    }

    private static int optionalPositive(Map<String,Tag> fields,String name)throws ProtocolException{
        number(fields,name);return EntityNumbers.intOr(fields.get(name),0);
    }
    private static boolean booleanValue(Map<String,Tag> fields,String name)throws ProtocolException{
        number(fields,name);return EntityNumbers.byteOr(fields.get(name),0)!=0;
    }
    private static ByteTag flag(boolean v){return new ByteTag((byte)(v?1:0));}
    private static Number number(Map<String,Tag> fields,String name)throws ProtocolException{
        var raw=fields.get(name);
        if(raw==null)return null;
        var n=SavedPlayerPosition.number(raw);
        if(n==null)throw new ProtocolException("invalid saved entity number "+name);
        return n;
    }
    private static Vec3 vector(Map<String,Tag> fields,String name)throws ProtocolException{
        var raw=fields.get(name);
        if(raw==null)return SavedBodyMotion.REST;
        numericVector(raw,3);
        var v=SavedBodyMotion.vector(raw);
        if(v==null)throw new ProtocolException("invalid saved entity vector "+name);
        return v;
    }
    private static void numericVector(Tag raw,int length)throws ProtocolException{
        boolean valid=switch(raw){
            case ByteArrayTag a -> a.value().length==length;
            case IntArrayTag a -> a.value().length==length;
            case LongArrayTag a -> a.length()==length;
            case ListTag l -> l.elements().size()==length&&l.elements().stream().allMatch(t->SavedPlayerPosition.number(t)!=null);
            default -> false;
        };
        if(!valid)throw new ProtocolException("invalid saved entity vector");
    }
    private static ListTag vector(Vec3 v){
        return new ListTag(6,List.of(new DoubleTag(v.x()==0?0:v.x()),new DoubleTag(v.y()==0?0:v.y()),new DoubleTag(v.z()==0?0:v.z())));
    }
    private static double clamp(double value,double lo,double hi){return Math.clamp(value,lo,hi);}
    private static boolean finite(Vec3 v){return Double.isFinite(v.x())&&Double.isFinite(v.y())&&Double.isFinite(v.z());}
}

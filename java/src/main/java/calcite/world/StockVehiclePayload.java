package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Detached native ordinary vehicle own saved data, not a vehicle or container owner.
 * The raw physical entity, body, leash and unresolved contents remain authoritative. */
public final class StockVehiclePayload {
    public enum Kind { CART, CHEST_CART, FURNACE_CART, CHEST_BOAT }
    private static final Set<String> CHEST_BOATS=Set.of("minecraft:oak_chest_boat","minecraft:spruce_chest_boat",
            "minecraft:birch_chest_boat","minecraft:jungle_chest_boat","minecraft:acacia_chest_boat","minecraft:cherry_chest_boat",
            "minecraft:dark_oak_chest_boat","minecraft:pale_oak_chest_boat","minecraft:mangrove_chest_boat","minecraft:poplar_chest_boat",
            "minecraft:bamboo_chest_raft");
    /** Native raw saved cart fields. Display and drive data stay unresolved/inert. */
    public record CartData(int displayOffset,boolean flipped,boolean savedHasTicked,Optional<Tag> unresolvedDisplay,
                           int fuel,double pushX,double pushZ){}
    /** A pending loot descriptor only. It never loads, generates or transfers a stack. */
    public record PendingLoot(String id,long seed){}
    private final int row;
    private final String type;
    private final Kind kind;
    private final CartData cart;
    private final PendingLoot pending;
    private final long loadedLootSeed;
    private final List<Optional<CompoundTag>> unresolvedCargo;
    private final CompoundTag savedOwn;
    private final Tag cargoGiven;
    private StockVehiclePayload(int row,String type,Kind kind,CartData cart,PendingLoot pending,long seed,
                                List<Optional<CompoundTag>> cargo,CompoundTag savedOwn,Tag cargoGiven){
        this.row=row;this.type=type;this.kind=kind;this.cart=cart;this.pending=pending;this.loadedLootSeed=seed;
        this.unresolvedCargo=List.copyOf(cargo);this.savedOwn=savedOwn;this.cargoGiven=cargoGiven;
    }
    /** Physical root ordinal, not an allocated entity ID. */
    public int row(){return row;}
    public String type(){return type;}
    public Kind kind(){return kind;}
    public Optional<CartData> cart(){return Optional.ofNullable(cart);}
    public Optional<PendingLoot> pendingLoot(){return Optional.ofNullable(pending);}
    /** Native retained seed; a stray seed is not saved where no table reads. */
    public long loadedLootSeed(){return loadedLootSeed;}
    /** Actual native pending cargo slot projection, not a decoded inventory. */
    public List<Optional<CompoundTag>> unresolvedCargo(){return unresolvedCargo;}
    /** Explicit read-only native ItemStackWithSlot projection for existing
     * stock chest vehicles. The raw stage and physical roots stay untouched.
     * Empty Optional means unsupported/opaque, not an empty container. */
    public Optional<CompoundTag> stockCargo(){return StockVehicleCargo.read(kind,pending,cargoGiven);}

    /** Canonical native own subpayload only, not a replacement entity root. */
    public CompoundTag savedOwn(){return savedOwn;}
    static StockVehiclePayload read(int row,CompoundTag raw){
        var m=raw.children();if(!(m.get("id") instanceof StringTag id))return null;
        Kind kind=switch(id.value()){
            case "minecraft:minecart"->Kind.CART;case "minecraft:chest_minecart"->Kind.CHEST_CART;
            case "minecraft:furnace_minecart"->Kind.FURNACE_CART;
            default->CHEST_BOATS.contains(id.value())?Kind.CHEST_BOAT:null;
        };
        // Command, spawner, TNT, hopper and other vehicle/entity types are not interpreted.
        if(kind==null)return null;
        var out=new HashMap<String,Tag>();CartData cart=null;
        if(kind!=Kind.CHEST_BOAT){
            Tag display=m.get("DisplayState");if(display!=null)out.put("DisplayState",display);
            int defaultOffset=kind==Kind.CHEST_CART?8:6,offset=integer(m.get("DisplayOffset"),defaultOffset);
            if(offset!=defaultOffset)out.put("DisplayOffset",new IntTag(offset));
            boolean flipped=flag(m.get("FlippedRotation")),hasTicked=flag(m.get("HasTicked"));
            out.put("FlippedRotation",tag(flipped));out.put("HasTicked",tag(hasTicked));
            int fuel=0;double x=0,z=0;
            if(kind==Kind.FURNACE_CART){
                x=numberDouble(m.get("PushX"));z=numberDouble(m.get("PushZ"));fuel=shortValue(m.get("Fuel"));
                out.put("PushX",new DoubleTag(x));out.put("PushZ",new DoubleTag(z));out.put("Fuel",new ShortTag((short)fuel));
            }
            cart=new CartData(offset,flipped,hasTicked,Optional.ofNullable(display),fuel,x,z);
        }
        var cargo=new ArrayList<Optional<CompoundTag>>();PendingLoot pending=null;long seed=0;
        if(kind==Kind.CHEST_CART||kind==Kind.CHEST_BOAT){
            for(int i=0;i<27;i++)cargo.add(Optional.empty());
            String loot=m.get("LootTable") instanceof StringTag t?identifier(t.value()):null;
            seed=longValue(m.get("LootTableSeed"));
            if(loot!=null){
                pending=new PendingLoot(loot,seed);out.put("LootTable",new StringTag(loot));
                if(seed!=0)out.put("LootTableSeed",new LongTag(seed));
            }else{
                if(m.get("Items") instanceof ListTag list)for(int i=0;i<list.elements().size();i++){
                    if(!(ChunkSidecarNbt.item(list,i) instanceof CompoundTag item))continue;
                    var contents=item.children();int at=0;
                    Tag slot=contents.get("Slot");
                    if(slot!=null){Number n=ChunkSidecarNbt.number(slot);if(n==null)continue;
                        at=n.intValue()&255;} // native CODEC.INT truncation, not NumericTag.intValue floor
                    if(at>=27)continue;
                    var stack=new LinkedHashMap<>(contents);stack.remove("Slot");
                    cargo.set(at,Optional.of(new CompoundTag(stack)));
                }
                // Native slotted saves actual stack compounds in index order.
                // Neither stack IDs nor unknown component data are interpreted.
                var slots=new ArrayList<Tag>();
                for(int i=0;i<cargo.size();i++)if(cargo.get(i).isPresent()){
                    var with=new HashMap<String,Tag>();with.put("Slot",new ByteTag((byte)i));
                    with.putAll(cargo.get(i).orElseThrow().children());slots.add(new CompoundTag(with));
                }
                out.put("Items",new ListTag(slots.isEmpty()?0:10,slots));
            }
        }
        return new StockVehiclePayload(row,id.value(),kind,cart,pending,seed,cargo,new CompoundTag(out),m.get("Items"));
    }
    /** Native Identifier.read_codec for an inert saved local tag, no lookup. */
    private static String identifier(String raw){
        int colon=raw.indexOf(':');String namespace=colon<=0?"minecraft":raw.substring(0,colon),path=colon<0?raw:raw.substring(colon+1);
        if(namespace.equals("..")||!valid(namespace,false)||!valid(path,true))return null;
        return namespace+":"+path;
    }
    private static boolean valid(String text,boolean path){
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);if(!(c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'||c=='.'||c=='-'||path&&c=='/'))return false;
        }
        return true;
    }
    private static ByteTag tag(boolean on){return new ByteTag((byte)(on?1:0));}
    private static boolean flag(Tag t){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return false;
        return t instanceof FloatTag||t instanceof DoubleTag?Math.clamp((int)Math.floor(n.doubleValue()),-128,127)!=0:n.byteValue()!=0;
    }
    private static int integer(Tag t,int fallback){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return fallback;
        return t instanceof FloatTag||t instanceof DoubleTag?(int)Math.floor(n.doubleValue()):n.intValue();
    }
    private static short shortValue(Tag t){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return 0;
        return t instanceof FloatTag||t instanceof DoubleTag?(short)Math.clamp((long)Math.floor(n.doubleValue()),-32768,32767):n.shortValue();
    }
    private static long longValue(Tag t){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return 0;
        return t instanceof FloatTag||t instanceof DoubleTag?(long)Math.floor(n.doubleValue()):n.longValue();
    }
    private static double numberDouble(Tag t){
        Number n=ChunkSidecarNbt.number(t);if(n==null)return 0D;double v=n.doubleValue();
        return v==0D?0D:Double.isNaN(v)?Double.NaN:v;
    }
}

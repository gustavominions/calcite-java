package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** CAL-2676 typed block entity declarations for an explicitly selected detached registry.
 * This binds identity and recipient FULL metadata, not a live plugin ticker or admission. */
public final class GeneratedBlockEntityDeclarations {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final Set<String> FIELDS=Set.of("blocks","ticks","sync");
    private GeneratedBlockEntityDeclarations(){}
    public record Definition(String name,CompoundTag fields){
        public Definition{Objects.requireNonNull(name);Objects.requireNonNull(fields);}
    }
    /** Native BlockEntityDef's allowed block names, tick and sync fields. The
     * actual block->entity association used by view_of is defined on each block. */
    public record Type(String name,List<String> blocks,boolean ticks,boolean sync) {
        public Type{blocks=List.copyOf(blocks);}
    }
    public record Bound(GeneratedBlockRegistry registry,List<Type> types,List<StockBlockEntityView.Type> viewTypes){
        public Bound{
            Objects.requireNonNull(registry);types=List.copyOf(types);viewTypes=List.copyOf(viewTypes);
            if(types.size()!=viewTypes.size())throw new IllegalArgumentException("block entity type count differs");
            for(int i=0;i<types.size();i++)if(!types.get(i).name().equals(viewTypes.get(i).name())
                    ||types.get(i).sync()!=viewTypes.get(i).sync())
                throw new IllegalArgumentException("block entity type order or sync differs");
        }
    }
    public static Bound bind(GeneratedBlockDeclarations.Bound blocks,List<Definition> definitions){
        var types=new ArrayList<Type>();var indices=new HashMap<String,Integer>();
        for(var def:List.copyOf(definitions)){
            String name=identifier(def.name());
            if(!name.equals(def.name())||STOCK.blockEntityType(name)>=0||indices.putIfAbsent(name,types.size())!=null)
                throw new IllegalArgumentException("invalid or duplicate block entity type "+name);
            var fields=def.fields().children();
            for(String key:fields.keySet())if(!FIELDS.contains(key))
                throw new UnsupportedOperationException("unbound block entity field "+key);
            var allowed=new ArrayList<String>();
            if(fields.containsKey("blocks")){
                if(!(fields.get("blocks") instanceof ListTag list))throw new IllegalArgumentException("blocks isn't a list");
                for(Tag entry:list.elements()){
                    if(!(entry instanceof StringTag text))throw new IllegalArgumentException("blocks lists something that isn't an ID");
                    allowed.add(identifier(text.value()));
                }
            }
            types.add(new Type(name,allowed,bool(fields,"ticks",false),bool(fields,"sync",true)));
        }
        var registry=blocks.registry();var codec=registry.stateCodec();
        var owners=new ArrayList<List<String>>(types.size());
        for(int i=0;i<types.size();i++)owners.add(new ArrayList<>());
        // Native view_of iterates each declared block once, finds its block_entity
        // type by registered name, and combines the shown type of every state.
        // An unknown association or a type referenced by no block maps to no type.
        for(int i=STOCK.blockTypeCount();i<codec.blockTypeCount();i++){
            String name=codec.blockName(i);String entity=blocks.blockEntities().get(name);
            Integer owner=entity==null?null:indices.get(entity);
            if(owner!=null)owners.get(owner).add(name);
        }
        var viewTypes=new ArrayList<StockBlockEntityView.Type>();
        for(int i=0;i<types.size();i++){
            var type=types.get(i);
            viewTypes.add(new StockBlockEntityView.Type(type.name(),owners.get(i),type.sync()));
        }
        return new Bound(registry,types,viewTypes);
    }
    private static String identifier(String value){
        int colon=value.indexOf(':');
        String namespace=colon<=0?"minecraft":value.substring(0,colon),path=colon<0?value:value.substring(colon+1);
        if(namespace.equals("..")||!namespace.matches("[a-z0-9_.-]*")||!path.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("not an identifier");
        return namespace+":"+path;
    }
    private static boolean bool(Map<String,Tag> fields,String name,boolean fallback){
        if(!fields.containsKey(name))return fallback;
        return switch(fields.get(name)){
            case ByteTag n -> n.value()!=0;case ShortTag n -> n.value()!=0;case IntTag n -> n.value()!=0;
            case LongTag n -> n.value()!=0;case FloatTag n -> n.value()!=0;case DoubleTag n -> n.value()!=0;
            default -> throw new IllegalArgumentException(name+" isn't a bool");
        };
    }
}

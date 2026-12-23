package calcite.wire;

import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Value;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

/** Immutable pinned defaults. Names and models are per item; the other components share profiles. */
final class StockItemDefaults extends AbstractMap<Component,Value> {
    private static final Component[] TYPES=Component.values();
    private record Shape(byte[] slots,Component[] keys) {}
    private record Profile(Shape shape,Value[] values) {}
    private final Value name,model;
    private final Profile profile;

    private StockItemDefaults(Value name,Value model,Profile profile) {
        this.name=name;
        this.model=model;
        this.profile=profile;
    }
    @Override public Value get(Object key) {
        Objects.requireNonNull(key);
        if(key==Component.ITEM_NAME)return name;
        if(key==Component.ITEM_MODEL)return model;
        if(!(key instanceof Component c))return null;
        return profile.values[Byte.toUnsignedInt(profile.shape.slots[c.ordinal()])];
    }
    @Override public boolean containsKey(Object key){return get(key)!=null;}
    @Override public int size(){return profile.values.length+1;}
    @Override public Set<Entry<Component,Value>> entrySet(){
        return new AbstractSet<>() {
            @Override public int size(){return StockItemDefaults.this.size();}
            @Override public Iterator<Entry<Component,Value>> iterator(){
                return new Iterator<>() {
                    private int at;
                    public boolean hasNext(){return at<size();}
                    public Entry<Component,Value> next(){
                        if(!hasNext())throw new NoSuchElementException();
                        int i=at++;
                        if(i==0)return Map.entry(Component.ITEM_NAME,name);
                        if(i==1)return Map.entry(Component.ITEM_MODEL,model);
                        return Map.entry(profile.shape.keys[i-2],profile.values[i-1]);
                    }
                };
            }
        };
    }
    /** Discarded after loading this registry; nothing is shared between registry generations. */
    static final class Pool {
        private final Map<Map<Component,Value>,Profile> profiles=new HashMap<>();
        private final Map<Set<Component>,Shape> shapes=new HashMap<>();

        StockItemDefaults bind(EnumMap<Component,Value> source) {
            var name=Objects.requireNonNull(source.remove(Component.ITEM_NAME));
            var model=Objects.requireNonNull(source.remove(Component.ITEM_MODEL));
            var profile=profiles.get(source);
            if(profile==null){
                var shape=EnumSet.noneOf(Component.class);
                shape.addAll(source.keySet());
                var layout=shapes.computeIfAbsent(shape,types->{
                    if(types.size()>255)throw new IllegalStateException("too many stock default components");
                    var indices=new byte[TYPES.length];
                    int i=0;
                    for(Component t:types)indices[t.ordinal()]=(byte)++i;
                    return new Shape(indices,types.toArray(Component[]::new));
                });
                var values=new Value[shape.size()+1];
                for(var t:shape)values[Byte.toUnsignedInt(layout.slots[t.ordinal()])]=Objects.requireNonNull(source.get(t));
                profile=new Profile(layout,values);
                profiles.put(Map.copyOf(source),profile);
            }
            return new StockItemDefaults(name,model,profile);
        }
    }
}

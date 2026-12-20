package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemUseData.References;
import calcite.wire.StockItemUseData.Registry;
import calcite.world.CommandSnbtPrefix;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Detached block, state and NBT selectors. These are never evaluated against a live block. */
public record StockItemBlockFilter(List<Selector> selectors) implements ScalarItemStacks.Value {
    public static final int LIMIT = 24;
    private static final int STATE_LIMIT = 24, WORD = 128;

    public StockItemBlockFilter {
        selectors = List.copyOf(selectors);
        if (selectors.isEmpty() || selectors.size() > LIMIT) throw new IllegalArgumentException("stock selector count outside bounds");
    }

    public sealed interface Matcher permits Match, Range {
        Tag saved();
        void write(PacketWriter w);
    }
    public record Match(String value) implements Matcher {
        public Match { checkWord(value); }
        public Tag saved() { return new StringTag(value); }
        public void write(PacketWriter w) { w.bool(true).string(value,WORD); }
    }
    public record Range(String minimum, String maximum) implements Matcher {
        public Range {
            if (minimum != null) checkWord(minimum);
            if (maximum != null) checkWord(maximum);
        }
        public Tag saved() {
            var fields = new HashMap<String,Tag>();
            if (minimum != null) fields.put("min",new StringTag(minimum));
            if (maximum != null) fields.put("max",new StringTag(maximum));
            return new CompoundTag(fields);
        }
        public void write(PacketWriter w) {
            w.bool(false);
            writeWord(w,minimum);
            writeWord(w,maximum);
        }
    }
    private static final List<String> TESTS=List.of("damage","enchantments","stored_enchantments","potion_contents",
            "custom_data","container","bundle_contents","firework_explosion","fireworks","writable_book_content",
            "written_book_content","attribute_modifiers","trim","jukebox_playable","villager/variant");
    public record Partial(boolean test,String key,Tag value) {}
    public record Selector(References blocks, Map<String,Matcher> state, StockItemMetadata nbt,
                           Map<ScalarItemStacks.Component,ScalarItemStacks.Value> exact,List<Partial> partial) {
        public Selector(References blocks, Map<String,Matcher> state) { this(blocks, state, null); }
        public Selector(References blocks, Map<String,Matcher> state, StockItemMetadata nbt) {
            this(blocks,state,nbt,Map.of(),List.of());
        }
        public Selector {
            exact=Collections.unmodifiableMap(new LinkedHashMap<>(exact));
            partial=List.copyOf(partial);
            if(exact.size()>256 || partial.size()>64)throw new IllegalArgumentException("stock selector tests outside bounds");
            if (blocks != null && blocks.registry() != Registry.BLOCKS)
                throw new IllegalArgumentException("selector requires stock block references");
            if (state != null) {
                if (state.size() > STATE_LIMIT) throw new IllegalArgumentException("stock state selector too wide");
                var fields = new LinkedHashMap<String,Matcher>();
                for (var e : state.entrySet()) {
                    checkWord(e.getKey());
                    fields.put(e.getKey(),java.util.Objects.requireNonNull(e.getValue()));
                }
                state = Collections.unmodifiableMap(fields);
            }
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (blocks != null) fields.put("blocks",blocks.saved());
            if (state != null) {
                var settings = new HashMap<String,Tag>();
                state.forEach((key,value) -> settings.put(key,value.saved()));
                fields.put("state",new CompoundTag(settings));
            }
            if (nbt != null) fields.put("nbt",new StringTag(CommandSnbtPrefix.print(nbt.saved())));
            if(!exact.isEmpty()) {
                var components=new HashMap<String,Tag>();
                exact.forEach((key,value)->components.put(key.key(),StockItemData.savedComponent(value)));
                fields.put("components",new CompoundTag(components));
            }
            if(!partial.isEmpty()) {
                var predicates=new HashMap<String,Tag>();
                partial.forEach(p->predicates.put(p.key(),p.value()));
                fields.put("predicates",new CompoundTag(predicates));
            }
            return new CompoundTag(fields);
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.bool(blocks != null);
            if (blocks != null) blocks.write(items,w);
            w.bool(state != null);
            if (state != null) {
                w.varInt(state.size());
                for (var e : state.entrySet()) {
                    w.string(e.getKey(),WORD);
                    e.getValue().write(w);
                }
            }
            w.bool(nbt != null);
            if (nbt != null) nbt.write(w);
            w.varInt(exact.size());
            for(var entry:exact.entrySet()) {
                w.varInt(items.componentId(entry.getKey()));
                items.writeDetachedComponent(w,entry.getKey(),entry.getValue());
            }
            w.varInt(partial.size());
            for(var p:partial) {
                w.bool(p.test());
                String bare=p.key().substring("minecraft:".length());
                if(p.test()) {
                    int id=TESTS.indexOf(bare);
                    if(id<0)throw new ProtocolException("unknown stock component predicate");
                    w.varInt(id);
                } else {
                    var component=java.util.Arrays.stream(ScalarItemStacks.Component.values())
                            .filter(c->c.key().equals(p.key())).findFirst().orElse(null);
                    if(component==null)throw new ProtocolException("unknown stock component predicate");
                    w.varInt(items.componentId(component));
                }
                try {w.raw(NbtCodec.writeNetwork(p.value()));}
                catch(java.io.IOException invalid){throw new ProtocolException("cannot write stock component predicate");}
            }
        }
    }

    public Tag saved() {
        if (selectors.size() == 1) return selectors.getFirst().saved();
        return new ListTag(10,selectors.stream().map(r -> (Tag)r.saved()).toList());
    }
    static StockItemBlockFilter read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
        int size = r.count(LIMIT);
        if (size == 0) throw new ProtocolException("stock block selector list is empty");
        var selectors = new ArrayList<Selector>(size);
        try {
            for (int i = 0; i < size; i++) {
                var refs = r.bool() ? References.read(items,r,Registry.BLOCKS) : null;
                Map<String,Matcher> state = null;
                if (r.bool()) {
                    int count = r.count(STATE_LIMIT);
                    state = new HashMap<>(16);
                    for (int j = 0; j < count; j++) {
                        String key = r.string(WORD);
                        var matcher = r.bool() ? new Match(r.string(WORD)) : new Range(readWord(r),readWord(r));
                        state.put(key,matcher);
                    }
                }
                StockItemMetadata nbt = r.bool() ? StockItemMetadata.read(r) : null;
                int exactCount=r.count(256);
                var exact=new LinkedHashMap<ScalarItemStacks.Component,ScalarItemStacks.Value>();
                for(int j=0;j<exactCount;j++) {
                    var component=items.detachedComponent(r.varInt());
                    exact.put(component,items.readDetachedComponent(r,component));
                }
                int partialCount=r.count(64);
                var partial=new ArrayList<Partial>(partialCount);
                for(int j=0;j<partialCount;j++) {
                    boolean test=r.bool();
                    int id=r.varInt();
                    String key;
                    if(test) {
                        if(id<0||id>=TESTS.size())throw StockItemWireDiagnostic.unknownId(id);
                        key="minecraft:"+TESTS.get(id);
                    } else key=items.detachedComponent(id).key();
                    Tag value;
                    try {value=NbtCodec.readNetwork(r,new Limits(16,1024,32<<10,256));}
                    catch(java.io.IOException invalid){throw StockItemWireDiagnostic.nbtFailure(invalid);}
                    if(value instanceof End)throw StockItemWireDiagnostic.failure("io.netty.handler.codec.DecoderException: Expected non-null compound tag");
                    partial.add(new Partial(test,key,value));
                }
                selectors.add(new Selector(refs,state,nbt,exact,partial));
            }
            return new StockItemBlockFilter(selectors);
        } catch (IllegalArgumentException outside) { throw new ProtocolException("stock block selector outside bounds"); }
    }
    void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
        w.varInt(selectors.size());
        for (var selector : selectors) selector.write(items,w);
    }

    private static void checkWord(String value) {
        if (value.length() > WORD || !ScalarItemStacks.itemLiteralAllowed(value))
            throw new IllegalArgumentException("invalid stock selector property");
    }
    private static String readWord(PacketReader r) throws ProtocolException { return r.bool() ? r.string(WORD) : null; }
    private static void writeWord(PacketWriter w,String value) {
        w.bool(value != null);
        if (value != null) w.string(value,WORD);
    }
}

package calcite.world;

// Detached portion of Calcite CAL-2676, worldgen/custom_features.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.pack.ServerWorldgenBindings;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Explicit host-selected custom configured feature callbacks on detached stock regions.
 * This is not an ABI slot, provider election, guest loader or enabled server capability.
 * All callbacks and their temporary region loans use the actual placement thread. */
public final class CustomFeatureHook {
    public static final int PROVIDER_FEATURE=15, OP_PLACE=0, SITE_SIDE=33, NOT_THERE=-1;
    @FunctionalInterface public interface Provider {boolean place(byte[] input,Site site);}

    // Native is_feature_type, including stock types not implemented in this port. A
    // plugin must not replace a known vanilla kind through the custom-type callback.
    private static final Set<String> STOCK=Set.of(("bamboo block_blob block_column block_pile blue_ice bonus_chest chorus_plant coral_claw "
            +"coral_tree crevasse delta_feature disk end_gateway end_island end_platform end_podium end_spike "
            +"fallen_tree fill_layer fossil freeze_top_layer geode huge_brown_mushroom huge_fungus huge_red_mushroom iceberg lake large_speleothem monster_room multiface_growth "
            +"netherrack_replace_blobs no_op ore overlay projected_random_patchy_square random_boolean_selector random_neighbor_spread random_selector replace_single_block root_system "
            +"scattered_ore sculk_patch sequence simple_block simple_random_selector single_block_pillar speleothem speleothem_cluster spike spring_feature stepped_column_cluster template tree "
            +"underwater_magma vegetation_patch vines void_start_platform waterlogged_vegetation_patch weighted_random_selector").split(" "));
    private final Map<String,Provider> selected;
    private final ServerWorldgenBindings bindings;

    /** The caller supplies the already selected providers, not competing plugin claims. */
    public CustomFeatureHook(Map<String,Provider> selected) {this(selected,null);}

    /** Only the selected pack snapshot, not unselected pack files or stock overrides. */
    public CustomFeatureHook(Map<String,Provider> selected,ServerWorldgenBindings bindings) {
        for(var id:selected.keySet()){
            if(!id.equals(ClimateRouter.qualified(id))||id.endsWith(":")||isStockType(id))
                throw new IllegalArgumentException("invalid custom feature type: "+id);
        }
        this.selected=Map.copyOf(selected);this.bindings=bindings;
    }
    public static boolean isStockType(String kind){return kind.startsWith("minecraft:")&&STOCK.contains(kind.substring(10));}
    public boolean has(String kind){return selected.containsKey(kind);}
    Optional<Map<?,?>> definition(String registry,String name){
        return bindings==null?Optional.empty():bindings.definition(registry,name);
    }
    boolean selectedType(Map<?,?> configured){
        return has(ClimateRouter.qualified(SurfaceAssets.text(configured.get("type"))));
    }
    // Ordinary placement codecs take typed numbers. Convert just their definitions,
    // preserving the exact configured custom feature object for its payload.
    static Object placement(Object raw){return JsonReader.parseFrame(compact(raw));}
    private static String compact(Object raw){var out=new StringBuilder();json(out,raw,0);return out.toString();}

    /** Seal the configured object at parse time, not after the host's placement work begins.
     * Use JsonReader.parseComponent for source JSON: unique ordered keys and exact number
     * tokens, matching native compact object encoding. Programmatic numeric values remain
     * usable, but cannot recover lexical tokens discarded before this boundary. */
    Prepared prepare(String kind,Map<?,?> configured){
        var provider=Objects.requireNonNull(selected.get(kind),"unselected custom feature type");
        if(!kind.equals(ClimateRouter.qualified(SurfaceAssets.text(configured.get("type")))))
            throw new IllegalArgumentException("custom feature type mismatch");
        return new Prepared(provider,compact(configured).getBytes(StandardCharsets.UTF_8));
    }

    static final class Prepared {
        private final Provider provider;
        private final byte[] json;
        private Prepared(Provider provider,byte[] json){this.provider=provider;this.json=json;}
        boolean place(FeatureRegion region,WorldgenRandom random,FeatureRegion.Pos pos){
            // Saved full/imposter writes and wider registries require their real owner
            // bindings. Do not present this narrow detached primitive as those capabilities.
            if(!region.supportsDetachedCustomFeature())return false;
            var frame=ByteBuffer.allocate(Math.addExact(24,json.length)).order(ByteOrder.LITTLE_ENDIAN);
            frame.putInt(OP_PLACE).putInt(pos.x()).putInt(pos.y()).putInt(pos.z())
                    .putInt(region.level().minY()).putInt(region.level().height()).put(json);
            var site=new Site(region,random);
            try {return provider.place(frame.array(),site);}
            catch(RuntimeException failed){return false;} // already committed valid writes remain
            finally {site.expire();}
        }
    }

    /** One synchronous placement loan. No region references, raw arrays or reusable RNG escape. */
    public static final class Site {
        private final Thread owner=Thread.currentThread();
        private FeatureRegion region;
        private WorldgenRandom random;
        private Site(FeatureRegion region,WorldgenRandom random){this.region=region;this.random=random;}
        private void requireLive(){if(Thread.currentThread()!=owner||region==null)throw new IllegalStateException("expired or foreign feature site");}
        private void expire(){region=null;random=null;}

        /** The highest bits of one actual 32-bit feature RNG draw (not a fresh seed or bounded draw). */
        public int next(int bits){
            requireLive();if(bits<1||bits>32)throw new IllegalArgumentException("expected 1..32 bits");
            int all=random.nextInt();return bits==32?all:all>>>(32-bits);
        }

        /** Registry block ID, not state ID. Unknown tags are false, invalid block IDs absent. */
        public Optional<Boolean> inTag(int block,String name){
            requireLive();var registry=VanillaWorldRegistries.v26_4_1();
            if(block<0||block>=registry.blockTypeCount())return Optional.empty();
            if(name==null)return Optional.of(false);
            try {
                if(!name.equals(ClimateRouter.qualified(name))||!region.facts().hasTag("block",name))return Optional.of(false);
            }catch(IllegalArgumentException invalid){return Optional.of(false);}
            return Optional.of(region.facts().resolve("block","#"+name).contains(registry.definitionAt(block).name()));
        }

        /** Heightmap ordinal from the pinned six kinds; missing outside the nine columns. */
        public OptionalInt height(int kind,int x,int z){
            requireLive();var kinds=WorldChunk.Heightmap.values();
            if(kind<0||kind>=kinds.length||region.chunk(x,z)==null)return OptionalInt.empty();
            return OptionalInt.of(region.height(kinds[kind],x,z));
        }

        /** Inclusive box, Y/Z/X order, four little-endian bytes per state. -1 outside writable bounds. */
        public Optional<byte[]> states(int x0,int y0,int z0,int x1,int y1,int z1){
            requireLive();long sx=(long)x1-x0+1,sy=(long)y1-y0+1,sz=(long)z1-z0+1;
            if(sx<1||sy<1||sz<1||sx>SITE_SIDE||sy>SITE_SIDE||sz>SITE_SIDE)return Optional.empty();
            var out=ByteBuffer.allocate((int)(4*sx*sy*sz)).order(ByteOrder.LITTLE_ENDIAN);
            // Offsets avoid wrapping an inclusive loop when an endpoint is Integer.MAX_VALUE.
            for(int dy=0;dy<sy;dy++)for(int dz=0;dz<sz;dz++)for(int dx=0;dx<sx;dx++){
                var pos=new FeatureRegion.Pos(x0+dx,y0+dy,z0+dz);
                out.putInt(region.canWrite(pos)?region.section(pos):NOT_THERE);
            }
            return Optional.of(out.array());
        }

        /** Pure Site.put codes: 0 success, 1 malformed/unknown state, 2 outside writable bounds.
         * Validate every row before any bulk section write, in original row order. Does not
         * update heightmaps, shape, POIs, block entities or ticks. Duplicate rows are allowed. */
        public int put(byte[] rows){
            requireLive();Objects.requireNonNull(rows);
            if(rows.length%16!=0)return 1;
            // Native host owns a copy of the guest's row payload. Retain that same
            // guarantee against an array alias changing after validation.
            var in=ByteBuffer.wrap(rows.clone()).order(ByteOrder.LITTLE_ENDIAN);
            int states=VanillaWorldRegistries.v26_4_1().blockStates().size();
            while(in.hasRemaining()){
                var p=new FeatureRegion.Pos(in.getInt(),in.getInt(),in.getInt());int state=in.getInt();
                if(state<0||state>=states)return 1;
                if(!region.canWrite(p))return 2;
            }
            in.rewind();
            while(in.hasRemaining()){
                var p=new FeatureRegion.Pos(in.getInt(),in.getInt(),in.getInt());region.direct(p,in.getInt());
            }
            return 0;
        }
    }

    private static void json(StringBuilder out,Object value,int depth){
        if(depth>64)throw new IllegalArgumentException("custom feature JSON nesting");
        if(value==null||value instanceof Boolean)out.append(value);
        else if(value instanceof JsonReader.NumberToken n){
            // NumberToken is public; ensure a programmatically authored token is a JSON number.
            if(!(JsonReader.parseComponent(n.text()) instanceof JsonReader.NumberToken checked)||!checked.text().equals(n.text()))
                throw new IllegalArgumentException("invalid custom feature number");
            out.append(n.text());
        }else if(value instanceof Number n){
            String text=n.toString();if(!(JsonReader.parseComponent(text) instanceof JsonReader.NumberToken))
                throw new IllegalArgumentException("invalid custom feature number");out.append(text);
        }else if(value instanceof String s)quote(out,s);
        else if(value instanceof List<?> list){
            out.append('[');boolean first=true;for(var child:list){if(!first)out.append(',');first=false;json(out,child,depth+1);}out.append(']');
        }else if(value instanceof Map<?,?> map){
            out.append('{');boolean first=true;for(var e:map.entrySet()){
                if(!(e.getKey() instanceof String key))throw new IllegalArgumentException("nontext feature key");
                if(!first)out.append(',');first=false;quote(out,key);out.append(':');json(out,e.getValue(),depth+1);
            }out.append('}');
        }else throw new IllegalArgumentException("unsupported custom feature JSON value");
    }
    private static void quote(StringBuilder out,String text){
        text=JsonReader.componentString(text);out.append('"');
        String hex="0123456789abcdef";
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c=='"'||c=='\\')out.append('\\').append(c);
            else if(c=='\n')out.append("\\n");
            else if(c<32)out.append("\\u00").append(hex.charAt(c>>4)).append(hex.charAt(c&15));
            else out.append(c);
        }
        out.append('"');
    }
}

package calcite.world;

// Port of the pinned MIT Calcite worldgen/jigsaw.calx pool and template connector readers.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Read-only pool and connector projection for authenticated stock 26.4.1 jigsaw starts. */
public final class JigsawPools {
    private static final int ENTRY_LIMIT=1<<20, TEMPLATE_LIMIT=2<<20;
    private static final String POOLS="data/minecraft/worldgen/template_pool/";
    private static final String TEMPLATES="data/minecraft/structure/";
    static final String EMPTY="minecraft:empty";
    private static final Set<String> STOCK=Set.of("abandoned_camp","village","trial_chambers",
            "trail_ruins","pillager_outpost","ancient_city","bastion");

    record Point(int x,int y,int z) {
        Point plus(Point other) { return new Point(x+other.x,y+other.y,z+other.z); }
        Point minus(Point other) { return new Point(x-other.x,y-other.y,z-other.z); }
        Point rotate(int turn) {
            return switch (turn) {
                case 0 -> this;
                case 1 -> new Point(-z,y,x);
                case 2 -> new Point(-x,y,-z);
                case 3 -> new Point(z,y,-x);
                default -> throw new IllegalArgumentException("invalid jigsaw rotation");
            };
        }
    }

    enum Direction {
        DOWN(0,-1,0), UP(0,1,0), NORTH(0,0,-1), SOUTH(0,0,1), WEST(-1,0,0), EAST(1,0,0);
        final Point step;
        Direction(int x,int y,int z) { step=new Point(x,y,z); }
        Direction rotate(int rotation) {
            var transformed=step.rotate(rotation);
            for (Direction option:values()) if (option.step.equals(transformed)) return option;
            throw new AssertionError();
        }
        boolean vertical() { return this==UP || this==DOWN; }
        Direction opposite() { return values()[ordinal()^1]; }
        static Direction read(String name) {
            return switch(name) {
                case "down" -> DOWN; case "up" -> UP; case "north" -> NORTH; case "south" -> SOUTH;
                case "west" -> WEST; case "east" -> EAST;
                default -> throw new IllegalArgumentException("unrecognized template connector rotation");
            };
        }
    }

    record Connector(Point pos,Direction front,Direction top,boolean rollable,
                     String name,String pool,String target,int placement,int selection) {
        Connector at(Point origin,int rotation) {
            return new Connector(origin.plus(pos.rotate(rotation)),front.rotate(rotation),top.rotate(rotation),
                    rollable,name,pool,target,placement,selection);
        }
        boolean attaches(Connector candidate) {
            return front==candidate.front.opposite() && (rollable || top==candidate.top)
                    && (candidate.name==null || target.equals(candidate.name));
        }
        /** Native can_attach_turned: test the raw target's direction
         * without constructing its translated/rotated connector. */
        boolean attachesTurned(Connector candidate,int turn) {
            return front==turned(candidate.front,turn).opposite()&&(rollable||top==turned(candidate.top,turn))
                    &&(candidate.name==null||target.equals(candidate.name));
        }
        private static Direction turned(Direction d,int turn){
            if(turn<0||turn>3)throw new IllegalArgumentException("invalid jigsaw rotation");
            if(d.vertical()||turn==0)return d;
            return switch(turn){
                case 1->switch(d){case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;default->throw new AssertionError();};
                case 2->d.opposite();
                case 3->switch(d){case NORTH->Direction.WEST;case WEST->Direction.SOUTH;case SOUTH->Direction.EAST;case EAST->Direction.NORTH;default->throw new AssertionError();};
                default->throw new AssertionError();
            };
        }
    }
    enum Kind { EMPTY,SINGLE,LEGACY,FEATURE,LIST }
    record Element(Kind kind,String location,Tag processors,boolean rigid,String liquid,List<Element> children) {
        Element {
            children=List.copyOf(children);
        }
        Element projected(boolean projection) {
            return new Element(kind,location,processors,projection,liquid,children.stream().map(e -> e.projected(projection)).toList());
        }
        Tag save() {
            var result=new HashMap<String,Tag>();
            var projection=new StringTag(rigid?"rigid":"terrain_matching");
            switch(kind) {
                case SINGLE,LEGACY -> {
                    result.put("location",new StringTag(location));
                    result.put("processors",processors);
                    result.put("projection",projection);
                    if (liquid!=null) result.put("override_liquid_settings",new StringTag(liquid));
                }
                case FEATURE -> {
                    result.put("feature",processors==null?new StringTag(location):processors);
                    result.put("projection",projection);
                }
                case LIST -> {
                    result.put("elements",new ListTag(10,children.stream().map(Element::save).toList()));
                    result.put("projection",projection);
                }
                case EMPTY -> { }
            }
            String type=switch(kind) {
                case SINGLE -> "single"; case LEGACY -> "legacy_single"; case FEATURE -> "feature";
                case LIST -> "list"; case EMPTY -> "empty";
            };
            result.put("element_type",new StringTag("minecraft:"+type+"_pool_element"));
            return new CompoundTag(result);
        }
    }

    record Pool(String id,String fallback,List<Element> weighted) {
        Pool { weighted=List.copyOf(weighted); }
    }
    private record Template(Point size,List<List<Connector>> palettes) {}
    private final Map<String,Pool> pools;
    private final Map<String,Template> templates;
    private JigsawPools(Map<String,Pool> pools,Map<String,Template> templates) {
        this.pools=Map.copyOf(pools);
        this.templates=Map.copyOf(templates);
    }

    /** Accepts only the authenticated official bundle; no extraction to arbitrary filesystem paths. */
    public static JigsawPools openAbandonedCamps(Path localBundle) throws IOException {
        return open(localBundle,Set.of("abandoned_camp"));
    }

    public static JigsawPools openStock(Path localBundle) throws IOException {
        return open(localBundle,STOCK);
    }

    private static JigsawPools open(Path localBundle,Set<String> families) throws IOException {
        return open(VerifiedVanillaBundle.open(localBundle),families);
    }

    public static JigsawPools openStock(VerifiedVanillaBundle bundle)throws IOException{
        return open(bundle,STOCK);
    }

    private static JigsawPools open(VerifiedVanillaBundle bundle,Set<String> families)throws IOException {
        var pools=new HashMap<String,Pool>();
        var templates=new HashMap<String,Template>();
        try (var zip=bundle.worldEntries()) {
            for (var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                String path=entry.getName();
                if (path.startsWith(POOLS) && path.endsWith(".json")) {
                    String name=path.substring(POOLS.length(),path.length()-5);
                    if (!belongs(name,families) && !name.equals("empty")) continue;
                    String id="minecraft:"+name;
                    byte[] payload=bounded(zip,ENTRY_LIMIT);
                    if (pools.putIfAbsent(id,pool(id,JsonReader.parseFrame(new String(payload,StandardCharsets.UTF_8))))!=null)
                        throw new IOException("duplicate jigsaw pool");
                } else if (path.startsWith(TEMPLATES) && path.endsWith(".nbt")) {
                    String name=path.substring(TEMPLATES.length(),path.length()-4);
                    if (!belongs(name,families)) continue;
                    String id="minecraft:"+name;
                    byte[] payload=bounded(zip,ENTRY_LIMIT);
                    if (templates.putIfAbsent(id,readTemplate(payload))!=null) throw new IOException("duplicate jigsaw template");
                }
            }
        } catch (IllegalArgumentException malformed) { throw new IOException("unsupported pinned pool or template content",malformed); }
        int poolCount=families.equals(STOCK)?245:58, templatesCount=families.equals(STOCK)?1291:297;
        if (pools.size()!=poolCount || templates.size()!=templatesCount || !pools.containsKey(EMPTY))
            throw new IOException("incomplete authenticated jigsaw asset projection: "+pools.size()+" pools, "+templates.size()+" templates");
        var catalog=new JigsawPools(pools,templates);
        for (Pool pool:pools.values()) catalog.pool(pool.fallback);
        return catalog;
    }

    private static boolean belongs(String name,Set<String> families) {
        int slash=name.indexOf('/');
        return slash>0 && families.contains(name.substring(0,slash));
    }
    /** A detached saved-start owner needs the authored element identities
     * and connector pool names, not the noise/placement worker or palettes.
     * Build this from the already authenticated complete stock catalog. */
    record SavedCampCatalog(Map<String,Set<Tag>> elements,Map<String,Set<String>> connectorPools) {
        boolean contains(String pool,Tag element){return elements.getOrDefault(pool,Set.of()).contains(element);}
        Set<String> connections(String template){return connectorPools.getOrDefault(template,Set.of());}
    }
    SavedCampCatalog savedCampCatalog(){
        if(!completeStock())throw new IllegalArgumentException("complete stock jigsaw source required");
        String prefix="minecraft:abandoned_camp/";
        var authored=new HashMap<String,Set<Tag>>();
        for(var pool:pools.values())if(pool.id().startsWith(prefix)){
            var elements=new java.util.HashSet<Tag>();
            for(var e:pool.weighted())elements.add(e.save());
            authored.put(pool.id(),Set.copyOf(elements));
        }
        var connectors=new HashMap<String,Set<String>>();
        for(var item:templates.entrySet())if(item.getKey().startsWith(prefix)){
            var targets=new java.util.HashSet<String>();
            for(var palette:item.getValue().palettes())for(var connector:palette)
                if(connector.pool().startsWith(prefix))targets.add(connector.pool());
            connectors.put(item.getKey(),Set.copyOf(targets));
        }
        if(authored.size()!=57||connectors.size()!=297)throw new IllegalStateException("incomplete stock saved camp catalog");
        return new SavedCampCatalog(Map.copyOf(authored),Map.copyOf(connectors));
    }

    boolean has(String key) { return pools.containsKey(key); }
    boolean completeStock() { return pools.size()==245 && templates.size()==1291; }
    Pool optionalPool(String key) { return pools.get(key); }

    Pool pool(String key) {
        Pool pool=pools.get(key);
        if (pool==null) throw new IllegalArgumentException("unavailable verified jigsaw pool: "+key);
        return pool;
    }
    private Template template(String key) {
        Template resolved=templates.get(key);
        if (resolved==null) {
            // The original manager returns an empty template for a missing authenticated asset,
            // including valid stock pool references not actually present in the official pack.
            return new Template(new Point(0,0,0),List.of());
        }
        return resolved;
    }

    List<Connector> at(Element e,Point origin,int turn,WorldgenRandom random) {
        return switch(e.kind) {
            case EMPTY -> List.of();
            case FEATURE -> List.of(new Connector(origin,Direction.DOWN,Direction.SOUTH,true,null,EMPTY,EMPTY,0,0));
            case LIST -> at(e.children.getFirst(),origin,turn,random);
            case SINGLE,LEGACY -> {
                Template t=template(e.location);
                if (t.palettes.isEmpty()) yield List.of();
                int index=WorldgenRandom.legacy(WorldgenRandom.positionSeed(origin.x,origin.y,origin.z)).nextInt(t.palettes.size());
                yield placedConnectors(t.palettes.get(index),origin,turn,random);
            }
        };
    }

    /** Native template_jigsaws_order_into's private reusable index
     * prefix. The selected palette is already immutable stock data.
     * Reset each attempted turn; never retain a shuffled result or
     * a transformed coordinate from an earlier turn. */
    static final class SingleOrder {
        private List<Connector> palette=List.of();
        private int[] order=new int[0];
        void prepare(List<Connector> raw,WorldgenRandom random){
            palette=raw;int n=raw.size();
            if(order.length<n)order=new int[n];
            for(int i=0;i<n;i++)order[i]=i;
            for(int i=n;i>1;i--){
                int k=random.nextInt(i),tmp=order[i-1];order[i-1]=order[k];order[k]=tmp;
            }
            for(int i=1;i<n;i++){
                int index=order[i],priority=raw.get(index).selection(),at=i;
                while(at>0&&raw.get(order[at-1]).selection()<priority){
                    order[at]=order[at-1];at--;
                }
                order[at]=index;
            }
        }
        int size(){return palette.size();}
        Connector get(int i){return palette.get(order[java.util.Objects.checkIndex(i,palette.size())]);}
    }
    void singleOrder(Element e,Point origin,WorldgenRandom random,SingleOrder order){
        if(e.kind!=Kind.SINGLE&&e.kind!=Kind.LEGACY)throw new IllegalArgumentException("expected authored single pool element");
        var t=template(e.location);
        if(t.palettes.isEmpty()){order.prepare(List.of(),random);return;}
        int selected=WorldgenRandom.legacy(WorldgenRandom.positionSeed(origin.x,origin.y,origin.z)).nextInt(t.palettes.size());
        order.prepare(t.palettes.get(selected),random);
    }

    static List<Connector> placedConnectors(List<Connector> palette,Point origin,int turn,WorldgenRandom random) {
        int n=palette.size();
        if(n==0)return List.of();
        int[] order=new int[n];
        for(int i=0;i<n;i++)order[i]=i;
        for(int i=n;i>1;i--) {
            int k=random.nextInt(i),tmp=order[i-1];order[i-1]=order[k];order[k]=tmp;
        }
        for(int i=1;i<n;i++) {
            int index=order[i],priority=palette.get(index).selection(),at=i;
            while(at>0&&palette.get(order[at-1]).selection()<priority) {
                order[at]=order[at-1];at--;
            }
            order[at]=index;
        }
        var result=new ArrayList<Connector>(n);
        for(int index:order)result.add(palette.get(index).at(origin,turn));
        return result;
    }

    StructureStarts.Box bounds(Element e,Point origin,int turn) {
        return switch(e.kind) {
            case EMPTY -> throw new IllegalArgumentException("empty element has no bounding box");
            case FEATURE -> bounds(origin,origin);
            case LIST -> {
                StructureStarts.Box result=null;
                for (Element child:e.children) {
                    if (child.kind==Kind.EMPTY) continue;
                    var next=bounds(child,origin,turn);
                    result=result==null ? next : new StructureStarts.Box(Math.min(result.minX(),next.minX()),
                            Math.min(result.minY(),next.minY()),Math.min(result.minZ(),next.minZ()),
                            Math.max(result.maxX(),next.maxX()),Math.max(result.maxY(),next.maxY()),Math.max(result.maxZ(),next.maxZ()));
                }
                if (result==null) throw new IllegalArgumentException("list pool element is empty");
                yield result;
            }
            case SINGLE,LEGACY -> {
                var p=template(e.location).size;
                yield bounds(origin,origin.plus(new Point(p.x-1,p.y-1,p.z-1).rotate(turn)));
            }
        };
    }
    static StructureStarts.Box bounds(Point a,Point b) {
        return new StructureStarts.Box(Math.min(a.x,b.x),Math.min(a.y,b.y),Math.min(a.z,b.z),
                Math.max(a.x,b.x),Math.max(a.y,b.y),Math.max(a.z,b.z));
    }
    static <T> ArrayList<T> shuffled(List<T> source,WorldgenRandom rng) {
        var copy=new ArrayList<>(source);
        for(int i=copy.size();i>1;i--) Collections.swap(copy,i-1,rng.nextInt(i));
        return copy;
    }

    private static Pool pool(String id,Object object) {
        var map=map(object);
        String fallback=id(map.get("fallback"));
        var candidates=new ArrayList<Element>();
        for (Object row:list(map.get("elements"))) {
            var entry=map(row);
            int weight=integer(entry.get("weight"));
            if (weight<1 || weight>150 || candidates.size()+weight>32768) throw new IllegalArgumentException("pool weight bound");
            Element element=element(entry.get("element"));
            for (int i=0;i<weight;i++) candidates.add(element);
        }
        return new Pool(id,fallback,candidates);
    }
    private static Element element(Object data) {
        var map=map(data);
        Kind kind=switch(id(map.get("element_type"))) {
            case "minecraft:empty_pool_element" -> Kind.EMPTY;
            case "minecraft:single_pool_element" -> Kind.SINGLE;
            case "minecraft:legacy_single_pool_element" -> Kind.LEGACY;
            case "minecraft:feature_pool_element" -> Kind.FEATURE;
            case "minecraft:list_pool_element" -> Kind.LIST;
            default -> throw new IllegalArgumentException("unrecognized pool element");
        };
        if (kind==Kind.EMPTY) return new Element(kind,null,End.INSTANCE,false,null,List.of());
        boolean rigid=switch(text(map.get("projection"))) {
            case "rigid" -> true;
            case "terrain_matching" -> false;
            default -> throw new IllegalArgumentException("pool projection");
        };
        if (map.containsKey("corner_constraint")) throw new IllegalArgumentException("corner constraints outside abandoned camp scope");
        if (kind==Kind.FEATURE) {
            Object feature=map.get("feature");
            if(feature instanceof String)return new Element(kind,id(feature),null,rigid,null,List.of());
            return new Element(kind,null,FeaturePoolData.encode(feature),rigid,null,List.of());
        }
        if (kind==Kind.LIST) {
            List<Element> children=list(map.get("elements")).stream().map(JigsawPools::element).map(child -> child.projected(rigid)).toList();
            if (children.isEmpty()) throw new IllegalArgumentException("empty list element");
            return new Element(kind,null,End.INSTANCE,rigid,null,children);
        }
        String liquid=map.containsKey("override_liquid_settings") ? text(map.get("override_liquid_settings")) : null;
        if (liquid!=null && !liquid.equals("ignore_waterlogging") && !liquid.equals("apply_waterlogging"))
            throw new IllegalArgumentException("invalid liquid settings");
        Object raw=map.get("processors");
        Tag processors;
        if (raw instanceof String) processors=new StringTag(id(raw));
        else if (list(map(raw).get("processors")).isEmpty()) processors=new CompoundTag(Map.of("processors",new ListTag(0,List.of())));
        else throw new IllegalArgumentException("inline processors outside abandoned camp scope");
        return new Element(kind,id(map.get("location")),processors,rigid,liquid,List.of());
    }

    private static Template readTemplate(byte[] raw) throws IOException {
        byte[] payload;
        try (var gzip=new GZIPInputStream(new ByteArrayInputStream(raw))) { payload=bounded(gzip,TEMPLATE_LIMIT); }
        var template=compound(NbtCodec.readNamed(payload,new Limits(32,262144,TEMPLATE_LIMIT,32768)).tag());
        Point size=point(template.get("size"));
        if (size.x<1 || size.y<1 || size.z<1 || Math.max(size.x,Math.max(size.y,size.z))>128)
            throw new IOException("invalid jigsaw template dimensions");
        List<Tag> blocks=tags(template.get("blocks"));
        List<Tag> palettes=template.containsKey("palettes") ? tags(template.get("palettes")) : List.of(template.get("palette"));
        var result=new ArrayList<List<Connector>>();
        for (Tag palette:palettes) {
            var states=tags(palette);
            var connectors=new ArrayList<Connector>();
            for (Tag entry:blocks) {
                var block=compound(entry);
                int state=integer(block.get("state"));
                if (state<0 || state>=states.size()) throw new IOException("invalid template palette index");
                var properties=compound(states.get(state));
                if (!new StringTag("minecraft:jigsaw").equals(properties.get("id"))) continue;
                var dimensions=compound(properties.get("properties"));
                String facing=string(dimensions.get("orientation"));
                int separator=facing.indexOf('_');
                if (separator<1) throw new IOException("invalid jigsaw orientation");
                Direction front=Direction.read(facing.substring(0,separator)), top=Direction.read(facing.substring(separator+1));
                var data=compound(block.get("nbt"));
                String joint=data.containsKey("joint") ? string(data.get("joint")) : front.vertical()?"rollable":"aligned";
                boolean rollable=switch(joint) {
                    case "rollable" -> true; case "aligned" -> false; default -> throw new IllegalArgumentException("jigsaw joint");
                };
                connectors.add(new Connector(point(block.get("pos")),front,top,rollable,
                        id(string(data.get("name"))),id(string(data.get("pool"))),id(string(data.get("target"))),
                        defaultInt(data.get("placement_priority")),defaultInt(data.get("selection_priority"))));
            }
            connectors.sort(Comparator.comparingInt((Connector c) -> c.pos.y)
                    .thenComparingInt(c -> c.pos.x).thenComparingInt(c -> c.pos.z));
            result.add(List.copyOf(connectors));
        }
        return new Template(size,List.copyOf(result));
    }

    private static Map<String,Tag> compound(Tag tag) {
        if (!(tag instanceof CompoundTag compound)) throw new IllegalArgumentException("template compound");
        return compound.children();
    }
    private static List<Tag> tags(Tag tag) {
        if (!(tag instanceof ListTag list)) throw new IllegalArgumentException("template list");
        return list.elements();
    }
    private static Point point(Tag tag) {
        var p=tags(tag);
        if (p.size()!=3) throw new IllegalArgumentException("template position");
        return new Point(integer(p.get(0)),integer(p.get(1)),integer(p.get(2)));
    }
    private static String string(Tag tag) {
        if (!(tag instanceof StringTag text)) throw new IllegalArgumentException("template string");
        return text.value();
    }
    private static int defaultInt(Tag tag) { return tag==null ? 0 : integer(tag); }
    private static int integer(Object value) {
        if (value instanceof Number n) return Math.toIntExact(n.longValue());
        if (value instanceof IntTag n) return n.value();
        throw new IllegalArgumentException("jigsaw integer");
    }
    private static Map<?,?> map(Object value) {
        if (!(value instanceof Map<?,?> map)) throw new IllegalArgumentException("jigsaw object");
        return map;
    }
    private static List<?> list(Object value) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("jigsaw list");
        return list;
    }
    private static String text(Object value) {
        if (!(value instanceof String text)) throw new IllegalArgumentException("jigsaw text");
        return text;
    }
    private static String id(Object value) {
        String s=text(value);
        if (!s.contains(":")) s="minecraft:"+s;
        if (!s.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")) throw new IllegalArgumentException("jigsaw asset identifier");
        return s;
    }
    private static byte[] bounded(InputStream input,int limit) throws IOException {
        byte[] result=input.readNBytes(limit+1);
        if (result.length>limit) throw new IOException("jigsaw asset exceeds verified bound");
        return result;
    }
}

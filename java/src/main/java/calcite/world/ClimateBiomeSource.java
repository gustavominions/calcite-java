package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.StringTag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.function.Function;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;
import static calcite.world.ClimateRouter.qualified;

/** Biome codec, exact parameter tree and quart section layout for the pinned base pack. */
public final class ClimateBiomeSource {
    enum Kind { FIXED, CHECKERBOARD, END, MULTI_NOISE }
    private static final String[] AXES={"temperature","humidity","continentalness","erosion","depth","weirdness"};
    private static final int CHILDREN=19;
    private static final int MAX_WRITTEN=8192;
    private final ChunkSectionNbt.Registry biomeRegistry;
    private final Kind kind;
    private final int shift;
    private final List<String> names;
    private final List<Point> points;
    private final Node tree;
    private final DepthIndex depthIndex;
    // One source/world may create many detached resolvers. Cache the pure
    // horizontal nearest-leaf profiles, not the selected leaf or its history.
    // Entries are immutable after publication. Coordinates only choose a slot;
    // all five quantized horizontal coordinates must match on every hit.
    private static final int PROFILE_SIDE=128;
    private volatile java.util.concurrent.atomic.AtomicReferenceArray<DepthColumn> depthProfiles;
    // The first resolver has no same-source peers. Keep the original small
    // mutable local profiles until actual cross-resolver reuse is possible.
    private boolean depthResolverSeen;

    record Point(long[] lo,long[] hi,String biome) {}

    boolean endSource() { return kind==Kind.END; }

    private ClimateBiomeSource(Kind kind,int shift,List<String> names,List<Point> points,ChunkSectionNbt.Registry biomeRegistry) {
        this.biomeRegistry=biomeRegistry;
        this.kind=kind; this.shift=shift; this.names=List.copyOf(names); this.points=List.copyOf(points);
        tree=points.isEmpty()?null:parameterTree(this.points);
        depthIndex=null;
    }

    private static Node parameterTree(List<Point> points) {
        return build(points.stream().map(p->new Node(p.lo,p.hi,NO_CHILDREN,p.biome)).toList());
    }

    // Only the immutable search structure is shared. Resolver history still belongs to this source.
    private ClimateBiomeSource(Preset preset,DepthIndex index,ChunkSectionNbt.Registry registry) {
        kind=Kind.MULTI_NOISE; shift=0; biomeRegistry=registry;
        names=preset.names; points=preset.points; tree=preset.tree; depthIndex=index;
    }

    static final class History {
        private final ClimateBiomeSource source;
        private final Node leaf;

        private History(ClimateBiomeSource source, Node leaf) {
            this.source = source;
            this.leaf = leaf;
        }

        @Override public boolean equals(Object other) {
            return other instanceof History h && h.source == source && h.leaf == leaf;
        }

        @Override public int hashCode() {
            return 31 * System.identityHashCode(source) + System.identityHashCode(leaf);
        }
    }

    // Stock IDs are immutable and the map is initialized once. Custom
    // registries retain the original codec path and its evaluation order.
    private static final class StockBiomeIds {
        static final ChunkSectionNbt.Registry REGISTRY=VanillaWorldRegistries.v26_4_1().biomes();
        static final Map<String,Integer> IDS=load();
        private static Map<String,Integer> load() {
            var ids=new java.util.HashMap<String,Integer>();
            for(int i=0;i<REGISTRY.size();i++)ids.put(((StringTag)REGISTRY.encode(i)).value(),i);
            return Map.copyOf(ids);
        }
        static int id(String name) {
            var id=IDS.get(name);
            return id!=null?id:REGISTRY.decode(new StringTag(name));
        }
    }

    /** Keeps the last leaf just as an original climate parameter list does on each thread. */
    public final class Resolver {
        private final ClimateRouter climate;
        private final ClimateRouter.Context context;
        private final long[] target=new long[6];
        private final Closest closest=new Closest(null,Long.MAX_VALUE);
        private Node last;
        private final DepthColumn[] columns=depthIndex==null?null:new DepthColumn[64];
        private int endX,endZ;
        private String endBiome;
        private Resolver(ClimateRouter climate) {
            this.climate=Objects.requireNonNull(climate,"climate");
            context=climate.context();
        }

        History history() { return new History(ClimateBiomeSource.this, last); }

        void restoreHistory(History history) {
            if (history.source != ClimateBiomeSource.this) throw new IllegalArgumentException("foreign biome history");
            last = history.leaf;
        }

        public String biomeAtQuart(int qx,int qy,int qz) {
            return switch(kind) {
                case FIXED -> names.getFirst();
                case CHECKERBOARD -> names.get(Math.floorMod((qx>>shift)+(qz>>shift),names.size()));
                case END -> end(qx,qy,qz);
                case MULTI_NOISE -> {
                    climate.stockBiomeTargetAtQuart(context,qx,qy,qz,target);
                    if(columns==null||!bounded(target)) yield findTarget();
                    int key=(qx&7)|((qz&7)<<3);
                    DepthColumn column=columns[key];
                    if(column==null||!column.matches(target)) {
                        var shared=depthProfiles;
                        if(shared==null) {
                            // Unshared profiles remain mutable and owner-confined.
                            if(column==null) column=new DepthColumn(depthIndex.roots.length);
                            column.fill(depthIndex,target,closest);
                        } else {
                            int slot=(qx&(PROFILE_SIDE-1))|((qz&(PROFILE_SIDE-1))*PROFILE_SIDE);
                            column=shared.get(slot);
                            if(column==null||!column.matches(target)) {
                                column=new DepthColumn(depthIndex.roots.length);
                                column.fill(depthIndex,target,closest);
                                // The table is enabled once, never disabled. Published
                                // profiles can subsequently be read but never filled again.
                                // Concurrent misses may duplicate only the pure search.
                                shared.set(slot,column);
                            }
                        }
                        columns[key]=column;
                    }
                    last=column.choose(target,last);
                    yield last.biome;
                }
            };
        }

        public ClimateRouter.Target climateAtQuart(int x,int y,int z) { return climate.atQuart(context,x,y,z); }

        public String find(ClimateRouter.Target target) {
            this.target[0]=target.temperature(); this.target[1]=target.humidity();
            this.target[2]=target.continentalness(); this.target[3]=target.erosion();
            this.target[4]=target.depth(); this.target[5]=target.weirdness();
            return findTarget();
        }

        private String findTarget() {
            if (tree==null) throw new IllegalStateException("not a multi-noise biome source");
            if (tree.children.length==0) { last=tree; return tree.biome; }
            closest.node=last;
            closest.distance=last==null?Long.MAX_VALUE:last.distance(target);
            tree.search(target,closest);
            last=closest.node;
            if (last==null) throw new NullPointerException("Cannot read field \"value\" because \"leaf\" is null");
            return last.biome;
        }

        /** Section order, with local Z fastest, then Y, then X. */
        public List<String> chunk(ChunkPos chunk,int minY,int height) {
            checkChunkHeight(minY,height);
            int qx=(chunk.x()*16)>>2,qz=(chunk.z()*16)>>2,qy=minY>>2;
            if(uniformSectionBiomes()) return java.util.Collections.nCopies(height*4,biomeAtQuart(qx,qy,qz));
            var out=new ArrayList<String>(height*4);
            for(int s=0;s<height/16;s++) for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++)
                out.add(biomeAtQuart(qx+x,qy+4*s+y,qz+z));
            return List.copyOf(out);
        }

        /** Packs the selected 4³ noise-biome values per section without per-block upscaling. */
        public List<RuntimePalette> quartPalettes(ChunkPos position,int minY,int height) {
            var registry=biomeRegistry;
            if(uniformSectionBiomes()) {
                checkChunkHeight(minY,height);
                int id=registry.decode(new StringTag(biomeAtQuart((position.x()*16)>>2,minY>>2,(position.z()*16)>>2)));
                var uniform=new ArrayList<RuntimePalette>(height/16);
                // RuntimePalette is mutable. Allocate a separate singleton per section.
                for(int i=0;i<height/16;i++)
                    uniform.add(new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),id));
                return List.copyOf(uniform);
            }
            if(registry==StockBiomeIds.REGISTRY) {
                checkChunkHeight(minY,height);
                int qx=(position.x()*16)>>2,qz=(position.z()*16)>>2,qy=minY>>2;
                var sections=new ArrayList<RuntimePalette>(height/16);
                // The original section order is also the resolver's history
                // order. Stream each resolved ID straight into its own palette,
                // keeping each section's first-seen ordering and no extra list.
                for(int s=0;s<height/16;s++){
                    int baseY=qy+4*s;
                    RuntimePalette section=null;
                    for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                        int id=StockBiomeIds.id(biomeAtQuart(qx+x,baseY+y,qz+z));
                        if(section==null)section=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),id);
                        section.set(x,y,z,id);
                    }
                    sections.add(section);
                }
                return List.copyOf(sections);
            }
            var resolved=chunk(position,minY,height);
            var sections=new ArrayList<RuntimePalette>(height/16);
            int a=0;
            for(int i=0;i<height/16;i++) {
                var section=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),
                        registry.decode(new StringTag(resolved.get(a))));
                for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++)
                    section.set(x,y,z,registry.decode(new StringTag(resolved.get(a++))));
                sections.add(section);
            }
            return List.copyOf(sections);
        }

        private boolean uniformSectionBiomes() {
            return kind==Kind.FIXED || kind==Kind.END && climate.stockEndErosion();
        }

        private String end(int x,int y,int z) {
            int cx=(x<<2)>>4,cz=(z<<2)>>4;
            if ((long)cx*cx+(long)cz*cz<=4096) return names.getFirst();
            boolean stock=climate.stockEndErosion();
            if(stock&&endBiome!=null&&endX==cx&&endZ==cz) return endBiome;
            float erosion=climate.erosionAtBlock(context,(cx*2+1)*8,y<<2,(cz*2+1)*8);
            var biome=names.get(erosion>.25f?1:erosion>=-.0625f?2:erosion<-.21875f?3:4);
            if(stock) { endBiome=biome; endX=cx; endZ=cz; }
            return biome;
        }
    }

    private static void checkChunkHeight(int minY,int height) {
        if((minY&15)!=0 || (height&15)!=0 || height<16 || minY < -2032 || (long)minY+height>2032)
            throw new IllegalArgumentException("a biome chunk must span complete world sections");
    }

    public Resolver resolver(ClimateRouter climate) {
        var resolver=new Resolver(climate);
        if(depthIndex!=null&&depthProfiles==null&&stockOverworldSource()) synchronized(this) {
            if(depthProfiles==null) {
                if(depthResolverSeen)
                    depthProfiles=new java.util.concurrent.atomic.AtomicReferenceArray<>(PROFILE_SIDE*PROFILE_SIDE);
                else depthResolverSeen=true;
            }
        }
        return resolver;
    }
    public List<String> possibleBiomes() { return List.copyOf(new LinkedHashSet<>(names)); }
    boolean fixedBiome() { return kind==Kind.FIXED; }
    boolean multiNoise() { return kind==Kind.MULTI_NOISE; }
    /** Exact built-in preset and pinned registry; written multi-noise points are not this capability. */
    boolean stockOverworldSource() {
        return kind==Kind.MULTI_NOISE&&depthIndex==Overworld.INDEX
                &&biomeRegistry==VanillaWorldRegistries.v26_4_1().biomes();
    }
    List<Point> points() { return points; }

    ChunkSectionNbt.Registry biomeRegistry() { return biomeRegistry; }

    public static ClimateBiomeSource read(Object value) {
        return read(value,VanillaWorldRegistries.v26_4_1().biomes(),ClimateRouter::biomeTag);
    }

    public static ClimateBiomeSource read(Object value,ChunkSectionNbt.Registry biomeRegistry,
                                           Function<String,List<String>> tagResolver) {
        Objects.requireNonNull(biomeRegistry);
        Objects.requireNonNull(tagResolver);
        var fields=fields(value);
        String type=qualified(string(fields.get("type")));
        return switch(type) {
            case "minecraft:fixed" -> new ClimateBiomeSource(Kind.FIXED,0,List.of(biome(fields.get("biome"),biomeRegistry)),List.of(),biomeRegistry);
            case "minecraft:checkerboard" -> {
                var names=holderSet(fields.get("biomes"),biomeRegistry,tagResolver);
                int scale=fields.containsKey("scale")?integer(fields.get("scale")):2;
                if(scale<0 || scale>62) throw new IllegalArgumentException("checkerboard scale");
                yield new ClimateBiomeSource(Kind.CHECKERBOARD,scale+2,names,List.of(),biomeRegistry);
            }
            case "minecraft:the_end" -> new ClimateBiomeSource(Kind.END,0,List.of("minecraft:the_end","minecraft:end_highlands",
                    "minecraft:end_midlands","minecraft:small_end_islands","minecraft:end_barrens"),List.of(),biomeRegistry);
            case "minecraft:multi_noise" -> {
                List<Point> points=null;
                if (fields.containsKey("biomes")) {
                    try { points=written(list(fields.get("biomes")),biomeRegistry); }
                    catch (IllegalArgumentException e) { if (!fields.containsKey("preset")) throw e; }
                }
                if (points==null) {
                    Object preset=fields.get("preset");
                    String name=qualified(preset instanceof String t?t:string(fields(preset).get("preset")));
                    var selected=switch(name) {
                        case "minecraft:overworld" -> Overworld.PRESET;
                        case "minecraft:nether" -> Nether.PRESET;
                        default -> throw new IllegalArgumentException("unknown climate preset");
                    };
                    yield new ClimateBiomeSource(selected,name.equals("minecraft:overworld")?Overworld.INDEX:null,biomeRegistry);
                }
                yield new ClimateBiomeSource(Kind.MULTI_NOISE,0,points.stream().map(Point::biome).toList(),points,biomeRegistry);
            }
            default -> throw new IllegalArgumentException("unknown biome source "+type);
        };
    }

    private record Preset(List<Point> points,List<String> names,Node tree) {
        Preset(List<Point> points) {
            this(points,points.stream().map(Point::biome).toList(),parameterTree(points));
        }
    }
    private static final class Overworld {
        static final Preset PRESET=new Preset(Presets.LISTS.get("minecraft:overworld"));
        static final DepthIndex INDEX=new DepthIndex(PRESET.tree);
    }
    private static final class Nether {
        static final Preset PRESET=new Preset(Presets.LISTS.get("minecraft:nether"));
    }

    // The stock tree has four distinct depth intervals. For a fixed set of horizontal
    // coordinates, moving vertically adds the same cost to every leaf in a group.
    // Use the original DFS order within each group and also to break ties across groups.
    private record Depth(long low,long high) {}
    private static final class DepthIndex {
        final java.util.IdentityHashMap<Node,Integer> ranks=new java.util.IdentityHashMap<>();
        final Node[] roots;
        DepthIndex(Node tree) {
            var depths=new LinkedHashSet<Depth>();
            index(tree,depths);
            roots=depths.stream().map(depth->filter(tree,depth)).toArray(Node[]::new);
        }
        private void index(Node node,LinkedHashSet<Depth> depths) {
            if(node.children.length==0) {
                ranks.put(node,ranks.size());
                depths.add(new Depth(node.lo[4],node.hi[4]));
            } else for(var child:node.children) index(child,depths);
        }
        private Node filter(Node node,Depth depth) {
            if(node.children.length==0)
                return node.lo[4]==depth.low&&node.hi[4]==depth.high?node:null;
            var kept=new ArrayList<Node>();
            for(var child:node.children) {
                var match=filter(child,depth);
                if(match!=null) kept.add(match);
            }
            return kept.isEmpty()?null:kept.size()==1?kept.getFirst():branch(kept);
        }
    }

    // Keep the original signed-overflow behavior for extreme custom targets.
    private static boolean bounded(long[] target) {
        for(long value:target) if(value < -100_000_000L || value > 100_000_000L) return false;
        return true;
    }

    private static final class DepthColumn {
        final long[] key=new long[6];
        final Node[] winners;
        final long[] costs;
        final int[] ranks;
        DepthColumn(int size) {
            winners=new Node[size]; costs=new long[size]; ranks=new int[size];
        }
        boolean matches(long[] t) {
            return winners[0]!=null && t[0]==key[0] && t[1]==key[1] && t[2]==key[2]
                    && t[3]==key[3] && t[5]==key[5];
        }
        void fill(DepthIndex index,long[] t,Closest closest) {
            System.arraycopy(t,0,key,0,key.length);
            for(int i=0;i<winners.length;i++) {
                Node root=index.roots[i];
                if(root.children.length==0) winners[i]=root;
                else {
                    closest.distance=Long.MAX_VALUE;
                    root.search(t,closest);
                    winners[i]=closest.node;
                }
                Node winner=winners[i];
                ranks[i]=index.ranks.get(winner);
                costs[i]=winner.distance(t)-winner.distanceAxis(4,t[4]);
            }
        }
        Node choose(long[] t,Node last) {
            int best=0;
            long cost=costs[0]+winners[0].distanceAxis(4,t[4]);
            for(int i=1;i<winners.length;i++) {
                long d=costs[i]+winners[i].distanceAxis(4,t[4]);
                if(d<cost||d==cost&&ranks[i]<ranks[best]) { cost=d; best=i; }
            }
            // The last leaf wins even if it was a different equal-cost leaf in the same group.
            return last!=null&&last.distance(t)<=cost?last:winners[best];
        }
    }

    private static final class Presets {
        static final Map<String,List<Point>> LISTS=load();
        private static Map<String,List<Point>> load() {
            try (var resource=ClimateBiomeSource.class.getResourceAsStream("biome-presets-26.4.1.json.gz");
                 var gzip=new GZIPInputStream(Objects.requireNonNull(resource,"26.4.1 climate presets"))) {
                byte[] data=gzip.readNBytes(4*1024*1024+1);
                if(data.length>4*1024*1024) throw new IOException("biome presets exceed size limit");
                var map=fields(JsonReader.parseFrame(new String(data, StandardCharsets.UTF_8)));
                return Map.of("minecraft:nether",quantized(list(map.get("minecraft:nether"))),
                        "minecraft:overworld",quantized(list(map.get("minecraft:overworld"))));
            } catch (IOException e) {
                throw new IllegalStateException("reading pinned biome presets",e);
            }
        }
        private static List<Point> quantized(List<?> list) {
            var out=new ArrayList<Point>(list.size());
            for(var item:list) {
                var p=ClimateRouter.list(item);
                long[] lo=new long[7],hi=new long[7];
                for(int i=0;i<6;i++) { lo[i]=(Long)p.get(i*2); hi[i]=(Long)p.get(i*2+1); }
                lo[6]=hi[6]=(Long)p.get(12);
                out.add(new Point(lo,hi,biome(p.get(13))));
            }
            return List.copyOf(out);
        }
    }

    private static List<Point> written(List<?> elements,ChunkSectionNbt.Registry registry) {
        if(elements.isEmpty() || elements.size()>MAX_WRITTEN) throw new IllegalArgumentException("invalid climate parameter list size");
        var points=new ArrayList<Point>();
        for(var item:elements) {
            var e=fields(item);
            var p=fields(e.get("parameters"));
            long[] lo=new long[7],hi=new long[7];
            for(int i=0;i<6;i++) {
                var a=p.get(AXES[i]);
                float l,h;
                if(a instanceof Map<?,?> v) { l=ranged(v.get("min"),-2,2); h=ranged(v.get("max"),-2,2); }
                else if(a instanceof List<?> v && v.size()==2) { l=ranged(v.get(0),-2,2); h=ranged(v.get(1),-2,2); }
                else l=h=ranged(a,-2,2);
                if(Float.compare(l,h)>0) throw new IllegalArgumentException("inverted climate range");
                lo[i]=ClimateRouter.quantize(l); hi[i]=ClimateRouter.quantize(h);
            }
            lo[6]=hi[6]=ClimateRouter.quantize(ranged(p.get("offset"),0,1));
            points.add(new Point(lo,hi,biome(e.get("biome"),registry)));
        }
        for(int i=0;i<points.size();i++) for(int j=i+1;j<points.size();j++) {
            var a=points.get(i);var b=points.get(j);
            if (a.biome.equals(b.biome) || a.lo[6]!=b.lo[6]) continue;
            boolean all=true;
            for(int k=0;k<6;k++) {
                if (!(a.lo[k]==b.lo[k] && a.hi[k]==b.hi[k])
                        && Math.max(a.lo[k],b.lo[k])>=Math.min(a.hi[k],b.hi[k])) { all=false;break; }
            }
            if(all) throw new IllegalArgumentException("overlapping climate points for different biomes");
        }
        return List.copyOf(points);
    }

    private static List<String> holderSet(Object value,ChunkSectionNbt.Registry registry,
                                          Function<String,List<String>> tags) {
        if(value instanceof String id) return id.startsWith("#")?List.copyOf(tags.apply(qualified(id.substring(1)))):List.of(biome(id,registry));
        return list(value).stream().map(v->biome(v,registry)).toList();
    }

    private static String biome(Object item) {
        return biome(item,VanillaWorldRegistries.v26_4_1().biomes());
    }

    private static String biome(Object item,ChunkSectionNbt.Registry registry) {
        String id=qualified(string(item));
        registry.decode(new StringTag(id));
        return id;
    }

    private static float ranged(Object value,float min,float max) {
        if (!(value instanceof Number n)) throw new IllegalArgumentException("expected numeric climate coordinate");
        float f=n.floatValue();
        if(Float.compare(f,min)<0 || Float.compare(f,max)>0) throw new IllegalArgumentException("climate coordinate outside bounds");
        return f;
    }

    private static String string(Object o) {
        if(o instanceof String s) return s;
        throw new IllegalArgumentException("expected biome string");
    }

    private static Map<?,?> fields(Object o) {
        if(o instanceof Map<?,?> m) return m;
        throw new IllegalArgumentException("expected biome object");
    }

    private static final Node[] NO_CHILDREN = new Node[0];

    private record Node(long[] lo,long[] hi,Node[] children,String biome) {
        long center(int axis) { return (lo[axis]+hi[axis])/2; }
        long magnitude() {
            long sum=0;
            for(int i=0;i<7;i++) sum+=Math.abs(center(i));
            return sum;
        }
        long cost() {
            long sum=0;
            for(int i=0;i<7;i++) sum+=Math.abs(hi[i]-lo[i]);
            return sum;
        }
        private long distanceAxis(int i,long v) {
            // Keep exact signed-long overflow and the pinned upper-end +1.
            long above=v-hi[i]+1, below=lo[i]-v;
            long away=above>0?above:below>0?below:0;
            return away*away;
        }
        long distance(long[] t) {
            return distanceAxis(0,t[0]) + distanceAxis(1,t[1])
                    + distanceAxis(2,t[2]) + distanceAxis(3,t[3])
                    + distanceAxis(4,t[4]) + distanceAxis(5,t[5])
                    + distanceAxis(6,0L);
        }
        void search(long[] target,Closest best) {
            for(var child:children) {
                long dist=child.distance(target);
                if(dist>=best.distance) continue;
                if(child.children.length==0) {
                    best.node=child;best.distance=dist;
                } else child.search(target,best);
            }
        }
    }

    private static final class Closest {
        private Node node;
        private long distance;
        Closest(Node node,long distance) { this.node=node;this.distance=distance; }
    }

    private static Node build(List<Node> children) {
        if(children.size()==1) return children.getFirst();
        if(children.size()<=CHILDREN) return branch(children.stream().sorted(Comparator.comparingLong(Node::magnitude)).toList());
        int capacity=1;
        while (capacity*CHILDREN<children.size()) capacity*=CHILDREN;
        long least=Long.MAX_VALUE;
        List<Node> chosen=null;
        int axis=0;
        for(int i=0;i<7;i++) {
            var sorted=children.stream().sorted(byCenter(i,false)).toList();
            var groups=new ArrayList<Node>();
            long total=0;
            for(int low=0;low<sorted.size();low+=capacity) {
                var b=branch(sorted.subList(low,Math.min(low+capacity,sorted.size())));
                total+=b.cost();
                groups.add(b);
            }
            if(total<least) { least=total;chosen=groups;axis=i; }
        }
        return branch(Objects.requireNonNull(chosen).stream().sorted(byCenter(axis,true)).map(k->build(java.util.Arrays.asList(k.children))).toList());
    }

    private static Comparator<Node> byCenter(int start,boolean absolute) {
        return (a,b)->{
            for(int i=0;i<7;i++) {
                int d=(start+i)%7;
                long x=a.center(d),y=b.center(d);
                int result=Long.compare(absolute?Math.abs(x):x,absolute?Math.abs(y):y);
                if(result!=0) return result;
            }
            return 0;
        };
    }

    private static Node branch(List<Node> nodes) {
        long[] lo=new long[7],hi=new long[7];
        for(int i=0;i<7;i++) {
            lo[i]=Long.MAX_VALUE;hi[i]=Long.MIN_VALUE;
            for(var n:nodes) { lo[i]=Math.min(lo[i],n.lo[i]);hi[i]=Math.max(hi[i],n.hi[i]); }
        }
        return new Node(lo,hi,nodes.toArray(Node[]::new),null);
    }
}

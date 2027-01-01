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
import java.util.Set;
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
    private final boolean namedClimatePreset;

    record Point(long[] lo,long[] hi,String biome) {}

    private ClimateBiomeSource(Kind kind,int shift,List<String> names,List<Point> points,ChunkSectionNbt.Registry biomeRegistry) {
        this(kind,shift,names,points,biomeRegistry,false);
    }

    private ClimateBiomeSource(Kind kind,int shift,List<String> names,List<Point> points,ChunkSectionNbt.Registry biomeRegistry,
                               boolean namedClimatePreset) {
        this.biomeRegistry=biomeRegistry;
        this.namedClimatePreset=namedClimatePreset;
        this.kind=kind; this.shift=shift; this.names=List.copyOf(names); this.points=List.copyOf(points);
        if (points.isEmpty()) tree=null;
        else {
            Node root=build(this.points.stream().map(p->new Node(p.lo,p.hi,List.of(),p.biome)).toList());
            tree=canPack(this.points)?root.pack():root;
        }
    }

    /** Exactly the semantic incoming/outgoing leaf, bound to its immutable
     * verified source tree. Cache contents are not semantic state. */
    static final class StockLeaf {
        private final ClimateBiomeSource source;
        private final Node leaf;
        private StockLeaf(ClimateBiomeSource source,Node leaf){this.source=source;this.leaf=leaf;}
        @Override public boolean equals(Object other){return other instanceof StockLeaf p&&p.source==source&&p.leaf==leaf;}
        @Override public int hashCode(){return 31*System.identityHashCode(source)+System.identityHashCode(leaf);}
        boolean transitionTo(StockLeaf other){return other!=null&&source==other.source&&other.leaf!=null;}
    }

    /** Keeps the last leaf just as an original climate parameter list does on each thread. */
    public final class Resolver {
        private final ClimateRouter climate;
        private final ClimateRouter.Context context;
        private Node last;
        private final boolean cacheHorizontal,cacheDepth;
        private long[] climateKeys;
        private int[] climateValues;
        private float[] climateDepthOffsets;

        private Resolver(ClimateRouter climate) {
            this.climate=Objects.requireNonNull(climate,"climate");
            context=climate.context();
            cacheHorizontal=kind==Kind.MULTI_NOISE&&climate.horizontalClimateRoots();
            cacheDepth=cacheHorizontal&&climate.hasDepthColumn();
        }

        public String biomeAtQuart(int qx,int qy,int qz) {
            return switch(kind) {
                case FIXED -> names.getFirst();
                case CHECKERBOARD -> names.get(Math.floorMod((qx>>shift)+(qz>>shift),names.size()));
                case END -> end(qx,qy,qz);
                case MULTI_NOISE -> find(cachedClimateAtQuart(qx,qy,qz));
            };
        }

        // Native direct-mapped caller-owned climate cache. The proven stock
        // depth offset is another XZ value; retain its f32 (not quantized) bits.
        // The original Y gradient/add/quantize and last-leaf search still run.
        ClimateRouter.Target cachedClimateAtQuart(int qx,int qy,int qz) {
            if(!cacheHorizontal||qx<(Integer.MIN_VALUE>>2)||qx>(Integer.MAX_VALUE>>2)
                    ||qy<(Integer.MIN_VALUE>>2)||qy>(Integer.MAX_VALUE>>2)
                    ||qz<(Integer.MIN_VALUE>>2)||qz>(Integer.MAX_VALUE>>2))
                return climate.atQuart(context,qx,qy,qz);
            long key=((long)qx<<32)|(qz&0xffff_ffffL);
            if(key==Long.MIN_VALUE)return climate.atQuart(context,qx,qy,qz);
            if(climateKeys==null){
                climateKeys=new long[2048];
                java.util.Arrays.fill(climateKeys,Long.MIN_VALUE);
                climateValues=new int[2048*5];
                if(cacheDepth)climateDepthOffsets=new float[2048];
            }
            int slot=(qx*73856093^qz*19349663)&2047;
            int at=slot*5;
            if(climateKeys[slot]==key)
                return new ClimateRouter.Target(climateValues[at],climateValues[at+1],climateValues[at+2],
                        climateValues[at+3],cacheDepth?ClimateRouter.quantize(climate.climateDepthFromOffset(climateDepthOffsets[slot],qy))
                                :climate.climateDepthAtQuart(context,qx,qy,qz),climateValues[at+4]);
            var target=climate.atQuart(context,qx,qy,qz);
            long a=target.temperature(),b=target.humidity(),c=target.continentalness(),d=target.erosion(),e=target.weirdness();
            if((int)a==a&&(int)b==b&&(int)c==c&&(int)d==d&&(int)e==e){
                if(cacheDepth)climateDepthOffsets[slot]=climate.climateDepthOffset(context,qx,qy,qz);
                climateKeys[slot]=key;
                climateValues[at]=(int)a;climateValues[at+1]=(int)b;climateValues[at+2]=(int)c;
                climateValues[at+3]=(int)d;climateValues[at+4]=(int)e;
            }
            return target;
        }

        public ClimateRouter.Target climateAtQuart(int x,int y,int z) { return climate.atQuart(context,x,y,z); }

        public String find(ClimateRouter.Target target) {
            if (tree==null) throw new IllegalStateException("not a multi-noise biome source");
            if (tree.children.isEmpty()) { last=tree; return tree.biome; }
            var search=new Closest(last,last==null?Long.MAX_VALUE:last.distance(target));
            if(tree.boxes!=null && canPack(target)) {
                long floor=tree.distance(target);
                if(tree.lo[6]<=0 && tree.hi[6]>=1) floor++;
                if(search.distance!=floor) tree.searchPacked(target,search,floor);
            } else tree.search(target,search);
            last=search.node;
            if (last==null) throw new NullPointerException("Cannot read field \"value\" because \"leaf\" is null");
            return last.biome;
        }

        /** Section order, with local Z fastest, then Y, then X. */
        public List<String> chunk(ChunkPos chunk,int minY,int height) {
            if ((minY&15)!=0 || (height&15)!=0 || height<16 || minY< -2032 || (long)minY+height>2032)
                throw new IllegalArgumentException("a biome chunk must span complete world sections");
            var out=new ArrayList<String>(height*4);
            int qx=(chunk.x()*16)>>2,qz=(chunk.z()*16)>>2,qy=minY>>2;
            // Native chunk_fixed_in retains two exact low-depth leaf proofs
            // per XZ. Keep the original search order and preserve last on ties.
            // Verified named stock packed trees only; written/wide sources
            // keep their original per-point search path.
            if(cacheDepth&&namedClimatePreset&&tree.boxes!=null&&qx>=-536870912&&qx<=536870908&&qz>=-536870912&&qz<=536870908){
                var columns=new LowColumns();
                for(int s=0;s<height/16;s++)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)
                    out.add(columns.choose((z<<2)|x,cachedClimateAtQuart(qx+x,qy+4*s+y,qz+z)));
            }else for(int s=0;s<height/16;s++) for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++)
                out.add(biomeAtQuart(qx+x,qy+4*s+y,qz+z));
            return List.copyOf(out);
        }

        /** Native ordinary worker biome block job: an aligned 4x4 chunk
         * block, Z-major chunks and section/X/Y/Z within each chunk, with
         * one stateful last leaf carried across all sixteen bodies.
         * Written sources, contextful samplers, blending and nonstock
         * graphs deliberately retain their existing scalar owner. */
        boolean stockBlockEligible(){
            return kind==Kind.MULTI_NOISE&&namedClimatePreset&&tree.boxes!=null
                    &&biomeRegistry==VanillaWorldRegistries.v26_4_1().biomes()
                    &&cacheDepth&&climate.stockClimateBlockEligible();
        }

        StockLeaf stockLeaf(){
            if(!stockBlockEligible())throw new IllegalStateException("foreign biome leaf owner");
            return new StockLeaf(ClimateBiomeSource.this,last);
        }
        void restoreStockLeaf(StockLeaf before,StockLeaf after){
            if(!stockLeaf().equals(before)||after.source!=ClimateBiomeSource.this||after.leaf==null)
                throw new IllegalStateException("different semantic biome dependency history");
            last=after.leaf;
        }

        /** The plane owner must be this resolver's own verified context. */
        boolean stockHorizontalOwner(ClimateRouter candidate){return climate==candidate&&stockBlockEligible();}

        java.util.Optional<List<List<RuntimePalette>>> quartBlock4x4(ChunkPos block,int minY,int height){
            if(!stockBlockEligible())return java.util.Optional.empty();
            // Limit this ordinary stock lane to the admitted world bounds
            // and complete sections, never wrap chunk/block coordinates.
            if((minY&15)!=0||(height&15)!=0||height<16||height>384||minY< -64
                    ||(long)minY+height>320)return java.util.Optional.empty();
            long cx=4L*block.x(),cz=4L*block.z();
            final int limit=30_000_000>>4;
            if(cx< -limit||cz< -limit||cx+3>=limit||cz+3>=limit)return java.util.Optional.empty();
            int qx=(int)cx<<2,qz=(int)cz<<2,qy=minY>>2;
            var values=climate.stockClimateBlock(context,qx,qy,qz);
            var chunks=new ArrayList<List<RuntimePalette>>(16);
            int n=height>>4;
            for(int czOff=0;czOff<4;czOff++)for(int cxOff=0;cxOff<4;cxOff++){
                var columns=new LowColumns(); // native column proof resets at each chunk
                var sections=new ArrayList<RuntimePalette>(n);
                for(int s=0;s<n;s++){
                    RuntimePalette section=null;
                    for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                        int gx=(cxOff<<2)+x,gz=(czOff<<2)+z,col=(gz<<4)|gx;
                        String found=columns.choose((z<<2)|x,values.at(col,qy+(s<<2)+y));
                        int id=biomeRegistry.decode(new StringTag(found));
                        if(section==null)section=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomeRegistry.size(),id);
                        section.set(x,y,z,id);
                    }
                    sections.add(section);
                }
                chunks.add(List.copyOf(sections));
            }
            return java.util.Optional.of(List.copyOf(chunks));
        }

        private final class LowColumns{
            private final Node[] same=new Node[16],low=new Node[16];
            private final long[] sameDepth=new long[16],lowDepth=new long[16];
            String choose(int col,ClimateRouter.Target t){
                long qd=t.depth();
                // Native safe_zero target bound; packed trees have an even tighter
                // bound proof on all node coordinates. No overflow in distances.
                if(!safeDepthTarget(t))return find(t);
                if(same[col]!=null&&last==same[col]&&qd<=sameDepth[col])return last.biome;
                Node kept=low[col];
                if(kept!=null&&qd<=lowDepth[col]){
                    if(last==kept)return kept.biome;
                    if(last!=null&&last.distance(t)<=kept.distance(t))return last.biome;
                    last=kept;return kept.biome;
                }
                Node previous=last;String b=find(t);
                if(qd<=tree.lo[4]&&last.lo[4]==tree.lo[4]){
                    if(same[col]==null){same[col]=last;sameDepth[col]=qd;}
                    if(kept==null&&last!=previous){low[col]=last;lowDepth[col]=qd;}
                }
                return b;
            }
        }

        // Native valid_in_column_cached/all_in_column_cached: a separate
        // proof lifetime for each ordinary structure column. The resolver's
        // last leaf remains the one selected by the exact prefix visited.
        private byte stockColumnOwner;
        private long[] columnDepths;

        boolean anyInColumn(int qx,int low,int high,int qz,Set<String> allowed){
            return testColumn(qx,low,high,qz,allowed,true);
        }
        boolean allInColumn(int qx,int low,int high,int qz,Set<String> allowed){
            return testColumn(qx,low,high,qz,allowed,false);
        }
        private boolean testColumn(int qx,int low,int high,int qz,Set<String> allowed,boolean any){
            if(high<low)return !any;
            // Do not lend the stock packed-tree proof to written/custom,
            // contextual, differently bound, or out-of-world input.
            if(stockColumnOwner==0)stockColumnOwner=(byte)(stockBlockEligible()?1:2);
            if(stockColumnOwner!=1||low< -17||high>79||low==high
                    ||qx< -7_500_000||qx>=7_500_000||qz< -7_500_000||qz>=7_500_000)
                return scalarColumn(qx,low,high,qz,allowed,any);
            var first=cachedClimateAtQuart(qx,low,qz);
            long key=((long)qx<<32)|(qz&0xffff_ffffL);
            int slot=(qx*73856093^qz*19349663)&2047;
            if(climateKeys==null||climateKeys[slot]!=key||!safeDepthTarget(first))
                return scalarColumn(qx,low,high,qz,allowed,any);
            // Native samples the depth volume before walking the R-tree. The
            // proved stock `gradient(Y)+offset(XZ)` graph already retains that
            // raw f32 offset; preserve its exact addition/quantization at each
            // Y. No point read, last-leaf update or biome decision is skipped.
            int count=high-low+1;
            if(columnDepths==null)columnDepths=new long[97];
            float offset=climateDepthOffsets[slot];
            for(int i=0;i<count;i++)columnDepths[i]=ClimateRouter.quantize(climate.climateDepthFromOffset(offset,low+i));
            Node same=null,kept=null;long sameDepth=0,keptDepth=0;
            for(int i=0;i<count;i++){
                long qd=columnDepths[i];
                var t=new ClimateRouter.Target(first.temperature(),first.humidity(),first.continentalness(),
                        first.erosion(),qd,first.weirdness());
                String biome;
                if(!safeDepthTarget(t))biome=find(t);
                else if(same!=null&&last==same&&qd<=sameDepth)biome=last.biome;
                else if(kept!=null&&qd<=keptDepth){
                    if(last==kept)biome=kept.biome;
                    else if(last!=null&&last.distance(t)<=kept.distance(t))biome=last.biome;
                    else {last=kept;biome=kept.biome;}
                }else{
                    Node previous=last;
                    biome=find(t);
                    if(qd<=tree.lo[4]&&last.lo[4]==tree.lo[4]){
                        if(same==null){same=last;sameDepth=qd;}
                        if(kept==null&&last!=previous){kept=last;keptDepth=qd;}
                    }
                }
                if(allowed.contains(biome)==any)return any;
            }
            return !any;
        }
        private boolean scalarColumn(int qx,int low,int high,int qz,Set<String> allowed,boolean any){
            for(int qy=low;;qy++){
                if(allowed.contains(biomeAtQuart(qx,qy,qz))==any)return any;
                if(qy==high)return !any;
            }
        }

        private boolean safeDepthTarget(ClimateRouter.Target t){
            for(int d=0;d<6;d++)if(t.coordinate(d)<= -500_000_000L||t.coordinate(d)>=500_000_000L)return false;
            return true;
        }

        /** Packs the selected 4³ noise-biome values per section without per-block upscaling. */
        public List<RuntimePalette> quartPalettes(ChunkPos position,int minY,int height) {
            var resolved=chunk(position,minY,height);
            var registry=biomeRegistry;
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

        private String end(int x,int y,int z) {
            int cx=(x<<2)>>4,cz=(z<<2)>>4;
            if ((long)cx*cx+(long)cz*cz<=4096) return names.getFirst();
            float erosion=climate.erosionAtBlock(context,(cx*2+1)*8,y<<2,(cz*2+1)*8);
            return names.get(erosion>.25f?1:erosion>=-.0625f?2:erosion<-.21875f?3:4);
        }
    }

    public Resolver resolver(ClimateRouter climate) { return new Resolver(climate); }
    public List<String> possibleBiomes() { return List.copyOf(new LinkedHashSet<>(names)); }
    boolean stockDecorationScheduleEligible(){
        return biomeRegistry==VanillaWorldRegistries.v26_4_1().biomes()
                &&(kind==Kind.END||kind==Kind.MULTI_NOISE&&namedClimatePreset);
    }
    /** Exact stock built-in source pairing used only by detached biome search. */
    boolean stockNearestSource(String settings){
        if(biomeRegistry!=VanillaWorldRegistries.v26_4_1().biomes())return false;
        return switch(qualified(settings)){
            case "minecraft:overworld","minecraft:large_biomes","minecraft:amplified" ->
                kind==Kind.MULTI_NOISE&&namedClimatePreset&&points.equals(Presets.LISTS.get("minecraft:overworld"));
            case "minecraft:nether" ->
                kind==Kind.MULTI_NOISE&&namedClimatePreset&&points.equals(Presets.LISTS.get("minecraft:nether"));
            case "minecraft:end" -> kind==Kind.END;
            default -> false;
        };
    }
    boolean fixedBiome() { return kind==Kind.FIXED; }
    boolean multiNoise() { return kind==Kind.MULTI_NOISE; }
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
                boolean namedPreset=points==null;
                if (namedPreset) {
                    Object preset=fields.get("preset");
                    String name=qualified(preset instanceof String t?t:string(fields(preset).get("preset")));
                    points=Presets.LISTS.get(name);
                    if (points==null) throw new IllegalArgumentException("unknown climate preset");
                }
                yield new ClimateBiomeSource(Kind.MULTI_NOISE,0,points.stream().map(Point::biome).toList(),points,biomeRegistry,namedPreset);
            }
            default -> throw new IllegalArgumentException("unknown biome source "+type);
        };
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

    private static boolean canPack(List<Point> points) {
        for (Point p:points) {
            for (int d=0;d<6;d++) if(p.lo[d]<-13000 || p.hi[d]>13000) return false;
            if(p.lo[6]!=p.hi[6] || p.lo[6]<0 || p.hi[6]>10000) return false;
        }
        return true;
    }

    private static boolean canPack(ClimateRouter.Target target) {
        for(int d=0;d<6;d++) if(target.coordinate(d)<-13000 || target.coordinate(d)>13000) return false;
        return true;
    }

    private record Node(long[] lo,long[] hi,List<Node> children,String biome,int[] boxes) {
        Node(long[] lo,long[] hi,List<Node> children,String biome) { this(lo,hi,children,biome,null); }

        // offset squared, then pairs of signed bounds, in upstream's 8/8/4 child groups.
        Node pack() {
            int count=children.size();
            if(count==0) return this;
            var packed=new int[(count<=8?8:count<=16?16:20)*7];
            var kids=new ArrayList<Node>(count);
            for(int i=0;i<count;i++) {
                Node child=children.get(i);
                kids.add(child.pack());
                int start=i&~7, width=start==16?4:8, at=start*7+(i-start);
                int offset=(int)Math.max(0,Math.max(1-child.hi[6],child.lo[6]));
                packed[at]=offset*offset;
                for(int d=0;d<6;d+=2) {
                    packed[at+(d+1)*width]=packPair(child.lo[d],child.lo[d+1]);
                    packed[at+(d+2)*width]=packPair(child.hi[d],child.hi[d+1]);
                }
            }
            return new Node(lo,hi,List.copyOf(kids),biome,packed);
        }

        private static int packPair(long a,long b) { return ((int)a&0xffff) | ((int)b<<16); }

        private static int pairDistance(int lo,int hi,int u,int v) {
            int a=Math.max(0,Math.max((short)lo-u,u-(short)hi+1));
            int b=Math.max(0,Math.max((lo>>16)-v,v-(hi>>16)+1));
            return a*a+b*b;
        }

        void searchPacked(ClimateRouter.Target t,Closest best,long floor) {
            int count=children.size();
            for(int start=0;start<count;start+=8) {
                int width=start==16?4:8, base=start*7;
                for(int j=0;j<Math.min(width,count-start);j++) {
                    int at=base+j;
                    int dist=boxes[at]
                            +pairDistance(boxes[at+width],boxes[at+2*width],(int)t.temperature(),(int)t.humidity())
                            +pairDistance(boxes[at+3*width],boxes[at+4*width],(int)t.continentalness(),(int)t.erosion())
                            +pairDistance(boxes[at+5*width],boxes[at+6*width],(int)t.depth(),(int)t.weirdness());
                    long unsigned=Integer.toUnsignedLong(dist);
                    if(unsigned>=best.distance) continue;
                    Node child=children.get(start+j);
                    if(child.children.isEmpty()) { best.node=child;best.distance=unsigned; }
                    else child.searchPacked(t,best,floor);
                    if(best.distance==floor) return;
                }
            }
        }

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
        long distance(ClimateRouter.Target t) {
            long sum=0;
            for(int i=0;i<7;i++) {
                long v=t.coordinate(i), above=v-hi[i]+1, below=lo[i]-v;
                long away=above>0?above:below>0?below:0;
                sum+=away*away;
            }
            return sum;
        }
        void search(ClimateRouter.Target target,Closest best) {
            for(var child:children) {
                long dist=child.distance(target);
                if(dist>=best.distance) continue;
                if(child.children.isEmpty()) {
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
        return branch(Objects.requireNonNull(chosen).stream().sorted(byCenter(axis,true)).map(k->build(k.children)).toList());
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
        return new Node(lo,hi,nodes,null);
    }
}

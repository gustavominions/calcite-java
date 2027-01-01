package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached old-chunk edge samples used by the terrain and biome blender. */
public final class LegacyTerrainBlender implements ClimateRouter.BlendAccess {
    private static final float NONE=Float.MAX_VALUE;
    private static final int COUNT=16;
    private static final Set<String> SURFACE=Set.of("podzol","gravel","grass_block","stone","coarse_dirt",
            "sand","red_sand","mycelium","snow_block","terracotta","dirt");
    private static final TerrainNoise OFFSET=TerrainNoise.normal(TerrainNoise.RandomKind.XOROSHIRO,42L,
            new TerrainNoise.NormalParameters(1.0,-3,4,TerrainNoise.Normalization.LEGACY,List.of(1.0,1.0,1.0,0.0)),false);
    private static final ChunkProperties BLOCKS=ChunkProperties.vanilla26_4_1();

    /** Native generator.blend_tables_of for the pinned 26.4.1 stock
     * registry. The names below are the exact leaves/logs tag union plus
     * the two excluded mushroom blocks; bamboo blocks are NOT logs. */
    private static final class BlendTables{
        private static final Set<String> EXCLUDED=Set.of(
                "acacia_leaves","azalea_leaves","birch_leaves","cherry_leaves","dark_oak_leaves",
                "flowering_azalea_leaves","jungle_leaves","mangrove_leaves","oak_leaves","orange_poplar_leaves",
                "pale_oak_leaves","red_poplar_leaves","spruce_leaves","yellow_poplar_leaves","acacia_log",
                "acacia_wood","birch_log","birch_wood","cherry_log","cherry_wood",
                "crimson_hyphae","crimson_stem","dark_oak_log","dark_oak_wood","jungle_log",
                "jungle_wood","mangrove_log","mangrove_wood","oak_log","oak_wood",
                "pale_oak_log","pale_oak_wood","poplar_log","poplar_wood","spruce_log",
                "spruce_wood","stripped_acacia_log","stripped_acacia_wood","stripped_birch_log","stripped_birch_wood",
                "stripped_cherry_log","stripped_cherry_wood","stripped_crimson_hyphae","stripped_crimson_stem","stripped_dark_oak_log",
                "stripped_dark_oak_wood","stripped_jungle_log","stripped_jungle_wood","stripped_mangrove_log","stripped_mangrove_wood",
                "stripped_oak_log","stripped_oak_wood","stripped_pale_oak_log","stripped_pale_oak_wood","stripped_poplar_log",
                "stripped_poplar_wood","stripped_spruce_log","stripped_spruce_wood","stripped_warped_hyphae","stripped_warped_stem",
                "warped_hyphae","warped_stem","brown_mushroom_block","red_mushroom_block");
        private static final boolean[] GROUND,SURFACE_BLOCKS;
        static{
            var r=VanillaWorldRegistries.v26_4_1();int size=r.blockStates().size();
            GROUND=new boolean[size];SURFACE_BLOCKS=new boolean[size];
            for(int state=0;state<size;state++){
                String name=r.blockName(r.blockType(state)).replace("minecraft:","");
                SURFACE_BLOCKS[state]=SURFACE.contains(name);
                // The player spawn shape table treats pure liquids as
                // solid. Ordinary collision (native isGround) does not.
                GROUND[state]=!BLOCKS.air(state)&&!EXCLUDED.contains(name)&&!name.equals("water")&&!name.equals("lava")&&
                        !SpawnTerrain.collisionEmpty(state);
            }
        }
    }
    static boolean groundState(int state){return BlendTables.GROUND[state];}
    static boolean surfaceState(int state){return BlendTables.SURFACE_BLOCKS[state];}

    /** Native scheduler.blended receipt: already-calculated old heights,
     * with the exact saved source. It is not a save or read request. */
    public static final class PackedReceipt {
        private final ChunkNbtDocument source;
        private final CompoundTag packed;
        private PackedReceipt(ChunkNbtDocument source,CompoundTag packed){this.source=source;this.packed=packed;}
        public ChunkPos position(){return source.position();}
        public CompoundTag packed(){return packed;}
        public boolean matches(ChunkNbtDocument current)throws java.io.IOException{
            return source==current||source.position().equals(current.position())&&Arrays.equals(source.bytes(),current.bytes());
        }
    }
    /** Only ordinary current stock FULL old source; no normalization or
     * introduction of an unknown packed range/opaque field. */
    public static boolean heldPackedSource(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        var f=doc.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(f.get("DataVersion"))||
                !SavedTerrainColumns.full(doc)||!new ByteTag((byte)1).equals(f.get("isLightOn"))||
                !new IntTag(dim.minSection()).equals(f.get("yPos"))||f.containsKey("retrogen")||
                f.containsKey("below_zero_retrogen")||f.containsKey("calcite:provider_biomes")||
                !(f.get("blending_data") instanceof CompoundTag row))return false;
        var fields=row.children();
        if(!Set.of("min_section","max_section","heights").containsAll(fields.keySet())||
                !(fields.get("min_section") instanceof IntTag min)||!(fields.get("max_section") instanceof IntTag max)||
                min.value()<dim.minSection()||max.value()>dim.minSection()+dim.sections()||min.value()>=max.value())return false;
        if(fields.containsKey("heights")){
            if(!(fields.get("heights") instanceof ListTag heights)||heights.elementType()!=5||heights.elements().size()!=COUNT)return false;
            for(var raw:heights.elements())if(!(raw instanceof FloatTag h)||!Float.isFinite(h.value()))return false;
        }
        return true;
    }

    /** Read-only neighborhood. Reduced edge data is shared across target chunks. */
    public static final class Region {
        private final Map<ChunkPos,ChunkNbtDocument> old=new HashMap<>();
        private final Set<ChunkPos> areas=new java.util.HashSet<>();
        private final Map<ChunkPos,Data> initialized=new LinkedHashMap<>();
        private final NoiseTerrain.Level world;
        public Region(Collection<ChunkNbtDocument> documents,NoiseTerrain.Level world) {
            this.world=java.util.Objects.requireNonNull(world);
            for(var doc:documents) if(doc.tag().children().get("blending_data") instanceof CompoundTag) {
                if(!areas.add(doc.position())) throw new IllegalArgumentException("duplicate blending chunk");
                String status=doc.status().orElse("");
                if(doc.tag().children().get("retrogen") instanceof CompoundTag r
                        && r.children().get("target_status") instanceof StringTag target && atLeastBiomes(target.value()))
                    status=target.value();
                if(atLeastBiomes(status)) old.put(doc.position(),doc);
            }
        }
        public LegacyTerrainBlender at(ChunkPos target) {
            var data=new ArrayList<Data>();
            for(int dx=-7;dx<=7;dx++) for(int dz=-7;dz<=7;dz++) {
                if(dx*dx+dz*dz>64) continue;
                var pos=new ChunkPos(target.x()+dx,target.z()+dz);
                if(old.containsKey(pos)) data.add(initialized.computeIfAbsent(pos,this::initialize));
            }
            return new LegacyTerrainBlender(target,data);
        }
        /** The existing ordinary holder may retain the already-initialized
         * pack on its next actual save. No missing source is calculated here. */
        public List<PackedReceipt> packedReceipts(){
            var dim=new SavedChunkFeed.Dimension(world.minY(),world.height()/16,true);
            var out=new ArrayList<PackedReceipt>();
            for(var entry:initialized.entrySet()){
                var source=old.get(entry.getKey());if(source==null||!heldPackedSource(source,dim))continue;
                var data=entry.getValue();
                var values=new ArrayList<Tag>(COUNT);boolean any=false;
                for(float h:data.heights){values.add(new FloatTag(h+0.0f));any|=h!=NONE;}
                if(!any)continue;
                var original=(CompoundTag)source.tag().children().get("blending_data");
                // Native blending_tag uses JavaHashMap freshly populated
                // with the range and the canonical float list.
                var fields=new HashMap<String,Tag>();fields.put("min_section",original.children().get("min_section"));
                fields.put("max_section",original.children().get("max_section"));fields.put("heights",new ListTag(5,values));
                out.add(new PackedReceipt(source,new CompoundTag(fields)));
            }
            return List.copyOf(out);
        }
        private Data initialize(ChunkPos pos) {
            var doc=old.get(pos);
            var tag=(CompoundTag)doc.tag().children().get("blending_data");
            var range=LegacyCarvingFilter.OldArea.read(pos,tag);
            var blocks=new EdgeBlocks(doc,world);
            var quarts=SavedTerrainColumns.quarts(doc,world,true);
            var data=new Data(pos,range.minSection()*2,range.maxSection()*2);
            int[] surface=primedSurface(doc,world,blocks);
            if(tag.children().get("heights") instanceof ListTag heights) {
                if(heights.elements().size()!=COUNT) throw new IllegalArgumentException("invalid blending heights");
                for(int i=0;i<COUNT;i++) {
                    var value=heights.elements().get(i);
                    if(value instanceof FloatTag f) data.heights[i]=f.value();
                    else if(value instanceof DoubleTag d) data.heights[i]=d.value()==Double.MAX_VALUE?NONE:(float)d.value();
                    else throw new IllegalArgumentException("invalid blending height");
                }
            }
            boolean n=areas.contains(new ChunkPos(pos.x(),pos.z()-1));
            boolean w=areas.contains(new ChunkPos(pos.x()-1,pos.z()));
            boolean nw=areas.contains(new ChunkPos(pos.x()-1,pos.z()-1));
            boolean e=areas.contains(new ChunkPos(pos.x()+1,pos.z()));
            boolean s=areas.contains(new ChunkPos(pos.x(),pos.z()+1));
            boolean ne=areas.contains(new ChunkPos(pos.x()+1,pos.z()-1));
            boolean se=areas.contains(new ChunkPos(pos.x()+1,pos.z()+1));
            if(!n||!w||!nw) column(data,3,0,0,blocks,quarts,world,surface);
            if(!n) for(int i=1;i<4;i++) column(data,3-i,i*4,0,blocks,quarts,world,surface);
            if(!w) for(int i=1;i<4;i++) column(data,3+i,0,i*4,blocks,quarts,world,surface);
            if(!e) for(int i=1;i<4;i++) column(data,7+4+4-i,15,i*4,blocks,quarts,world,surface);
            if(!s) for(int i=0;i<4;i++) column(data,7+i,i*4,15,blocks,quarts,world,surface);
            if(!e&&!ne) column(data,15,15,0,blocks,quarts,world,surface);
            if(!e&&!s&&!se) column(data,11,15,15,blocks,quarts,world,surface);
            return data;
        }
    }

    /** Native old_chunk_of: FULL is an imposter proto without WG maps.
     * Other saves retain a valid primed WORLD_SURFACE_WG; an invalid length
     * or a pre-terrain missing map is regenerated from the world bounds. */
    private static int[] primedSurface(ChunkNbtDocument doc,NoiseTerrain.Level world,EdgeBlocks blocks){
        if(SavedTerrainColumns.full(doc))return null;
        var tag=doc.tag().children().get("Heightmaps");
        var raw=tag instanceof CompoundTag maps?maps.children().get("WORLD_SURFACE_WG"):null;
        if(raw instanceof LongArrayTag words){
            int bits=32-Integer.numberOfLeadingZeros(world.height());
            try{
                var storage=new BitStorage(bits,256,words.value());
                var heights=new int[COUNT];
                for(int i=0;i<COUNT;i++)heights[i]=world.minY()+storage.get(blockZ(i)*16+blockX(i));
                return heights;
            }catch(IllegalArgumentException invalid){/* vanilla reprimes the invalid length */}
        }else if(raw==null&&!LegacyProtoCompletion.preTerrainStage(doc))return null;
        var heights=new int[COUNT];
        Arrays.fill(heights,world.minY());
        for(int c=0;c<COUNT;c++)for(int y=world.topExclusive()-1;y>=world.minY();y--){
            if(BLOCKS.height(blocks.state(c,y),WorldChunk.Heightmap.WORLD_SURFACE_WG.mask())){
                heights[c]=y+1;break;
            }
        }
        return heights;
    }

    private static boolean atLeastBiomes(String status) {
        return !Set.of("","empty","minecraft:empty","structure_starts","minecraft:structure_starts",
                "structure_references","minecraft:structure_references").contains(status);
    }

    private static final class Data {
        final ChunkPos pos;
        final int bottom,top;
        final float[] heights=new float[COUNT];
        final float[][] densities=new float[COUNT][];
        final String[][] biomes=new String[COUNT][];
        Data(ChunkPos pos,int bottom,int top) {
            this.pos=pos; this.bottom=bottom; this.top=top;
            Arrays.fill(heights,NONE);
        }
        int index(int qx,int qz) {
            int x=qx-(pos.x()<<2),z=qz-(pos.z()<<2);
            if(x<0||z<0||x>4||z>4) return -1;
            if(x==4||z==4) return 7+x+4-z;
            if(x!=0&&z!=0) return -1;
            return 3-x+z;
        }
        int x(int i) { return (pos.x()<<2)+(i<7?Math.max(0,3-i):4-Math.max(0,4-(i-7))); }
        int z(int i) { return (pos.z()<<2)+(i<7?Math.max(0,i-3):4-Math.max(0,i-11)); }
        float density(int i,int y) {
            if(y==bottom) return .1f;
            if(i<0||densities[i]==null||y<bottom+1||y>=top+1) return NONE;
            return densities[i][y-bottom-1]*.1f;
        }
    }

    // Native old_chunk_of reads the 16 prescribed edge columns. Retain the
    // same full validation of every saved block palette before sampling any
    // edge, even when an invalid index would occur only in the interior.
    private static int quartX(int i){return i<7?Math.max(0,3-i):Math.min(i-7,4);}
    private static int quartZ(int i){return i<7?Math.max(0,i-3):4-Math.max(0,i-11);}
    private static int blockX(int i){return Math.min(15,quartX(i)*4);}
    private static int blockZ(int i){return Math.min(15,quartZ(i)*4);}
    private static final class EdgeBlocks {
        final NoiseTerrain.Level world;
        final int[] states;
        EdgeBlocks(ChunkNbtDocument doc,NoiseTerrain.Level world){
            this.world=world;
            int height=world.height();
            states=new int[COUNT*height];
            Arrays.fill(states,SurfaceAssets.state("minecraft:air"));
            var seen=new java.util.BitSet(256);
            var registry=GeneratedBlockRegistry.stock().names();
            for(var section:doc.sections()){
                int relative=section.y()-(world.minY()>>4);
                if(relative<0||relative>=height/16)continue;
                if(seen.get(relative))throw new IllegalArgumentException("duplicate saved chunk section");
                seen.set(relative);
                var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,registry);
                if(palette.isEmpty())continue;
                var values=palette.orElseThrow();
                for(int c=0;c<COUNT;c++){
                    int column=(blockZ(c)<<4)|blockX(c),at=c*height+(relative<<4);
                    for(int y=0;y<16;y++)states[at+y]=values.get((y<<8)|column);
                }
            }
        }
        int state(int index,int y){
            return y<world.minY()||y>=world.topExclusive()?0:states[index*world.height()+y-world.minY()];
        }
    }
    private static void column(Data d,int index,int x,int z,EdgeBlocks blocks,List<RuntimePalette> quarts,NoiseTerrain.Level world,int[] surface) {
        int bottom=d.bottom*8,top=d.top*8;
        float h=d.heights[index];
        if(h==NONE) {
            h=bottom;
            int high=surface==null?top-1:Math.min(top-1,surface[index]-1);
            for(int y=high;y>bottom;y--) {
                int state=blocks.state(index,y);
                if(surfaceState(state)) { h=y; break; }
            }
            d.heights[index]=h;
        }
        float[] density=new float[d.top-d.bottom];
        Arrays.fill(density,-1);
        int y=top;
        float previous=0;
        for(int j=0;j<7;j++) previous+=collidable(blocks,index,bottom,top,--y);
        for(int i=density.length-2;i>=0;i--) {
            float center=collidable(blocks,index,bottom,top,--y),next=0;
            for(int j=0;j<7;j++) next+=collidable(blocks,index,bottom,top,--y);
            density[i]=(previous+center+next)/15.0f;
            previous=next;
        }
        int i=Math.floorDiv((int)Math.floor(h),8)-(d.bottom+1);
        if(i>=0&&i<density.length-1) {
            float e=((float)Math.floor(h)+.5f)%8.0f/8.0f;
            float f=(1-e)/e,g=Math.max(f,1)*.25f;
            density[i+1]=-f/g; density[i]=1/g;
        }
        d.densities[index]=density;
        var biome=new String[(top-bottom)/4];
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        for(int q=0;q<biome.length;q++) {
            int quart=Math.clamp((bottom>>2)+q,world.minY()>>2,(world.topExclusive()>>2)-1);
            int id=quarts.get((quart-(world.minY()>>2))>>2).get(x>>2,quart&3,z>>2);
            if(registry.encode(id) instanceof StringTag t) biome[q]=t.value();
        }
        d.biomes[index]=biome;
    }
    private static float collidable(EdgeBlocks blocks,int index,int bottom,int top,int y) {
        if(y<bottom||y>=top) return -1;
        int state=blocks.state(index,y);
        return groundState(state)?1f:-1f;
    }

    private static final int GRID=5; // the four quarts of a chunk plus the eastern/southern boundary
    private final OldIndex nearIndex;
    private final List<Data> data,close;
    private final int minQuartX,minQuartZ;
    private volatile float[] prepared;
    private Map<Long,Result> outside;
    private final Map<Long,String[]> biomeColumns=new HashMap<>();
    private final int biomeBottom,biomeTop;
    private LegacyTerrainBlender(ChunkPos target,List<Data> data) {
        nearIndex=index(data);
        this.data=nearIndex.ordered;
        close=index(data.stream().filter(d->Math.abs(d.pos.x()-target.x())<=1&&Math.abs(d.pos.z()-target.z())<=1).toList()).ordered;
        minQuartX=target.x()<<2;minQuartZ=target.z()<<2;
        biomeBottom=data.stream().mapToInt(d->d.bottom*2).min().orElse(0);
        biomeTop=data.stream().mapToInt(d->d.top*2).max().orElse(0);
    }
    public boolean empty() { return data.isEmpty(); }
    // Long2ObjectOpenHashMap traverses the null key first, then its table backwards.
    // Rehashing also walks the old table backwards, which matters for equal-distance biomes.
    // Calx Blender.at indexes the very same Near entries used in the ordered reduction.
    // Keep the already-built primitive table instead of scanning the ordered list for every cell.
    private record OldIndex(Data[] table,Data zero,List<Data> ordered) {
        private static final OldIndex EMPTY=new OldIndex(new Data[1],null,List.of());
        Data at(int cx,int cz) {
            long key=(cx&0xffffffffL)|((long)cz<<32);
            if(key==0) return zero;
            int mask=table.length-1,at=slot(key,mask);
            for(Data d;(d=table[at])!=null;at=(at+1)&mask) if(packed(d)==key) return d;
            return null;
        }
    }
    private static OldIndex index(List<Data> insertion) {
        if(insertion.isEmpty()) return OldIndex.EMPTY;
        Data[] table=new Data[32];
        Data zero=null;
        int size=0;
        for(Data d:insertion) {
            if(packed(d)==0) zero=d;
            else put(table,d);
            if(size++ >= maxFill(table.length)) {
                int n=32;
                while(n*.75<size+1) n<<=1;
                Data[] next=new Data[n];
                for(int i=table.length-1;i>=0;i--) if(table[i]!=null) put(next,table[i]);
                table=next;
            }
        }
        var ordered=new ArrayList<Data>();
        if(zero!=null) ordered.add(zero);
        for(int i=table.length-1;i>=0;i--) if(table[i]!=null) ordered.add(table[i]);
        return new OldIndex(table,zero,List.copyOf(ordered));
    }
    private static int maxFill(int n) { return Math.min(n-1,(int)Math.ceil(n*.75)); }
    private static long packed(Data d) { return (d.pos.x()&0xffffffffL)|((long)d.pos.z()<<32); }
    private static int slot(long key,int mask) {
        long h=key*0x9E3779B97F4A7C15L;
        h^=h>>>32;h^=h>>>16;
        return (int)h&mask;
    }
    private static void put(Data[] table,Data d) {
        int at=slot(packed(d),table.length-1);
        while(table[at]!=null) at=(at+1)&(table.length-1);
        table[at]=d;
    }
    private static float length2(int x,int z) {
        float a=x,b=z;
        return (float)Math.sqrt(a*a+b*b);
    }
    private static float length3(int x,int y,int z) {
        float a=x,b=y,c=z;
        return (float)Math.sqrt(a*a+b*b+c*c);
    }
    private float chunkValue(int cx,int cz,int x,int y,int z,boolean density) {
        Data d=nearIndex.at(cx,cz);
        if(d==null) return NONE;
        int i=d.index(x,z);
        return density?d.density(i,y):i<0?NONE:d.heights[i];
    }
    private float closest(int x,int y,int z,boolean density) {
        int cx=x>>2,cz=z>>2;
        float v=chunkValue(cx,cz,x,y,z,density);
        if(v!=NONE) return v;
        boolean west=(x&3)==0,north=(z&3)==0;
        if(west&&north && (v=chunkValue(cx-1,cz-1,x,y,z,density))!=NONE) return v;
        if(west && (v=chunkValue(cx-1,cz,x,y,z,density))!=NONE) return v;
        return north?chunkValue(cx,cz-1,x,y,z,density):NONE;
    }
    private record Result(float alpha,float offset) {}
    private static float offset(double height) {
        double e=height+.5,f=(e%8+8)%8;
        return (float)((32*(e-128)-3*(e-120)*f+3*f*f)/(128*(32-3*f)));
    }
    // The detached holder may be used only for biomes or saved receipts: prepare the native
    // volume on its first in-volume height read. Off-volume requests retain their old cache.
    private float heightComponent(int bx,int bz,int component) {
        if(data.isEmpty()) return component==0?1:0;
        int x=bx>>2,z=bz>>2,rx=x-minQuartX,rz=z-minQuartZ;
        if(rx>=0&&rz>=0&&rx<GRID&&rz<GRID) {
            var cells=prepared;
            if(cells==null) {
                cells=new float[2*GRID*GRID];
                for(int dz=0,i=0;dz<GRID;dz++) for(int dx=0;dx<GRID;dx++) {
                    var r=calculate(minQuartX+dx,minQuartZ+dz);
                    cells[i++]=r.alpha;cells[i++]=r.offset;
                }
                prepared=cells;
            }
            return cells[2*(rz*GRID+rx)+component];
        }
        if(outside==null) outside=new HashMap<>();
        var r=outside.computeIfAbsent(key(x,z),ignored->calculate(x,z));
        return component==0?r.alpha:r.offset;
    }
    private static long key(int x,int z) { return ((long)x<<32)^(z&0xffffffffL); }
    private Result calculate(int x,int z) {
        double exact=closest(x,0,z,false);
        if(exact!=NONE) return new Result(0,offset(exact));
        double min=Double.POSITIVE_INFINITY,sum=0,weight=0;
        for(Data d:data) for(int i=0;i<COUNT;i++) if(d.heights[i]!=NONE) {
            double dist=length2(x-d.x(i),z-d.z(i));
            if(dist>27) continue;
            min=Math.min(min,dist);
            double w=1/(dist*dist*dist*dist); sum+=d.heights[i]*w; weight+=w;
        }
        if(!Double.isFinite(min)) return new Result(1,0);
        double t=Math.min(1,min/28),a=3*t*t-2*t*t*t;
        return new Result((float)a,offset(sum/weight));
    }
    @Override public float alpha(int x,int z) { return heightComponent(x,z,0); }
    @Override public float offset(int x,int z) { return heightComponent(x,z,1); }
    @Override public float density(int bx,int by,int bz,float input) {
        int x=bx>>2,z=bz>>2,y=by/8;
        double exact=closest(x,y,z,true);
        if(exact!=NONE) return (float)exact;
        double min=Double.POSITIVE_INFINITY,sum=0,weight=0;
        for(Data d:close) for(int i=0;i<COUNT;i++) if(d.densities[i]!=null) {
            for(int yy=Math.max(d.bottom+1,y-1);yy<Math.min(d.top+1,y+1);yy++) {
                double dist=length3(x-d.x(i),(y-yy)*2,z-d.z(i));
                if(dist>2) continue;
                min=Math.min(min,dist);
                double w=1/(dist*dist*dist*dist); sum+=d.density(i,yy)*w; weight+=w;
            }
        }
        if(!Double.isFinite(min)) return input;
        // Native blendDensity's ordered lerp. The algebraically
        // equivalent weighted sum rounds differently at cancellation
        // (including changing zero into a positive density).
        double average=sum/weight,t=Math.min(1,min/3);
        return (float)(average+t*((double)input-average));
    }

    /** Return the nearest saved edge biome when its noise-adjusted distance is within the blend range. */
    String biome(int x,int y,int z) {
        if(y<biomeBottom||y>=biomeTop) return null;
        String[] column=biomeColumns.computeIfAbsent(key(x,z),ignored->biomeColumn(x,z));
        return column[y-biomeBottom];
    }
    private String[] biomeColumn(int x,int z) {
        int n=biomeTop-biomeBottom;
        String[] out=new String[n]; float[] distances=new float[n];
        Arrays.fill(distances,Float.POSITIVE_INFINITY);
        for(Data d:data) for(int i=0;i<COUNT;i++) {
            if(d.biomes[i]==null) continue;
            float dist=length2(x-d.x(i),z-d.z(i));
            if(dist>27) continue;
            for(int y=0;y<d.biomes[i].length;y++) {
                int at=d.bottom*2-biomeBottom+y;
                if(dist<distances[at]) { distances[at]=dist; out[at]=d.biomes[i][y]; }
            }
        }
        float shift=OFFSET.sample(x,0,z)*12.0f;
        for(int i=0;i<n;i++) {
            float alpha=Math.clamp((distances[i]+shift)/28.0f,0.0f,1.0f);
            if(alpha>0.5f) out[i]=null;
        }
        return out;
    }
    String biomeAtQuart(int x,int y,int z,ClimateBiomeSource.Resolver fallback) {
        String biome=biome(x,y,z); return biome==null?fallback.biomeAtQuart(x,y,z):biome;
    }
}

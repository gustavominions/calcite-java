package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Fresh pre-surface blocks and aquifer marks for pinned built-in settings. */
public final class NoiseTerrain {
    private enum Setting {
        NETHER("nether",0,128,32,"lava"), END("end",0,128,0,"air"),
        CAVES("caves",-64,192,32,"water"), FLOATING_ISLANDS("floating_islands",0,256,-64,"water"),
        OVERWORLD("overworld",-64,384,63,"water",true), AMPLIFIED("amplified",-64,384,63,"water",true),
        LARGE_BIOMES("large_biomes",-64,384,63,"water",true);

        final String id, fluid;
        final int minY, height, sea;
        final boolean localAquifer;
        Setting(String id,int minY,int height,int sea,String fluid) { this(id,minY,height,sea,fluid,false); }
        Setting(String id,int minY,int height,int sea,String fluid,boolean localAquifer) {
            this.id=id; this.minY=minY; this.height=height; this.sea=sea; this.fluid=fluid; this.localAquifer=localAquifer;
        }

        static Setting from(String name) {
            for (var s:values()) if (name.equals(s.id)||name.equals("minecraft:"+s.id)) return s;
            throw new IllegalArgumentException("base terrain requires a pinned noise setting");
        }

        String solid() {
            return switch (this) {
                case NETHER -> "netherrack";
                case END -> "end_stone";
                default -> "stone";
            };
        }
    }

    /** Caller-owned dimension limits. */
    public record Level(int minY,int height) {
        public Level {
            if ((minY&15)!=0 || (height&15)!=0 || height<=0 || minY < -2032 || ((long)minY+height)>2032)
                throw new IllegalArgumentException("level must use whole sections within the world");
        }
        public int topExclusive() { return minY+height; }
    }

    /** Detached pre-surface chunk. Blocks use Y/Z/X; neither carving nor post-processing ran. */
    public static final class Chunk {
        private final Level level;
        private int[] states;
        private final int[] oceanFloor, worldSurface;
        private final List<List<Integer>> marks;
        Chunk(Level level,int[] states,int[] oceanFloor,int[] worldSurface,List<List<Integer>> marks) {
            this.level=level; this.states=states; this.oceanFloor=oceanFloor; this.worldSurface=worldSurface;
            this.marks=marks;
        }

        int[] copyStates() { return states.clone(); }

        // Transfer only a freshly generated, exclusively owned chunk to surface
        // processing. Heights and fluid marks remain available on the wrapper.
        int[] takeStates() {
            if(states==null) throw new IllegalStateException("chunk states already transferred");
            int[] owned=states;
            states=null;
            return owned;
        }

        /** Immutable Y/Z/X-order run pairs for the terrain frame. No per-block
         * coordinate checks, temporary pair objects, or exposure of states. */
        int[] runPairs() {
            if(states.length==0)return new int[0];
            int[] runs=new int[Math.min(256,states.length*2)];
            int size=0,start=0,state=states[0];
            for(int i=1;i<states.length;i++) {
                int next=states[i];
                if(next==state)continue;
                if(size==runs.length)runs=Arrays.copyOf(runs,Math.min(states.length*2,runs.length*2));
                runs[size++]=state;runs[size++]=i-start;
                state=next;start=i;
            }
            if(size==runs.length)runs=Arrays.copyOf(runs,size+2);
            runs[size++]=state;runs[size++]=states.length-start;
            return size==runs.length?runs:Arrays.copyOf(runs,size);
        }

        void copyGenerationHeights(int[] floor, int[] surface) {
            System.arraycopy(oceanFloor, 0, floor, 0, 256);
            System.arraycopy(worldSurface, 0, surface, 0, 256);
        }

        /** Compact an immutable stock snapshot. IDs outside unsigned 16-bit are not cached. */
        Compact compactStock() { return compactStock(false); }

        Compact compactStock(boolean trimZeroTail) {
            // The omitted suffix is exactly state ID zero, not every air-like ID.
            int length = states.length;
            if (trimZeroTail) while (length > 0 && states[length-1] == 0) length--;
            char[] packed = new char[length];
            for (int i = 0; i < length; i++) {
                int v = states[i];
                if ((v & ~0xffff) != 0) return null;
                packed[i] = (char) v;
            }
            return new Compact(level, packed, oceanFloor.clone(), worldSurface.clone(),
                    marks.stream().map(List::copyOf).toList());
        }

        static final class Compact {
            private final Level level;
            private final char[] states;
            private final int[] oceanFloor, worldSurface;
            private final List<List<Integer>> marks;

            private Compact(Level level, char[] states, int[] oceanFloor,
                            int[] worldSurface, List<List<Integer>> marks) {
                this.level = level;
                this.states = states;
                this.oceanFloor = oceanFloor;
                this.worldSurface = worldSurface;
                this.marks = marks;
            }

            long retainedBytes() {
                long bytes = states.length * 2L + (oceanFloor.length + worldSurface.length) * 4L + 160;
                for (List<Integer> section : marks) bytes += 64 + section.size() * 32L;
                return bytes;
            }

            FeatureRegion.Chunk featureChunk() {
                return new FeatureRegion.Chunk(level,states,oceanFloor,worldSurface,marks);
            }

            Chunk expand() {
                int[] blocks = new int[level.height()*256];
                for (int i = 0; i < states.length; i++) blocks[i] = states[i];
                return new Chunk(level, blocks, oceanFloor.clone(), worldSurface.clone(), marks);
            }
        }

        public Level level() { return level; }
        public int state(int x,int y,int z) { return states[(Objects.checkIndex(y-level.minY,level.height)<<8)|horizontal(x,z)]; }
        public int worldSurface(int x,int z) { return worldSurface[horizontal(x,z)]; }
        public int oceanFloor(int x,int z) { return oceanFloor[horizontal(x,z)]; }
        /** Section-local fluid offsets in X, then Z, then descending block Y order. */
        public List<Integer> fluidUpdates(int sectionY) { return marks.get(sectionY-(level.minY>>4)); }
        public PackedPalette section(int sectionY) {
            int at=Objects.checkIndex(sectionY-(level.minY>>4),level.height>>4)*4096;
            return PackedPalette.blocks(states, at);
        }
    }

    /** One base column, with no-hit heights equal to its clamped bottom, not the level bottom. */
    public static final class Column {
        private final int minY, floor, surface;
        private final int[] states;
        Column(int minY,int[] states,int floor,int surface) {
            this.minY=minY; this.states=states; this.floor=floor; this.surface=surface;
        }

        public int minY() { return minY; }
        public int height() { return states.length; }
        public int state(int y) { return states[Objects.checkIndex(y-minY,states.length)]; }
        public int worldSurface() { return surface; }
        public int oceanFloor() { return floor; }
    }

    private static final VanillaWorldRegistries REGISTRIES=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=stateId("air"), STONE=stateId("stone"), LAVA=stateId("lava");
    private final Setting settings;
    private final TerrainDensity density;
    private final long seed;
    private final int fluid, solid;

    public NoiseTerrain(String noiseSettings,long seed) {
        settings=Setting.from(noiseSettings);
        this.seed=seed;
        density=new TerrainDensity(settings.id,seed);
        fluid=stateId(settings.fluid);
        solid=stateId(settings.solid());
    }

    boolean matchesStock(String setting,long seed) {
        return this.seed==seed && settings.id.equals(setting);
    }

    @FunctionalInterface interface DensityAdjustment { float sample(int x,int y,int z); }

    public Chunk chunk(int chunkX,int chunkZ,Level level) {
        return chunk(chunkX,chunkZ,level,null);
    }

    Chunk chunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment) {
        return chunk(chunkX,chunkZ,level,adjustment,null);
    }

    Chunk chunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment,ClimateRouter.BlendAccess blend) {
        return fill(chunkX,chunkZ,level,adjustment,solid,blend);
    }

    /** The detached noise probes use a stone-only BlockRule instead of the preset material rule. */
    Chunk stoneChunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment) {
        return fill(chunkX,chunkZ,level,adjustment,STONE,null);
    }

    private Chunk fill(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment,int defaultSolid,ClimateRouter.BlendAccess blend) {
        int bx=chunkX<<4, bz=chunkZ<<4;
        int[] blocks=new int[level.height*256];
        if (AIR!=0) Arrays.fill(blocks,AIR);
        int[] floor=new int[256], surface=new int[256];
        Arrays.fill(floor,level.minY); Arrays.fill(surface,level.minY);
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        if(settings==Setting.END&&adjustment==null&&blend==null&&high>low) {
            int materialHigh=high;
            // The pinned stock End is strictly negative from its y=92 corner
            // plane onward. Keep the real boundary plane in the last section,
            // and do not change the generic path outside these world bounds.
            if(density.provenEndMaterialCeiling()&&bx>=-30_000_000&&bz>=-30_000_000
                    &&bx<=29_999_984&&bz<=29_999_984) {
                materialHigh=Math.min(high,96);
                if(materialHigh<=low)
                    return new Chunk(level,blocks,floor,surface,java.util.Collections.nCopies(level.height>>4,List.of()));
            }
            var corners=density.stockEndChunkCorners(new TerrainNoise.Volume(16,materialHigh-low,16,bx,low,bz,1,1,1));
            if(corners!=null) {
                fillEndFromCorners(level,low,materialHigh,defaultSolid,corners,blocks,floor,surface);
                return new Chunk(level,blocks,floor,surface,java.util.Collections.nCopies(level.height>>4,List.of()));
            }
        }
        List<List<Integer>> marks=new ArrayList<>();
        for(int i=0;i<level.height>>4;i++) marks.add(new ArrayList<>());
        if (high>low) {
            TerrainAquifer aquatic=settings.localAquifer?aquifer(bx,low,bz,bx+15,high-1,bz+15,blend):null;
            final int segmentHeight=192; // keep the public volume bound; split only at full interpolation cells
            int h=high-low, parts=(h+segmentHeight-1)/segmentHeight;
            var context=density.context();
            context.blendAccess(blend);
            float[][] samples=new float[parts][];
            var materials=adjustment==null&&blend==null&&aquatic!=null&&defaultSolid==STONE
                    ?new OverworldDenseGrid.MaterialVolume[parts]:null;
            boolean retainColumns=materials!=null&&parts>1&&density.pureStockAquifer();
            if(retainColumns)context.beginMaterialColumns(bx,bz);
            try {
                for(int part=0;part<parts;part++) {
                    int start=part*segmentHeight, size=Math.min(segmentHeight,h-start);
                    var volume=new TerrainNoise.Volume(16,size,16,bx,low+start,bz,1,1,1);
                    if(materials!=null) {
                        materials[part]=density.materialForBaseTerrain(context,volume,aquatic.signOnlySkyFloor(),aquatic);
                        if(materials[part]!=null)continue;
                    }
                    samples[part]=density.densityForBaseTerrain(context,volume,adjustment==null&&blend==null);
                }
            } finally {if(retainColumns)context.endMaterialColumns();}
            if(materials!=null&&Arrays.stream(materials).allMatch(Objects::nonNull)) {
                fillProvedTiles(level,low,segmentHeight,materials,aquatic,defaultSolid,blocks,floor,surface,marks,bx,bz);
                return new Chunk(level,blocks,floor,surface,marks.stream().map(List::copyOf).toList());
            }
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
                int c=horizontal(x,z);
                for(int y=high-1;y>=low;y--) {
                    int part=(y-low)/segmentHeight, local=(y-low)%segmentHeight;
                    var proved=materials==null?null:materials[part];
                    var kind=proved==null?OverworldDenseGrid.Kind.UNKNOWN:proved.kind(x,local,z);
                    int id;
                    boolean mark=false;
                    if(kind==OverworldDenseGrid.Kind.SOLID)id=defaultSolid;
                    else if(kind==OverworldDenseGrid.Kind.SKY)id=AIR;
                    else if(kind==OverworldDenseGrid.Kind.RESOLVED)id=proved.state(x,local,z);
                    else {
                        float d=proved==null?samples[part][(x*16+z)*Math.min(segmentHeight,h-part*segmentHeight)+local]
                                :proved.density(x,local,z);
                        // In each pinned graph the beardifier is added at the final density root, before the aquifer.
                        if(adjustment!=null)d+=adjustment.sample(bx+x,y,bz+z);
                        id=aquatic==null?material(y,d,defaultSolid):aquatic.substance(bx+x,y,bz+z,d);
                        mark=aquatic!=null&&aquatic.marksFluid();
                    }
                    blocks[((y-level.minY)<<8)|c]=id;
                    if(id!=AIR) surface[c]=Math.max(surface[c],y+1);
                    if(id==defaultSolid) floor[c]=Math.max(floor[c],y+1);
                    if(mark)marks.get((y-level.minY)>>4).add(x|((y&15)<<4)|(z<<8));
                }
            }
        }
        return new Chunk(level,blocks,floor,surface,marks.stream().map(List::copyOf).toList());
    }

    // Proved tiles have no fluid marks and no callback dependencies. Write
    // solid rows in contiguous order, then keep ambiguous aquifer calls in
    // the original x/z/descending-Y order so mark ordering stays exact.
    private static void fillProvedTiles(Level level,int low,int segmentHeight,
                                        OverworldDenseGrid.MaterialVolume[] materials,
                                        TerrainAquifer aquatic,int solid,int[] blocks,
                                        int[] floor,int[] surface,List<List<Integer>> marks,int bx,int bz) {
        for(int part=0;part<materials.length;part++) {
            var v=materials[part]; int begin=low+part*segmentHeight-level.minY;
            for(int x=0;x<16;x+=4)for(int z=0;z<16;z+=4)for(int j=0;j<v.layers();j++) {
                var kind=v.kind(x,j*8,z);
                if(kind!=OverworldDenseGrid.Kind.SOLID&&kind!=OverworldDenseGrid.Kind.RESOLVED)continue;
                int offset=begin+j*8, topFloor=level.minY,topSurface=level.minY;
                for(int row=0;row<8;row++){
                    int id=kind==OverworldDenseGrid.Kind.SOLID?solid:v.state(x,j*8+row,z);
                    if(id==AIR)continue;
                    int y=offset+row;
                    for(int dz=0;dz<4;dz++) {
                        int at=(y<<8)|((z+dz)<<4)|x;
                        blocks[at]=id;blocks[at+1]=id;blocks[at+2]=id;blocks[at+3]=id;
                    }
                    topSurface=level.minY+y+1;
                    if(id==solid)topFloor=topSurface;
                }
                for(int dx=0;dx<4;dx++)for(int dz=0;dz<4;dz++) {
                    int c=horizontal(x+dx,z+dz);
                    floor[c]=Math.max(floor[c],topFloor);surface[c]=Math.max(surface[c],topSurface);
                }
            }
        }
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            int c=horizontal(x,z);
            for(int part=materials.length-1;part>=0;part--) {
                var v=materials[part];int base=low+part*segmentHeight;
                for(int j=v.layers()-1;j>=0;j--) {
                    if(v.kind(x,j*8,z)!=OverworldDenseGrid.Kind.UNKNOWN)continue;
                    int first=v.columnOffset(x,j*8,z);
                    for(int dy=7;dy>=0;dy--) {
                        int y=base+j*8+dy;
                        int id=aquatic.substance(bx+x,y,bz+z,v.exactAt(first+dy));
                        blocks[((y-level.minY)<<8)|c]=id;
                        if(id!=AIR)surface[c]=Math.max(surface[c],y+1);
                        if(id==solid)floor[c]=Math.max(floor[c],y+1);
                        if(aquatic.marksFluid())marks.get((y-level.minY)>>4).add(x|((y&15)<<4)|(z<<8));
                    }
                }
            }
        }
    }

    // End's output is air or the supplied solid from y=0 onwards. Do not allocate
    // and reread a full density array just to classify it and retain two equal heightmaps.
    private static void fillEndFromCorners(Level level,int low,int high,int solid,float[] grid,
                                           int[] blocks,int[] floor,int[] surface) {
        int planes=((high-low)>>2)+1, base=low-level.minY;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            int p00=((x>>3)*3+(z>>3))*planes,p01=p00+planes,p10=p00+3*planes,p11=p10+planes;
            float fx=(x&7)*0.125f,fz=(z&7)*0.125f,ix=1f-fx,iz=1f-fz;
            float y0=iz*(ix*grid[p00]+fx*grid[p10])+fz*(ix*grid[p01]+fx*grid[p11]);
            int horizontal=(z<<4)|x;
            int highest=level.minY, offset=(base<<8)|horizontal;
            for(int y=1;y<planes;y++) {
                float y1=iz*(ix*grid[p00+y]+fx*grid[p10+y])+fz*(ix*grid[p01+y]+fx*grid[p11+y]);
                float step=(y1-y0)*0.25f;
                for(int i=0;i<4;i++,offset+=256) {
                    if(endSolid(y0+step*i)) {
                        blocks[offset]=solid;
                        highest=low+((y-1)<<2)+i+1;
                    }
                }
                y0=y1;
            }
            floor[horizontal]=surface[horizontal]=highest;
        }
    }

    static boolean endSolid(float raw) {
        // SQUEEZE clamps to [-1,1] and subtracts at most c/24 from c/2
        // at positive c. Only the smallest positive subnormal rounds c/2 to 0.
        // Comparisons also retain the original decisions for both zeros and NaN.
        return raw>Float.MIN_VALUE;
    }

    public Column column(int blockX,int blockZ,Level level) {
        return column(blockX,blockZ,level,solid);
    }

    Column stoneColumn(int blockX,int blockZ,Level level) {
        return column(blockX,blockZ,level,STONE);
    }

    EndColumns endColumns(Level level) {
        if(settings!=Setting.END)return null;
        return new EndColumns(level);
    }

    /** Per-structure-worker stock End column view. Standalone NoiseTerrain remains stateless. */
    final class EndColumns {
        private final Level level;
        private ClimateRouter.EndColumnSampler sampler;
        private EndColumns(Level level) { this.level=Objects.requireNonNull(level); }
        private ClimateRouter.EndColumnSampler sampler() {
            if(sampler==null)sampler=density.stockEndColumnSampler();
            return sampler;
        }
        Column at(int x,int z) { return column(x,z,level,solid,sampler()); }

        /** End City can reject a column without distinguishing heights below its threshold. */
        int firstAtLeast(int x,int z,int minimum) {
            int low=Math.max(level.minY,settings.minY);
            int high=Math.min(level.topExclusive(),settings.minY+settings.height);
            if(high<=low) return level.minY-1;
            var end=sampler();
            if(end!=null) {
                int y=end.firstSolidAtLeast(x,z,low,high-low,minimum);
                if(y!=Integer.MIN_VALUE) return y;
            }
            return first(x,z,false);
        }

        int first(int x,int z,boolean oceanFloor) {
            int low=Math.max(level.minY,settings.minY);
            int high=Math.min(level.topExclusive(),settings.minY+settings.height);
            if(high<=low) return level.minY-1;
            var end=sampler();
            if(end!=null) {
                // Stock End has only air and End Stone in this range, so both heightmaps agree.
                int y=end.firstSolid(x,z,low,high-low);
                if(y!=Integer.MIN_VALUE) return y;
            }
            var full=column(x,z,level,solid,end);
            return (oceanFloor?full.oceanFloor():full.worldSurface())-1;
        }
    }

    private Column column(int blockX,int blockZ,Level level,int defaultSolid) {
        return column(blockX,blockZ,level,defaultSolid,null);
    }

    private Column column(int blockX,int blockZ,Level level,int defaultSolid,ClimateRouter.EndColumnSampler end) {
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        int floor=low, surface=low;
        int[] blocks=new int[Math.max(0,high-low)];
        int materialHigh=high;
        if(settings==Setting.END&&high>96&&density.provenEndMaterialCeiling()
                &&blockX>=-30_000_000&&blockZ>=-30_000_000&&blockX<=29_999_984&&blockZ<=29_999_984)
            materialHigh=96;
        if (materialHigh>low) {
            TerrainAquifer aquatic=settings.localAquifer?aquifer(blockX,low,blockZ,blockX,high-1,blockZ):null;
            float[] samples=end==null?null:end.density(blockX,blockZ,low,materialHigh-low);
            if(samples==null) {
                var volume=new TerrainNoise.Volume(1,high-low,1,blockX,low,blockZ,1,1,1);
                var context=density.context();
                if(aquatic!=null && settings==Setting.OVERWORLD)
                    samples=density.stockColumnMaterialPrefix(context,volume,aquatic.signOnlySkyFloor());
                if(samples!=null) {
                    materialHigh=low+samples.length;
                    if(AIR!=0)Arrays.fill(blocks,samples.length,blocks.length,AIR);
                } else {
                    samples=materialHigh==high?density.densityForBaseTerrain(context,volume)
                            :density.endMaterialColumnPrefix(context,volume,materialHigh-low);
                }
            }
            for(int y=low;y<materialHigh;y++) {
                int id=aquatic==null?material(y,samples[y-low],defaultSolid):aquatic.substance(blockX,y,blockZ,samples[y-low]);
                blocks[y-low]=id;
                if(id!=AIR) surface=y+1;
                if(id==defaultSolid) floor=y+1;
            }
        }
        return new Column(low,blocks,floor,surface);
    }

    final class CarveFluids {
        private final TerrainAquifer local;
        CarveFluids(int bx,int low,int bz,int high,ClimateRouter.BlendAccess blend) {
            local=settings.localAquifer?aquifer(bx,low,bz,bx+15,high-1,bz+15,blend):null;
        }
        int at(int x,int y,int z) { return local==null?material(y,0f,solid):local.substance(x,y,z,0f); }
        boolean marks() { return local!=null&&local.marksFluid(); }
    }

    CarveFluids carveFluids(int bx,int low,int bz,int high) { return carveFluids(bx,low,bz,high,null); }
    CarveFluids carveFluids(int bx,int low,int bz,int high,ClimateRouter.BlendAccess blend) {
        return new CarveFluids(bx,low,bz,high,blend);
    }

    private TerrainAquifer aquifer(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        return aquifer(minX,minY,minZ,maxX,maxY,maxZ,null);
    }

    private TerrainAquifer aquifer(int minX,int minY,int minZ,int maxX,int maxY,int maxZ,ClimateRouter.BlendAccess blend) {
        return new TerrainAquifer(density,seed,settings.sea,AIR,fluid,LAVA,STONE,minX,minY,minZ,maxX,maxY,maxZ,blend);
    }

    private int material(int y,float d,int defaultSolid) {
        if (d>0f) return defaultSolid;
        if (y<Math.min(-54,settings.sea)) return LAVA;
        return y<settings.sea?fluid:AIR;
    }

    private static int horizontal(int x,int z) { return (Objects.checkIndex(z,16)<<4)|Objects.checkIndex(x,16); }
    private static int stateId(String name) { return REGISTRIES.blockStates().decode(new StringTag("minecraft:"+name)); }
}

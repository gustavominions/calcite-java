package calcite.world;

import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Read-only saved world views from native render/{cells,map,world}.calx.
 * Keep only one decoded tile and the north-edge heights of adjacent region rows. */
public final class SavedMapRenderer {
    private static final int VERSION=ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static final int NOTHING=Integer.MIN_VALUE, MOST_REGION=58594;
    private static final long MAX_PIXELS=67108864L;
    private static final Pattern REGION=Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    public enum View { BLOCKS, BIOMES, HEIGHTS }
    public record Area(int x1,int z1,int x2,int z2){
        public Area {
            if(x1>x2||z1>z2||x1< -30000128||z1< -30000128||x2>30000639||z2>30000639)
                throw new IllegalArgumentException("invalid map bounds");
        }
        public int width(int scale){return (x2-x1)/scale+1;}
        public int height(int scale){return (z2-z1)/scale+1;}
    }
    public record Drawn(BufferedImage image,Area area,int chunks,int unreadable,int newer){}
    /** CAL-2497: both ordered endpoints, one nearest column per rounded Euclidean block. */
    public record Line(int x1,int z1,int x2,int z2) {
        public Line {
            for(int n:new int[]{x1,z1,x2,z2})if(Math.abs((long)n)>30000000L)
                throw new IllegalArgumentException("slice exceeds world border");
        }
        public long blocks() {
            long dx=(long)x2-x1,dz=(long)z2-z1,n=dx*dx+dz*dz;
            long root=(long)Math.sqrt(n);
            while(root*root>n)root--;
            while((root+1)*(root+1)<=n)root++;
            return root+(n-root*root>root?1:0)+1;
        }
        public Column at(long i) {
            long count=blocks();
            if(i<0||i>=count)throw new IllegalArgumentException("slice column outside line");
            long steps=Math.max(count-1,1);
            return new Column((int)(x1+Math.floorDiv(2*((long)x2-x1)*i+steps,2*steps)),
                    (int)(z1+Math.floorDiv(2*((long)z2-z1)*i+steps,2*steps)));
        }
    }
    public record Column(int x,int z) {
        ChunkPos chunk(){return new ChunkPos(x>>4,z>>4);}
    }
    public record HeightRange(int low,int high) {
        public HeightRange {if(low>high)throw new IllegalArgumentException("unordered slice heights");}
        public boolean meets(HeightRange other){return low<=other.high&&high>=other.low;}
    }
    public record Cut(Line line,HeightRange heights) {
        public long width(int scale){return (line.blocks()-1)/scale+1;}
        public long height(int scale){return ((long)heights.high-heights.low)/scale+1;}
        public int leastScale(){for(int s=1;s<=1024;s++)if(fits(width(s),height(s)))return s;return 0;}
    }
    public record SliceDrawn(BufferedImage image,Cut cut,int chunks,int unreadable,int newer,Optional<HeightRange> firstSavedHeights){}
    private static boolean fits(long w,long h){return w>0&&h>0&&w<=MAX_PIXELS&&h<=MAX_PIXELS&&w*h<=MAX_PIXELS;}

    private record Region(int x,int z,byte[] header,boolean readable) {
        boolean present(int index){
            int i=index*4;
            return !readable||(i+3<header.length&&(header[i]|header[i+1]|header[i+2]|header[i+3])!=0);
        }
    }
    record Look(int rgb,int kind,int shape,boolean through,boolean wet){
        Look(int rgb,int kind){this(rgb,kind,kind==0?0:1,false,false);}
        static final Look CLEAR=new Look(0,0,0,false,false);
        boolean nothing(){return shape==0&&!wet;}
    }
    static final int SOLID=1,WATER=2,ROOF=3;
    record Grid<T>(List<T> values,BitStorage which,int each){
        T at(int x,int y,int z,T fallback){
            int n=16/each,i=which==null?0:which.get(((y/each)*n+z/each)*n+x/each);
            return i<values.size()?values.get(i):fallback;
        }
        static <T> Grid<T> read(Tag entry,int least,int each,java.util.function.Function<Tag,T> decode){
            if(!(entry instanceof CompoundTag tag)||!(tag.children().get("palette") instanceof ListTag list)
                    ||list.elements().isEmpty())throw new IllegalArgumentException("invalid render palette");
            // The binary NBT list of mixed simple names and full state
            // compounds wraps each simple element under the anonymous key.
            // Match the ordinary chunk reader's one-level unwrapping;
            // only a compound containing exactly that key is a wrapper.
            var values=new ArrayList<T>(list.elements().size());
            for(int i=0;i<list.elements().size();i++)values.add(decode.apply(ChunkSidecarNbt.item(list,i)));
            if(values.size()==1)return new Grid<>(List.copyOf(values),null,each);
            if(!(tag.children().get("data") instanceof LongArrayTag data))throw new IllegalArgumentException("missing palette data");
            int n=16/each, bits=Math.max(least,32-Integer.numberOfLeadingZeros(values.size()-1));
            return new Grid<>(List.copyOf(values),new BitStorage(bits,n*n*n,data.value()),each);
        }
    }
    record Layer(Grid<Look> blocks,Grid<Integer> biomes,boolean clear){}
    private record Top(int y,int color,int depth){}
    record Cells(int bottom,Layer[] layers){
        Look at(int x,int y,int z){
            int i=(y>>4)-bottom;return i<0||i>=layers.length||layers[i]==null?Look.CLEAR:layers[i].blocks.at(x,y&15,z,Look.CLEAR);
        }
        Top surface(int x,int z){
            Top roof=null;boolean open=false;
            for(int i=layers.length-1;i>=0;i--){
                Layer layer=layers[i];
                if(layer==null||layer.clear){open=true;continue;}
                for(int k=15;k>=0;k--){
                    Look look=layer.blocks.at(x,k,z,Look.CLEAR);
                    if(look.kind==0){open=true;continue;}
                    int y=((bottom+i)<<4)+k;
                    if(roof==null&&look.kind==ROOF){roof=new Top(y,look.rgb,0);open=false;continue;}
                    if(roof!=null&&!open)continue;
                    int depth=0;
                    if(look.kind==WATER)while(y-depth>=bottom*16&&at(x,y-depth,z).kind==WATER)depth++;
                    return new Top(y,look.rgb,depth);
                }
            }
            return roof;
        }
        HeightRange heights(){return new HeightRange(bottom*16,(bottom+layers.length)*16-1);}
        Integer biome(int x,int y,int z){
            int i=(y>>4)-bottom;
            if(i<0||i>=layers.length)return null;
            Layer layer=layers[i];
            return layer==null||layer.biomes==null?null:layer.biomes.at(x,y&15,z,layer.biomes.values.getFirst());
        }
        Top top(View view,int x,int z){
            Top s=surface(x,z);
            if(view==View.BIOMES){
                int y=s==null?((bottom+layers.length)<<4)-1:s.y;
                Integer color=biome(x,y,z);return color==null?null:new Top(y,color,0);
            }
            return s==null||view==View.BLOCKS?s:new Top(s.y,SavedMapColors.height(s.y),0);
        }
    }
    private static Look block(Tag tag){
        Tag id=tag instanceof CompoundTag c?c.children().get("id"):tag;
        if(!(id instanceof StringTag name))return Look.CLEAR;
        int number;
        try{number=SavedMapColors.stateNumber(VanillaWorldRegistries.v26_4_1().blockStates().decode(ScenePalette.stockLookup(tag)));}
        catch(IllegalArgumentException invalid){return new Look(SavedMapColors.named(name.value()),SOLID);}
        if(number==0)return Look.CLEAR;
        int kind=switch(name.value()){case "bedrock","minecraft:bedrock"->ROOF;default->number==12?WATER:SOLID;};
        return new Look(SavedMapColors.BLOCKS[number],kind);
    }
    private static int byteValue(Tag tag){
        return switch(tag){case ByteTag x->x.value();case ShortTag x->(byte)x.value();case IntTag x->(byte)x.value();
            case LongTag x->(byte)x.value();case FloatTag x->saturatedByte(x.value());
            case DoubleTag x->saturatedByte(x.value());case null,default->0;};
    }
    private static int saturatedByte(double value){return Math.clamp((int)Math.floor(value),-128,127);}
    private static Integer intValue(Tag tag){
        Number n=ChunkSidecarNbt.number(tag);
        if(n==null)return null;
        return tag instanceof DoubleTag||tag instanceof FloatTag?(int)Math.floor(n.doubleValue()):n.intValue();
    }
    private static Cells cells(ChunkNbtDocument doc,boolean scene,RenderBlockFilter filter){
        var sections=doc.tag().children().get("sections");
        if(!(sections instanceof ListTag list))throw new IllegalArgumentException("missing render sections");
        Layer[] all=new Layer[256];int bottom=256,top=-1;
        List<Tag> entries=list.elements();
        // Like the native map, the first of duplicate section heights wins.
        for(int i=entries.size()-1;i>=0;i--){
            if(!(entries.get(i) instanceof CompoundTag sec))throw new IllegalArgumentException("invalid section");
            Tag blocks=sec.children().get("block_states");
            if(blocks==null)continue;
            int y=byteValue(sec.children().get("Y"))+128;
            Grid<Look> b=Grid.read(blocks,4,1,scene||filter!=null?entry->ScenePalette.block(entry,filter):SavedMapRenderer::block);
            Tag biomes=sec.children().get("biomes");int each=1;
            if(biomes==null){biomes=sec.children().get("noise_biomes");each=4;}
            Grid<Integer> bi=biomes==null?null:Grid.read(biomes,1,each,t->{
                if(!(t instanceof StringTag name))throw new IllegalArgumentException("invalid biome name");
                return SavedMapColors.biome(name.value());
            });
            all[y]=new Layer(b,bi,b.values.stream().allMatch(look->scene?look.nothing():look.kind==0));
            bottom=Math.min(bottom,y);top=Math.max(top,y);
        }
        return bottom>top?null:new Cells(bottom-128,Arrays.copyOfRange(all,bottom,top+1));
    }
    private static boolean finished(ChunkNbtDocument doc,int sourceVersion){
        if(doc.status().orElse("").equals("minecraft:full"))return true;
        if(doc.tag().children().get("retrogen") instanceof CompoundTag r&&r.children().get("target_status") instanceof StringTag s)
            return switch(s.value()){
                case "minecraft:full"->true;
                case "minecraft:spawn"->sourceVersion<1466||byteValue(r.children().get("has_below_zero_retrogen"))!=0;
                case "minecraft:features"->sourceVersion<1466;
                default->false;
            };
        return false;
    }
    private static List<Region> regions(Path folder)throws IOException{
        List<Region> out=new ArrayList<>();
        try(var paths=Files.list(folder)){
            for(Path p:paths.toList()){
                var m=REGION.matcher(p.getFileName().toString());
                if(!m.matches()||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))continue;
                int x,z;
                try{x=Integer.parseInt(m.group(1));z=Integer.parseInt(m.group(2));}
                catch(NumberFormatException e){continue;}
                if(x< -MOST_REGION||x>MOST_REGION||z< -MOST_REGION||z>MOST_REGION
                        ||!p.getFileName().toString().equals("r."+x+"."+z+".mca"))continue;
                byte[] header;
                try(InputStream in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){
                    header=in.readNBytes(4096);out.add(new Region(x,z,header,true));
                }catch(IOException e){out.add(new Region(x,z,new byte[0],false));}
            }
        }
        out.sort(Comparator.comparingInt(Region::z).thenComparingInt(Region::x));
        return out;
    }
    private static Area bounds(List<Region> regions)throws IOException{
        int x1=Integer.MAX_VALUE,z1=x1,x2=Integer.MIN_VALUE,z2=x2;
        for(Region r:regions)for(int i=0;i<1024;i++)if(r.present(i)){
            int x=r.x*512+(i&31)*16,z=r.z*512+(i>>5)*16;
            x1=Math.min(x1,x);z1=Math.min(z1,z);x2=Math.max(x2,x+15);z2=Math.max(z2,z+15);
        }
        if(x1>x2)throw new IOException("no saved chunks");
        return new Area(x1,z1,x2,z2);
    }
    private static int first(int from,int start,int scale,int limit){
        return Math.clamp(-Math.floorDiv(start-from,scale),0,limit);
    }
    private static int[] heights(){
        int[] h=new int[512];Arrays.fill(h,NOTHING);return h;
    }
    public static Drawn draw(Path folder,View view,Area requested,int scale)throws IOException{
        return draw(folder,"minecraft:overworld",view,requested,scale);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area requested,int scale)throws IOException{
        return draw(folder,dimension,view,requested,scale,null);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area requested,int scale,RenderBlockFilter filter)throws IOException{
        int workers=(int)Math.max(1,Math.min(4,Math.min(Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory()/(96L<<20))));
        return draw(folder,dimension,view,requested,scale,filter,workers);
    }
    /** Native map Plan.tiles: detached parallel receipts, ordered paint.
     * Keep just the current region's primitive top grid, not decoded NBT,
     * and only one decoded tile per worker. */
    static Drawn draw(Path folder,String dimension,View view,Area requested,int scale,RenderBlockFilter filter,
            int workers)throws IOException{
        if(workers<1||workers>4)throw new IllegalArgumentException("map workers must be 1..4");
        if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");
        var regions=regions(folder);Area saved=bounds(regions),area=requested==null?saved:requested;
        int w=area.width(scale),h=area.height(scale);
        if((long)w*h>MAX_PIXELS)throw new IllegalArgumentException("map exceeds 67108864 pixels");
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        Map<Integer,int[]> north=Map.of(),south=new HashMap<>();int regionRow=Integer.MIN_VALUE;
        int drawn=0,unreadable=0,newer=0;
        try(var pool=workers==1?null:java.util.concurrent.Executors.newFixedThreadPool(workers)){
            for(Region r:regions){
                if(first(r.x*512,area.x1,scale,w)>=first(r.x*512+512,area.x1,scale,w)
                        ||first(r.z*512,area.z1,scale,h)>=first(r.z*512+513,area.z1,scale,h))continue;
                if(r.z!=regionRow){
                    north=regionRow+1==r.z?south:Map.of();south=new HashMap<>();regionRow=r.z;
                }
                int[] northEdge=view==View.BLOCKS?north.get(r.x):null;
                int[] southEdge=view==View.BLOCKS?heights():null;
                var plan=new MapRegionPlan(r,area,view,scale,w,h);
                SavedMapRegionReader opened=null;boolean vanished=false;
                try{opened=SavedMapRegionReader.open(folder,r.x,r.z);}
                catch(java.nio.file.NoSuchFileException e){vanished=true;}
                catch(IOException|RuntimeException ignored){}
                MapTile[] tiles=new MapTile[1024];
                try(var disk=opened){
                    if(disk==null){
                        var status=vanished?MapTile.MISSING:MapTile.UNREADABLE;
                        for(int i=0;i<1024;i++)if(plan.reads(i))tiles[i]=status;
                    }else if(pool==null){
                        for(int i=0;i<1024;i++)if(plan.reads(i))tiles[i]=mapTile(disk,dimension,filter,plan,i);
                    }else{
                        // Bounded work-sharing: exactly workers tasks, disjoint
                        // slots, positional MCA shared with immutable header.
                        var next=new java.util.concurrent.atomic.AtomicInteger();
                        var jobs=new ArrayList<java.util.concurrent.Future<?>>(workers);
                        for(int lane=0;lane<workers;lane++)jobs.add(pool.submit(()->{
                            for(int i;(i=next.getAndIncrement())<1024;)if(plan.reads(i))
                                tiles[i]=mapTile(disk,dimension,filter,plan,i);
                        }));
                        drainMapWorkers(jobs);
                    }
                }
                // As native map.draw, rows and slots are published in order,
                // north-only tiles influence the slope but not shown counts.
                for(int i=0;i<1024;i++){
                    var tile=tiles[i];if(tile==null)continue;
                    if(plan.shows(i)){
                        if(tile.tops!=null){drawn++;paintMapTile(plan,tiles,i,northEdge,pixels);}
                        else{unreadable+=tile.unreadable;newer+=tile.newer;}
                    }
                    if(southEdge!=null&&i>=992&&tile.tops!=null){
                        for(int px=plan.x0[i&31];px<plan.x1[i&31];px++){
                            int x=plan.x(px)&15;southEdge[plan.x(px)&511]=topHeight(tile.tops[240+x]);
                        }
                    }
                }
                if(southEdge!=null)south.put(r.x,southEdge);
            }
        }
        return new Drawn(image,area,drawn,unreadable,newer);
    }
    private static void drainMapWorkers(List<java.util.concurrent.Future<?>> jobs)throws IOException{
        boolean interrupted=false;Throwable failure=null;
        // Interrupting a positional FileChannel worker would close the
        // region for its peers. Drain all receipts before close or refusal.
        for(var job:jobs)for(;;)try{job.get();break;}
        catch(InterruptedException stopped){interrupted=true;}
        catch(java.util.concurrent.ExecutionException failed){if(failure==null)failure=failed.getCause();break;}
        if(interrupted){Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("map drawing interrupted");}
        if(failure instanceof Error fatal)throw fatal;
        if(failure!=null)throw new IOException("map tile worker failed",failure);
    }
    private static final class MapRegionPlan{
        final Region region;final Area area;final View view;final int scale,w,h;
        final int[] x0=new int[32],x1=new int[32],z0=new int[32],z1=new int[32];
        final boolean[] northOnly=new boolean[32];
        MapRegionPlan(Region region,Area area,View view,int scale,int w,int h){
            this.region=region;this.area=area;this.view=view;this.scale=scale;this.w=w;this.h=h;
            for(int i=0;i<32;i++){
                int x=region.x*512+i*16,z=region.z*512+i*16;
                x0[i]=first(x,area.x1,scale,w);x1[i]=first(x+16,area.x1,scale,w);
                z0[i]=first(z,area.z1,scale,h);z1[i]=first(z+16,area.z1,scale,h);
                northOnly[i]=view==View.BLOCKS&&first(z+16,area.z1,scale,h)<first(z+17,area.z1,scale,h);
            }
        }
        ChunkPos pos(int i){return new ChunkPos(region.x*32+(i&31),region.z*32+(i>>5));}
        int x(int px){return area.x1+px*scale;}
        int z(int pz){return area.z1+pz*scale;}
        boolean shows(int i){return x0[i&31]<x1[i&31]&&z0[i>>5]<z1[i>>5];}
        boolean reads(int i){return x0[i&31]<x1[i&31]&&(z0[i>>5]<z1[i>>5]||northOnly[i>>5]);}
        boolean sampledRow(int row){
            int start=first(row,area.z1,scale,h),past=first(row+(view==View.BLOCKS?2:1),area.z1,scale,h);
            return start<past;
        }
    }
    /** Packed native Top: signed section-derived height (short), water depth
     * (unsigned short), RGB24, present bit. A zero word is transparent. */
    private static long packedTop(Top top){
        if(top==null)return 0;
        return Long.MIN_VALUE|((long)(top.y&0xffff)<<40)|((long)top.depth<<24)|(top.color&0xffffffL);
    }
    private static int topHeight(long top){return top==0?NOTHING:(short)(top>>>40);}
    private static int topDepth(long top){return (int)(top>>>24)&0xffff;}
    private record MapTile(long[] tops,int unreadable,int newer){
        static final MapTile MISSING=new MapTile(null,0,0),UNREADABLE=new MapTile(null,1,0),NEWER=new MapTile(null,0,1);
    }
    private static MapTile mapTile(SavedMapRegionReader disk,String dimension,RenderBlockFilter filter,MapRegionPlan plan,int i){
        var pos=plan.pos(i);var tile=readSliceTile(disk,pos,dimension,filter,false,false);
        if(tile.cells==null)return tile.unreadable!=0?MapTile.UNREADABLE:tile.newer!=0?MapTile.NEWER:MapTile.MISSING;
        try{
            long[] tops=new long[256];int base=pos.z()*16;
            for(int z=0;z<16;z++){
                if(!plan.sampledRow(base+z))continue;
                for(int px=plan.x0[i&31];px<plan.x1[i&31];px++){
                    int x=plan.x(px)&15;tops[z*16+x]=packedTop(tile.cells.top(plan.view,x,z));
                }
            }
            return new MapTile(tops,0,0);
        }catch(RuntimeException invalid){return MapTile.UNREADABLE;}
    }
    private static void paintMapTile(MapRegionPlan plan,MapTile[] tiles,int i,int[] north,int[] pixels){
        var tops=tiles[i].tops;
        for(int pz=plan.z0[i>>5];pz<plan.z1[i>>5];pz++){
            int z=plan.z(pz)&15;
            for(int px=plan.x0[i&31];px<plan.x1[i&31];px++){
                int x=plan.x(px)&15;long top=tops[z*16+x];if(top==0)continue;
                int rgb=(int)top&0xffffff;
                if(plan.view==View.BLOCKS){
                    int depth=topDepth(top),from=NOTHING;
                    if(depth>0)rgb=SavedMapColors.water(rgb,depth);
                    else{
                        if(z>0)from=topHeight(tops[(z-1)*16+x]);
                        else if(i<32){if(north!=null)from=north[plan.x(px)&511];}
                        else if(tiles[i-32]!=null&&tiles[i-32].tops!=null)from=topHeight(tiles[i-32].tops[240+x]);
                        if(from!=NOTHING)rgb=SavedMapColors.slope(rgb,topHeight(top)-from);
                    }
                }
                pixels[pz*plan.w+px]=0xff000000|rgb;
            }
        }
    }

    // Only the sampled runs of the line, in its original direction. Hold one
    // region file and one decoded chunk; no server, tickets or writes are needed.
    private record SliceTile(Cells cells,int unreadable,int newer,SceneStructureIndex.Index structures,boolean unfinished) {
        private SliceTile(Cells cells,int unreadable,int newer){this(cells,unreadable,newer,SceneStructureIndex.EMPTY,false);}
        static final SliceTile MISSING=new SliceTile(null,0,0),UNREADABLE=new SliceTile(null,1,0),NEWER=new SliceTile(null,0,1);
    }
    private static final class SliceReader implements AutoCloseable {
        final Path folder;
        final String dimension;
        final Set<ChunkPos> regions;
        final RenderBlockFilter filter;
        private ChunkPos current;
        private SavedMapRegionReader disk;
        private boolean unreadable;
        SliceReader(Path folder,String dimension,List<Region> available,RenderBlockFilter filter){
            this.folder=folder;this.dimension=dimension;this.filter=filter;regions=new HashSet<>();
            for(Region r:available)regions.add(new ChunkPos(r.x,r.z));
        }
        SliceTile read(ChunkPos pos)throws IOException {return read(pos,false);}
        SliceTile read(ChunkPos pos,boolean scene)throws IOException {return read(pos,scene,false);}
        SliceTile read(ChunkPos pos,boolean scene,boolean structures)throws IOException {
            var region=new ChunkPos(pos.regionX(),pos.regionZ());
            if(!region.equals(current)){
                close();current=region;unreadable=false;
                if(regions.contains(region))try{disk=SavedMapRegionReader.open(folder,region.x(),region.z());}
                catch(java.nio.file.NoSuchFileException vanished){}
                catch(IOException|RuntimeException invalid){unreadable=true;}
            }
            if(unreadable)return SliceTile.UNREADABLE;
            if(disk==null)return SliceTile.MISSING;
            return readSliceTile(disk,pos,dimension,filter,scene,structures);
        }
        public void close()throws IOException{if(disk!=null){disk.close();disk=null;}}
    }
    /** The reader uses an immutable location header and positional FileChannel
     * reads only. All palette/datafix state in a tile is local to this job. */
    private static SliceTile readSliceTile(SavedMapRegionReader disk,ChunkPos pos,String dimension,
                                           RenderBlockFilter filter,boolean scene,boolean structures){
        try{
                var loaded=disk.read(pos);
                if(loaded.isEmpty())return SliceTile.MISSING;
                var doc=loaded.orElseThrow();
                Integer source=intValue(doc.tag().children().get("DataVersion"));int version=source==null?-1:source;
                if(version>VERSION)return SliceTile.NEWER;
                if(version<VERSION)doc=SavedMapHistory.upgrade(doc,version,dimension,structures);
                if(!Objects.equals(intValue(doc.tag().children().get("xPos")),pos.x())
                        ||!Objects.equals(intValue(doc.tag().children().get("zPos")),pos.z()))
                    return SliceTile.UNREADABLE;
                var index=structures?SceneStructureIndex.read(pos,doc.tag().children().get("structures")):SceneStructureIndex.EMPTY;
                if(!finished(doc,version))return structures?new SliceTile(null,0,0,index,true):SliceTile.MISSING;
                var cell=cells(doc,scene,filter);
                return cell==null?SliceTile.MISSING:new SliceTile(cell,0,0,index,false);
        }catch(IOException|RuntimeException invalid){return SliceTile.UNREADABLE;}
    }
    private static Set<ChunkPos> regionPositions(List<Region> regions){
        var present=new HashSet<ChunkPos>();
        for(var region:regions)present.add(new ChunkPos(region.x,region.z));
        return present;
    }
    @FunctionalInterface private interface SliceRun {boolean visit(long from,long to,SliceTile tile);}
    private static void sliceRuns(Path folder,String dimension,List<Region> regions,Line line,int scale,RenderBlockFilter filter,SliceRun run)throws IOException {
        var sampled=new SliceSampling(line,scale);
        try(var reader=new SliceReader(folder,dimension,regions,filter)){
            for(var group:sampled.present(regionPositions(regions))){
                var runs=sampled.chunks(group.from(),group.to());
                while(runs.hasNext()){
                    var next=runs.next();
                    if(!run.visit(next.from(),next.to(),reader.read(next.chunk())))return;
                }
            }
        }
    }
    private static Optional<HeightRange> firstSliceHeights(Path folder,String dimension,List<Region> regions,Line line,int scale,RenderBlockFilter filter)throws IOException {
        var found=new HeightRange[1];
        sliceRuns(folder,dimension,regions,line,scale,filter,(from,to,tile)->{
            if(tile.cells==null)return true;found[0]=tile.cells.heights();return false;
        });
        return Optional.ofNullable(found[0]);
    }
    public static SliceDrawn drawSlice(Path folder,View view,Line line,HeightRange heights,int scale)throws IOException {
        return drawSlice(folder,"minecraft:overworld",view,line,heights,scale);
    }
    /** The first valid sampled chunk supplies vertical bounds when omitted. */
    public static SliceDrawn drawSlice(Path folder,String dimension,View view,Line line,HeightRange heights,int scale)throws IOException {
        return drawSlice(folder,dimension,view,line,heights,scale,null);
    }
    public static SliceDrawn drawSlice(Path folder,String dimension,View view,Line line,HeightRange heights,int scale,RenderBlockFilter filter)throws IOException {
        // A bounded decode lane holds at most one tile per worker in addition
        // to the requested image; a small JVM remains serial.
        int workers=(int)Math.max(1,Math.min(4,Math.min(Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory()/(96L<<20))));
        return drawSlice(folder,dimension,view,line,heights,scale,filter,workers);
    }
    static SliceDrawn drawSlice(Path folder,String dimension,View view,Line line,HeightRange heights,int scale,
                                RenderBlockFilter filter,int workers)throws IOException {
        if(workers<1||workers>4)throw new IllegalArgumentException("slice workers must be 1..4");
        Objects.requireNonNull(line);Objects.requireNonNull(view);
        if(view==View.HEIGHTS)throw new IllegalArgumentException("--view heights can't be used with --slice");
        if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");
        var regions=regions(folder);
        // Native first verifies the dimension has saved chunks.
        bounds(regions);
        if(heights==null){
            if((line.blocks()-1)/scale+1>MAX_PIXELS)throw new IllegalArgumentException("slice exceeds 67108864 pixels");
            heights=firstSliceHeights(folder,dimension,regions,line,scale,filter).orElse(new HeightRange(0,0));
        }
        var cut=new Cut(line,heights);
        long width=cut.width(scale),height=cut.height(scale);
        if(!fits(width,height))throw new IllegalArgumentException("slice of "+width+" × "+height+" exceeds 67108864 pixels"
                +(cut.leastScale()==0?"":"; use --scale "+cut.leastScale()+" or a smaller --slice"));
        int w=(int)width,h=(int)height;
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData(),counts=new int[3];
        HeightRange[] first=new HeightRange[1];
        var sampled=new SliceSampling(line,scale);
        try(var pool=workers>1?java.util.concurrent.Executors.newFixedThreadPool(workers):null){
            for(var range:sampled.present(regionPositions(regions))){
                var region=range.region();
                var group=new ArrayList<SliceSampling.Run>();
                sampled.chunks(range.from(),range.to()).forEachRemaining(group::add);
                SavedMapRegionReader opened;
                try{opened=SavedMapRegionReader.open(folder,region.x(),region.z());}
                catch(java.nio.file.NoSuchFileException vanished){continue;}
                catch(IOException|RuntimeException invalid){counts[1]+=group.size();continue;}
                try(var disk=opened){
                    // Native draw's per-region strip work is independent;
                    // no worker writes another strip or the counters/height.
                    if(pool==null||group.size()<2){
                        for(var request:group)noteStrip(drawStrip(disk,dimension,view,cut,sampled,filter,
                                request,pixels,w,h),counts,first);
                    }else{
                        var futures=new ArrayList<java.util.concurrent.Future<StripResult>>(group.size());
                        for(var request:group)futures.add(pool.submit(()->drawStrip(disk,dimension,view,cut,sampled,filter,
                                request,pixels,w,h)));
                        // All tasks drain before the file closes; even an
                        // interrupted caller does not interrupt shared file IO.
                        boolean interrupted=false;Throwable failure=null;
                        for(var receipt:futures)for(;;)try{
                            noteStrip(receipt.get(),counts,first);break;
                        }catch(InterruptedException stopped){interrupted=true;}
                        catch(java.util.concurrent.ExecutionException failed){if(failure==null)failure=failed.getCause();break;}
                        if(interrupted){Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("slice drawing interrupted");}
                        if(failure instanceof Error fatal)throw fatal;
                        if(failure!=null)throw new IOException("slice strip failed",failure);
                    }
                }
            }
        }
        return new SliceDrawn(image,cut,counts[0],counts[1],counts[2],Optional.ofNullable(first[0]));
    }

    private record StripResult(int drawn,int unreadable,int newer,HeightRange heights){}
    private static void noteStrip(StripResult result,int[] counts,HeightRange[] first){
        counts[0]+=result.drawn;counts[1]+=result.unreadable;counts[2]+=result.newer;
        if(first[0]==null&&result.heights!=null)first[0]=result.heights;
    }
    private static StripResult drawStrip(SavedMapRegionReader disk,String dimension,View view,Cut cut,SliceSampling line,
                                         RenderBlockFilter filter,SliceSampling.Run request,int[] pixels,int w,int h){
        var tile=readSliceTile(disk,request.chunk(),dimension,filter,false,false);
        if(tile.cells==null)return new StripResult(0,tile.unreadable,tile.newer,null);
        var actual=tile.cells.heights();
        if(!cut.heights.meets(actual))return new StripResult(0,0,0,actual);
        try{
            // Each strip is exclusively owned, so no shared color array
            // allocation or per-pixel synchronization is required.
            for(int px=request.from();px<request.to();px++){
                var col=line.at(px);int x=col.x&15,z=col.z&15;
                for(int up=0;up<h;up++){
                    int y=(int)((long)cut.heights.low+(long)up*line.scale);
                    var look=tile.cells.at(x,y,z);Integer color;
                    if(view==View.BIOMES){
                        color=tile.cells.biome(x,y,z);
                        if(color!=null&&look.kind==0)color=SavedMapColors.between(color,0xffffff,60,100);
                    }else color=look.kind==0?null:look.rgb;
                    if(color!=null)pixels[(h-1-up)*w+px]=0xff000000|color;
                }
            }
            return new StripResult(1,0,0,actual);
        }catch(RuntimeException invalid){
            // Isolated failure clears exactly this strip, never another job.
            for(int row=0;row<h;row++)Arrays.fill(pixels,row*w+request.from(),row*w+request.to(),0);
            return new StripResult(0,1,0,actual);
        }
    }

    /** Native scene.found / trimmed / bare. Every chunk completes the same
     * detached decode before discarding unneeded layers; an invalid palette
     * isn't reclassified as a successful structure-only read. */
    private record SceneCut(View view,HeightRange heights){}
    private static final Cells BARE_SCENE_CELLS=new Cells(0,new Layer[0]);
    static int sceneLoadWorkers(){
        return (int)Math.max(1,Math.min(4,Math.min(Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory()/(96L<<20))));
    }
    private static SliceTile sceneTile(SavedMapRegionReader disk,ChunkPos at,String dimension,
                                      RenderBlockFilter filter,boolean structures,SceneCut cut){
        var tile=readSliceTile(disk,at,dimension,filter,true,structures);
        if(tile.cells==null)return tile;
        if(cut==null)return new SliceTile(BARE_SCENE_CELLS,0,0,tile.structures,false);
        // Own the just-decoded array. Keep its native vertical extent, but
        // no block grid outside the cut or biome grid for a non-biome view.
        var cells=tile.cells;var layers=cells.layers;
        for(int i=0;i<layers.length;i++){
            var layer=layers[i];if(layer==null)continue;
            int y=(cells.bottom+i)*16;
            if(layer.clear||cut.heights!=null&&(y>cut.heights.high||y+15<cut.heights.low)){
                layers[i]=null;continue;
            }
            if(cut.view!=View.BIOMES&&layer.biomes!=null)layers[i]=new Layer(layer.blocks,null,false);
        }
        return tile;
    }
    private static List<ChunkPos> sceneWanted(Area area,Region region){
        int x1=Math.max(area.x1>>4,region.x*32),x2=Math.min(area.x2>>4,region.x*32+31);
        int z1=Math.max(area.z1>>4,region.z*32),z2=Math.min(area.z2>>4,region.z*32+31);
        var out=new ArrayList<ChunkPos>();
        for(int z=z1;z<=z2;z++)for(int x=x1;x<=x2;x++)out.add(new ChunkPos(x,z));
        return out;
    }
    private static SliceTile[] sceneFound(Path folder,String dimension,Set<ChunkPos> available,
            List<ChunkPos> wanted,RenderBlockFilter filter,boolean structures,SceneCut cut,
            java.util.concurrent.ExecutorService pool,int workers)throws IOException{
        var out=new SliceTile[wanted.size()];if(wanted.isEmpty())return out;
        var first=wanted.getFirst();var region=new ChunkPos(first.regionX(),first.regionZ());
        if(!available.contains(region)){Arrays.fill(out,SliceTile.MISSING);return out;}
        SavedMapRegionReader opened;
        try{opened=SavedMapRegionReader.open(folder,region.x(),region.z());}
        catch(java.nio.file.NoSuchFileException vanished){Arrays.fill(out,SliceTile.MISSING);return out;}
        catch(IOException|RuntimeException invalid){Arrays.fill(out,SliceTile.UNREADABLE);return out;}
        try(var disk=opened){
            if(pool==null||wanted.size()<2){
                for(int i=0;i<wanted.size();i++)out[i]=sceneTile(disk,wanted.get(i),dimension,filter,structures,cut);
            }else{
                var next=new java.util.concurrent.atomic.AtomicInteger();
                var jobs=new ArrayList<java.util.concurrent.Future<?>>(workers);
                for(int lane=0;lane<Math.min(workers,wanted.size());lane++)jobs.add(pool.submit(()->{
                    for(int i;(i=next.getAndIncrement())<wanted.size();)
                        out[i]=sceneTile(disk,wanted.get(i),dimension,filter,structures,cut);
                }));
                // Same positional MCA ownership as native map workers: join
                // every receipt before closing or reporting interruption.
                drainMapWorkers(jobs);
            }
        }
        return out;
    }

    /** Shared read-only Anvil/history loader for the distinct 3D palette. */
    record SceneInput(Area area,Map<ChunkPos,Cells> chunks,int unreadable,int newer,List<SceneStructureIndex.Start> starts){}
    static SceneInput sceneInput(Path folder,String dimension,Area requested,RenderBlockFilter filter,boolean structures,
                                 View view,HeightRange heights,int workers)throws IOException{
        if(workers<1||workers>4)throw new IllegalArgumentException("scene load workers must be 1..4");
        var regions=regions(folder);var saved=bounds(regions);var area=requested==null?saved:requested;
        long n=((long)(area.x2>>4)-(area.x1>>4)+1)*((long)(area.z2>>4)-(area.z1>>4)+1);
        if(n>4096)throw new IllegalArgumentException("3D area takes "+n+" chunks; maximum is 4096");
        var chunks=new LinkedHashMap<ChunkPos,Cells>();int unreadable=0,newer=0;
        var starts=new ArrayList<SceneStructureIndex.Start>();
        var finishedStarts=new ArrayList<List<SceneStructureIndex.Start>>();
        var unfinished=new LinkedHashMap<ChunkPos,SceneStructureIndex.Index>();
        var reached=new LinkedHashSet<SceneStructureIndex.Reference>();
        var outside=new LinkedHashSet<ChunkPos>();
        var available=regionPositions(regions);var cut=new SceneCut(view,heights);
        try(var pool=workers==1?null:java.util.concurrent.Executors.newFixedThreadPool(workers)){
            for(var region:regions){
                var wanted=sceneWanted(area,region);
                var found=sceneFound(folder,dimension,available,wanted,filter,structures,cut,pool,workers);
                // Native found().pop(): reverse each region's requested chunk order.
                for(int i=found.length-1;i>=0;i--){
                    var at=wanted.get(i);var tile=found[i];
                    unreadable+=tile.unreadable;newer+=tile.newer;
                    if(tile.cells!=null){
                        chunks.put(at,tile.cells);
                        if(structures){
                            finishedStarts.add(tile.structures.starts());
                            for(var ref:tile.structures.refs())if(reached.add(ref)&&!inside(area,ref.owner()))outside.add(ref.owner());
                        }
                    }else if(structures&&tile.unfinished)unfinished.put(at,tile.structures);
                }
            }
            if(structures&&!chunks.isEmpty()){
                // Native kept.pop publishes finished starts in reverse order,
                // then reached unfinished and LIFO outside-region groups.
                for(var own:finishedStarts.reversed())starts.addAll(own);
                for(var e:unfinished.entrySet())starts.addAll(SceneStructureIndex.reaching(e.getValue(),e.getKey(),reached));
                var ordered=SceneStructureIndex.outsideOrder(outside);
                for(int from=0;from<ordered.size();){
                    var first=ordered.get(from);int to=from+1;
                    while(to<ordered.size()&&ordered.get(to).regionX()==first.regionX()&&ordered.get(to).regionZ()==first.regionZ())to++;
                    var wanted=ordered.subList(from,to);
                    var found=sceneFound(folder,dimension,available,wanted,filter,true,null,pool,workers);
                    for(int i=0;i<found.length;i++){
                        var tile=found[i];var pos=wanted.get(i);
                        if(tile.cells!=null)starts.addAll(tile.structures.starts());
                        else if(tile.unfinished)starts.addAll(SceneStructureIndex.reaching(tile.structures,pos,reached));
                    }
                    from=to;
                }
            }
        }
        return new SceneInput(area,Map.copyOf(chunks),unreadable,newer,List.copyOf(starts));
    }
    private static boolean inside(Area area,ChunkPos pos){
        return pos.x()>=area.x1>>4&&pos.x()<=area.x2>>4&&pos.z()>=area.z1>>4&&pos.z()<=area.z2>>4;
    }
    /** Native structure_in: no outside-owner search; only actual starts in the
     * requested area, including unfinished starts reached from completed chunks. */
    static SavedSceneRenderer.Selection selectSceneStructure(Path folder,String dimension,Area requested,String id)throws IOException{
        var regions=regions(folder);var saved=bounds(regions);var area=requested==null?saved:requested;
        var search=new SceneStructureIndex.Search(id,area);
        var unfinished=new LinkedHashMap<ChunkPos,SceneStructureIndex.Index>();
        var reached=new HashSet<SceneStructureIndex.Reference>();
        int workers=sceneLoadWorkers();var available=regionPositions(regions);
        try(var pool=workers==1?null:java.util.concurrent.Executors.newFixedThreadPool(workers)){
            for(var region:regions){
                var wanted=sceneWanted(area,region);
                var found=sceneFound(folder,dimension,available,wanted,null,true,null,pool,workers);
                for(int i=found.length-1;i>=0;i--){
                    var at=wanted.get(i);var tile=found[i];
                    if(tile.cells!=null){search.look(tile.structures.starts());reached.addAll(tile.structures.refs());}
                    else if(tile.unfinished&&!tile.structures.starts().isEmpty())unfinished.put(at,tile.structures);
                }
            }
        }
        for(var e:unfinished.entrySet())search.look(SceneStructureIndex.reaching(e.getValue(),e.getKey(),reached));
        return search.result();
    }
}

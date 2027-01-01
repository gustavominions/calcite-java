package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.Function;

/** World-owned saved map data for crafting and the successful result-take path. */
public final class StockMapScaling implements IntFunction<Integer> {
    /** The owner supplies its world-wide map index and durable map data. */
    public interface Store {
        MapData read(int id);
        /** Native make_menu_maps lends the source only to derive the result,
         * then gives it back before any new map can be allocated. The actual
         * world store overrides this with its exclusive cache-source lease;
         * standalone read-only recipe stores may keep their snapshot view. */
        default <T> T withResultSource(int id,Function<MapData,T> derive){
            var source=read(id);return source==null?null:derive.apply(source);
        }
        /** Allocate a fresh world-wide ID and store the supplied map before returning it. */
        int create(MapData data);
        /** Existing physical map family only: an exact cached before-image
         * may replace an already saved frame at its same anchor. */
        default boolean frameWritable(int id,MapData before){return false;}
        default boolean replaceFrame(int id,MapData before,MapData after){return false;}
        default boolean insertFrame(int id,MapData before,MapData after,calcite.game.BlockPos anchor,int entity,int rotation){return false;}
        default boolean rasterWritable(int id,MapData before){return false;}
        default boolean replaceRaster(int id,MapData before,MapData after){return false;}
        default boolean replaceRaster(int id,MapData before,MapData after,Set<String> removed){
            return removed.isEmpty()&&replaceRaster(id,before,after);
        }
        default boolean replaceRaster(int id,MapData before,MapData after,List<String> removed){
            // Legacy list-only stores may retain their unordered
            // interface. A tree update needs its actual ordered CAS.
            var index=before.contents().bannerIndex();
            return (index==null||index.listOnly()||removed.size()<=1)&&
                    replaceRaster(id,before,after,Set.copyOf(removed));
        }
        default boolean replaceBanner(int id,MapData before,MapData after,calcite.game.BlockPos at,int color,Tag name){return false;}
        default void checkpointFrames()throws java.io.IOException{}
    }

    /** One immutable, world-owned saved raster and the saved decoration rows. Runtime map decorations are separate. */
    public record SavedContents(ByteArrayTag colors, Tag banners, Tag frames, Tag marks,StockBannerIndex bannerIndex,
                                StockFrameIndex frameIndex) {
        public SavedContents(ByteArrayTag colors,Tag banners,Tag frames,Tag marks){
            this(colors,banners,frames,marks,StockBannerIndex.read(banners),StockFrameIndex.read(frames));
        }
        public SavedContents(ByteArrayTag colors,Tag banners,Tag frames,Tag marks,StockBannerIndex bannerIndex){
            this(colors,banners,frames,marks,bannerIndex,StockFrameIndex.read(frames));
        }
        private static final int PIXELS=128*128;
        private static final ByteArrayTag BLANK=new ByteArrayTag(new byte[PIXELS]);
        private static final SavedContents EMPTY=new SavedContents(BLANK,null,null,null);
        public SavedContents {
            Objects.requireNonNull(colors);
            if(colors.value().length!=PIXELS)throw new IllegalArgumentException("invalid map raster");
            if(bannerIndex!=null&&!bannerIndex.matches(banners))throw new IllegalArgumentException("banner index before image");
            if(frameIndex!=null&&!frameIndex.matches(frames))throw new IllegalArgumentException("frame index before image");
        }
        static SavedContents read(Map<String,Tag> fields) {
            ByteArrayTag raster=readColors(fields.get("colors"));
            return raster==null?null:new SavedContents(raster,fields.get("banners"),fields.get("frames"),fields.get("calcite:marks"));
        }
        private static ByteArrayTag readColors(Tag raw) {
            if(raw instanceof ByteArrayTag bytes)return bytes.value().length==PIXELS?bytes:BLANK;
            byte[] out=new byte[PIXELS];
            if(raw instanceof IntArrayTag ints) {
                int[] v=ints.value();if(v.length!=PIXELS)return BLANK;
                for(int i=0;i<PIXELS;i++)out[i]=(byte)v[i];
            } else if(raw instanceof LongArrayTag longs) {
                long[] v=longs.value();if(v.length!=PIXELS)return BLANK;
                for(int i=0;i<PIXELS;i++)out[i]=(byte)v[i];
            } else if(raw instanceof ListTag list) {
                if(list.elements().size()!=PIXELS) {
                    // Native validates each element before treating a wrong length as blank.
                    for(var t:list.elements())if(number(savedNumericListElement(t))==null)return null;
                    return BLANK;
                }
                for(int i=0;i<PIXELS;i++){
                    var value=number(savedNumericListElement(list.elements().get(i)));if(value==null)return null;
                    out[i]=value.byteValue();
                }
            } else return null;
            return new ByteArrayTag(out);
        }
        /** Only the ordinary canonical banner subset may be duplicated by a stock locked result. */
        private boolean copyableBanners(boolean cartography){
            if(banners==null)return true;
            if(!(banners instanceof ListTag list))return false;
            var positions=new HashSet<IntArrayTag>();
            boolean normalize=cartography&&list.elements().size()<=StockSavedMapDecorations.MAX_ROWS;
            boolean rich=false;
            for(var row:list.elements()){
                if(!(row instanceof CompoundTag banner))return false;
                var m=banner.children();
                if(!Set.of("pos","color","name").containsAll(m.keySet()))return false;
                IntArrayTag p;
                if(m.get("pos") instanceof IntArrayTag canonical&&canonical.value().length==3)p=canonical;
                else{
                    // Use the same source-proved bounded numeric
                    // BlockPos codec as ordinary map display.
                    if(!normalize)return false;
                    int[] at=StockSavedMapDecorations.pos(m.get("pos"));if(at==null)return false;
                    p=new IntArrayTag(at);
                }
                // Native MapData.read replaces a duplicate position's
                // banner index value, preserving its existing key and
                // live marker order. Only the scoped bounded cartography
                // owner can retain that projected life after dedup pack.
                if(!positions.add(p)&&!normalize)return false;
                if(!normalize&&!canonicalBannerColor(m.get("color")))return false;
                if(m.containsKey("name")&&!(m.get("name") instanceof StringTag))rich=true;
            }
            if(!rich)return true;
            // Retain the existing rich limit and label/content gate.
            // Only the actual cartography owner can preserve a live
            // decoration projection distinct from the durable list order.
            if(frames!=null||list.elements().size()>7||!StockSavedMapDecorations.copyableBannerLabels(banners,cartography))return false;
            if(cartography)return true;
            int previous=-1;
            for(var row:list.elements()){
                int[] at=((IntArrayTag)((CompoundTag)row).children().get("pos")).value();
                int h=("banner-"+at[0]+","+at[1]+","+at[2]).hashCode();
                int bucket=(h^(h>>>16))&15;
                if(bucket<=previous)return false;
                previous=bucket;
            }
            return true;
        }
        private static final Set<String> BANNER_COLORS=Set.of("white","orange","magenta","light_blue","yellow",
                "lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black");
        private static boolean canonicalBannerColor(Tag color){
            return color==null||color instanceof StringTag dye&&BANNER_COLORS.contains(dye.value())&&!dye.value().equals("white");
        }
        private SavedContents lockedCopy(boolean cartography){
            if(marks!=null||!copyableBanners(cartography))return null;
            Tag stored=banners;
            if(cartography&&banners instanceof ListTag list&&!list.elements().isEmpty()&&list.elements().size()<=StockSavedMapDecorations.MAX_ROWS){
                // MapData.pack iterates the native JavaHashMap banner
                // index. The native calx_jtable implements Java's
                // default HashMap resize, split and tree-bin ordering,
                // and locked_copy copies its table structure. Inserting
                // the same canonical ASCII position keys into a default
                // HashMap recreates that order, with the last raw banner
                // at a repeated position replacing its prior value.
                // Rich label copies still
                // retain their separate seven-row bound.
                var index=new java.util.HashMap<String,Tag>();
                for(var row:list.elements()){
                    var fields=((CompoundTag)row).children();
                    int[] at=StockSavedMapDecorations.pos(fields.get("pos"));
                    // A successful bounded position/color projection
                    // packs the native canonical INT[] position and
                    // omits a default-white dye. Preserve the raw name.
                    Tag packed=row;
                    boolean absentName=frames==null&&StockSavedMapDecorations.absentNativeName(fields.get("name"));
                    if(!(fields.get("pos") instanceof IntArrayTag canonical&&canonical.value().length==3)||
                            !canonicalBannerColor(fields.get("color"))||absentName){
                        var canonicalFields=new java.util.HashMap<String,Tag>();
                        canonicalFields.put("pos",new IntArrayTag(at));
                        if(fields.get("color") instanceof StringTag dye&&BANNER_COLORS.contains(dye.value())&&!dye.value().equals("white"))
                            canonicalFields.put("color",dye);
                        if(fields.containsKey("name")&&!absentName)canonicalFields.put("name",fields.get("name"));
                        packed=new CompoundTag(canonicalFields);
                    }
                    index.put("banner-"+at[0]+","+at[1]+","+at[2],packed);
                }
                stored=new ListTag(10,List.copyOf(index.values()));
            }
            // Native locked_copy retains live decoration order but does
            // not copy its frame index. The scoped owner keeps live order.
            if(bannerIndex!=null&&bannerIndex.matches(stored)){
                // Native locked_copy clones its existing banner table,
                // including the retained bins after a live deletion.
                if(!bannerIndex.equals(StockBannerIndex.read(stored)))stored=bannerIndex.pack();
                return new SavedContents(colors,stored,null,null,bannerIndex);
            }
            return new SavedContents(colors,stored,null,null);
        }
    }

    /** The saved metadata and contents of one ordinary map. */
    public record MapData(String dimension, int centerX, int centerZ, int scale,
                          boolean tracking, boolean unlimited, boolean locked, SavedContents contents) {
        public MapData {
            Objects.requireNonNull(dimension);Objects.requireNonNull(contents);
            if (scale < 0 || scale > 4) throw new IllegalArgumentException("invalid map scale");
        }

        public MapData(String dimension,int centerX,int centerZ,int scale,boolean tracking,boolean unlimited,boolean locked){
            this(dimension,centerX,centerZ,scale,tracking,unlimited,locked,SavedContents.EMPTY);
        }

        /** Load required fields and the raster once; retain optional saved rows without changing the source. */
        public static MapData read(CompoundTag data) {
            var fields = data.children();
            if (!(fields.get("dimension") instanceof StringTag dimension))return null;
            String name=dimension.value();int colon=name.indexOf(':');
            if(colon<0)name="minecraft:"+name;else if(colon==0)name="minecraft"+name;
            colon=name.indexOf(':');
            if(!name.substring(0,colon).matches("[a-z0-9_.-]+")||!name.substring(colon+1).matches("[a-z0-9_./-]+"))return null;
            Number x=number(fields.get("xCenter")),z=number(fields.get("zCenter"));
            if(x==null||z==null)return null;
            Number scaleValue=number(fields.get("scale"));
            int scale=scaleValue==null?0:Math.clamp((int)(byte)scaleValue.intValue(),0,4);
            SavedContents contents=SavedContents.read(fields);
            if(contents==null)return null;
            return new MapData(name, x.intValue(), z.intValue(), scale,
                    flag(fields, "trackingPosition", true), flag(fields, "unlimitedTracking", false),
                    flag(fields, "locked", false),contents);
        }

        private static boolean flag(Map<String,Tag> fields, String key, boolean fallback) {
            var value=number(fields.get(key));
            return value==null?fallback:value.doubleValue()!=0.0;
        }
        public CompoundTag freshData() { return pack(SavedContents.EMPTY); }

        /** The existing owner publishes this exact data, not a newly zeroed raster. */
        public CompoundTag packedData() { return pack(contents); }

        private CompoundTag pack(SavedContents payload) {
            // Native MapData.pack uses JavaHashMap's default table and
            // insertion sequence. The emitted field order depends on
            // which optional fields are present, not a fixed field list.
            var fields = new java.util.HashMap<String,Tag>();
            fields.put("dimension", new StringTag(dimension));
            fields.put("xCenter", new IntTag(centerX));
            fields.put("zCenter", new IntTag(centerZ));
            if (scale != 0) fields.put("scale", new ByteTag((byte)scale));
            fields.put("colors", payload.colors());
            if (!tracking) fields.put("trackingPosition", new ByteTag((byte)0));
            if (unlimited) fields.put("unlimitedTracking", new ByteTag((byte)1));
            if (locked) fields.put("locked", new ByteTag((byte)1));
            if(payload.banners()!=null&&!(payload.banners() instanceof ListTag l&&l.elements().isEmpty()))
                fields.put("banners",orderedSavedRows(payload.banners(),true));
            if(payload.frames()!=null&&!(payload.frames() instanceof ListTag l&&l.elements().isEmpty()))
                fields.put("frames",orderedSavedRows(payload.frames(),false));
            if(payload.marks()!=null)fields.put("calcite:marks",payload.marks());
            return new CompoundTag(fields);
        }

        /** Native also builds each known marker row in a fresh default
         * JavaHashMap. Keep row order, exact typed values and unsupported
         * row contents; this merely orders the already-known field keys.
         * Plugin marks remain opaque, never rewritten by this owner. */
        private static Tag orderedSavedRows(Tag source,boolean banners){
            if(!(source instanceof ListTag list)||list.elementType()!=10)return source;
            var ordered=new ArrayList<Tag>(list.elements().size());
            for(var item:list.elements()){
                if(!(item instanceof CompoundTag row)){
                    ordered.add(item);continue;
                }
                var raw=row.children();
                if(!(raw.get("pos") instanceof IntArrayTag pos)||pos.value().length!=3||
                        (banners?!Set.of("pos","color","name").containsAll(raw.keySet()):
                                !Set.of("pos","rotation","entity_id").equals(raw.keySet())||
                                !(raw.get("rotation") instanceof IntTag)||!(raw.get("entity_id") instanceof IntTag))){
                    ordered.add(item);continue;
                }
                var fields=new java.util.HashMap<String,Tag>();
                fields.put("pos",raw.get("pos"));
                if(banners){
                    if(raw.containsKey("color"))fields.put("color",raw.get("color"));
                    if(raw.containsKey("name"))fields.put("name",raw.get("name"));
                }else{
                    fields.put("rotation",raw.get("rotation"));
                    fields.put("entity_id",raw.get("entity_id"));
                }
                ordered.add(new CompoundTag(fields));
            }
            return new ListTag(10,ordered);
        }

        MapData scaled() {
            int next = Math.min(4, scale + 1), size = 128 << next;
            return new MapData(dimension, center(centerX, size), center(centerZ, size), next,
                    tracking, unlimited, false);
        }
        MapData lockedCopy(boolean cartography) {
            // The one-row native literal banner-use boundary does
            // not enlarge cartography's existing 256-row source.
            if(contents.banners() instanceof ListTag list&&list.elements().size()>MAX_FRAME_ROWS)return null;
            var copy=contents.lockedCopy(cartography);
            return copy==null?null:new MapData(dimension,centerX,centerZ,scale,tracking,unlimited,true,copy);
        }

        // Native JavaHashMap starts at 16 bins, doubles above 3/4
        // load and splits a chain stably. Keep all possible bins at
        // at most eight entries: below 64 no earlier collision can
        // force capacity beyond the count-derived size; at >=64 no
        // treeification can change chain order. Rebuilding from the
        // last packed order therefore preserves the exact live table.
        static final int MAX_FRAME_ROWS=StockSavedMapDecorations.MAX_ROWS;
        // Native pre-resize 16-bucket index: threshold 12, no
        // more than eight colliding keys in any bucket.
        private static final int DEFAULT_BANNER_LIMIT=12;
        private List<Tag> frameRows(){
            return contents.frames()==null?List.of():((ListTag)contents.frames()).elements();
        }
        private static int proofBins(int n){return n<=12?16:n<=24?32:64;}
        private static boolean incrementBin(int[] bins,String key){
            int h=key.hashCode();
            return ++bins[(h^(h>>>16))&(bins.length-1)]<=8;
        }
        private static boolean incrementBin(int[] bins,int[] at){
            return incrementBin(bins,frameKey(at));
        }
        private static String bannerKey(int[] at){return "banner-"+at[0]+","+at[1]+","+at[2];}
        private int bannerCount(){return contents.banners()==null?0:((ListTag)contents.banners()).elements().size();}
        private Set<IntArrayTag> framePositions(){
            var keys=new HashSet<IntArrayTag>();
            for(var raw:frameRows())keys.add((IntArrayTag)((CompoundTag)raw).children().get("pos"));
            return keys;
        }
        private static boolean listOnly(Set<IntArrayTag> positions,boolean banners){
            // JavaHashMap capacity and collision depth count actual
            // keys, not the number of physical NBT rows.
            int[] bins=new int[proofBins(positions.size())];
            for(var p:positions)if(!incrementBin(bins,banners?bannerKey(p.value()):frameKey(p.value())))return false;
            return true;
        }

        /** Reading native banners inserts by position, but their live
         * decoration order comes from the raw saved list. Only exact
         * canonical passive rows and a proved list-only table may
         * accompany a writable tracking frame. Repeated positions put
         * their later value without moving the existing index key. */
        private boolean canonicalBannerRows(){
            if(contents.banners()==null)return true;
            if(!(contents.banners() instanceof ListTag list)||list.elements().isEmpty()||list.elements().size()>MAX_FRAME_ROWS)return false;
            for(var raw:list.elements()){
                if(!(raw instanceof CompoundTag row))return false;
                var m=row.children();
                if(!Set.of("pos","color","name").containsAll(m.keySet())||
                        !(m.get("pos") instanceof IntArrayTag pos)||pos.value().length!=3||
                        !SavedContents.canonicalBannerColor(m.get("color")))return false;
            }
            return StockSavedMapDecorations.writableFrameBannerLabels(contents.banners());
        }
        /** Exact one-row native tracked boundary, only for an
         * ordinary banner-only map with its actual native index receipt.
         * General display/copy, physical frame and rich-label bounds
         * continue to use canonicalBannerRows and MAX_FRAME_ROWS. */
        boolean literalBoundarySource(){
            if(contents.frames()!=null||contents.marks()!=null||
                    !Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension)||
                    !(contents.banners() instanceof ListTag list)||
                    list.elements().size()!=StockSavedMapDecorations.MAX_LITERAL_BANNERS||
                    contents.bannerIndex()==null||
                    contents.bannerIndex().rows().size()!=StockSavedMapDecorations.MAX_LITERAL_BANNERS)return false;
            for(var raw:list.elements()){
                if(!(raw instanceof CompoundTag row))return false;
                var m=row.children();
                if(!Set.of("pos","color","name").containsAll(m.keySet())||
                        !(m.get("pos") instanceof IntArrayTag pos)||pos.value().length!=3||
                        !SavedContents.canonicalBannerColor(m.get("color"))||
                        m.get("name")!=null&&StockSavedMapDecorations.plainLiteralName(m.get("name"))==null)return false;
                // The boundary slice is 257 actually counted banner
                // keys, not an arbitrary saved index containing clipped
                // or invisible rows with a lower native tracked count.
                // Match native f32-nearest saved-position projection.
                if(!unlimited){
                    int[] p=pos.value();float scaling=(float)(1<<scale);
                    float dx=(float)((double)p[0]-centerX)/scaling,dz=(float)((double)p[2]-centerZ)/scaling;
                    if(dx < -63F||dx > 63F||dz < -63F||dz > 63F)return false;
                }
            }
            return StockSavedMapDecorations.readLiteralBoundaryRows(contents.banners())!=null;
        }
        /** Both native independent indexes retain their actual table
         * receipt for the bounded literal locked source. The earlier
         * low-bin proof remains the distinct unlocked/rich source gate. */
        private boolean exactLockedFrameIndexes(){
            return locked&&contents.bannerIndex()!=null&&contents.frameIndex()!=null&&canonicalLiteralBannerRows();
        }
        private boolean canonicalFrameBanners(){
            if(!canonicalBannerRows())return false;
            if(exactLockedFrameIndexes())return true;
            if(contents.bannerIndex()!=null&&!contents.bannerIndex().listOnly())return false;
            if(contents.banners()==null)return true;
            var keys=new HashSet<IntArrayTag>();
            for(var raw:((ListTag)contents.banners()).elements())
                keys.add((IntArrayTag)((CompoundTag)raw).children().get("pos"));
            // Preserve the earlier unlocked/rich physical source
            // proof; only the exact locked literal source can use
            // all native table shapes.
            return listOnly(keys,true);
        }
        private Tag packedFrameBanners(){
            if(contents.bannerIndex()!=null)return contents.bannerIndex().pack();
            if(contents.banners()==null)return null;
            var index=new java.util.HashMap<String,Tag>();
            for(var raw:((ListTag)contents.banners()).elements()){
                var p=((IntArrayTag)((CompoundTag)raw).children().get("pos")).value();
                index.put(bannerKey(p),raw);
            }
            return new ListTag(10,List.copyOf(index.values()));
        }

        /** Canonical ordinary stock-dimension map, including the
         * absent frame index. Old duplicate entity keys are allowed
         * only as decoration keys, never physical lookup authority. */
        public boolean replaceableFrameSource(){
            if(!tracking||!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension)||
                    contents.marks()!=null||!canonicalFrameBanners())return false;
            if(contents.frames()==null)return true;
            if(!(contents.frames() instanceof ListTag rows)||rows.elements().isEmpty()||
                    rows.elements().size()>MAX_FRAME_ROWS-bannerCount())return false;
            var positions=new HashSet<IntArrayTag>();
            for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag row))return false;
                var m=row.children();
                if(!m.keySet().equals(Set.of("pos","rotation","entity_id"))||
                        !(m.get("pos") instanceof IntArrayTag p)||p.value().length!=3||
                        !(m.get("rotation") instanceof IntTag rotation)||!frameRotation(rotation.value())||
                        !(m.get("entity_id") instanceof IntTag entity)||entity.value()<0)return false;
                positions.add(p);
            }
            var index=contents.frameIndex();
            if(index==null)return false;
            if(exactLockedFrameIndexes())return true;
            return index.listOnly()&&listOnly(positions,false);
        }
        boolean canReserveFrames(Set<calcite.game.BlockPos> pending,calcite.game.BlockPos at){
            if(!replaceableFrameSource()||frameAt(at)!=null||pending.contains(at)||contents.frameIndex()==null)return false;
            int count=frameRows().size()+bannerCount()+1;
            if(exactLockedFrameIndexes()){
                // Actual receipts support every native early/list/tree
                // transition at this bounded source. Every possible
                // reservation/due order stays in the same exact owner,
                // including a native split that untreeifies a bin.
                for(var p:pending)if(frameAt(p)==null&&++count>MAX_FRAME_ROWS)return false;
                return count<=MAX_FRAME_ROWS;
            }
            // A later due turn need not run in reservation order.
            // Count unsaved reservations against the CURRENT proof
            // bins, so every subset/order still satisfies the proof.
            var positions=framePositions();int[] bins=new int[proofBins(positions.size())];
            // Keep the raw source row budget until the actual dirty
            // update packs and deduplicates those indexes.
            for(var pos:positions)incrementBin(bins,pos.value());
            for(var p:pending)if(frameAt(p)==null){
                if(++count>MAX_FRAME_ROWS||!incrementBin(bins,new int[]{p.x(),p.y(),p.z()}))return false;
            }
            return count<=MAX_FRAME_ROWS&&incrementBin(bins,new int[]{at.x(),at.y(),at.z()});
        }
        private CompoundTag frameAt(calcite.game.BlockPos position){
            var index=contents.frameIndex();
            if(index!=null)return index.get("frame-"+position.x()+","+position.y()+","+position.z());
            var target=new int[]{position.x(),position.y(),position.z()};
            // MapData.read inserts every physical row in source order:
            // the last value for an anchor is authoritative to the
            // index, regardless of earlier live entity marker keys.
            var rows=frameRows();
            for(int i=rows.size()-1;i>=0;i--){
                var row=(CompoundTag)rows.get(i);
                if(java.util.Arrays.equals(((IntArrayTag)row.children().get("pos")).value(),target))return row;
            }
            return null;
        }
        boolean replaceableFrameAt(calcite.game.BlockPos position){
            return replaceableFrameSource()&&frameAt(position)!=null;
        }
        int frameEntity(calcite.game.BlockPos at){
            var row=frameAt(at);
            return row==null?-1:((IntTag)row.children().get("entity_id")).value();
        }
        private static boolean frameRotation(int rotation){return rotation>=-90&&rotation<=270&&rotation%90==0;}
        private static String frameKey(int[] at){return "frame-"+at[0]+","+at[1]+","+at[2];}
        MapData replaceFrame(calcite.game.BlockPos at,int entity,int rotation){
            if(!replaceableFrameSource()||entity<0||!frameRotation(rotation))return null;
            var old=frameAt(at);if(old==null)return null;
            var position=(IntArrayTag)old.children().get("pos");
            int oldRotation=((IntTag)old.children().get("rotation")).value();
            if(((IntTag)old.children().get("entity_id")).value()==entity&&oldRotation==rotation)return this;
            return withFrame(position,entity,rotation);
        }
        public MapData insertFrame(calcite.game.BlockPos at,int entity,int rotation){
            if(entity<0||!frameRotation(rotation)||!canReserveFrames(Set.of(),at))return null;
            var next=withFrame(new IntArrayTag(new int[]{at.x(),at.y(),at.z()}),entity,rotation);
            return exactLockedFrameIndexes()&&next!=null&&!next.replaceableFrameSource()?null:next;
        }
        private MapData withFrame(IntArrayTag position,int entity,int rotation){
            var frame=new CompoundTag(Map.of("pos",position,"rotation",new IntTag(rotation),"entity_id",new IntTag(entity)));
            // Native puts the actual frame key in its independent
            // table. Existing value replacement retains chain and
            // every tree link; growth still needs the prior explicit
            // list-only reservation gate.
            var prior=contents.frameIndex();
            if(prior==null)return null;
            var index=prior.put(frame);if(index==null)return null;
            // Native saves the independent banner index too; keep its
            // values exact while publishing its own packed hash order.
            // The held live marker order is never sorted here.
            var banners=packedFrameBanners();
            var receipt=contents.bannerIndex()==null?StockBannerIndex.read(banners):contents.bannerIndex();
            var payload=new SavedContents(contents.colors(),banners,index.pack(),null,receipt,index);
            return new MapData(dimension,centerX,centerZ,scale,tracking,unlimited,locked,payload);
        }
        public boolean validFrameReplacement(MapData next){
            if(next==null||!replaceableFrameSource()||!next.replaceableFrameSource()||
                    !dimension.equals(next.dimension)||centerX!=next.centerX||centerZ!=next.centerZ||scale!=next.scale||
                    unlimited!=next.unlimited||locked!=next.locked||!contents.colors().equals(next.contents.colors()))return false;
            var after=next.frameRows();
            if(framePositions().size()!=next.framePositions().size())return false;
            MapData expected=null;
            for(var raw:after){
                var row=(CompoundTag)raw;var p=((IntArrayTag)row.children().get("pos")).value();
                var at=new calcite.game.BlockPos(p[0],p[1],p[2]);var old=frameAt(at);
                if(old==null)return false;
                if(!old.equals(row)){
                    if(expected!=null)return false;
                    expected=replaceFrame(at,((IntTag)row.children().get("entity_id")).value(),
                            ((IntTag)row.children().get("rotation")).value());
                }
            }
            return expected==null?equals(next):expected.equals(next);
        }

        /** The bounded stock drawing shape. Banner-only stock maps
         * preserve the exact live native table capacity and chain/tree order.
         * A physically framed map retains its separate prior bounds. */
        public boolean dryRasterSource(){
            if(locked||!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension)||
                    contents.marks()!=null)return false;
            if(contents.frames()==null){
                if(contents.bannerIndex()!=null&&!contents.bannerIndex().listOnly())
                    return canonicalLiteralBannerRows()||literalBoundarySource(); // exact existing owner, strict 257th boundary only
                return (literalBoundarySource()||canonicalBannerRows())&&
                        (contents.bannerIndex()!=null&&contents.bannerIndex().listOnly()||
                        dimension.equals("minecraft:the_nether")&&canonicalFrameBanners());
            }
            if(!tracking||!replaceableFrameSource())return false;
            return contents.banners()==null||dimension.equals("minecraft:the_nether")||bannerCount()<=DEFAULT_BANNER_LIMIT;
        }
        boolean managedFrameRasterSource(){
            // An ordinary banner-only live table can be large, but
            // that does not authorize a new managed physical frame
            // to draw with an index outside its previous source proof.
            return tracking&&dryRasterSource()&&replaceableFrameSource()&&
                    (contents.banners()==null||dimension.equals("minecraft:the_nether")||bannerCount()<=DEFAULT_BANNER_LIMIT);
        }
        List<StockDryMapRaster.Banner> rasterBanners(){
            if(contents.banners()==null||dimension.equals("minecraft:the_nether"))return List.of();
            var rows=(ListTag)packedFrameBanners();
            var out=new ArrayList<StockDryMapRaster.Banner>();
            for(var raw:rows.elements())out.add(rasterBanner((CompoundTag)raw));
            // Native checks each sampled block dx outer/dz inner,
            // then the matching banner keys in native index order.
            out.sort(java.util.Comparator.comparingInt(StockDryMapRaster.Banner::x)
                    .thenComparingInt(StockDryMapRaster.Banner::z));
            return List.copyOf(out);
        }
        static StockDryMapRaster.Banner rasterBanner(CompoundTag row){
            var m=row.children();int[] at=((IntArrayTag)m.get("pos")).value();
            int color=m.get("color") instanceof StringTag dye?
                    calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value()).ordinal():0;
            return new StockDryMapRaster.Banner(bannerKey(at),at[0],at[1],at[2],color,m.get("name"));
        }
        private StockBannerIndex removedBannerIndex(List<String> removed){
            var index=contents.bannerIndex();
            if(index==null)return removed.isEmpty()?StockBannerIndex.read(packedFrameBanners()):null;
            return index.removeOrdered(removed);
        }
        private boolean unorderedRasterRemovals(Set<String> removed){
            return contents.bannerIndex()==null||contents.bannerIndex().listOnly()||removed.size()<=1;
        }
        private Tag packedRasterFrames(){
            if(contents.frames()==null)return null;
            return contents.frameIndex()==null?null:contents.frameIndex().pack();
        }
        MapData withDryRaster(byte[] pixels){return withDryRaster(pixels,List.of());}
        MapData withDryRaster(byte[] pixels,Set<String> removed){
            return unorderedRasterRemovals(removed)?withDryRaster(pixels,List.copyOf(removed)):null;
        }
        MapData withDryRaster(byte[] pixels,List<String> removed){
            if(!dryRasterSource()||pixels.length!=16384||!validRasterRemovals(removed))return null;
            var index=removedBannerIndex(removed);if(index==null)return null;
            // The dirty raster or banner removal causes native MapData.pack
            // to enumerate both saved indexes; its separate live decorations
            // are not sorted/deduplicated by this durable transformation.
            return new MapData(dimension,centerX,centerZ,scale,tracking,unlimited,locked,
                    new SavedContents(new ByteArrayTag(pixels),index.pack(),packedRasterFrames(),null,index,contents.frameIndex()));
        }
        private boolean validRasterRemovals(List<String> removed){
            if(removed.isEmpty())return true;
            if(new HashSet<>(removed).size()!=removed.size())return false;
            var banners=rasterBanners();
            return banners.stream().map(StockDryMapRaster.Banner::key).collect(java.util.stream.Collectors.toSet()).containsAll(removed);
        }
        public boolean validDryRasterReplacement(MapData next){return validDryRasterReplacement(next,List.of());}
        public boolean validDryRasterReplacement(MapData next,Set<String> removed){
            return unorderedRasterRemovals(removed)&&validDryRasterReplacement(next,List.copyOf(removed));
        }
        public boolean validDryRasterReplacement(MapData next,List<String> removed){
            if(!dryRasterSource()||next==null||!next.dryRasterSource()||!validRasterRemovals(removed))return false;
            var index=removedBannerIndex(removed);
            return index!=null&&
                    dimension.equals(next.dimension)&&centerX==next.centerX&&centerZ==next.centerZ&&scale==next.scale&&
                    tracking==next.tracking&&unlimited==next.unlimited&&locked==next.locked&&
                    Objects.equals(next.contents.banners(),index.pack())&&
                    Objects.equals(next.contents.bannerIndex(),index)&&
                    Objects.equals(next.contents.frames(),packedRasterFrames())&&
                    Objects.equals(next.contents.frameIndex(),contents.frameIndex());
        }

        /** Bounded existing stock map: literal banner index only, no
         * frame/guest rows. Every row has the actual retained native
         * table receipt; no unproved tree or collision-triggered resize. */
        public boolean literalBannerToggleSource(){
            return (locked||dryRasterSource())&&contents.frames()==null&&contents.marks()==null&&
                    Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension)&&
                    contents.bannerIndex()!=null&&(canonicalLiteralBannerRows()||literalBoundarySource());
        }
        private boolean canonicalLiteralBannerRows(){
            if(!canonicalBannerRows())return false;
            if(contents.banners()!=null)for(var raw:((ListTag)contents.banners()).elements()){
                var m=((CompoundTag)raw).children();
                if(m.get("name")!=null&&StockSavedMapDecorations.plainLiteralName(m.get("name"))==null)return false;
            }
            return true;
        }
        CompoundTag bannerAt(calcite.game.BlockPos at){
            var index=contents.bannerIndex();
            if(index!=null)return index.get("banner-"+at.x()+","+at.y()+","+at.z());
            if(contents.banners()==null)return null;
            var target=new IntArrayTag(new int[]{at.x(),at.y(),at.z()});
            var rows=((ListTag)contents.banners()).elements();
            for(int i=rows.size()-1;i>=0;i--){
                var row=(CompoundTag)rows.get(i);if(target.equals(row.children().get("pos")))return row;
            }
            return null;
        }
        /** Exact native toggle for one already source-proved literal
         * banner; the durable index is independent of live decorations. */
        public MapData toggleLiteralBanner(calcite.game.BlockPos at,int color,Tag name){
            if(!literalBannerToggleSource()||color<0||color>=16||
                    name!=null&&(!(name instanceof StringTag text)||text.value().length()>16384))return null;
            double dx=(at.x()+.5-centerX)/(1<<scale),dz=(at.z()+.5-centerZ)/(1<<scale);
            if(dx< -63.0||dx>63.0||dz< -63.0||dz>63.0)return null;
            String key=bannerKey(new int[]{at.x(),at.y(),at.z()});
            var index=contents.bannerIndex();
            var fields=new java.util.HashMap<String,Tag>();
            fields.put("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
            if(color!=0)fields.put("color",new StringTag(calcite.wire.ScalarItemStacks.DyeColor.values()[color].saved()));
            if(name!=null)fields.put("name",name);
            var row=new CompoundTag(fields);
            // The raw saved name can be a native literal compound or
            // singleton component list. Native same_banner compares
            // Component equality, not NBT shape.
            var prior=index.get(key);
            StockBannerIndex next;
            if(prior!=null&&Objects.equals(prior.children().get("color"),fields.get("color"))&&
                    Objects.equals(StockSavedMapDecorations.plainLiteralName(prior.children().get("name")),name))
                next=index.remove(Set.of(key));
            else next=index.put(row);
            if(next==null)return null;
            var result=new MapData(dimension,centerX,centerZ,scale,tracking,unlimited,locked,
                    new SavedContents(contents.colors(),next.pack(),null,null,next));
            // A mutation into the 257-row boundary must itself
            // prove the strict source/label/projection shape.
            if(result.bannerCount()>MAX_FRAME_ROWS&&!result.literalBoundarySource())return null;
            // An unlocked transition retains the same actual raster
            // shape and registered carrier/guard proof in its owner.
            return !locked&&!result.dryRasterSource()?null:result;
        }

        private static int center(int coordinate, int size) {
            return (int)(Math.floorDiv((long)coordinate + 64, size) * size + size / 2 - 64);
        }
    }

    /** Native NbtOps heterogeneous lists use a sole empty-key compound
     * wrapper around non-compound entries. NbtCodec retains that physical
     * representation; numeric map list codecs unwrap one level only. */
    static Tag savedNumericListElement(Tag tag){
        if(tag instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey(""))return c.children().get("");
        return tag;
    }

    private static Number number(Tag tag){
        return switch(tag){
            case ByteTag t->t.value();case ShortTag t->t.value();case IntTag t->t.value();case LongTag t->t.value();
            case FloatTag t->t.value();case DoubleTag t->t.value();case null, default->null;
        };
    }

    private final Store store;
    private StockLockedMapDelivery delivery;
    StockLockedMapDelivery.Carrier carrier(StockPlayInventoryOwner inventory,java.util.function.BooleanSupplier active){
        return carrier(inventory,active,()->null);
    }
    StockLockedMapDelivery.Carrier carrier(StockPlayInventoryOwner inventory,java.util.function.BooleanSupplier active,
            java.util.function.Supplier<StockLockedMapDelivery.Pose> pose){
        return delivery().open(inventory,active,pose);
    }
    StockLockedMapDelivery.Carrier carrier(StockPlayInventoryOwner inventory,java.util.function.BooleanSupplier active,
            java.util.function.Supplier<StockLockedMapDelivery.Pose> pose,StockDryMapRaster.Read dry){
        return delivery().open(inventory,active,pose,dry);
    }
    StockLockedMapDelivery.Carrier carrier(StockPlayInventoryOwner inventory,java.util.function.BooleanSupplier active,
            java.util.function.Supplier<StockLockedMapDelivery.Pose> pose,StockDryMapRaster.Read dry,
            java.util.function.BooleanSupplier frameAudience){
        return delivery().open(inventory,active,pose,dry,frameAudience);
    }
    /** Physical player lifetime observation only, not map recipient registration. */
    StockLockedMapDelivery.FrameDrawGuard observeFrameDraw(StockPlayInventoryOwner inventory,
            java.util.function.BooleanSupplier active,java.util.function.Supplier<StockLockedMapDelivery.Pose> pose){
        return delivery().observeFrameDraw(inventory,active,pose);
    }
    long frameValidationCount(){return delivery().frameValidationCount();}
    private StockLockedMapDelivery delivery(){
        if(delivery==null)delivery=new StockLockedMapDelivery(this);
        return delivery;
    }
    /** Admission from the physical fixed-frame owner, not a client map ID. */
    boolean fixedFrameMapEligible(int id){return delivery().fixedFrameMapEligible(id);}
    boolean fixedFrameMapEligible(int id,String dimension,calcite.game.BlockPos anchor){
        return delivery().fixedFrameMapEligible(id,dimension,anchor);
    }
    void bindPhysicalFrames(LiveItemEntities items,String dimension){delivery().bindPhysicalFrames(items,dimension);}
    boolean insertFrame(int id,MapData before,MapData after,LiveItemEntities.FixedMapReceipt receipt){
        return store.insertFrame(id,before,after,receipt.anchor(),receipt.entity(),receipt.rotation());
    }
    boolean rasterWritable(int id,MapData data){return store.rasterWritable(id,data);}
    boolean replaceRaster(int id,MapData before,MapData after,List<String> removed){return store.replaceRaster(id,before,after,removed);}
    boolean frameWritable(int id,MapData data){return store.frameWritable(id,data);}
    boolean replaceFrame(int id,MapData before,MapData after){return store.replaceFrame(id,before,after);}
    public void checkpointFrames()throws java.io.IOException{store.checkpointFrames();}
    /** Only the actual fixed frame's due tracker turn invokes this callback. */
    void tickFixedFrame(String dimension,Stack stack)throws java.io.IOException{
        delivery().tickFixedFrame(dimension,stack);
    }
    void tickFixedFrame(String dimension,LiveItemEntities.FixedMapReceipt frame)throws java.io.IOException{
        delivery().tickFixedFrame(dimension,frame);
    }
    boolean toggleBanner(StockPlayInventoryOwner actor,Stack stack,String dimension,StockDryMapRaster.Banner banner,java.util.OptionalLong time)throws java.io.IOException{
        return delivery().toggleBanner(actor,stack,dimension,banner,time);
    }
    boolean replaceBanner(int id,MapData before,MapData after,calcite.game.BlockPos at,int color,Tag name){
        return store.replaceBanner(id,before,after,at,color,name);
    }
    public StockMapScaling(Store store) { this.store = Objects.requireNonNull(store); }

    /** The same cached map source used by crafting; no detached color or decoration copy. */
    public MapData snapshot(int id){return store.read(id);}

    // Locked copy includes native current drawing/decoration state. The
    // stock owner only admits an unchanged saved projection, not an
    // active raster or an observed physical frame mutation.
    boolean savedOnlyLockSource(int id,MapData data){
        if(data==null||data.locked())return false;
        var packed=data.lockedCopy(true);if(packed==null)return false;
        if(data.contents().frames()!=null&&!validSavedFrameSource(data))return false;
        boolean packedRowsChanged=!Objects.equals(data.contents().banners(),packed.contents().banners());
        if(data.tracking()&&!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(data.dimension()))return false;
        if((data.tracking()||packedRowsChanged)&&StockSavedMapDecorations.readCartography(data.contents())==null)return false;
        return delivery==null||delivery.savedOnlyLockSource(id);
    }

    /** A native locked copy retains the existing ordered saved frame
     * decorations, not its packed frame index. The same strict bounded
     * numeric marker codec can read these icon keys (including native
     * replacements); they are never live entity/pairing authority. */
    private static boolean validSavedFrameSource(MapData data){
        if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(data.dimension()))return false;
        var contents=data.contents();
        if(!(contents.frames() instanceof ListTag frames)||frames.elements().isEmpty()||frames.elements().size()>256)return false;
        // The combined saved-frame copy may pack bounded literal
        // banners through the same numeric position/dye normalization
        // and duplicate-key replacement already proven for ordinary
        // cartography. The independent copyableBanners gate still
        // refuses rich/invalid name combinations with saved frames.
        // Never exceed the strict combined raw display bound.
        if(contents.banners()!=null&&(!(contents.banners() instanceof ListTag banners)||
                banners.elements().size()>StockSavedMapDecorations.MAX_ROWS-frames.elements().size()))return false;
        // The strict projection validates the entire row set (no
        // omitted/partial unreadable markers, arbitrary extra fields,
        // or over-bound positions). Frame index collisions are immaterial
        // to the durable locked copy: native copies the live icons only.
        return StockSavedMapDecorations.read(contents)!=null;
    }

    /** An actual held physical frame can have native markers not ported here.
     *  Retain only refusal evidence, never manufacture an entity or marker. */
    void notePhysicalMapFrame(int id){delivery().notePhysicalMapFrame(id);}

    /** Returns no scale for missing maps. Crafting checks the scale of the saved map. */
    @Override public Integer apply(int id) {
        MapData data = store.read(id);
        return data == null ? null : data.scale();
    }

    /** EmptyMapItem.use: the authoritative player's floored feet choose the
     * 128-grid center; create via the same durable world-wide map family. */
    Stack freshStockMap(String dimension,double x,double z){
        if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension)||
                !Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>30_000_000D||Math.abs(z)>30_000_000D)return null;
        var d=new MapData(dimension,MapData.center((int)Math.floor(x),128),
                MapData.center((int)Math.floor(z),128),0,true,false,false);
        int id=store.create(d);
        return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(
                new Change(Component.MAP_ID,new NumberValue(id))));
    }

    /** Call once per successfully taken result, before placing or sending the stack. */
    public Stack process(Stack stack) {return process(stack,false);}
    /** Only the actual scoped cartography result owner can retain the
     * live saved decoration order of a newly durable locked map. */
    Stack processCartographyResult(Stack stack){return process(stack,true);}
    private record ResultMap(MapData data,List<StockSavedMapDecorations.Mark> copiedDecorations,boolean copiedFrames){}
    private ResultMap deriveResult(int id,MapStep step,MapData source,boolean cartography){
        var next=step==MapStep.SCALE?source.scaled():source.lockedCopy(cartography);
        if(next==null)return null;
        List<StockSavedMapDecorations.Mark> copiedDecorations=null;
        boolean copiedFrames=source.contents().frames()!=null;
        if(cartography&&step==MapStep.LOCK&&(copiedFrames||!Objects.equals(source.contents().banners(),next.contents().banners()))){
            if(!savedOnlyLockSource(id,source))return null;
            copiedDecorations=StockSavedMapDecorations.readCartography(source.contents());
            if(copiedDecorations==null)return null;
        }
        return new ResultMap(next,copiedDecorations,copiedFrames);
    }
    private Stack process(Stack stack,boolean cartography) {
        if (stack == null || !StockItemData.name(stack.item()).equals("minecraft:filled_map")) return stack;
        MapStep step = null;
        Integer id = null;
        var patch = new ArrayList<Change>();
        for (Change change : stack.patch()) {
            if (change.component() == Component.MAP_POST_PROCESSING) {
                if (change.value() instanceof MapStep value) step = value;
            } else {
                patch.add(change);
                if (change.component() == Component.MAP_ID && change.value() instanceof NumberValue value)
                    id = value.value();
            }
        }
        if (step == null) return stack;
        if (id == null) return new Stack(stack.item(), stack.count(), patch);
        final int sourceId=id;final MapStep operation=step;
        var result=store.withResultSource(sourceId,source->deriveResult(sourceId,operation,source,cartography));
        if(result==null)return new Stack(stack.item(),stack.count(),patch);
        // The original cache row has been given back now, even when the
        // derivation throws or refuses. Allocation is a separate old durable
        // map family; its failure cannot strand the source in a loan.
        int nextId=store.create(result.data());
        if(result.copiedDecorations()!=null)delivery().rememberSavedDecorationLock(nextId,result.data(),result.copiedDecorations(),result.copiedFrames());
        patch.removeIf(change -> change.component() == Component.MAP_ID);
        patch.add(new Change(Component.MAP_ID, new NumberValue(nextId)));
        return new Stack(stack.item(), stack.count(), patch);
    }
}

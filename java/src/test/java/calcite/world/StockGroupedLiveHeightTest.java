package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

import static calcite.world.WorldChunk.Heightmap.*;

/** Actual pinned Chunk.set_block, grouped live heightmaps and physical cold data. */
public final class StockGroupedLiveHeightTest {
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final int MASK=(1<<4)|(1<<5)|(1<<3)|(1<<1);
    static final WorldChunk.Heightmap[] MAPS=WorldChunk.Heightmap.values();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    record Op(int x,int y,int z,int state){}
    record Profile(int bottom,int sections,List<Op> ops){}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static ByteBuffer source()throws Exception{
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockGroupedLiveHeightTest.class.getResourceAsStream("stock-grouped-live-height-native.bin.gz")))){raw=in.readAllBytes();}
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("f89d9ea3fa982aebda6da98dcd20912cc6493b3a870ada439063d6bd0de4b3c5"),"native source witness");
        var data=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int n=data.getInt();check(n==12,"all native stock masks");
        Set<Integer> masks=new HashSet<>();
        for(int i=0;i<n;i++){int id=data.getInt(),mask=data.getInt();check(PROPS.heightMask(id)==mask,"actual stock tag mask "+id);masks.add(mask&MASK);}
        check(masks.size()==5,"all native height categories");
        return data;
    }
    static WorldChunk fresh(int bottom,int sections){
        var c=new WorldChunk(bottom,sections,PROPS);
        int h=sections*16,bits=32-Integer.numberOfLeadingZeros(h);
        var wg=new BitStorage(bits,256);var of=new BitStorage(bits,256);
        for(int i=0;i<256;i++){wg.set(i,(i*7+1)%(h+1));of.set(i,(i*3+5)%(h+1));}
        c.setHeightWords(WORLD_SURFACE_WG,wg.words());c.setHeightWords(OCEAN_FLOOR_WG,of.words());
        return c;
    }
    private static void skipSnapshot(ByteBuffer in,int sections){
        for(var map:MAPS)in.position(in.position()+4+in.getInt(in.position())*8);
        in.position(in.position()+sections*(4+4096)*4);
    }
    /** Inputs from the complete native execution, not a separate benchmark model. */
    static List<Profile> profiles()throws Exception{
        var in=source();int cases=in.getInt();var all=new ArrayList<Profile>();
        for(int i=0;i<cases;i++){
            int bottom=in.getInt(),sections=in.getInt();var ops=new ArrayList<Op>();skipSnapshot(in,sections);
            for(int phase=0;phase<3;phase++){
                int count=in.getInt();for(int j=0;j<count;j++){
                    ops.add(new Op(in.getInt(),in.getInt(),in.getInt(),in.getInt()));in.position(in.position()+8*4);
                }
                skipSnapshot(in,sections);
            }
            all.add(new Profile(bottom,sections,List.copyOf(ops)));
        }
        check(!in.hasRemaining(),"read complete benchmark inputs");return List.copyOf(all);
    }
    private static void snapshot(ByteBuffer in,WorldChunk a,WorldChunk b){
        for(var k:MAPS){
            long[] w=new long[in.getInt()];for(int i=0;i<w.length;i++)w[i]=in.getLong();
            check(Arrays.equals(w,a.heightWords(k))&&Arrays.equals(w,b.heightWords(k)),"native packed heightmap "+k);
        }
        for(int section=0;section<a.sectionCount();section++){
            var counts=new WorldChunk.Counts(in.getInt(),in.getInt(),in.getInt(),in.getInt());
            check(counts.equals(a.counts(section))&&counts.equals(b.counts(section)),"native section counts "+section);
            int bottom=a.minY()+section*16;
            for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int state=in.getInt();check(state==a.block(x,bottom+dy,z)&&state==b.block(x,bottom+dy,z),"native complete states");
            }
        }
    }
    private static ChunkNbtDocument document(ChunkPos at,WorldChunk chunk){
        var doc=ChunkNbtDocument.createFull(at,chunk.minY()>>4);
        for(int y=chunk.minY()>>4;y<chunk.maxYExclusive()>>4;y++)
            doc=doc.withSection(chunk.copySectionPalettes(ChunkSectionNbt.create(y),R.blockStates(),R.biomes()));
        var tags=new LinkedHashMap<String,Tag>(doc.tag().children());
        var maps=new LinkedHashMap<String,Tag>();for(var k:MAPS)maps.put(k.name(),new LongArrayTag(chunk.heightWords(k)));
        tags.put("Heightmaps",new CompoundTag(maps));
        return doc.withTag(new CompoundTag(tags));
    }
    private static WorldChunk cold(Path dir,ChunkPos at,WorldChunk chunk)throws Exception{
        var doc=document(at,chunk);var raw=doc.bytes();
        try(var region=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        ChunkNbtDocument disk;
        try(var f=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){disk=ChunkNbtDocument.readFrom(f,at).orElseThrow();}
        check(Arrays.equals(raw,disk.bytes()),"physical stored NBT is unchanged");
        var re=SavedChunkFeed.decodeStockForLighting(disk,new SavedChunkFeed.Dimension(chunk.minY(),chunk.sectionCount(),true)).world();
        var maps=(CompoundTag)disk.tag().children().get("Heightmaps");
        for(var k:MAPS){
            var w=((LongArrayTag)maps.children().get(k.name())).value();
            check(Arrays.equals(w,chunk.heightWords(k)),"native packed heightmap in cold NBT "+k);
            // Stock decoder loads only four live maps. Restore the two
            // already-verified saved WG receipts for this test continuation.
            if(k==WORLD_SURFACE_WG||k==OCEAN_FLOOR_WG)re.setHeightWords(k,w);
            else check(Arrays.equals(w,re.heightWords(k)),"production stock cold live map "+k);
        }
        for(int i=0;i<chunk.sectionCount();i++)check(chunk.counts(i).equals(re.counts(i)),"cold section counts");
        for(int y=chunk.minY();y<chunk.maxYExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            check(re.block(x,y,z)==chunk.block(x,y,z),"cold native state");
        return re;
    }
    private static void customFallback(){
        var props=PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true)));
        var c=new WorldChunk(0,2,props);c.setBlock(1,3,1,1);
        var zero=new BitStorage(6,256);
        for(var k:MAPS)c.setHeightWords(k,zero.words());
        // An explicitly rebound stock-like custom palette must retain the old
        // scalar owner, rather than skipping on the same live mask.
        check(c.setBlock(1,3,1,PROPS.stateCount())==1,"existing custom state replacement");
        check(c.height(WORLD_SURFACE,1,1)==4&&c.height(MOTION_BLOCKING_NO_LEAVES,1,1)==4&&c.height(WORLD_SURFACE_WG,1,1)==0,
                "non-stock scalar branch remains unchanged");
    }
    public static void main(String[] args)throws Exception{
        var in=source();int cases=in.getInt();check(cases==3,"native dimensions");
        int edits=0,same=0,clear=0,full=0,partial=0,noop=0,scan=0,cold=0,snapshots=0;long states=0;
        var dir=Files.createTempDirectory("stock-grouped-live-height");
        try{
            for(int test=0;test<cases;test++){
                int bottom=in.getInt(),sections=in.getInt();var a=fresh(bottom,sections);var b=fresh(bottom,sections);
                snapshot(in,a,b);snapshots++;states+=sections*4096L;
                for(int phase=0;phase<3;phase++){
                    int count=in.getInt();
                    for(int j=0;j<count;j++){
                        int x=in.getInt(),y=in.getInt(),z=in.getInt(),st=in.getInt(),old=in.getInt(),read=in.getInt();
                        int need=0;for(var k:MAPS)if((k.mask()&MASK)!=0&&a.height(k,x,z)==y+1)need|=k.mask();
                        check(a.setBlock(x,y,z,st)==old&&b.setBlockScalarHeights(x,y,z,st)==old,"native old state");
                        check(a.block(x,y,z)==read&&b.block(x,y,z)==read,"native canonical read");
                        for(var k:MAPS){int v=in.getInt();check(a.height(k,x,z)==v&&b.height(k,x,z)==v,"native per-edit map "+k+" at "+x+","+y+","+z);}
                        if(old<0)noop++;
                        else{
                            int m=PROPS.heightMask(st)&MASK,was=PROPS.heightMask(old)&MASK;
                            if(m==was)same++;else if(m==0){clear++;if(Integer.bitCount(need)>1)scan++;}
                            else if(m==MASK)full++;else partial++;
                        }
                        edits++;
                    }
                    snapshot(in,a,b);snapshots++;states+=sections*4096L;
                    a=cold(dir,new ChunkPos(-33+test,63+phase),a);cold++;
                }
            }
            customFallback();
            check(!in.hasRemaining()&&edits==13056&&cold==9&&snapshots==12&&same>0&&clear>0&&full>0&&partial>0&&scan>0&&noop>0,"native grouped path coverage");
            System.out.printf("%d native edits: same mask %d, empty mask %d (%d multi-map scans), all counted %d, mixed %d, no-op %d; %d packed snapshots, %d complete state reads, %d cold physical stock bodies%n",
                    edits,same,clear,scan,full,partial,noop,snapshots,states,cold);
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

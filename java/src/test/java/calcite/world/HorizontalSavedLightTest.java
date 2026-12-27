package calcite.world;

import calcite.wire.NbtCodec.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/** CAL-1820's nibble proof on actual saved and packet-visible layers. */
public final class HorizontalSavedLightTest {
    private static final int SIZE=NibbleLayer.SIZE, BYTES=NibbleLayer.BYTE_SIZE;
    private static final int[] SPOTS={SIZE,0,1,255,256,2049,4095};
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-16,4,true);
    private static final int[] SECTIONS={0,1,-1,2};
    private static final int[] START={3,9,0,12};
    private static final Field SLICES=field("slices"), DENSE=field("bytes"), SPARSE=field("sparse");
    private static Field field(String name) {
        try {var f=NibbleLayer.class.getDeclaredField(name);f.setAccessible(true);return f;}
        catch(ReflectiveOperationException missing){throw new AssertionError("missing compact storage "+name,missing);}
    }

    public static void main(String[] args)throws Exception{
        // The actual stock dimension light owners and generation registry use
        // the very same table; no per-dimension table reconstruction.
        var table=LightStates.vanilla26_4_1();
        var own=LiveChunkLighting.class.getDeclaredField("lighting");own.setAccessible(true);
        var states=WorldLighting.class.getDeclaredField("states");states.setAccessible(true);
        var skyOwner=new LiveChunkLighting(DIM);
        var darkOwner=new LiveChunkLighting(new SavedChunkFeed.Dimension(0,16,false));
        if(states.get(own.get(skyOwner))!=table||states.get(own.get(darkOwner))!=table
                ||GeneratedBlockRegistry.stock().lighting()!=table)
            throw new AssertionError("stock light state table is not shared");
        System.out.println("CAL-1820: actual two dimension owners and generated stock registry share one immutable light table");
        Path dir=Files.createTempDirectory("horizontal-saved-light");
        try{
            int cases=0;
            var expected=new ArrayList<byte[][]>();
            var raw=new ArrayList<byte[]>();
            try(var region=AnvilRegionFile.open(dir,0,0,true)){
                // Same 28 cases as native test/cal_1820.calx, with four
                // independently present sky/block sections and one odd nibble.
                for(int spot:SPOTS)for(boolean sky:List.of(true,false))for(boolean upper:List.of(true,false)){
                    byte[][] layers=new byte[4][];
                    int changed=(sky?0:2)+(upper?1:0);
                    var doc=ChunkNbtDocument.createFull(new ChunkPos(cases++,0),-1);
                    for(int i=0;i<4;i++){
                        layers[i]=layer(START[i],i==changed?spot:SIZE);
                        doc=doc.withSection(ChunkSectionNbt.create(SECTIONS[i]).withLight(i<2,NibbleLayer.fromBytes(layers[i])));
                    }
                    var tags=new LinkedHashMap<>(doc.tag().children());
                    tags.put("isLightOn",new ByteTag((byte)1));
                    doc=doc.withTag(new CompoundTag(tags));
                    raw.add(doc.bytes());
                    doc.writeTo(region,AnvilCompression.DEFLATE,20+cases);
                    expected.add(layers);
                }
            }
            Path file=dir.resolve("r.0.0.mca");
            byte[] before=Files.readAllBytes(file);
            var feed=SavedChunkFeed.vanilla(dir,DIM,(pos,tag)->Optional.empty());
            int compact=0,sparse=0,dense=0;
            for(int i=0;i<cases;i++){
                var at=new ChunkPos(i,0);
                var loaded=feed.readLoaded(at).orElseThrow();
                var data=expected.get(i);
                byte[][] payloads=loaded(loaded);
                for(int j=0;j<4;j++){
                    NibbleLayer stored=readLayer(loaded,j);
                    exact(stored,data[j]);
                    byte[] row=(byte[])SLICES.get(stored),body=(byte[])DENSE.get(stored);
                    if(evenByBlock(data[j])){
                        require(row!=null&&row.length==16&&body==null,"uniform payload did not compact");
                        compact++;
                    }else{
                        require(row==null,"odd nibble falsely admitted as uniform");
                        if (SPARSE.get(stored)!=null) {
                            require(body==null,"sparse image kept a dense duplicate");
                            sparse++;
                        } else {
                            require(body!=null&&body.length==BYTES,"odd layer payload missing");
                            dense++;
                        }
                    }
                    require(Arrays.equals(payloads[j],data[j]),"packet payload mismatch");
                }
                require(Arrays.equals(raw.get(i),loaded.originalDocument().bytes()),"decoded saved document changed");
            }
            require(compact==88&&sparse==20&&dense==4,"native case coverage differs");
            require(Arrays.equals(before,Files.readAllBytes(file)),"read-only feed changed disk");
            // Exercise mutation, copy isolation, sky-repeat, dirty zero,
            // and write/reopen through the actual loaded column's light image.
            var first=feed.readLoaded(new ChunkPos(0,0)).orElseThrow();
            NibbleLayer original=readLayer(first,0),copy=original.copy();
            byte[] changed=original.toBytes();
            Arrays.fill(changed,3*128,4*128,(byte)0x44);
            copy.setSlice(3,4);exact(copy,changed);
            require(DENSE.get(copy)==null,"slice mutation expanded dense storage");
            copy.set(1,9);changed[0]=(byte)((changed[0]&15)|0x90);exact(copy,changed);
            require(DENSE.get(copy)!=null&&SLICES.get(copy)==null,"odd voxel failed to materialize");
            exact(original,expected.getFirst()[0]);
            NibbleLayer zero=readLayer(first,2).repeatFirst();
            require(!zero.isEmpty()&&!zero.hasLight(),"explicit zero repeated first plane became absent");
            NibbleLayer sliced=readLayer(first,2).copy();
            for(int y=0;y<16;y++)sliced.setSlice(y,0);
            require(!sliced.hasLight()&&!sliced.isEmpty(),"written all-zero planes became absent");
            var doc=first.originalDocument();
            doc=doc.withSection(doc.section(SECTIONS[0]).orElseThrow().withLight(true,copy));
            doc=doc.withSection(doc.section(SECTIONS[2]).orElseThrow().withLight(false,sliced));
            try(var region=AnvilRegionFile.open(dir,0,0,true)){
                doc.writeTo(region,AnvilCompression.DEFLATE,101);
            }
            var cold=feed.readLoaded(new ChunkPos(0,0)).orElseThrow();
            exact(readLayer(cold,0),changed);
            require(!readLayer(cold,2).isEmpty()&&!readLayer(cold,2).hasLight(),"saved explicit zero lost");
            require(Arrays.equals(loaded(cold)[0],changed)&&Arrays.equals(loaded(cold)[2],new byte[BYTES]),"cold packet differs");
            // The sibling in the same MCA remains byte-exact.
            try(var region=AnvilRegionFile.openReadOnly(dir,0,0)){
                require(Arrays.equals(region.read(new ChunkPos(1,0)).orElseThrow(),raw.get(1)),"neighbor changed");
            }
            System.out.println("HorizontalSavedLightTest: 28 native cases, 88 horizontal + 20 sparse + 4 dense physical layers, 458752 voxel reads; exact packets and cold mutation");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static byte[] layer(int from,int odd){
        var data=new byte[BYTES];
        for(int y=0;y<16;y++)Arrays.fill(data,y*128,(y+1)*128,(byte)((from+y)%16*17));
        if(odd<SIZE)data[odd/2]^=(odd%2==0?1:16);
        return data;
    }
    private static int voxel(byte[] data,int i){return (data[i/2] >>> ((i&1)*4))&15;}
    private static boolean evenByBlock(byte[] data){
        for(int i=0;i<SIZE;i++)if(voxel(data,i)!=voxel(data,i&~255))return false;
        return true;
    }
    private static NibbleLayer readLayer(SavedChunkFeed.LoadedChunk loaded,int i){
        return (i<2?loaded.sky():loaded.block()).get(SECTIONS[i]+2);
    }
    private static byte[][] loaded(SavedChunkFeed.LoadedChunk loaded){
        var light=loaded.packet().light();
        return new byte[][]{light.sky().get(0),light.sky().get(1),light.block().get(0),light.block().get(1)};
    }
    private static void exact(NibbleLayer layer,byte[] data){
        require(Arrays.equals(layer.toBytes(),data),"encoded light differs");
        for(int i=0;i<SIZE;i++)require(layer.get(i)==voxel(data,i),"wrong nibble "+i);
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}

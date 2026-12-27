package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.LightSectionTopology.Section;

import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/** Native SlicedLight and CAL-3084's compacted physical save-only layer. */
public final class SparseSavedLightTest {
    private static final int BYTES=NibbleLayer.BYTE_SIZE,SIZE=NibbleLayer.SIZE;
    private static final Field SPARSE=field(NibbleLayer.class,"sparse"),DENSE=field(NibbleLayer.class,"bytes");
    private static Field field(Class<?> type,String name){
        try{var f=type.getDeclaredField(name);f.setAccessible(true);return f;}
        catch(ReflectiveOperationException missing){throw new AssertionError("missing compact storage "+name,missing);}
    }

    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("calcite-sparse-saved-light");
        try{
            int cases=0,sparseCount=0,denseCount=0;
            var expected=new ArrayList<byte[]>();
            try(var file=AnvilRegionFile.open(dir,0,0,true)){
                // 1..16 mixed Y planes, with different omitted rows each time,
                // exercises the native threshold and every packed row rank.
                for(int mixed=1;mixed<=16;mixed++)for(int start:List.of(0,7)){
                    var raw=sample(mixed,start);
                    var pos=new ChunkPos(cases++,0);
                    var doc=ChunkNbtDocument.createFull(pos,-1)
                            .withSection(ChunkSectionNbt.create(-1).withLight(false,NibbleLayer.fromBytes(raw)));
                    var tags=new LinkedHashMap<>(doc.tag().children());
                    tags.put("isLightOn",new ByteTag((byte)1));
                    doc.withTag(new CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,cases);
                    expected.add(raw);
                }
            }
            var feed=SavedChunkFeed.vanilla(dir,new SavedChunkFeed.Dimension(-16,1,false),(pos,tag)->Optional.empty());
            for(int i=0;i<cases;i++){
                var at=new ChunkPos(i,0);
                var raw=expected.get(i);
                var loaded=feed.readLoaded(at).orElseThrow();
                var layer=loaded.block().get(1);
                exact(layer,raw);
                require(Arrays.equals(loaded.packet().light().block().getFirst(),raw),"packet light changed");
                int[] masks=masks(raw);
                if(Integer.bitCount(masks[0]|masks[1])>=2){
                    Object compact=SPARSE.get(layer);
                    inspect(compact,masks,raw);
                    require(DENSE.get(layer)==null,"compact payload also kept dense bytes");
                    var copy=layer.copy();
                    require(SPARSE.get(copy)==compact,"immutable sparse image not shared");
                    byte[] changed=raw.clone();changed[0]=(byte)((changed[0]&0xf0)|0x06);
                    copy.set(0,6);
                    exact(copy,changed);exact(layer,raw);
                    require(SPARSE.get(copy)==null&&DENSE.get(copy)!=null,"mutating a shared image did not detach");
                    var repeat=layer.repeatFirst();
                    byte[] repeated=new byte[BYTES];
                    for(int atByte=0;atByte<BYTES;atByte+=128)System.arraycopy(raw,0,repeated,atByte,128);
                    exact(repeat,repeated);
                    sparseCount++;
                }else{
                    require(SPARSE.get(layer)==null&&((byte[])DENSE.get(layer)).length==BYTES,"native cutoff ignored");
                    denseCount++;
                }
            }
            require(sparseCount==28&&denseCount==4,"mixed-plane coverage");
            ownerDeparture();
            System.out.println("SparseSavedLightTest: 32 physical layers, 28 sparse + 4 dense; exact packed masks, immutable copies, packet, repeat and save-only withdrawal");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static void ownerDeparture()throws Exception{
        var store=new BlockLightLayerStore();
        var stay=new ChunkPos(0,0);
        var gone=new ChunkPos(1,0);
        var source=new Section(1,4,0);
        var adjacent=new Section(0,4,0);
        var p=new BlockPos(15,72,8);
        store.setHere(stay,true);store.setHere(gone,true);
        store.updateSectionStatus(source,false);
        store.setStoredLevel(p,14);
        store.publish();
        var live=store.visibleLayer(adjacent).orElseThrow();
        byte[] raw=live.toBytes();
        require(DENSE.get(live)!=null&&SPARSE.get(live)==null,"fixture did not mutate dense layer");
        store.setHere(gone,false);
        store.updateSectionStatus(source,true,true);
        store.publish();
        require(store.visibleLevel(p)==0&&store.dataForPacket(adjacent).isEmpty(),"saved-only became externally visible");
        var saved=store.dataForSave(adjacent).orElseThrow();
        inspect(SPARSE.get(saved),masks(raw),raw);
        require(((byte[])field(SPARSE.get(saved).getClass(),"data").get(SPARSE.get(saved))).length==128,
                "15 empty rows retained unnecessarily");
        exact(saved,raw);exact(live,raw);
        var copy=saved.copy();copy.set(0,7);
        exact(store.dataForSave(adjacent).orElseThrow(),raw);
        store.setHere(stay,false);
        require(store.dataForSave(adjacent).isEmpty(),"retained layer survived its owner");
    }

    private static byte[] sample(int mixed,int start){
        var bytes=new byte[BYTES];
        for(int y=0;y<16;y++){
            int which=(y-start+16)&15;
            if(which<mixed){
                for(int i=0;i<128;i++)bytes[y*128+i]=(byte)(i*17+which*13);
            }else if((which&1)!=0)Arrays.fill(bytes,y*128,(y+1)*128,(byte)0xff);
        }
        return bytes;
    }
    private static int[] masks(byte[] raw){
        int zero=0,full=0;
        for(int y=0;y<16;y++){
            boolean z=true,f=true;
            for(int i=y*128;i<(y+1)*128;i++){z&=raw[i]==0;f&=raw[i]==-1;}
            if(z)zero|=1<<y;else if(f)full|=1<<y;
        }
        return new int[]{zero,full};
    }
    private static void inspect(Object sparse,int[] masks,byte[] raw)throws Exception{
        require(sparse!=null,"expected omitted native rows");
        Class<?> type=sparse.getClass();
        require(field(type,"zeroMask").getInt(sparse)==masks[0]&&field(type,"fullMask").getInt(sparse)==masks[1],"wrong native row mask");
        byte[] data=(byte[])field(type,"data").get(sparse);
        int at=0;
        for(int y=0;y<16;y++)if(((masks[0]|masks[1])&(1<<y))==0){
            require(Arrays.equals(data,at,at+128,raw,y*128,y*128+128),"mixed row order differs");
            at+=128;
        }
        require(at==data.length,"packed image length");
    }
    private static void exact(NibbleLayer layer,byte[] raw){
        require(Arrays.equals(layer.toBytes(),raw),"expanded image differs");
        for(int i=0;i<SIZE;i++)
            require(layer.get(i)==((raw[i>>>1]>>>((i&1)*4))&15),"wrong nibble at "+i);
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}

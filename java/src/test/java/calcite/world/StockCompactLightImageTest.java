package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native compact/expand and mutable Layer witnesses; same held
 * light snapshots and physical cold packet bytes with the original owner. */
public final class StockCompactLightImageTest {
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void bytes(byte[] a,byte[] b){check(Arrays.equals(a,b),"bytes differ "+a.length+" / "+b.length);}
    static int[] row(BufferedReader in)throws IOException{
        return Arrays.stream(in.readLine().split(" ")).mapToInt(Integer::parseInt).toArray();
    }
    static int number(BufferedReader in)throws IOException{return Integer.parseInt(in.readLine());}
    static byte[] image(BufferedReader in)throws IOException{
        byte[] raw=new byte[number(in)];for(int i=0;i<raw.length;i++)raw[i]=(byte)number(in);return raw;
    }
    static void nativeImage(byte[] bytes,int[] expect){
        var s=NibbleLayer.Snapshot.raw(bytes);
        eq(s.form().ordinal(),expect[0]);eq(s.storedBytes(),expect[1]);eq(s.zeroMask(),expect[2]);eq(s.fullMask(),expect[3]);
        byte[] out=s.copyBytes();bytes(out,bytes);
        if(out.length>0){out[0]^=127;bytes(s.copyBytes(),bytes);}
    }
    static void nativeExact()throws Exception{
        int rawBytes=0,layerBytes=0;
        try(var resource=Objects.requireNonNull(StockCompactLightImageTest.class.getResourceAsStream("native-compact-light-image.tsv.gz"));
            var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(resource),StandardCharsets.US_ASCII))){
            for(int p=0;p<24;p++){
                eq(number(in),p);int[] skyType=row(in),blockType=row(in);
                byte[] sm=image(in),bm=image(in),es=image(in),eb=image(in),sky=image(in),block=image(in);
                nativeImage(sky,skyType);nativeImage(block,blockType);rawBytes+=sky.length+block.length;
                var light=new ChunkPacket.Light(sm,bm,es,eb,List.of(sky),List.of(block));
                eq(light.retainedPayloadBytes(),skyType[1]+blockType[1]);
                byte[] original=new ChunkPacket.LightUpdate(new ChunkPos(-33,p),light).encode();
                // All four masks and each raw payload remain defensive copies.
                var decoded=ChunkPacket.LightUpdate.decode(original).light();
                bytes(decoded.skyMask(),sm);bytes(decoded.blockMask(),bm);bytes(decoded.emptySkyMask(),es);bytes(decoded.emptyBlockMask(),eb);
                bytes(decoded.sky().getFirst(),sky);bytes(decoded.block().getFirst(),block);
                sm[0]^=7;bm[0]^=7;es[0]^=7;eb[0]^=7;
                if(sky.length>0)sky[0]^=7;if(block.length>0)block[0]^=7;
                decoded.skyMask()[0]^=7;if(decoded.block().getFirst().length>0)decoded.block().getFirst()[0]^=7;
                bytes(new ChunkPacket.LightUpdate(new ChunkPos(-33,p),light).encode(),original);
                bytes(new ChunkPacket.LightUpdate(new ChunkPos(-33,p),decoded).encode(),original);
                // Raw independent/legacy mask lengths are not normalized.
                if(p!=0)try{light.sections(new BitSet(),new BitSet());throw new AssertionError("inconsistent mask accepted");}
                catch(IllegalArgumentException expected){}
                if(p>=4){
                    int empty=number(in);byte[] initial=image(in);layerBytes+=initial.length;
                    var owner=NibbleLayer.fromBytes(initial);eq(owner.isEmpty(),empty!=0);
                    var frozen=owner.packetSnapshot();bytes(frozen.copyBytes(),initial);
                    owner.set(0,3);owner.set(4095,11);
                    eq(owner.isEmpty(),number(in)!=0);byte[] edited=image(in);layerBytes+=edited.length;
                    bytes(owner.packetSnapshot().copyBytes(),edited);bytes(frozen.copyBytes(),initial);
                }
            }
            var empty=new NibbleLayer(0);eq(empty.isEmpty(),number(in)!=0);byte[] raw=image(in);layerBytes+=raw.length;
            bytes(empty.packetSnapshot().copyBytes(),raw);eq(in.readLine(),null);
        }
        eq(rawBytes,86050);eq(layerBytes,83968);
        System.out.println("48 actual native compact images, "+rawBytes+" raw bytes; 41 mutable Layer images, "+layerBytes+" bytes exact");
    }
    static byte[] dense(int seed){
        byte[] b=new byte[2048];for(int i=0;i<b.length;i++)b[i]=(byte)(i*13+(i>>7)*7+seed);return b;
    }
    static byte[] sparse(int seed){
        byte[] out=new byte[2048];Arrays.fill(out,1024,2048,(byte)255);
        byte[] b=dense(seed);System.arraycopy(b,0,out,640,256);return out;
    }
    static byte[] horizontal(){
        byte[] out=new byte[2048];for(int y=0;y<16;y++)Arrays.fill(out,y<<7,(y+1)<<7,(byte)(y*17));return out;
    }
    static void immutable()throws Exception{
        var sky=new ArrayList<NibbleLayer>(Arrays.asList(null,new NibbleLayer(0),NibbleLayer.fromBytes(new byte[2048]),
                new NibbleLayer(15),NibbleLayer.fromBytes(horizontal()),NibbleLayer.fromBytes(sparse(3)),NibbleLayer.fromBytes(dense(5))));
        var block=new ArrayList<NibbleLayer>(Arrays.asList(new NibbleLayer(0),null,new NibbleLayer(2),NibbleLayer.fromBytes(sparse(8)),
                null,NibbleLayer.fromBytes(dense(9)),NibbleLayer.fromBytes(new byte[2048])));
        var full=ChunkPacket.Light.fromLayers(sky,block);
        bytes(full.skyMask(),new byte[]{124});bytes(full.emptySkyMask(),new byte[]{2});
        bytes(full.blockMask(),new byte[]{108});bytes(full.emptyBlockMask(),new byte[]{1});
        eq(full.retainedPayloadBytes(),16+2*256+2*2048);
        var wantSky=new BitSet();wantSky.set(1);wantSky.set(2);wantSky.set(5);
        var wantBlock=new BitSet();wantBlock.set(0);wantBlock.set(3);wantBlock.set(6);
        var part=full.sections(wantSky,wantBlock);
        bytes(part.skyMask(),new byte[]{36});bytes(part.emptySkyMask(),new byte[]{2});
        bytes(part.blockMask(),new byte[]{72});bytes(part.emptyBlockMask(),new byte[]{1});
        eq(part.retainedPayloadBytes(),2*256);
        var at=new ChunkPos(-33,32);
        byte[] frozen=new ChunkPacket.LightUpdate(at,full).encode(),selected=new ChunkPacket.LightUpdate(at,part).encode();
        for(var layer:sky)if(layer!=null){layer.set(0,1);layer.fillWith(13);}
        for(var layer:block)if(layer!=null){layer.set(1,15);layer.fillWith(0);}
        sky.clear();block.clear();wantSky.clear();wantBlock.clear();
        for(byte[] data:full.sky())data[0]^=127; for(byte[] data:part.block())data[0]^=127;
        full.skyMask()[0]^=127;part.emptyBlockMask()[0]^=127;
        bytes(new ChunkPacket.LightUpdate(at,full).encode(),frozen);bytes(new ChunkPacket.LightUpdate(at,part).encode(),selected);
        // At the maximum legal span the last present and empty bits and
        // explicit zero image remain independent, and oversize stays refused.
        var tall=new ArrayList<NibbleLayer>(Collections.nCopies(256,null));tall.set(255,new NibbleLayer(15));tall.set(254,new NibbleLayer(0));
        var big=ChunkPacket.Light.fromLayers(tall,tall);eq(big.skyMask().length,32);eq(big.skyMask()[31]&255,128);
        eq(big.emptySkyMask()[31]&255,64);
        try{ChunkPacket.Light.fromLayers(Collections.nCopies(257,null),Collections.nCopies(257,null));throw new AssertionError("span accepted");}
        catch(IllegalArgumentException expected){}
        try{new ChunkPacket.Light(new byte[33],new byte[0],new byte[0],new byte[0],List.of(),List.of());throw new AssertionError("mask accepted");}
        catch(IllegalArgumentException expected){}
        try{new ChunkPacket.Light(new byte[0],new byte[0],new byte[0],new byte[0],List.of(new byte[2049]),List.of());throw new AssertionError("layer accepted");}
        catch(IllegalArgumentException expected){}
    }
    static ChunkNbtDocument body(ChunkPos at,int dx,int dz){
        var world=new WorldChunk(-64,24,PROPS);
        for(int section=-4;section<=-3;section++){
            var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),1);
            world.restoreSection(section*16,floor,null);
        }
        world.setBlock((dx+2)*3,-26,(dz+2)*3,4926);
        if(dx==0&&dz==0)for(int z=3;z<=11;z++)for(int x=3;x<=11;x++)world.setBlock(x,-19,z,89);
        var out=ChunkNbtDocument.createFull(at,-4);
        for(int sy=-4;sy<20;sy++)out=out.withSection(world.copySectionPalettes(ChunkSectionNbt.create(sy),R.blockStates(),R.biomes()));
        return out;
    }
    static void save(Path dir,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var m=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(m,AnvilCompression.DEFLATE,1);}
    }
    static ChunkNbtDocument read(Path dir,ChunkPos at)throws IOException{
        try(var m=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(m,at).orElseThrow();}
    }
    static void step(MessageDigest hash,LiveChunkLighting.Step step)throws Exception{
        for(var c:step.changes()){hash.update(c.packet().encode());hash.update(c.document().bytes());}
        for(var c:step.lights())hash.update(new ChunkPacket.LightUpdate(c.position(),c.snapshot()).encode());
    }
    static String physical(Path dir)throws Exception{
        var dim=new SavedChunkFeed.Dimension(-64,24,true);var live=new LiveChunkLighting(dim);var c=new ChunkPos(-1,-1);
        var group=new ArrayList<SavedChunkFeed.LoadedChunk>();var hash=MessageDigest.getInstance("SHA-256");
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(c.x()+x,c.z()+z);var d=body(at,x,z);save(dir,d);var reopened=read(dir,at);bytes(d.bytes(),reopened.bytes());
            group.add(SavedChunkFeed.decodeStockForLighting(reopened,dim));
        }
        live.arriveUnlit(group);step(hash,live.finishStep());check(!live.hasReadyLight(),"lit center ready");
        var before=live.packet(c).orElseThrow();var snapshot=before.light();var mask=new BitSet();mask.set(0);mask.set(3);mask.set(25);
        var partial=snapshot.sections(mask,mask);
        byte[] old=before.encode(),oldPart=new ChunkPacket.LightUpdate(c,partial).encode();hash.update(old);hash.update(oldPart);
        var prior=live.snapshot(c).orElseThrow();eq(prior.tag().children().get("isLightOn"),new ByteTag((byte)1));
        save(dir,prior);var cold=read(dir,c);bytes(cold.bytes(),prior.bytes());
        var restored=SavedChunkFeed.decodeStock(cold,dim);
        eq(restored.block().get(3).get(6,6,6),14);
        // The active and cold packet masks have their existing distinct
        // lifetimes, so seal both complete images rather than normalize.
        hash.update(restored.packet().encode());hash.update(cold.bytes());
        var emit=new BlockPos(c.x()*16+15,-26,c.z()*16+8);var neighbor=new BlockPos(emit.x()+1,emit.y(),emit.z());
        live.editBlock(emit,9099);step(hash,live.finishStep());eq(live.lightValue(false,emit),15);eq(live.lightValue(false,neighbor),14);
        // The old complete and filtered images still have their original bytes.
        bytes(before.encode(),old);bytes(new ChunkPacket.LightUpdate(c,partial).encode(),oldPart);
        var edited=live.snapshot(c).orElseThrow();save(dir,edited);var reread=read(dir,c);bytes(reread.bytes(),edited.bytes());
        byte[] editedPacket=live.packet(c).orElseThrow().encode();var afterCold=SavedChunkFeed.decodeStock(reread,dim);
        eq(afterCold.block().get(3).get(15,6,8),15);
        hash.update(editedPacket);hash.update(afterCold.packet().encode());hash.update(reread.bytes());
        live.editBlock(emit,0);step(hash,live.finishStep());check(live.lightValue(false,emit)<15,"emitter removal");
        bytes(before.encode(),old);bytes(new ChunkPacket.LightUpdate(c,partial).encode(),oldPart);
        return HexFormat.of().formatHex(hash.digest());
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0){nativeExact();immutable();}
        var dir=Files.createTempDirectory("stock-compact-light-image");
        try{String digest=physical(dir);
            eq(digest,"a3dfc8fbadf99ae3db7b40f941e8f48637546d39832835be79bdc959a5a56f4a");
            System.out.println("9 cold source columns, held lit/full+filtered snapshots across edits and cold reopen; physical="+digest);}
        finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

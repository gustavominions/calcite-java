package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native Section.write, Chunk.write_sections and biome append
 * bytes; physical cold canonical palettes and public ownership controls. */
public final class NativeSectionAppendTest {
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    record Scene(int id,int bottom,int sections,int registry){}
    record Frame(Scene scene,byte[] raw,byte[] aligned,byte[] biomes){}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    static void same(byte[] a,byte[] b,String what){
        if(!Arrays.equals(a,b)){int at=Arrays.mismatch(a,b);throw new AssertionError(what+" at "+at+" lengths "+a.length+"/"+b.length
                +" bytes "+(at<a.length?(a[at]&255):-1)+"/"+(at<b.length?(b[at]&255):-1));}
    }
    static List<Scene> scenes(){return List.of(new Scene(0,-64,24,68),new Scene(1,0,16,68),new Scene(2,-16,4,68),
            new Scene(3,-2032,254,68),new Scene(4,-64,24,68),new Scene(5,-64,4,512));}
    static final int[] BLOCK_COUNTS={1,2,3,4,5,8,9,16,17,32,33,64,65,128,129,255,256,257},
            BIOME_COUNTS={1,2,3,4,5,8,9,16,17,32,33,64,65,68},
            IDS={0,1,89,4926,16005,16003,294,9099};
    static int blockCount(Scene s,int section){
        return switch(s.id){
            case 0->BLOCK_COUNTS[section%18];case 1->new int[]{17,33,65,127}[section%4];
            case 2->new int[]{2,255,256,257}[section];case 3->section==63?17:section==128?65:section==253?257:1;
            case 4->300+(section%3)*100;default->new int[]{1,17,65,257}[section];
        };
    }
    static int biomeCount(Scene s,int section){
        if(s.id==5)return new int[]{1,17,256,300}[section];
        if(s.id==3)return section%63==0?68:1;
        return BIOME_COUNTS[(section+s.id*3)%14];
    }
    static int blockId(int k){return k<8?IDS[k]:1000+k;}
    static int slot(int i,int count,int section,int id){return i<count?i:(i*17+(i>>2)*13+section*3+id)%count;}
    static WorldChunk body(Scene s,boolean sub4){
        var props=PROPS.withBiomeRegistry(s.registry,42);
        var c=new WorldChunk(s.bottom,s.sections,props);
        for(int section=0;section<s.sections;section++){
            int count=blockCount(s,section),bc=biomeCount(s,section);
            var b=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,props.stateCount(),blockId(count==1?section%8:0));
            var bi=new RuntimePalette(RuntimePalette.Kind.BIOMES,s.registry,42);
            for(int i=0;i<4096;i++){
                int block=blockId(count==1?section%8:slot(i,count,section,s.id));
                if(block!=b.get(i))b.set(i,block);
                int biome=(slot(i,bc,section,s.id)+42)%s.registry;
                if(biome!=bi.get(i))bi.set(i,biome);
            }
            if(sub4&&count>=2&&count<=8){
                var data=b.pack();var keys=data.palette();
                b=RuntimePalette.generatedBlocks(props.stateCount(),keys,keys.length,4,data.data(),true);
                check(b.storageBits()<4,"explicit Sub4 proof");
            }
            c.restoreSection(s.bottom+16*section,b,bi);
        }
        return c;
    }
    static int word(DataInputStream in)throws IOException{return Integer.reverseBytes(in.readInt());}
    static byte[] blob(DataInputStream in)throws IOException{
        int n=word(in);check(n>=0&&n<16*1024*1024,"invalid native blob");byte[] b=in.readNBytes(n);eq(b.length,n);return b;
    }
    static List<Frame> frames()throws IOException{
        try(var raw=Objects.requireNonNull(NativeSectionAppendTest.class.getResourceAsStream("native-section-append.bin.gz"));
            var in=new DataInputStream(new GZIPInputStream(raw))){
            int n=word(in);eq(n,6);var out=new ArrayList<Frame>();
            for(int i=0;i<n;i++){
                var s=new Scene(word(in),word(in),word(in),word(in));eq(s,scenes().get(i));
                out.add(new Frame(s,blob(in),blob(in),blob(in)));
            }
            eq(in.read(),-1);return out;
        }
    }
    static void compare(WorldChunk c,Frame f,String why){
        same(c.writeSections(),f.raw,"raw "+f.scene+" "+why);
        same(c.writePacketSections(),f.aligned,"aligned "+f.scene+" "+why);
        same(c.writeBiomeSections(),f.biomes,"biomes "+f.scene+" "+why);
    }
    static WorldChunk cold(Path root,Frame f,WorldChunk c)throws Exception{
        var s=f.scene;var at=new ChunkPos(-33+s.id,31-s.id);var d=ChunkNbtDocument.createFull(at,s.bottom>>4);
        for(int i=0;i<s.sections;i++){
            var section=c.copySectionPalettes(ChunkSectionNbt.create((s.bottom>>4)+i),R.blockStates(),R.biomes());
            d=d.withSection(section);
        }
        try(var m=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),true)){d.writeTo(m,AnvilCompression.DEFLATE,1);}
        try(var m=AnvilRegionFile.openReadOnly(root,at.regionX(),at.regionZ())){
            var got=ChunkNbtDocument.readFrom(m,at).orElseThrow();same(got.bytes(),d.bytes(),"physical raw document");
            return SavedChunkFeed.decodeStockForLighting(got,new SavedChunkFeed.Dimension(s.bottom,s.sections,true)).world();
        }
    }
    static void hash(MessageDigest digest,RuntimePalette p){
        byte[] a=p.wire(),b=p.wireAligned();digest.update(a);digest.update(b);
        a[0]^=127;b[0]^=127; // writer never lends an owner or cached output buffer
        check(a[0]!=p.wire()[0]&&b[0]!=p.wireAligned()[0],"public palette result aliases");
    }
    static String controls()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        // Detached custom registry and every stale/local width, including
        // duplicate old disk slots, unused named slots and global promotion.
        for(int width=4;width<=8;width++){
            int n=1<<width;int[] keys=new int[n];
            for(int j=0;j<n;j++)keys[j]=j%5==0?69999:j%3==0?1:55000+j;
            var values=new BitStorage(width,4096);
            for(int i=0;i<4096;i++)values.set(i,i% (n/2+1));
            var p=RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,70000,new RuntimePalette.DiskData(keys,values.words()));
            hash(digest,p);p.set(4095,69877);hash(digest,p);p.set(4095,keys[0]);hash(digest,p);
        }
        var global=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,70000,69999);
        for(int i=0;i<4096;i++)global.set(i,60000+i%512);
        hash(digest,global);
        var noise=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,1024,1000);
        for(int i=0;i<64;i++)noise.set(i,500+i%11);
        hash(digest,noise);
        // Actual detached appended properties preserve the original
        // ordinary/packet/biome writer (no new stock registry admission).
        var props=PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true)));
        var c=new WorldChunk(-16,2,props);c.setBlock(0,-16,0,props.stateCount()-1);
        byte[] a=c.writeSections(),b=c.writePacketSections(),bi=c.writeBiomeSections();
        digest.update(a);digest.update(b);digest.update(bi);
        a[0]^=127;b[0]^=127;bi[0]^=127;
        check(a[0]!=c.writeSections()[0]&&b[0]!=c.writePacketSections()[0]&&bi[0]!=c.writeBiomeSections()[0],"chunk output aliases");
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void main(String[] args)throws Exception{
        int sections=0,raw=0,aligned=0,biomes=0;var digest=MessageDigest.getInstance("SHA-256");
        var dir=Files.createTempDirectory("native-section-append");
        try{
            for(var f:frames()){
                var c=body(f.scene,false);compare(c,f,"live");
                if(f.scene.id==0||f.scene.id==2)compare(body(f.scene,true),f,"narrow reference");
                if(f.scene.registry==PROPS.biomeCount())compare(cold(dir,f,c),f,"cold canonical");
                sections+=f.scene.sections;raw+=f.raw.length;aligned+=f.aligned.length;biomes+=f.biomes.length;
                digest.update(f.raw);digest.update(f.aligned);digest.update(f.biomes);
            }
            eq(sections,326);eq(raw,533575);eq(aligned,554727);eq(biomes,164404);
            String nativeHash=HexFormat.of().formatHex(digest.digest()),controlHash=controls();
            eq(nativeHash,"3bbb565e2c65ceba0c3a7c5a7c2563106abb61423c42e836f62f0d43831344be");
            eq(controlHash,"6897244cf0ee4a436294380e55f6ff309249c3983be34f5c0793c2b021e07908");
            System.out.println("6 native chunks, "+sections+" sections, "+raw+" ordinary + "+aligned+" aligned + "+biomes+" biome bytes; 5 physical cold columns, Sub4; native="+nativeHash+" controls="+controlHash);
        }finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

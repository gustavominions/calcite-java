package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Cold old-edge source ownership, including invalid non-edge packed cells.
 * Exact trace is the previous dense Java reader, while the independent
 * LegacyBlendColumn/StockBlendDensity suites retain native scalar witnesses. */
public final class NativeSparseOldEdgesTest {
    private static final NoiseTerrain.Level WORLD=new NoiseTerrain.Level(-64,384);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),DIRT=SurfaceAssets.state("minecraft:dirt"),
            WATER=SurfaceAssets.state("minecraft:water");
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument fixture(int mode){
        var pos=new ChunkPos(mode%4-2,mode/4-2);
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(-5),"max_section",new IntTag(5))));
        fields.put("status",new StringTag(mode%3==0?"minecraft:full":mode%3==1?"minecraft:terrain":"minecraft:noise_biomes"));
        var surface=new BitStorage(9,256);
        for(int c=0;c<256;c++)surface.set(c,70+(c*11+mode)%29);
        if(mode%3!=2)fields.put("Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE_WG",new LongArrayTag(
                mode%3==0||mode%2==0?surface.words():new long[1]))));
        doc=doc.withTag(new CompoundTag(fields));
        int plains=R.biomes().decode(new StringTag("minecraft:plains")),ocean=R.biomes().decode(new StringTag("minecraft:ocean"));
        for(int sy=-4;sy<20;sy++){
            var sec=ChunkSectionNbt.create(sy);
            var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes().size(),plains);
            if(sy%2==0)for(int i=0;i<64;i+=3)biome.set(i,ocean);
            if(sy!=-2){
                var b=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int yy=sy*16+y,h=10+Math.floorMod(x*7+z*3+mode,25);
                    // Every edge has an independently varied real surface;
                    // mixed interiors exercise small/local/global disk widths.
                    int id=yy<h?STONE:yy==h?DIRT:yy<=35?WATER:0;
                    if(x>0&&x<15&&z>0&&z<15&&sy==0)
                        id=1+Math.floorMod(x+16*z+256*y,mode%3==0?3:mode%3==1?17:310);
                    b.set(x,y,z,id);
                }
                sec=sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),b);
            }
            doc=doc.withSection(sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes(),biome));
        }
        return doc;
    }
    private static ChunkNbtDocument cold(Path folder,ChunkNbtDocument doc)throws Exception{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
        try(var file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
            var raw=file.read(p).orElseThrow();check(Arrays.equals(raw,doc.bytes()),"cold physical source changed");return ChunkNbtDocument.read(raw);
        }
    }
    private static void refusal(Path folder,ChunkNbtDocument doc,String expected)throws Exception{
        var saved=cold(folder,doc);
        try{new LegacyTerrainBlender.Region(List.of(saved),WORLD).at(saved.position());throw new AssertionError("lost existing refusal");}
        catch(IllegalArgumentException invalid){check(invalid.getMessage().contains(expected),"unexpected rejection: "+invalid);}
    }
    private static void refusals(Path folder,ChunkNbtDocument doc)throws Exception{
        // The invalid index lies only in the interior at (9, 8, 9);
        // none of the 16 native edge columns can observe it.
        var sample=doc.section(0).orElseThrow();var sec=new LinkedHashMap<>(sample.tag().children());
        var blocks=new LinkedHashMap<>(((CompoundTag)sec.get("block_states")).children());
        int count=((ListTag)blocks.get("palette")).elements().size(),bits=Math.max(4,32-Integer.numberOfLeadingZeros(count-1));
        check(count<(1<<bits),"invalid test palette must have a spare slot");
        var storage=new BitStorage(bits,4096,((LongArrayTag)blocks.get("data")).value());
        storage.set((8<<8)|(9<<4)|9,(1<<bits)-1);blocks.put("data",new LongArrayTag(storage.words()));sec.put("block_states",new CompoundTag(blocks));
        refusal(folder,doc.withSection(new ChunkSectionNbt(new CompoundTag(sec))),"past the palette's end");
        var list=new ArrayList<>(((ListTag)doc.tag().children().get("sections")).elements());list.add(sample.tag());
        refusal(folder,with(doc,"sections",new ListTag(10,list)),"duplicate saved chunk section");
        sec.put("block_states",new IntTag(1));
        refusal(folder,doc.withSection(new ChunkSectionNbt(new CompoundTag(sec))),"must be a compound");
    }
    private static String trace(List<ChunkNbtDocument> docs)throws Exception{
        var hash=MessageDigest.getInstance("SHA-256");
        var r=new LegacyTerrainBlender.Region(docs,WORLD);
        try(var out=new DataOutputStream(new java.security.DigestOutputStream(OutputStream.nullOutputStream(),hash))){
            for(int cx=-2;cx<=2;cx++)for(int cz=-2;cz<=1;cz++){
                var b=r.at(new ChunkPos(cx,cz));
                for(int x=cx*16;x<=cx*16+16;x+=4)for(int z=cz*16;z<=cz*16+16;z+=4){
                    out.writeInt(Float.floatToRawIntBits(b.alpha(x,z)));out.writeInt(Float.floatToRawIntBits(b.offset(x,z)));
                    for(int y=-80;y<80;y+=8)out.writeInt(Float.floatToRawIntBits(b.density(x,y,z,.17f)));
                    for(int y=-20;y<20;y++)out.writeUTF(Objects.toString(b.biome(x>>2,y,z>>2),""));
                }
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }
    private static long run(List<ChunkNbtDocument> docs,int repeats){
        long f=0;
        for(int i=0;i<repeats;i++){
            var r=new LegacyTerrainBlender.Region(docs,WORLD);
            var b=r.at(new ChunkPos(0,0));
            f+=Float.floatToRawIntBits(b.offset(0,0))+Float.floatToRawIntBits(b.density(0,0,0,.17f));
        }
        return f;
    }
    public static void main(String[] args)throws Exception{
        var folder=Files.createTempDirectory("native-sparse-old-edges");
        try{
            var docs=new ArrayList<ChunkNbtDocument>();
            for(int i=0;i<12;i++)docs.add(cold(folder,fixture(i)));
            if(args.length==1&&args[0].equals("bench")){
                var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
                long warm=run(docs,6),a=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
                long f=run(docs,24),elapsed=System.nanoTime()-start;cpu=bean.getCurrentThreadCpuTime()-cpu;a=bean.getCurrentThreadAllocatedBytes()-a;
                check(f==4*warm,"unstable old-edge input");System.out.printf("elapsed_ns=%d cpu_ns=%d allocated_bytes=%d sum=%d%n",elapsed,cpu,a,f);
            }else{
                String digest=trace(docs);System.out.println("sparse edge trace "+digest);
                check(digest.equals("28a78a2b6b0e4bbafe75aebb1954ddeb4007cafacf890bfac63ef8045d477db0"),"old dense reader trace changed");
                refusals(folder,docs.getFirst());
                System.out.println("12 old cold sources, 20 targets, 500 quart-edge samples, 10,000 densities / 20,000 biomes; all 3 malformed controls refused");
            }
        }finally{try(var files=Files.walk(folder)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

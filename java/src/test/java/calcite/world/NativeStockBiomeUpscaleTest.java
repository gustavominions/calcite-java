package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual retained vanilla quart palettes → fresh stock terrain handoff and saved biome retrogen. */
public final class NativeStockBiomeUpscaleTest {
    private static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static RuntimePalette.DiskData disk(ByteBuffer in){
        int[] ids=new int[in.getInt()];for(int i=0;i<ids.length;i++)ids[i]=in.getInt();
        int n=in.getInt();long[] w=n==0?null:new long[n];if(w!=null)for(int i=0;i<n;i++)w[i]=in.getLong();
        return new RuntimePalette.DiskData(ids,w);
    }
    private static void same(RuntimePalette.DiskData a,RuntimePalette.DiskData b,String label){check(Arrays.equals(a.palette(),b.palette())&&Arrays.equals(a.data(),b.data()),label+" native packed palette");}
    private static ChunkNbtDocument roundTrip(Path dir,ChunkNbtDocument doc)throws Exception{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,17);}
        try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),false)){return ChunkNbtDocument.readFrom(file,p).orElseThrow();}
    }
    public static void main(String[] args)throws Exception{
        byte[] bytes;
        if(args.length==1)bytes=Files.readAllBytes(Path.of(args[0]));
        else if(args.length==0){
            try(var zip=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockBiomeUpscaleTest.class.getResourceAsStream("stock-biome-upscale-native.bin.gz")))){bytes=zip.readAllBytes();}
        }else throw new IllegalArgumentException("optional raw native fixture");
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals("9346516bc9b35a5ab0e460229bafd1391ff4f849326265c3c9f0eeba908f767e"),"native fixture identity");
        var in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);int cases=in.getInt();
        var dig=MessageDigest.getInstance("SHA-256");int sectionCount=0,uniform=0,mixed=0,cold=0,firstMismatch=0;
        long states=0,wireBytes=0,sourceQuarts=0;
        Path dir=Files.createTempDirectory("stock-native-biome-upscale");
        try{
            for(int k=0;k<cases;k++){
                int id=in.getInt();var pos=new ChunkPos(in.getInt(),in.getInt());int lo=in.getInt(),height=in.getInt(),sections=height/16;long seed=in.getLong();
                check(in.getInt()==REG.size(),"stock registry");
                Map<ChunkPos,List<RuntimePalette>> q=new LinkedHashMap<>();
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var ps=new ArrayList<RuntimePalette>();
                    for(int s=0;s<sections;s++){
                        int first=in.getInt();var p=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.size(),first);
                        for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)p.set(x,y,z,x==0&&y==0&&z==0?first:in.getInt());
                        ps.add(p);
                    }
                    q.put(new ChunkPos(pos.x()+dx,pos.z()+dz),List.copyOf(ps));
                }
                if(id<6){
                    String preset=id==3?"nether":id==4?"end":"overworld";
                    Object source=switch(id){
                        case 0->Map.of("type","minecraft:fixed","biome","minecraft:plains");
                        case 4->Map.of("type","minecraft:the_end");
                        case 5->Map.of("type","minecraft:checkerboard","biomes",List.of("minecraft:frozen_ocean","minecraft:eroded_badlands","minecraft:snowy_slopes","minecraft:plains","minecraft:desert","minecraft:swamp","minecraft:frozen_peaks"),"scale",1L);
                        default->Map.of("type","minecraft:multi_noise","preset","minecraft:"+preset);
                    };
                    var resolver=ClimateBiomeSource.read(source).resolver(new ClimateRouter(preset,seed));
                    for(var entry:q.entrySet()){
                        var actual=resolver.quartPalettes(entry.getKey(),lo,height);
                        for(int s=0;s<sections;s++)for(int n=0;n<64;n++){
                            check(actual.get(s).get(n)==entry.getValue().get(s).get(n),"actual native source quart "+id);sourceQuarts++;
                        }
                        // Use the actual Java generation owner's quarts after independent native comparison.
                        entry.setValue(actual);
                    }
                }
                var expected=new ArrayList<RuntimePalette.DiskData>();var wire=new ByteArrayOutputStream();
                for(int s=0;s<sections;s++){
                    byte[] w=new byte[in.getInt()];in.get(w);wire.write(w);expected.add(disk(in));
                    uniform+=w[0]==0?1:0;mixed+=w[0]!=0?1:0;wireBytes+=w.length;
                }
                dig.update(wire.toByteArray());
                if(id==13){
                    // Native upscale_single_chunk: same physical already-lit biome-only migration.
                    var doc=ChunkNbtDocument.createFull(pos,lo>>4);
                    for(int s=0;s<sections;s++)doc=doc.withSection(ChunkSectionNbt.create((lo>>4)+s)
                            .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG,q.get(pos).get(s)));
                    var root=new LinkedHashMap<>(doc.tag().children());
                    root.put("status",new StringTag("minecraft:noise_biomes"));root.put("isLightOn",new ByteTag((byte)1));
                    root.put("retrogen",new CompoundTag(Map.of("target_status",new StringTag("full"),
                            "statuses_to_rerun",new ListTag(8,List.of(new StringTag("biomes"))))));
                    var saved=roundTrip(dir,doc.withTag(new CompoundTag(root)));
                    var complete=LegacyBiomeRetrogen.finish(saved,new SavedChunkFeed.Dimension(lo,sections,true),seed).orElseThrow();
                    var restored=roundTrip(dir,complete);cold++;
                    check(!restored.tag().children().containsKey("retrogen"),"terminal retrogen");
                    for(int s=0;s<sections;s++){
                        var section=restored.section((lo>>4)+s).orElseThrow();
                        check(section.palette(RuntimePalette.Kind.NOISE_BIOMES,REG).isEmpty(),"retrogen noise removal");
                        same(section.palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow().pack(),expected.get(s),id+"/"+s);
                    }
                }else{
                    var level=new NoiseTerrain.Level(lo,height);
                    // Real stock generation for native Overworld/Nether sources. Other rows isolate the
                    // exact ordinary pre-light handoff from unrelated density work.
                    var body=id==1||id==3?TerrainHandoff.assemble(pos,new NoiseTerrain(id==3?"nether":"overworld",seed).chunk(pos.x(),pos.z(),level),seed,q)
                            :TerrainHandoff.assembleFlat(pos,level,new int[]{1},seed,q,PROPS);
                    byte[] actual=body.column().writeBiomeSections();
                    check(Arrays.equals(actual,wire.toByteArray()),"native generated live biome sections "+id+" byte "+Arrays.mismatch(actual,wire.toByteArray()));
                    var physical=ChunkNbtDocument.createFull(pos,lo>>4);
                    for(int s=0;s<sections;s++){
                        var section=body.storageSection((lo>>4)+s,GeneratedBlockRegistry.stock(),true);
                        var actualPalette=section.palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                        var nativePalette=RuntimePalette.unpack(RuntimePalette.Kind.BIOMES,REG.size(),expected.get(s));
                        same(actualPalette.pack(),expected.get(s),id+"/"+s);
                        if(q.get(pos).get(s).get(0)!=nativePalette.get(0))firstMismatch++;
                        for(int n=0;n<4096;n++)check(body.column().biome(n&15,lo+s*16+(n>>8),(n>>4)&15)==nativePalette.get(n),"native cell");
                        physical=physical.withSection(section);
                    }
                    if(id==1||id==3||id==5||id==10||id==11){
                        var restored=roundTrip(dir,physical);cold++;
                        for(int s=0;s<sections;s++)same(restored.section((lo>>4)+s).orElseThrow().palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow().pack(),expected.get(s),"cold "+id+"/"+s);
                    }
                }
                sectionCount+=sections;states+=(long)sections*4096;
                System.out.printf("native biome profile %d: %d full sections, %d wire bytes%n",id,sections,wire.size());
            }
            String sha=HexFormat.of().formatHex(dig.digest());
            check(!in.hasRemaining()&&cases==14&&sectionCount==180&&states==737280&&uniform==106&&mixed==74&&firstMismatch==20&&cold==6&&wireBytes==122895
                    &&sourceQuarts==73728&&sha.equals("a5c361984942b94f6b3326d48bc30fc580b2098d6e67b4709140ed4eed56eb32"),"native fixture coverage");
            System.out.printf("%d native columns, %d sections, %d actual source quarts, %d block biomes, %d uniform/%d mixed, %d first-quart mismatch, %d cold MCA, %d native wire bytes, sha256 %s%n",cases,sectionCount,sourceQuarts,states,uniform,mixed,firstMismatch,cold,wireBytes,sha);
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

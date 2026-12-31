package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.RetainedStockScatteredTest.*;
import static calcite.world.RetainedVillageGapsTest.outerFullTemplate;

/** Physical saved roots fed to the native Worker saved terrain job, with the direct ordinary Java save owner. */
public final class NativeStockBiomeOnlyRetrogenWorkerTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final long SEED=20261110L;
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static int biome(String name){return BIOMES.decode(new StringTag("minecraft:"+name));}
    private static ChunkPos at(int profile){return new ChunkPos(-45+profile*17,37-profile*11);}
    private static boolean hasNoise(int p,int s){
        return p==0&&(s==0||s==4||s==17)||p==1&&(s==0||s==23)||p==2&&(s%5==1);
    }
    private static boolean hasDense(int p,int s){return (p!=2||s%4!=2)&&!(p==4&&s==7);}
    private static ChunkNbtDocument source(int p)throws IOException{
        var doc=outerFullTemplate(at(p),"minecraft:plains");
        var sections=new ArrayList<Tag>();
        for(int s=0;s<24;s++){
            if(p==5&&s==7)continue;
            var section=doc.section(s-4).orElseThrow();
            if(hasDense(p,s)){
                var dense=new RuntimePalette(RuntimePalette.Kind.BIOMES,BIOMES.size(),biome("desert"));
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    dense.set(x,y,z,biome((x+y+z+s+p)%3==0?"savanna":"desert"));
                section=section.withPalette(RuntimePalette.Kind.BIOMES,BIOMES,dense);
            }else section=section.withPalette(RuntimePalette.Kind.BIOMES,BIOMES,null);
            if(hasNoise(p,s)){
                var noise=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES.size(),biome("forest"));
                for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)
                    noise.set(x,y,z,biome((x*5+y*7+z*11+s+p)%3==0?"ice_caves":"forest"));
                section=section.withPalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES,noise);
            }
            sections.add(section.tag());
        }
        doc=with(doc,"sections",new ListTag(10,sections));
        doc=with(doc,"status",new StringTag("minecraft:noise_biomes"));
        doc=with(doc,"isLightOn",new ByteTag((byte)1));
        return with(doc,"retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:full"),
                "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"))))));
    }
    private static List<byte[]> fixtureInputs()throws IOException{
        var out=new ArrayList<byte[]>();
        var resource=NativeStockBiomeOnlyRetrogenWorkerTest.class.getResourceAsStream("stock-biome-only-worker-inputs.zip");
        if(resource==null){
            for(int p=0;p<6;p++)out.add(source(p).bytes());
            return List.copyOf(out);
        }
        try(var zip=new java.util.zip.ZipInputStream(resource)){
            for(int p=0;p<6;p++){
                var e=zip.getNextEntry();
                check(e!=null&&e.getName().equals("profile-"+p+".nbt"),"physical root fixture order");
                byte[] body=zip.readNBytes((1<<20)+1);
                check(body.length<=1<<20,"bounded physical source");
                out.add(body);
            }
            check(zip.getNextEntry()==null,"extra fixture roots");
        }
        return List.copyOf(out);
    }

    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--prepare")){
            Path dir=Path.of(args[1]);Files.createDirectories(dir);
            var all=new ByteArrayOutputStream();
            var fixtures=fixtureInputs();
            for(int p=0;p<6;p++){byte[] raw=fixtures.get(p);Files.write(dir.resolve("profile-"+p+".nbt"),raw);all.write(raw);}
            System.out.println("native physical input SHA "+sha(all.toByteArray()));return;
        }
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");
        byte[] nativeRaw,coldRaw;
        if(args.length==2){nativeRaw=Files.readAllBytes(Path.of(args[0]));coldRaw=Files.readAllBytes(Path.of(args[1]));}
        else if(args.length==0){
            try(var in=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockBiomeOnlyRetrogenWorkerTest.class.getResourceAsStream("stock-biome-only-worker-native.bin.gz")))){nativeRaw=in.readAllBytes();}
            try(var in=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockBiomeOnlyRetrogenWorkerTest.class.getResourceAsStream("stock-biome-only-cold-native.bin.gz")))){coldRaw=in.readAllBytes();}
        }else throw new IllegalArgumentException("optional actual native Worker and native cold transcripts");
        check(sha(nativeRaw).equals("42daec3d73bacd0684652f4bda44fff159436a3261156b38f82309ba853f58b6"),"actual pinned native Worker receipt");
        var input=ByteBuffer.wrap(nativeRaw).order(ByteOrder.LITTLE_ENDIAN);
        check(sha(coldRaw).equals("f3a50859d0d75c485e324ef47aaf487632ce80e140143545154359c7c4dd64c2"),"actual native cold receipt");
        var coldInput=ByteBuffer.wrap(coldRaw).order(ByteOrder.LITTLE_ENDIAN);var fixtures=fixtureInputs();
        Path dir=Path.of(env);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carver=CarverAssets.open(dir.resolve("carvers.json.gz"));var facts=dir.resolve("features.gz");
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var root=Files.createTempDirectory("native-biome-only-worker");
        try{
            SavedWorldStartTest.setUp(root);settings(root,SEED,"minecraft:plains");
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            int physical=0,changedGapCells=0,retainedCells=0,sections=0,wireBytes=0;
            var all=new ByteArrayOutputStream();
            for(int p=0;p<6;p++){
                byte[] rawFixture=fixtures.get(p);var original=ChunkNbtDocument.read(rawFixture);all.write(rawFixture);
                check(source(p).tag().equals(original.tag()),"actual procedural physical source "+p);
                check(input.getInt()==p&&input.getInt()==original.position().x()&&input.getInt()==original.position().z(),"actual native worker source identity "+p);
                int n=input.getInt();
                check(coldInput.getInt()==p&&coldInput.getInt()==original.position().x()&&coldInput.getInt()==original.position().z()
                        &&coldInput.getInt()==n,"actual native cold owner identity "+p);
                var expected=new ArrayList<RuntimePalette.DiskData>();var wire=new ByteArrayOutputStream();
                for(int s=0;s<n;s++){
                    // Consume the transient native Worker representation separately;
                    // physical saved packets come from native unpack of its disk palette.
                    byte[] transientWire=new byte[input.getInt()];input.get(transientWire);
                    byte[] coldWire=new byte[coldInput.getInt()];coldInput.get(coldWire);wire.write(coldWire);
                    int[] keys=new int[input.getInt()];for(int i=0;i<keys.length;i++)keys[i]=input.getInt();
                    long[] words=new long[input.getInt()];for(int i=0;i<words.length;i++)words[i]=input.getLong();
                    expected.add(new RuntimePalette.DiskData(keys,words.length==0?null:words));
                }
                check(n==(p==5?0:24),"actual native Worker upscaled owner "+p);
                write(folder,original);
                if(p==5){
                    check(LegacyBiomeRetrogen.finish(original,BOUNDS,SEED).isEmpty(),"unproved no-noise partial promoted");
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                        try{disk(owner,gen).load(original.position(),new AtomicBoolean(true));throw new AssertionError("partial physical biome owner published");}
                        catch(IOException expectedRefusal){}
                    }
                    check(Arrays.equals(read(folder,original.position()),original.bytes()),"refused physical row changed");continue;
                }
                var complete=LegacyBiomeRetrogen.finish(original,BOUNDS,SEED).orElseThrow();
                var beforeBlocks=SavedTerrainColumns.blocks(original,new NoiseTerrain.Level(-64,384));
                check(Arrays.equals(beforeBlocks,SavedTerrainColumns.blocks(complete,new NoiseTerrain.Level(-64,384))),"stored terrain changed "+p);
                check(Objects.equals(original.tag().children().get("Heightmaps"),complete.tag().children().get("Heightmaps")),"saved heightmaps changed");
                check(!complete.tag().children().containsKey("retrogen"),"retrogen marker kept");
                for(int s=0;s<24;s++){
                    var after=complete.section(s-4).orElseThrow();
                    check(after.palette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES).isEmpty(),"noise remained");
                    var dense=after.palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
                    var old=original.section(s-4).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES);
                    var packed=dense.pack();var nativePacked=expected.get(s);
                    check(Arrays.equals(packed.palette(),nativePacked.palette())&&Arrays.equals(packed.data(),nativePacked.data()),"native disk biome palette/profile "+p+"/"+s);
                    if(p==3||p==4){
                        if(old.isPresent())for(int i=0;i<4096;i++){check(dense.get(i)==old.orElseThrow().get(i),"saved dense biome changed");retainedCells++;}
                        else for(int i=0;i<4096;i++)check(dense.get(i)==biome("plains"),"native parsed plains default changed");
                    }
                    else if(!hasNoise(p,s)&&old.isPresent()){for(int i=0;i<4096;i++)if(dense.get(i)!=old.orElseThrow().get(i))changedGapCells++;}
                    sections++;
                }
                byte[] saved,packet;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var result=disk(owner,gen).load(original.position(),new AtomicBoolean(true)).orElseThrow();
                    saved=result.document().bytes();packet=result.packet().encode();
                    check(Arrays.equals(read(folder,original.position()),complete.bytes()),"actual physical save differs");
                    check(Arrays.equals(SavedChunkFeed.decodeStock(result.document(),BOUNDS).world().writeBiomeSections(),wire.toByteArray()),"actual native live biome packet/profile "+p);
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var result=disk(owner,gen).load(original.position()).orElseThrow();
                    check(Arrays.equals(result.document().bytes(),saved)&&Arrays.equals(result.packet().encode(),packet),"cold full/packet mismatch");
                }
                physical++;wireBytes+=wire.size();
            }
            check(sha(all.toByteArray()).equals("75cc15fbdfed0a69206dc9c1cd42095e39ea571c580edca7394127a45a7d21fc"),"physical native input identity");
            check(!input.hasRemaining()&&!coldInput.hasRemaining()&&physical==5&&sections==120&&retainedCells==192512&&changedGapCells>0,"actual native coverage");
            System.out.printf("native Worker: %d physical FULL saves/cold packets, %d sections, %d changed gap cells, %d retained dense cells, %d exact cold biome wire bytes; input %s native %s cold %s%n",
                    physical,sections,changedGapCells,retainedCells,wireBytes,sha(all.toByteArray()),sha(nativeRaw),sha(coldRaw));
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}

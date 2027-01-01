package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** The actual native horizontal volume reservoir and the whole existing
 * stronghold ring/start owner, no new generation or placement admission. */
public final class NativeStockHorizontalBiomeTest {
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static final Field LAST,BOUNDS;
    static{
        try{
            LAST=ClimateBiomeSource.Resolver.class.getDeclaredField("last");LAST.setAccessible(true);
            BOUNDS=LAST.getType().getDeclaredField("lo");BOUNDS.setAccessible(true);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private static void check(boolean b,String label){if(!b)throw new AssertionError(label);}
    private static void eq(Object a,Object b,String label){if(!Objects.equals(a,b))throw new AssertionError(label+": "+a+" != "+b);}
    private static int id(String name){return REG.decode(new StringTag(name));}
    private static int leaf(ClimateBiomeSource.Resolver resolver,IdentityHashMap<long[],Integer> ids)throws Exception{
        Object node=LAST.get(resolver);return node==null?-1:ids.get((long[])BOUNDS.get(node));
    }
    private static IdentityHashMap<long[],Integer> ids(ClimateBiomeSource source){
        var result=new IdentityHashMap<long[],Integer>();for(var p:source.points())result.put(p.lo(),result.size());return result;
    }
    static Set<String> preferred(){return Set.copyOf(ClimateRouter.biomeTag("minecraft:stronghold_biased_to"));}
    private static Set<String> choices(int mode){
        if(mode==0)return preferred();
        if(mode==2)return Set.of();
        if(mode==3)return Set.of("minecraft:the_void");
        var out=new HashSet<String>();for(int i=0;i<REG.size();i++)out.add(((StringTag)REG.encode(i)).value());return Set.copyOf(out);
    }
    private static ClimateBiomeSource source(String preset){
        return ClimateBiomeSource.read(Map.of("type","multi_noise","preset",preset.equals("nether")?"nether":"overworld"));
    }
    private static void search()throws Exception{
        int handled=0,declined=0,scalarNative=0,follow=0;
        ClimateBiomeSource.Resolver batch=null,scalar=null;StockHorizontalBiome plane=null;IdentityHashMap<long[],Integer> ids=null;
        try(var in=Objects.requireNonNull(NativeStockHorizontalBiomeTest.class.getResourceAsStream("native-stock-horizontal-biome.tsv"));
            var reader=new BufferedReader(new InputStreamReader(in))){
            for(String line;(line=reader.readLine())!=null;){
                var row=line.split("\t");String preset=row[1];long seed=Long.parseLong(row[2]);
                if(row[0].equals("initial")){
                    var source=source(preset);ids=ids(source);var climate=new ClimateRouter(preset,seed);
                    batch=source.resolver(climate);scalar=source.resolver(new ClimateRouter(preset,seed));plane=new StockHorizontalBiome(climate);
                    int expected=Integer.parseInt(row[3]),last=Integer.parseInt(row[4]);
                    eq(expected,id(batch.biomeAtQuart(17,-3,-20)),"initial biome");
                    eq(expected,id(scalar.biomeAtQuart(17,-3,-20)),"scalar initial biome");eq(last,leaf(batch,ids),"initial leaf");continue;
                }
                check(batch!=null&&scalar!=null&&plane!=null&&ids!=null,"initial row");
                int turn=Integer.parseInt(row[3]),x=Integer.parseInt(row[4]),y=Integer.parseInt(row[5]),z=Integer.parseInt(row[6]);
                int r=Integer.parseInt(row[7]),mode=Integer.parseInt(row[8]);boolean nativeHandled=row[9].equals("1");
                int fx=Integer.parseInt(row[10]),fz=Integer.parseInt(row[11]),prior=Integer.parseInt(row[12]),last=Integer.parseInt(row[13]);
                long next=Long.parseLong(row[14]);int following=Integer.parseInt(row[15]),followingLeaf=Integer.parseInt(row[16]);
                var allowed=choices(mode);var rng=new WorldgenRandom.Legacy(seed+turn*37L);var old=new WorldgenRandom.Legacy(seed+turn*37L);
                String label=preset+"/"+seed+"/"+turn;
                eq(prior,leaf(batch,ids),label+" prior");eq(prior,leaf(scalar,ids),label+" scalar prior");
                var actual=plane.pick(batch,x,y,z,r,allowed,rng);
                boolean want=nativeHandled&&!preset.equals("nether");
                eq(want,actual.handled(),label+" stock admission");
                StockHorizontalBiome.Point expected=fx==Integer.MIN_VALUE?null:new StockHorizontalBiome.Point(fx,fz);
                if(nativeHandled){
                    var oldPoint=StockHorizontalBiome.scalar(scalar,x,y,z,r,allowed,old);
                    var newPoint=actual.handled()?actual.point():StockHorizontalBiome.scalar(batch,x,y,z,r,allowed,rng);
                    eq(expected,oldPoint,label+" native scalar pick");eq(expected,newPoint,label+" native plane pick");
                    if(actual.handled())handled++;else scalarNative++;
                }else{eq(prior,leaf(batch,ids),label+" decline last");declined++;}
                eq(next,rng.nextLong(),label+" actual next RNG");eq(next,old.nextLong(),label+" scalar next RNG");
                eq(last,leaf(batch,ids),label+" last leaf");eq(last,leaf(scalar,ids),label+" scalar leaf");
                eq(following,id(batch.biomeAtQuart(18+turn,-2,-18-turn)),label+" following point");
                eq(following,id(scalar.biomeAtQuart(18+turn,-2,-18-turn)),label+" following scalar");
                eq(followingLeaf,leaf(batch,ids),label+" following leaf");eq(followingLeaf,leaf(scalar,ids),label+" following scalar leaf");
                follow++;
            }
        }
        check(handled>0&&declined>0&&follow==64,"horizontal witness coverage");
        // All refusals are before any sample, reservoir draw or leaf update.
        var s=source("overworld");var c=new ClimateRouter("overworld",42);var r=s.resolver(c);
        var f=new StockHorizontalBiome(c);var seed=new WorldgenRandom.Legacy(42);var old=new WorldgenRandom.Legacy(42);
        r.biomeAtQuart(1,2,3);int before=leaf(r,ids(s));
        check(!f.pick(r,30_000_000,0,0,112,preferred(),seed).handled(),"outside world refused");
        check(!f.pick(r,0,400,0,112,preferred(),seed).handled(),"outside stock height refused");
        check(!f.pick(r,0,0,0,512,preferred(),seed).handled(),"oversized plane refused");
        check(!f.pick(r,0,0,0,112,Set.of("fixture:unknown"),seed).handled(),"unknown stock name refused");
        check(!f.pick(s.resolver(new ClimateRouter("overworld",42)),0,0,0,112,preferred(),seed).handled(),"foreign owner refused");
        eq(before,leaf(r,ids(s)),"refusal leaf");eq(old.nextLong(),seed.nextLong(),"refusal RNG");
        System.out.println("native horizontal reservoir: "+handled+" exact stock planes, "+scalarNative+" native-handled scalar fallbacks, "+declined+" native declines, "+follow+" next-RNG/last/follow receipts plus unchanged stock refusals");
    }
    private static Object ringField(Object owner,String name)throws Exception{
        var field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);
    }
    private static void rings(Path assets)throws Exception{
        byte[] nativeRaw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(NativeStockHorizontalBiomeTest.class.getResourceAsStream("native-stock-horizontal-rings.bin.gz")))){nativeRaw=in.readAllBytes();}
        var buffer=ByteBuffer.wrap(nativeRaw).order(ByteOrder.LITTLE_ENDIAN);
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=StructureAssets.open(assets.resolve("structures.json.gz"),bundle);
        var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));var pools=JigsawPools.openStock(bundle);
        var templates=StockStructureTemplates.open(bundle);var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));
        var root=Files.createTempDirectory("stock-horizontal-rings");
        int count=0,pieces=0;
        try{
            for(String preset:List.of("overworld","large_biomes")){
                var source=source(preset);var placements=new StructurePlacements(structures,preset,42,source).withNativeHorizontalPlane();
                var entry=placements.concentricSets().stream().filter(e->e.name().equals("minecraft:strongholds")).findFirst().orElseThrow();
                var positions=placements.ringPositions(entry);int n=buffer.getInt();eq(n,positions.size(),preset+" ring count");
                for(int i=0;i<n;i++){
                    eq(new ChunkPos(buffer.getInt(),buffer.getInt()),positions.get(i),preset+" ring "+i);count++;
                }
                byte[] raw=new byte[buffer.getInt()];buffer.get(raw);
                var nativeStart=(CompoundTag)NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag();
                var at=positions.getFirst();
                // Actual ordinary stock noise cohort, scalar resolver, Ring jobs
                // before any terrain. Compare its entire completed cache to the
                // independent native witness and its eventual physical start.
                var cohort=FreshStockDecoration.withStructures(at,preset,42,new NoiseTerrain.Level(-64,384),source,
                        surfaces,carvers,assets.resolve("features.gz"),structures,pools,templates);
                cohort.stageCpuRings();
                for(int i=0;i<n;i++)check(cohort.hasPendingStage()&&cohort.nextDecoration()==null&&cohort.advance(),"missing ring stage "+i);
                eq(0,cohort.generatedTerrainSteps(),"ring search must not advance terrain");
                var stagedStarts=(StructureStarts)ringField(ringField(cohort,"structureCheck"),"starts");
                var stagedPlacements=(StructurePlacements)ringField(stagedStarts,"placement");
                check(((Map<?,?>)ringField(stagedPlacements,"ringLocations")).containsKey(entry.name()),"missing completed staged rings");
                eq(positions,stagedPlacements.ringPositions(stagedPlacements.concentricSets().getFirst()),preset+" staged native rings");
                var staged=stagedStarts.startsAt(at.x(),at.z()).stream().filter(v->v.id().equals("minecraft:stronghold")).findFirst().orElseThrow();
                eq(nativeStart,staged.tag(),preset+" staged native structure start");
                var starts=new StructureStarts(surfaces,structures,placements,42,preset,new NoiseTerrain.Level(-64,384),source,pools)
                        .startsAt(at.x(),at.z());
                var start=starts.stream().filter(v->v.id().equals("minecraft:stronghold")).findFirst().orElseThrow();
                eq(nativeStart,start.tag(),preset+" actual native structure start");
                pieces+=start.pieces().size();
                var tag=new CompoundTag(Map.of("starts",StructureStarts.keyedTags(List.of(staged)),"References",new CompoundTag(Map.of())));
                var doc=ChunkNbtDocument.createStructureStarts(at,-4,24,tag);
                Path folder=Files.createDirectory(root.resolve(preset));
                try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
                try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                    var cold=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                    check(Arrays.equals(doc.bytes(),cold.bytes()),preset+" cold starts bytes");
                    eq(nativeStart,((CompoundTag)((CompoundTag)cold.tag().children().get("structures")).children().get("starts")).children().get("minecraft:stronghold"),preset+" native cold start");
                }
            }
            check(!buffer.hasRemaining()&&count==256&&pieces>0,"native rings extent");
            System.out.println("native complete stronghold rings: "+count+" ordered positions, "+pieces+" native pieces, two actual cold physical STRUCTURE_STARTS documents");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        search();
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        rings(Path.of(path));
    }
}

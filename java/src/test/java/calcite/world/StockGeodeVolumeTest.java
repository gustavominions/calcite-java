package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native volume bytes, ordered active geode writes and full natural saved output. */
public final class StockGeodeVolumeTest {
    private static final String BIOME="minecraft:forest";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static final int BUD=SurfaceAssets.state("minecraft:budding_amethyst");
    private static final int AIR=FeatureRegion.AIR,STONE=SurfaceAssets.state("minecraft:stone"),
            WATER=SurfaceAssets.state("minecraft:water"),BEDROCK=SurfaceAssets.state("minecraft:bedrock");
    private record Assets(Path root,FeatureFacts facts,SurfaceAssets surface,GeodeDecoration stock,GeodeDecoration scalar){}
    private record Cut(int mode,long seed,int cx,int cz,Pos origin,List<NoiseTerrain.Chunk> terrain){}
    private record Result(boolean placed,long tail,int buds,int scheduled,String states,String marks){}
    private record Scene(FeatureRegion world,List<FeatureRegion.Chunk> bodies){}
    private static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    private static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private static MessageDigest digest()throws Exception{return MessageDigest.getInstance("SHA-256");}
    private static String sha(byte[] bytes)throws Exception{return hex(digest().digest(bytes));}
    private static void word(MessageDigest d,int v){d.update((byte)v);d.update((byte)(v>>>8));d.update((byte)(v>>>16));d.update((byte)(v>>>24));}
    private static void wide(MessageDigest d,long v){word(d,(int)v);word(d,(int)(v>>>32));}
    private static Assets assets(Path root)throws IOException{
        var facts=FeatureFacts.open(root.resolve("features.gz"));var raw=SurfaceAssets.map(facts.definition("feature","minecraft:amethyst_geode"));
        var providers=new FeatureProviders(facts,new FeaturePredicates(facts,new CarverProviders.Bounds(0,64,0)));
        return new Assets(root,facts,SurfaceAssets.open(root.resolve("surface.json.gz")),new GeodeDecoration(raw,providers,facts),
                new GeodeDecoration(new LinkedHashMap<>(raw),providers,facts));
    }
    private static TerrainNoise geodeNoise(long seed){
        return TerrainNoise.normal(new WorldgenRandom.Legacy(seed),
                new TerrainNoise.NormalParameters(1,-4,1,TerrainNoise.Normalization.LEGACY,List.of(1.0)),false);
    }
    private static int volume(String[] f)throws Exception{
        int scene=Integer.parseInt(f[1]),x=Integer.parseInt(f[3]),y=Integer.parseInt(f[4]),z=Integer.parseInt(f[5]),
                nx=Integer.parseInt(f[6]),ny=Integer.parseInt(f[7]),nz=Integer.parseInt(f[8]),n=Integer.parseInt(f[9]);
        var noise=geodeNoise(Long.parseLong(f[2]));
        var points=List.of(new Pos(x+5,y+6,z+6),new Pos(x+4,y+6,z+7),new Pos(x+8,y+7,z+5),new Pos(x+6,y+8,z+7)).subList(0,n);
        var offsets=List.of(1,2,1,2).subList(0,n);
        double adjustment=(double)n/6,fill=1/Math.sqrt(1.7),inner=1/Math.sqrt(2.2+adjustment),
                middle=1/Math.sqrt(3.2+adjustment),outer=1/Math.sqrt(4.2+adjustment);
        var values=new float[nx*ny*nz];
        new FeatureNoiseColumn(noise).box(x,y,z,nx,ny,nz,values);
        var vd=digest();
        for(int iz=0;iz<nz;iz++)for(int ix=0;ix<nx;ix++)for(int iy=0;iy<ny;iy++){
            float v=values[(iz*nx+ix)*ny+iy];
            check(Float.floatToRawIntBits(v)==Float.floatToRawIntBits(noise.sample(x+ix,y+iy,z+iz)),"point/volume noise "+scene+" "+ix+"/"+iy+"/"+iz);
            word(vd,Float.floatToRawIntBits(v));
        }
        check(hex(vd.digest()).equals(f[11]),"native actual f32 volume "+scene);
        var classified=GeodeVolume.classify(x,y,z,nx,ny,nz,points,offsets,values,.05,outer,middle,inner,fill);
        check(classified.count()==Integer.parseInt(f[10])&&sha(classified.kinds()).equals(f[12]),"native classified shell kinds "+scene);
        var active=GeodeVolume.pack(nx,ny,classified,values,.05);var ad=digest();int previous=-1;
        for(int i=0;i<active.ranks().length;i++){
            int rank=active.ranks()[i];check(rank>previous,"native z/y/x order");previous=rank;
            word(ad,x+rank%nx);word(ad,y+rank/nx%ny);word(ad,z+rank/nx/ny);ad.update(active.kinds()[i]);wide(ad,Double.doubleToRawLongBits(active.offsets()[i]));
        }
        check(hex(ad.digest()).equals(f[13]),"native active coordinates/kinds/raw f64 offsets "+scene);
        return values.length;
    }
    private static Cut cut(int mode){
        long seed=mode*-77051L+42;
        int cx=mode%2==0?-3:2,cz=mode%3==0?-4:5;
        var origin=new Pos(cx*16+(mode%2==0?0:15),24,cz*16+(mode%2==0?15:0));
        var terrain=new ArrayList<NoiseTerrain.Chunk>();
        for(int ci=0;ci<9;ci++){
            int bx=(cx-1+ci%3)*16,bz=(cz-1+ci/3)*16;var states=new int[16384];int[] floor=new int[256],surface=new int[256];
            Arrays.fill(floor,64);Arrays.fill(surface,64);
            for(int i=0;i<states.length;i++){
                int x=bx+i%16,y=i/256,z=bz+i/16%16;
                states[i]=mode%4==3&&y>origin.y()?AIR:mode%4==2&&(x-origin.x())%5==0?WATER:
                        mode%4==1&&(z-origin.z())%7==0?BEDROCK:STONE;
            }
            terrain.add(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(4,List.<Integer>of())));
        }
        return new Cut(mode,seed,cx,cz,origin,List.copyOf(terrain));
    }
    private static Scene scene(Assets a,Cut cut,boolean narrow){
        var bodies=new ArrayList<FeatureRegion.Chunk>();
        for(var base:cut.terrain)bodies.add(narrow?FeatureRegion.Chunk.freshStock(base):new FeatureRegion.Chunk(base));
        return new Scene(FeatureRegion.withRetainedBiomes(cut.cx,cut.cz,a.facts,bodies,cut.seed,(x,y,z)->BIOME,a.surface,0,64),bodies);
    }
    private static Result result(Scene scene,boolean placed,long tail)throws Exception{
        var sd=digest();var md=digest();int buds=0,scheduled=0;
        for(var c:scene.bodies){
            for(int state:c.denseCopy()){word(sd,state);if(state==BUD)buds++;}
            for(var section:c.post){word(md,section.size());for(int m:section)word(md,m);}
            for(var queue:List.of(c.blocksScheduled,c.fluidsScheduled)){word(md,queue.size());for(var t:queue.values()){
                word(md,t.kind());word(md,t.pos().x());word(md,t.pos().y());word(md,t.pos().z());word(md,t.priority());}}
            scheduled+=c.fluidsScheduled.size();
        }
        return new Result(placed,tail,buds,scheduled,hex(sd.digest()),hex(md.digest()));
    }
    private static Result place(Assets a,Cut cut,boolean candidate)throws Exception{
        var s=scene(a,cut,candidate);
        var owner=candidate?a.stock:a.scalar;int total=33*33*33,remaining=(1<<20)-total;
        check(owner.volumeOwner(s.world,cut.origin,33,total)==candidate,"stock/inline eligibility");
        var rng=WorldgenRandom.xoroshiro(cut.seed);
        boolean made=owner.place(s.world,rng,cut.origin);long tail=rng.nextLong();
        if(made)check(s.world.canFitPlacementSteps(remaining)&&!s.world.canFitPlacementSteps(remaining+1),"same full grid expansion budget");
        else check(s.world.canFitPlacementSteps(1<<20),"invalid point early return before budget");
        return result(s,made,tail);
    }
    private static void gateControls(Assets a){
        var c=cut(0);int total=33*33*33;var origin=c.origin;
        var fresh=scene(a,c,true);
        check(!a.stock.volumeOwner(fresh.world,origin.move(31_000_000,0,0),33,total),"unusual coordinate uses scalar");
        check(!a.stock.volumeOwner(fresh.world,origin,65,total),"oversized box uses scalar");
        check(!a.stock.volumeOwner(scene(a,c,true).world.withSharedReadOnly(),origin,33,total),"shared body uses scalar");
        check(!a.stock.volumeOwner(scene(a,c,true).world.withBelowZeroWrites(),origin,33,total),"limited write body uses scalar");
        var held=scene(a,c,true);held.bodies.getFirst().imposter=true;
        check(!a.stock.volumeOwner(held.world,origin,33,total),"imposter body uses scalar");
        var wide=scene(a,c,true);wide.bodies.getFirst().wide=true;
        check(!a.stock.volumeOwner(wide.world,origin,33,total),"wide body uses scalar");
    }
    private static void budgetControl(Assets a){
        var c=cut(0);var scene=scene(a,c,true);
        for(int left=1<<20;left>1;left--)scene.world.placementStep();
        check(!a.stock.volumeOwner(scene.world,c.origin,33,33*33*33),"insufficient budget must retain scalar failure");
        var random=WorldgenRandom.xoroshiro(c.seed);boolean refused=false;
        try{a.stock.place(scene.world,random,c.origin);}catch(IllegalArgumentException e){refused=e.getMessage().equals("feature region expansion budget exhausted");}
        check(refused,"original expansion fence");
    }
    private static byte[] resource(Path folder,String name)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolve(name));
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockGeodeVolumeTest.class.getResourceAsStream("/calcite/world/stock-geode-volume-"+(name.equals("../native.log")?"native.tsv.gz":"native.nbt.gz"))))){
            return in.readAllBytes();
        }
    }
    private static void physical(Assets a,Path folder,String[] f)throws Exception{
        var at=new ChunkPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]));byte[] raw=resource(folder,"geode/raw.nbt");
        check(raw.length==Integer.parseInt(f[3])&&sha(raw).equals(f[4]),"native full identity");
        if(folder!=null)try(var file=AnvilRegionFile.openReadOnly(folder.resolve("geode/region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,file.read(at).orElseThrow()),"actual native cold raw geode");
        }
        Path jar=a.root.resolve("server-26.4.1.jar");
        var gen=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false,false,null),"minecraft:overworld",a.surface,
                CarverAssets.open(a.root.resolve("carvers.json.gz")),a.root.resolve("features.gz"),
                new StockWorldGeneration.Structures(StructureAssets.open(a.root.resolve("structures.json.gz"),jar),JigsawPools.openStock(jar),StockStructureTemplates.open(jar)));
        var cohort=gen.begin(at);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-geode-volume-");
        try{
            try(var file=AnvilRegionFile.open(disk,at.regionX(),at.regionZ(),true)){full.document().writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(disk,at.regionX(),at.regionZ())){
                byte[] java=file.read(at).orElseThrow();check(Arrays.equals(java,full.document().bytes()),"actual Java cold raw geode");
                if(folder!=null)Files.write(folder.resolve("geode/java.nbt"),java);
                var n=ChunkNbtDocument.read(raw);var j=ChunkNbtDocument.read(java);var level=gen.level();
                check(n.position().equals(j.position())&&n.status().orElseThrow().equals(j.status().orElseThrow()),"actual native FULL geode coordinates");
                var nb=SavedTerrainColumns.blocks(n,level);var jb=SavedTerrainColumns.blocks(j,level);int diff=0,first=-1;
                for(int i=0;i<nb.length;i++)if(nb[i]!=jb[i]){if(first<0)first=i;diff++;}
                check(diff==0,"native geode FULL blocks differ: "+diff+" first "+first);
                int cells=0,geode=0;
                for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++){
                    var np=n.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
                    var jp=j.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
                    for(int i=0;i<4096;i++){check(np.get(i)==jp.get(i),"native FULL geode biome");cells++;}
                }
                var positive=Set.of("minecraft:amethyst_block","minecraft:budding_amethyst","minecraft:calcite","minecraft:smooth_basalt");
                for(int state:nb)if(positive.contains(FeatureFacts.block(state)))geode++;
                check(geode>0,"natural native FULL sample must contain geode");
                for(String field:List.of("Heightmaps","PostProcessing","block_ticks","fluid_ticks","structures","block_entities","DataVersion","yPos","LastUpdate","InhabitedTime"))
                    check(Objects.equals(n.tag().children().get(field),j.tag().children().get(field)),"native FULL geode "+field);
                System.out.printf("actual native geode FULL: %d exact block / %d biome IDs, %d positive shell cells, exact saved fields, native %d Java %d raw bytes (own cold)%n",nb.length,cells,geode,raw.length,java.length);
            }
        }finally{try(var files=Files.walk(disk)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
    private static void verify(Assets a,Path folder,boolean full)throws Exception{
        byte[] log=resource(folder,"../native.log");
        check(log.length==4298&&sha(log).equals("f03d314968f0cceff8bff767d06698369a444198949cf08ee4d111a31fbf35e5"),"sealed native volume transcript");
        int volumes=0,cells=0,cases=0,positive=0,negative=0,buds=0,scheduled=0;
        for(String line:new String(log,StandardCharsets.UTF_8).split("\n")){
            if(line.isBlank())continue;var f=line.split("\\|",-1);
            switch(f[0]){
                case "volume" -> {cells+=volume(f);volumes++;}
                case "placement" -> {
                    var cut=cut(Integer.parseInt(f[1]));check(cut.seed==Long.parseLong(f[2])&&cut.cx==Integer.parseInt(f[3])&&cut.cz==Integer.parseInt(f[4])
                            &&cut.origin.equals(new Pos(Integer.parseInt(f[5]),Integer.parseInt(f[6]),Integer.parseInt(f[7]))),"native scene identity");
                    var expected=new Result(f[8].equals("1"),Long.parseLong(f[9]),Integer.parseInt(f[10]),Integer.parseInt(f[11]),f[12],f[13]);
                    var actual=place(a,cut,true);var scalar=place(a,cut,false);
                    check(actual.equals(expected),"native actual placement "+cut.mode+" expected "+expected+" actual "+actual);
                    check(scalar.equals(expected),"unchanged scalar placement "+cut.mode+" expected "+expected+" actual "+scalar);
                    cases++;if(actual.placed)positive++;else negative++;buds+=actual.buds;scheduled+=actual.scheduled;
                }
                case "full" -> {if(full)physical(a,folder,f);}
                default -> throw new AssertionError("native transcript "+line);
            }
        }
        gateControls(a);budgetControl(a);
        check(volumes==8&&cases==12&&positive>0&&negative>0&&buds>0&&scheduled>0,"incomplete native geode witness");
        System.out.printf("%d native f32 volumes / %d cells, %d native actual authored placements (%d positive %d negative, %d budding blocks, %d fluid schedules); %d exact states per path plus marks/queues/RNG, expansion fences%n",volumes,cells,cases,positive,negative,buds,scheduled,cases*9*16384);
    }
    private static long[] sample(Assets a,List<Cut> cuts,boolean candidate)throws Exception{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long wall=0,cpu=0,allocation=0,hash=0;
        for(var c:cuts){
            var scene=scene(a,c,true);var rng=WorldgenRandom.xoroshiro(c.seed);
            var owner=candidate?a.stock:a.scalar;
            long before=bean.getCurrentThreadAllocatedBytes(),clock=bean.getCurrentThreadCpuTime(),time=System.nanoTime();
            boolean made=owner.place(scene.world,rng,c.origin);long tail=rng.nextLong();
            wall+=System.nanoTime()-time;cpu+=bean.getCurrentThreadCpuTime()-clock;allocation+=bean.getCurrentThreadAllocatedBytes()-before;
            hash=31*hash+(made?1:0);hash=31*hash+tail;
            for(var body:scene.bodies){
                hash=31*hash+Arrays.hashCode(body.denseCopy());hash=31*hash+body.post.hashCode();
                hash=31*hash+body.blocksScheduled.values().hashCode();hash=31*hash+body.fluidsScheduled.values().hashCode();
            }
        }
        return new long[]{wall,cpu,allocation,hash};
    }
    private static void bench(Assets a,int warmups)throws Exception{
        var cuts=new ArrayList<Cut>();for(int i=0;i<12;i++)if(i%4!=3)cuts.add(cut(i));
        for(int i=0;i<warmups;i++){if(i%2==0){sample(a,cuts,false);sample(a,cuts,true);}else{sample(a,cuts,true);sample(a,cuts,false);}}
        for(int i=0;i<5;i++){
            long[] s,v;if(i%2==0){s=sample(a,cuts,false);v=sample(a,cuts,true);}else{v=sample(a,cuts,true);s=sample(a,cuts,false);}
            check(s[3]==v[3],"actual geode benchmark result");
            System.out.printf(Locale.ROOT,"%.3f/%.3f\t%.3f/%.3f\t%d/%d\t%016x%n",s[0]/1e6,v[0]/1e6,s[1]/1e6,v[1]/1e6,s[2],v[2],v[3]);
        }
    }
    public static void main(String[] args)throws Exception{
        String root=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(root==null){StandaloneSkip.missing("pinned stock play assets");return;}
        var a=assets(Path.of(root));if(args.length>0&&args[0].equals("bench")){bench(a,args.length>1?Integer.parseInt(args[1]):20);return;}
        verify(a,args.length==0?null:Path.of(args[0]),args.length<2||!args[1].equals("no-full"));
    }
}

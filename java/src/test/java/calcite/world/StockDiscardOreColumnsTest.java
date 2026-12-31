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

/** Actual native current authored non-pure discarded ore intervals. */
public final class StockDiscardOreColumnsTest {
    private static final String BIOME="minecraft:forest";
    private static final List<String> NAMES=List.of("ore_coal_buried","ore_diamond_buried","ore_diamond_large","ore_diamond_medium",
            "ore_diamond_small","ore_gold_buried","ore_lapis_buried");
    private static final int[] Y={-28,-1,3,4,15,16,32,60,94};
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-32,128);
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static final int AIR=FeatureRegion.AIR,STONE=state("stone"),DEEP=state("deepslate"),TUFF=state("tuff"),CAVE=state("cave_air"),
            WATER=state("water"),BEDROCK=state("bedrock");
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private record Assets(Path root,FeatureFacts facts,SurfaceAssets surface){}
    private record Owners(OreFeatures stock,OreFeatures scalar,StockDiscardOreColumns plan){}
    private record Cut(int mode,long seed,int cx,int cz,List<NoiseTerrain.Chunk> terrain){}
    private record Scene(FeatureRegion world,List<FeatureRegion.Chunk> bodies){}
    private record Result(int changed,String states,String counts,String marks){}
    private static void check(boolean v,String label){if(!v)throw new AssertionError(label);}
    private static MessageDigest digest()throws Exception{return MessageDigest.getInstance("SHA-256");}
    private static String hex(byte[] v){return HexFormat.of().formatHex(v);}
    private static String sha(byte[] v)throws Exception{return hex(digest().digest(v));}
    private static void word(MessageDigest d,int v){d.update((byte)v);d.update((byte)(v>>>8));d.update((byte)(v>>>16));d.update((byte)(v>>>24));}
    private static Assets assets(Path root)throws IOException{return new Assets(root,FeatureFacts.open(root.resolve("features.gz")),SurfaceAssets.open(root.resolve("surface.json.gz")));}
    private static Owners owners(Assets a,String name){
        var raw=SurfaceAssets.map(a.facts.definition("feature","minecraft:"+name));float discard=(float)SurfaceAssets.number(raw.get("discard_chance_on_air_exposure"));
        var inline=new LinkedHashMap<>(raw);var plan=StockDiscardOreColumns.read(raw,a.facts,discard);
        check(plan!=null&&StockDiscardOreColumns.read(inline,a.facts,discard)==null,"exact stock/inline nonpure source");
        return new Owners(new OreFeatures(raw,a.facts),new OreFeatures(inline,a.facts),plan);
    }
    private static Cut cut(int mode){
        long seed=mode*-77051L+42;int cx=mode%2==0?-3:2,cz=mode%3==0?-4:5;
        var terrain=new ArrayList<NoiseTerrain.Chunk>();
        for(int ci=0;ci<9;ci++){
            int bx=(cx-1+ci%3)*16,bz=(cz-1+ci/3)*16;
            int[] states=new int[32768],heights=new int[256];Arrays.fill(heights,96);
            for(int i=0;i<states.length;i++){
                int x=bx+i%16,y=i/256-32,z=bz+i/16%16,p=(x*7+z*3+y)&15;
                states[i]=mode==3||mode==2&&y>=-16&&y<80?p==0?CAVE:AIR:
                        mode==1&&p<=4?p==0?CAVE:p==1?WATER:AIR:
                        p==5?STONE:p==6?DEEP:p==7?BEDROCK:TUFF;
            }
            terrain.add(new NoiseTerrain.Chunk(LEVEL,states,heights,heights,Collections.nCopies(8,List.<Integer>of())));
        }
        return new Cut(mode,seed,cx,cz,List.copyOf(terrain));
    }
    private static Scene scene(Assets a,Cut cut,boolean narrow){
        var bodies=new ArrayList<FeatureRegion.Chunk>();for(var base:cut.terrain)bodies.add(narrow?FeatureRegion.Chunk.freshStock(base):new FeatureRegion.Chunk(base));
        return new Scene(FeatureRegion.withRetainedBiomes(cut.cx,cut.cz,a.facts,bodies,cut.seed,(x,y,z)->BIOME,a.surface,63,128),bodies);
    }
    private static Pos origin(Cut c,int turn){
        return new Pos(c.cx*16+(turn%2==0?0:15),Y[turn],c.cz*16+(turn%3==0?0:15));
    }
    private static Result result(Cut cut,Scene scene)throws Exception{
        var sd=digest();var cd=digest();var md=digest();int changed=0;
        for(int ci=0;ci<scene.bodies.size();ci++){
            var c=scene.bodies.get(ci);int[] before=cut.terrain.get(ci).copyBlocks(),after=c.denseCopy(),counts=new int[8];
            for(int i=0;i<after.length;i++){word(sd,after[i]);if(after[i]!=before[i])changed++;if(!c.properties.air(after[i]))counts[i>>12]++;}
            check(Arrays.equals(counts,c.nonAir),"stock ore nonair counts drift");
            for(int n:c.nonAir)word(cd,n);
            for(var section:c.post){word(md,section.size());for(int m:section)word(md,m);}
            for(var queue:List.of(c.blocksScheduled,c.fluidsScheduled)){word(md,queue.size());for(var t:queue.values()){
                word(md,t.kind());word(md,t.pos().x());word(md,t.pos().y());word(md,t.pos().z());word(md,t.priority());}}
        }
        return new Result(changed,hex(sd.digest()),hex(cd.digest()),hex(md.digest()));
    }
    /** Compare exact four authored target rules over every stock state and
     * both sides of each actual height boundary, independently of the plan. */
    private static int decisions(Assets a,Map<String,Owners> owners){
        int probes=0;
        for(String name:NAMES){
            var raw=SurfaceAssets.map(a.facts.definition("feature","minecraft:"+name));var rows=ClimateRouter.list(raw.get("targets"));
            var allowed=new ArrayList<Set<String>>();int[] target=new int[4];int min=0,max=0;
            for(int i=0;i<4;i++){
                var row=SurfaceAssets.map(rows.get(i));var rule=SurfaceAssets.map(row.get("target"));target[i]=SurfaceAssets.state(row.get("state"));
                if(i==2){var nested=ClimateRouter.list(rule.get("rules"));var height=SurfaceAssets.map(nested.getFirst());
                    min=SurfaceAssets.i(height.get("min_inclusive"));max=SurfaceAssets.i(height.get("max_inclusive"));rule=SurfaceAssets.map(nested.getLast());}
                allowed.add(Set.copyOf(a.facts.resolve("block","#"+SurfaceAssets.text(rule.get("tag")))));
            }
            var plan=owners.get(name).plan;
            for(int y:new int[]{-64,min-1,min,min+1,max,max+1})for(int state=0;state<ChunkProperties.vanilla26_4_1().stateCount();state++){
                int expect=-1;String block=FeatureFacts.block(state);
                for(int i=0;i<4;i++)if((i!=2||y>=min&&y<=max)&&allowed.get(i).contains(block)){expect=target[i];break;}
                check(expect==plan.target(state,y),"native ordered height/tag material "+name+"/"+y+"/"+state);probes++;
            }
            check(plan.target(TUFF,min)==target[2]&&plan.target(TUFF,min-1)==target[3],"new authored height-specific tuff split");
        }
        return probes;
    }
    private static void gates(Assets a,Owners o){
        var c=cut(0);var p=origin(c,2);int bx=p.x()-4,bz=p.z()-4;
        var s=scene(a,c,true);var rng=WorldgenRandom.xoroshiro(42);
        check(o.plan.eligible(s.world,rng,p,bx,bz,8),"ordinary verified generic owner");
        check(!o.plan.eligible(s.world,WorldgenRandom.legacy(42),p,bx,bz,8),"legacy source keeps scalar");
        check(!o.plan.eligible(s.world,rng,p,bx-64,bz,8),"missing expanded rectangle keeps scalar");
        check(!o.plan.eligible(scene(a,c,true).world.withSharedReadOnly(),rng,p,bx,bz,8),"shared gate");
        check(!o.plan.eligible(scene(a,c,true).world.withBelowZeroWrites(),rng,p,bx,bz,8),"restricted gate");
        var held=scene(a,c,true);held.bodies.getFirst().imposter=true;
        check(!o.plan.eligible(held.world,rng,p,bx,bz,8),"imposter gate");
        var wide=scene(a,c,true);wide.bodies.getFirst().wide=true;
        check(!o.plan.eligible(wide.world,rng,p,bx,bz,8),"wide gate");
    }
    private static byte[] resource(Path folder,String name)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolve(name));
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockDiscardOreColumnsTest.class.getResourceAsStream(
                "/calcite/world/stock-discard-ore-columns-"+(name.equals("../native.log")?"native.tsv.gz":"native.nbt.gz"))))){return in.readAllBytes();}
    }
    private static void physical(Assets a,Path folder,String[] f)throws Exception{
        var at=new ChunkPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]));byte[] raw=resource(folder,"ores/raw.nbt");
        check(raw.length==Integer.parseInt(f[3])&&sha(raw).equals(f[4]),"native ore FULL identity");
        if(folder!=null)try(var file=AnvilRegionFile.openReadOnly(folder.resolve("ores/region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,file.read(at).orElseThrow()),"actual native ore cold raw");
        }
        Path jar=a.root.resolve("server-26.4.1.jar");
        var gen=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false,false,null),"minecraft:overworld",a.surface,
                CarverAssets.open(a.root.resolve("carvers.json.gz")),a.root.resolve("features.gz"),
                new StockWorldGeneration.Structures(StructureAssets.open(a.root.resolve("structures.json.gz"),jar),JigsawPools.openStock(jar),StockStructureTemplates.open(jar)));
        var cohort=gen.begin(at);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-discard-ore-");
        try{
            try(var file=AnvilRegionFile.open(disk,at.regionX(),at.regionZ(),true)){full.document().writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(disk,at.regionX(),at.regionZ())){
                byte[] java=file.read(at).orElseThrow();check(Arrays.equals(java,full.document().bytes()),"actual Java ore cold raw");
                if(folder!=null)Files.write(folder.resolve("ores/java.nbt"),java);
                var n=ChunkNbtDocument.read(raw);var j=ChunkNbtDocument.read(java);var level=gen.level();
                check(n.position().equals(j.position())&&n.status().orElseThrow().equals(j.status().orElseThrow()),"native FULL ore coordinates");
                int[] nb=SavedTerrainColumns.blocks(n,level),jb=SavedTerrainColumns.blocks(j,level);int diff=0,first=-1;
                for(int i=0;i<nb.length;i++)if(nb[i]!=jb[i]){if(first<0)first=i;diff++;}
                check(diff==0,"native full ore blocks differ "+diff+" first "+first+(first>=0?" "+nb[first]+"/"+jb[first]:""));
                int cells=0;var ores=new TreeMap<String,Integer>();
                for(int y=level.minY()>>4;y<level.topExclusive()>>4;y++){
                    var np=n.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
                    var jp=j.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
                    for(int i=0;i<4096;i++){check(np.get(i)==jp.get(i),"native ore block biome");cells++;}
                }
                for(int s:nb){String block=FeatureFacts.block(s);if(block.endsWith("coal_ore")||block.endsWith("diamond_ore")
                        ||block.endsWith("gold_ore")||block.endsWith("lapis_ore"))ores.merge(block,1,Integer::sum);}
                check(ores.values().stream().mapToInt(v->v).sum()>0,"native actual positive ore FULL");
                for(String field:List.of("Heightmaps","PostProcessing","block_ticks","fluid_ticks","structures","block_entities","DataVersion","yPos","LastUpdate","InhabitedTime"))
                    check(Objects.equals(n.tag().children().get(field),j.tag().children().get(field)),"native FULL ore "+field);
                System.out.printf("native actual ore FULL: %d block / %d biome IDs, %s; exact saved fields; native %d Java %d own cold bytes%n",
                        nb.length,cells,ores,raw.length,java.length);
            }
        }finally{try(var files=Files.walk(disk)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
    private static void verify(Assets a,Path folder,boolean full)throws Exception{
        var owners=new HashMap<String,Owners>();for(String name:NAMES)owners.put(name,owners(a,name));
        int probes=decisions(a,owners);gates(a,owners.get(NAMES.getFirst()));
        int cases=0,positive=0,negative=0,regions=0,edits=0;
        Cut c=null;Scene stock=null,scalar=null;
        byte[] log=resource(folder,"../native.log");
        check(log.length==23790&&sha(log).equals("62c085ad9e3beef25dc397f3b1716869e04f005bf1858dc61a0383bf6118e1cd"),"sealed native discarded ore transcript");
        for(String line:new String(log,StandardCharsets.UTF_8).split("\n")){
            if(line.isBlank())continue;var f=line.split("\\|",-1);
            switch(f[0]){
                case "ore" -> {
                    String name=f[1];int mode=Integer.parseInt(f[2]),turn=Integer.parseInt(f[3]);
                    if(turn==0){c=cut(mode);stock=scene(a,c,true);scalar=scene(a,c,false);}
                    long seed=c.seed+turn*81251L;var p=origin(c,turn);
                    check(seed==Long.parseLong(f[4])&&c.cx==Integer.parseInt(f[5])&&c.cz==Integer.parseInt(f[6])
                            &&p.equals(new Pos(Integer.parseInt(f[7]),Integer.parseInt(f[8]),Integer.parseInt(f[9]))),"native ore scene identity");
                    var rng=WorldgenRandom.xoroshiro(seed);var inline=WorldgenRandom.xoroshiro(seed);var u=owners.get(name);
                    boolean made=u.stock.vein(stock.world,rng,p),old=u.scalar.vein(scalar.world,inline,p);long tail=rng.nextLong();
                    check(made==old&&tail==inline.nextLong(),"stock/inline ore result and next RNG "+name+"/"+mode+"/"+turn);
                    check(made==f[10].equals("1")&&tail==Long.parseLong(f[11]),"actual native ore result/tail "+name+"/"+mode+"/"+turn);
                    cases++;if(made)positive++;else negative++;
                }
                case "end" -> {
                    var expected=new Result(Integer.parseInt(f[3]),f[4],f[5],f[6]);var actual=result(c,stock);var old=result(c,scalar);
                    check(actual.equals(expected)&&old.equals(expected),"actual native ore physical interval "+f[1]+"/"+f[2]+" actual "+actual+" scalar "+old+" expected "+expected);
                    edits+=actual.changed;regions++;
                }
                case "full" -> {if(full)physical(a,folder,f);}
                default -> throw new AssertionError("native transcript "+line);
            }
        }
        check(cases==252&&regions==28&&positive>0&&negative>0&&edits>0,"incomplete actual discarded ore witness");
        System.out.printf("%d actual native authored placements (%d positive %d negative), %d edited states, %d raw state IDs per path and occupancy/queues/marks/RNG; %d exhaustive target decisions and gates%n",
                cases,positive,negative,edits,regions*9*32768,probes);
    }
    /** Produce the direct Java rows independently while the pinned native
     * fixture runs; the actual native transcript remains the acceptance oracle. */
    private static void javaOnly(Assets a)throws Exception{
        var all=new HashMap<String,Owners>();for(String name:NAMES)all.put(name,owners(a,name));
        int probes=decisions(a,all);gates(a,all.get(NAMES.getFirst()));
        int cases=0,positive=0,edits=0;
        for(String name:NAMES)for(int mode=0;mode<4;mode++){
            var c=cut(mode);var s=scene(a,c,true);var old=scene(a,c,false);var u=all.get(name);
            for(int turn=0;turn<Y.length;turn++){
                long seed=c.seed+turn*81251L;var p=origin(c,turn);
                var rng=WorldgenRandom.xoroshiro(seed);var scalar=WorldgenRandom.xoroshiro(seed);
                boolean placed=u.stock.vein(s.world,rng,p),original=u.scalar.vein(old.world,scalar,p);
                long tail=rng.nextLong();check(placed==original&&tail==scalar.nextLong(),"actual stock/scalar Java interval result");
                System.out.printf("ore|%s|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d%n",name,mode,turn,seed,c.cx,c.cz,p.x(),p.y(),p.z(),placed?1:0,tail);
                cases++;if(placed)positive++;
            }
            var got=result(c,s);check(got.equals(result(c,old)),"actual stock/scalar Java region "+name+"/"+mode);
            System.out.printf("end|%s|%d|%d|%s|%s|%s%n",name,mode,got.changed,got.states,got.counts,got.marks);
            edits+=got.changed;
        }
        System.err.printf("%d Java stock/inline placements, %d positive, %d edits, %d target decisions%n",cases,positive,edits,probes);
    }
    private record Bench(Cut cut,Owners owner){}
    private static long[] sample(Assets a,List<Bench> cuts,boolean candidate){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long wall=0,cpu=0,allocation=0,hash=0;long[] profile=new long[4];
        for(var row:cuts){
            var c=row.cut;var s=scene(a,c,true);var owner=candidate?row.owner.stock:row.owner.scalar;
            var positions=new Pos[64];var randoms=new WorldgenRandom[64];
            for(int i=0;i<64;i++){positions[i]=new Pos(c.cx*16+((i*7)&15),-28+(i*17)%121,c.cz*16+((i*11)&15));randoms[i]=WorldgenRandom.xoroshiro(c.seed+i*81251L);}
            long before=bean.getCurrentThreadAllocatedBytes(),clock=bean.getCurrentThreadCpuTime(),time=System.nanoTime();
            for(int i=0;i<64;i++){boolean made=owner.vein(s.world,randoms[i],positions[i]);hash=31*hash+(made?1:0);hash=31*hash+randoms[i].nextLong();}
            long dt=System.nanoTime()-time,dc=bean.getCurrentThreadCpuTime()-clock;
            wall+=dt;cpu+=dc;profile[c.mode]+=dc;allocation+=bean.getCurrentThreadAllocatedBytes()-before;
            for(var body:s.bodies){hash=31*hash+Arrays.hashCode(body.denseCopy());hash=31*hash+Arrays.hashCode(body.nonAir);}
        }
        return new long[]{wall,cpu,allocation,hash,profile[0],profile[1],profile[2],profile[3]};
    }
    private static void bench(Assets a)throws Exception{
        var cuts=new ArrayList<Bench>();for(String name:NAMES){var owner=owners(a,name);for(int mode=0;mode<4;mode++)cuts.add(new Bench(cut(mode),owner));}
        for(int i=0;i<20;i++){if(i%2==0){sample(a,cuts,false);sample(a,cuts,true);}else{sample(a,cuts,true);sample(a,cuts,false);}}
        for(int i=0;i<5;i++){
            long[] s,v;if(i%2==0){s=sample(a,cuts,false);v=sample(a,cuts,true);}else{v=sample(a,cuts,true);s=sample(a,cuts,false);}
            check(s[3]==v[3],"actual discarded ore benchmark result");
            System.out.printf(Locale.ROOT,"%.3f/%.3f\t%.3f/%.3f\t%d/%d\t%016x",s[0]/1e6,v[0]/1e6,s[1]/1e6,v[1]/1e6,s[2],v[2],v[3]);
            for(int m=4;m<8;m++)System.out.printf(Locale.ROOT,"\t%.3f/%.3f",s[m]/1e6,v[m]/1e6);
            System.out.println();
        }
    }
    public static void main(String[] args)throws Exception{
        String root=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(root==null){StandaloneSkip.missing("pinned stock play assets");return;}
        var a=assets(Path.of(root));if(args.length>0&&args[0].equals("bench")){bench(a);return;}
        if(args.length==1&&args[0].equals("java-only")){javaOnly(a);return;}
        if(args.length==2&&args[0].equals("full")){
            var folder=Path.of(args[1]);String[] row=Files.readAllLines(folder.resolve("../native.log")).stream()
                    .filter(line->line.startsWith("full|")).findFirst().orElseThrow().split("\\|",-1);
            physical(a,folder,row);return;
        }
        verify(a,args.length==0?null:Path.of(args[0]),args.length<2||!args[1].equals("no-full"));
    }
}

package calcite.world;

import java.nio.file.Path;
import java.util.*;
import java.lang.management.ManagementFactory;

/** Native regional chunk bits and the actual offline structure starts owner. */
public final class StructureChunkCoverageTest {
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static void bits()throws Exception{
        var alone=new StructureChunkBits();var made=new StructureChunkBits();
        try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(
                Objects.requireNonNull(StructureChunkCoverageTest.class.getResourceAsStream("/calcite/world/structure-chunk-bits-calx.tsv.gz"))),
                java.nio.charset.StandardCharsets.US_ASCII))){
            for(int i=0;i<100000;i++){
                int x=i*73%257-128,z=(i*97+i/7)%257-128;
                if(i%5<3)alone.insert(x,z);else alone.remove(x,z);
                if(i%13==0)made.insert(x/2,z/2);
                if(i%37==0)made.remove(x/2,z/2);
                int px=x+i%9-4,pz=z+i%11-5;
                int word=(alone.contains(px,pz)?1:0)+(made.anyInBox(px-3,px+7,pz-2,pz+5)?2:0)+
                        (alone.contains(px,pz)||made.anyInBox(px-11,px+11,pz-11,pz+11)?4:0)+(alone.contains(x,z)?8:0);
                check(Integer.toString(word).equals(in.readLine()),"native regional bit word "+i);
            }
            check(in.readLine()==null,"native regional reference length");
        }
        var edges=new StructureChunkBits();
        for(int z:new int[]{-33,-32,-1,0,31,32})edges.insert(31,z);
        check(edges.anyInBox(31,32,-33,-33)&&edges.anyInBox(31,31,31,32),"row/region boundary");
        check(!edges.anyInBox(32,63,-33,32),"cross-column phantom");
        edges.remove(31,-32);edges.remove(31,-32);
        check(!edges.contains(31,-32)&&edges.contains(31,-33),"idempotent remove");
        System.out.println("100,000 native ChunkBitset/StartsCame rows and signed region seams exact");
    }
    private record Assets(SurfaceAssets surface,StructureAssets structure){}
    private static Assets assets()throws Exception{
        return new Assets(SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                StructureAssets.open(Path.of(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"))));
    }
    private static StructureStarts starts(Assets assets,boolean empty){
        String dim=empty?"minecraft:overworld":"minecraft:nether";
        var source=ClimateBiomeSource.read(empty?Map.of("type","minecraft:fixed","biome","minecraft:plains"):
                Map.of("type","minecraft:multi_noise","preset","minecraft:nether"));
        var placement=new StructurePlacements(assets.structure,dim,42,source,new ChunkPos(0,0),
                empty?Set.of():Set.of("minecraft:nether_fossils"));
        return new StructureStarts(assets.surface,assets.structure,placement,42,dim,
                empty?new NoiseTerrain.Level(-64,384):new NoiseTerrain.Level(0,256),source);
    }
    private static void realStarts(Assets assets)throws Exception{
        var owner=starts(assets,false);
        var centers=List.of(new ChunkPos(-12,0),new ChunkPos(-11,0),new ChunkPos(-13,0),
                new ChunkPos(-12,1),new ChunkPos(-12,-1),new ChunkPos(-12,0),new ChunkPos(-33,-1),
                new ChunkPos(-32,-1),new ChunkPos(-33,-2),new ChunkPos(-32,0),new ChunkPos(-11,0));
        int matches=0,positions=0;
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        ChunkNbtDocument physical=null;
        for(var at:centers){
            var hits=owner.referenceCandidates(at.x(),at.z());
            var expected=new ArrayList<StructureStarts.Start>();
            for(int x=at.x()-8;x<=at.x()+8;x++)for(int z=at.z()-8;z<=at.z()+8;z++){
                var rows=owner.startsAt(x,z);positions++;
                for(var row:rows){
                    StructureStarts.Box box=null;
                    for(var piece:row.pieces())box=StructureBeardifier.enclose(box,piece.box());
                    if(box!=null&&StructureReferences.touches(box,at.x()<<4,at.z()<<4,12))expected.add(row);
                }
            }
            check(hits.stream().map(StructureStartIndex.Hit::start).toList().equals(expected),"physical start order/geometry "+at);
            matches+=hits.size();
            var references=new StructureReferences(assets.structure,owner,at.x(),at.z()).saved();
            digest.update(calcite.wire.NbtCodec.writeNetwork(references));
            digest.update(owner.serialized(at.x(),at.z()));
            if(physical==null&&!hits.isEmpty()){
                var doc=ChunkNbtDocument.createStructureStarts(at,0,16,
                        new calcite.wire.NbtCodec.CompoundTag(Map.of("starts",StructureStarts.keyedTags(owner.startsAt(at.x(),at.z())),
                                "References",references)));
                var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("status",new calcite.wire.NbtCodec.StringTag("minecraft:structure_references"));
                physical=doc.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));
            }
        }
        check(matches>0,"real stock nether fossil references missing");
        var at=centers.getFirst();var retained=owner.retainedEmptyRetrogenWindow(at);
        check(retained.referenceCandidates(at.x(),at.z()).isEmpty(),"saved empty view leaked pristine starts");
        for(int x=at.x()-8;x<=at.x()+8;x++)for(int z=at.z()-8;z<=at.z()+8;z++)
            check(retained.startsAt(x,z).isEmpty(),"empty saved start leaked");
        var independent=owner.placementView();
        check(independent.referenceCandidates(at.x(),at.z()).equals(owner.referenceCandidates(at.x(),at.z())),
                "private saved empty view altered the original geometry");
        check(physical!=null,"missing physical reference document");
        var folder=java.nio.file.Files.createTempDirectory("native-start-window");
        try{
            var pos=physical.position();
            try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){
                physical.writeTo(file,AnvilCompression.DEFLATE,71);
            }
            try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                var restored=ChunkNbtDocument.read(file.read(pos).orElseThrow());
                check(Arrays.equals(physical.bytes(),restored.bytes()),"cold physical reference change");
                check(restored.tag().children().get("structures").equals(physical.tag().children().get("structures")),
                        "cold physical structure tag change");
            }
        }finally{
            try(var paths=java.nio.file.Files.walk(folder)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())java.nio.file.Files.deleteIfExists(path);
            }
        }
        System.out.println("actual stock nether fossil references: "+matches+" matching hits across "+positions+
                " ordered starts, 289 explicit empty retained maps, independent view unchanged; "+
                "cold reference MCA exact; reference/start hash "+HexFormat.of().formatHex(digest.digest()));
    }
    private record Run(long ns,long bytes,int storedStarts,int emptyRegions,int windows,long checksum){}
    private static Run benchmark(Assets assets,int width)throws Exception{
        var owner=starts(assets,true);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long before=bean.getThreadAllocatedBytes(Thread.currentThread().threadId()),start=System.nanoTime();
        long checksum=0;
        for(int x=-width/2;x<width/2;x++)for(int z=-width/2;z<width/2;z++){
            int n=owner.referenceCandidates(x,z).size();
            if(n!=0)throw new AssertionError("disabled structure set");
            checksum=checksum*31+n+x*37+z;
        }
        long elapsed=System.nanoTime()-start,bytes=bean.getThreadAllocatedBytes(Thread.currentThread().threadId())-before;
        var rows=StructureStarts.class.getDeclaredField("starts");rows.setAccessible(true);
        int stored=((Map<?,?>)rows.get(owner)).size();
        var win=StructureStarts.class.getDeclaredField("referenceWindows");win.setAccessible(true);
        Object windows=win.get(owner);int regions=windows instanceof StructureChunkBits b?b.regionCount():((Set<?>)windows).size();
        int empties=0;
        try{var field=StructureStarts.class.getDeclaredField("emptyStarts");field.setAccessible(true);empties=((StructureChunkBits)field.get(owner)).regionCount();}
        catch(NoSuchFieldException baseline){/* old owner stores each empty List in starts */}
        return new Run(elapsed,bytes,stored,empties,regions,checksum);
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("bench")){
            var a=assets();
            benchmark(a,64);benchmark(a,64);
            for(int i=0;i<3;i++){
                var r=benchmark(a,160);
                System.out.printf(java.util.Locale.ROOT,"%.3f|%d|%d|%d|%d|%d%n",r.ns/1.0e6,r.bytes,r.storedStarts,r.emptyRegions,r.windows,r.checksum);
            }
            return;
        }
        bits();
        if(System.getenv("CALCITE_TEST_SURFACE_ASSETS")!=null&&System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")!=null)
            realStarts(assets());
    }
}

package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual UniformFlatGround cohorts and ordinary FULL named NBT / cold load.
 * The native six-map source witness is checked separately before timing. */
public final class NativeSharedHeightmapsBench {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final WorldChunk.Heightmap[] MAPS=WorldChunk.Heightmap.values();
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-64,24,true);
    private static final String[] EDITS={"air","stone","dirt","oak_leaves","water","torch","glass","grass_block"};
    private static final int[] IDS=Arrays.stream(EDITS).mapToInt(v->REG.blockStates().decode(new StringTag("minecraft:"+v))).toArray();
    private static FlatWorldSettings.Layer layer(int n,String name){return new FlatWorldSettings.Layer(n,"minecraft:"+name);}
    private static UniformFlatGround[] owners(boolean nativeHeights){
        var flats=List.of(
                List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block")),
                List.of(layer(1,"bedrock"),layer(31,"stone"),layer(3,"dirt"),layer(1,"grass_block")),
                List.of(layer(1,"air")));
        var owners=new UniformFlatGround[flats.size()];
        for(int i=0;i<owners.length;i++){
            var settings=new FlatWorldSettings(flats.get(i),"minecraft:plains",List.of(),false,false);
            check(!settings.varies(false)&&UniformFlatGround.supports(settings),"expected actual admitted ordinary flat settings");
            owners[i]=new UniformFlatGround(settings,LEVEL,nativeHeights);
        }
        return owners;
    }
    private record Source(int[] heights,long[][] words){}
    private record Child(int profile,int ordinal,ChunkPos at,WorldChunk body){}
    private record Seen(Child child,ChunkNbtDocument document,ChunkNbtDocument cold,WorldChunk decoded){}
    private record Witness(long query,String copySha,String fullSha){}
    private static List<Map.Entry<ChunkPos,FreshStockDecoration.Column>> cohort(UniformFlatGround owner,ChunkPos center){
        var work=owner.begin(center);
        while(work.advance()){}
        var result=new ArrayList<>(work.take().orElseThrow().entrySet());
        result.sort(Map.Entry.comparingByKey(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)));
        check(result.size()==9,"actual flat cohort size");
        return result;
    }
    private static Source[] sources(UniformFlatGround[] scalar){
        var source=new Source[scalar.length];
        for(int profile=0;profile<scalar.length;profile++){
            var body=cohort(scalar[profile],new ChunkPos(-32+profile*64,0)).getFirst().getValue().terrain().column();
            var heights=new int[MAPS.length];var words=new long[MAPS.length][];
            for(int i=0;i<MAPS.length;i++){
                heights[i]=body.height(MAPS[i],0,0);words[i]=body.heightWords(MAPS[i]);
                for(int col=1;col<256;col++)check(body.height(MAPS[i],col&15,col>>4)==heights[i],"source height not uniform");
            }
            source[profile]=new Source(heights,words);
        }
        return source;
    }
    private static void mutate(Child child){
        WorldChunk c=child.body;
        int mode=child.ordinal%3;
        if(mode==0)return; // immutable siblings keep original share.
        if(mode==1)c.primeHeightmaps(EnumSet.of(MAPS[1],MAPS[3],MAPS[4],MAPS[5]));
        else c.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
        int floor=c.minY(),top=c.maxYExclusive()-1,edge=child.ordinal&15;
        int surface=Math.min(top,Math.max(floor,c.height(MAPS[1],edge,0)));
        // Actual ordinary pure stock edits: no-op, mixed material and
        // heights, removal, same-mask replacement; signed section seams.
        c.setBlock(edge,floor,0,c.block(edge,floor,0));
        c.setBlock(edge,surface,0,IDS[1]);c.setBlock(edge,surface,0,IDS[2]);
        c.setBlock(edge,surface,0,IDS[0]);c.setBlock(15,Math.min(top,surface+1),0,IDS[3]);
        if(mode==2){
            for(int i=0;i<12;i++){
                int x=(i*7+edge)&15,z=(i*3+child.profile)&15;
                int y= switch(i%4){case 0->floor+15;case 1->floor+16;case 2->top;default->surface;};
                c.setBlock(x,y,z,IDS[1+i%(IDS.length-1)]);
            }
            c.setBlock(15,top,15,IDS[1]);c.setBlock(15,top,15,IDS[0]);
        }
    }
    private static ChunkNbtDocument document(Child child){
        WorldChunk c=child.body;
        var doc=ChunkNbtDocument.createFull(child.at,c.minY()>>4);
        for(int sy=c.minY()>>4;sy<c.maxYExclusive()>>4;sy++)
            doc=doc.withSection(c.copySectionPalettes(ChunkSectionNbt.create(sy),REG.blockStates(),REG.biomes()));
        var fields=new LinkedHashMap<>(doc.tag().children());var maps=new LinkedHashMap<String,Tag>();
        for(var kind:MAPS)maps.put(kind.name(),new LongArrayTag(c.heightWords(kind)));
        fields.put("Heightmaps",new CompoundTag(maps));fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("fixture_marker",new IntTag(child.ordinal));return doc.withTag(new CompoundTag(fields));
    }
    private static final class Clock {
        final java.lang.management.ThreadMXBean thread=java.lang.management.ManagementFactory.getThreadMXBean();
        final com.sun.management.ThreadMXBean alloc=thread instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
        final com.sun.management.OperatingSystemMXBean os=java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean o?o:null;
        final long id=Thread.currentThread().threadId();
        long wall,cpu,process,allocation,t0,c0,p0,a0;
        Clock(){if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);}
        void start(){a0=alloc==null?0:alloc.getThreadAllocatedBytes(id);p0=os==null?-1:os.getProcessCpuTime();c0=thread.getCurrentThreadCpuTime();t0=System.nanoTime();}
        void stop(){wall=System.nanoTime()-t0;cpu=thread.getCurrentThreadCpuTime()-c0;
            long now=os==null?-1:os.getProcessCpuTime();process=p0<0||now<p0?-1:now-p0;allocation=alloc==null?0:alloc.getThreadAllocatedBytes(id)-a0;}
        void row(String phase,String variant,int turn,String sha){
            System.out.printf(java.util.Locale.ROOT,"%s\t%s\t%d\t%d\t%d\t%d\t%d\t%s%n",
                    phase,variant,turn,wall,cpu,process,allocation,sha);
        }
    }
    private static Witness turn(Path dir,UniformFlatGround[] owners,Source[] initial,Clock copy,Clock full)throws Exception{
        Files.createDirectories(dir);
        var children=new ArrayList<Child>();long checksum=0x9e3779b97f4a7c15L;
        if(full!=null)full.start();if(copy!=null)copy.start();
        for(int profile=0;profile<owners.length;profile++)for(int wave=0;wave<2;wave++){
            var columns=cohort(owners[profile],new ChunkPos(-32+profile*64+wave*8,wave*8));
            for(int ordinal=0;ordinal<columns.size();ordinal++){
                var pair=columns.get(ordinal);
                WorldChunk body=pair.getValue().terrain().column();
                for(int k=0;k<MAPS.length;k++)for(int col=0;col<256;col++){
                    int y=body.height(MAPS[k],col&15,col>>4);
                    check(y==initial[profile].heights[k],"uniform sibling height differs");
                    checksum=Long.rotateLeft(checksum,7)^Integer.toUnsignedLong(y);
                }
                children.add(new Child(profile,wave*9+ordinal,pair.getKey(),body));
            }
        }
        if(copy!=null)copy.stop();
        // Exact initial words, before any sibling mutation. Digest is
        // built after the copy timer; every logical query was checked in it.
        var initialDigest=MessageDigest.getInstance("SHA-256");
        for(var child:children){
            for(int k=0;k<MAPS.length;k++){
                long[] words=child.body.heightWords(MAPS[k]);
                check(Arrays.equals(words,initial[child.profile].words[k]),"sibling initial packed words differ");
                for(long w:words)for(int shift=56;shift>=0;shift-=8)initialDigest.update((byte)(w>>>shift));
            }
            mutate(child);
        }
        var docs=new ArrayList<ChunkNbtDocument>();
        for(var child:children){
            var doc=document(child);docs.add(doc);
            try(var f=AnvilRegionFile.open(dir,child.at.regionX(),child.at.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,17);}
        }
        var cold=new ArrayList<Seen>();
        for(int i=0;i<children.size();i++){
            Child child=children.get(i);
            ChunkNbtDocument disk;
            try(var f=AnvilRegionFile.openReadOnly(dir,child.at.regionX(),child.at.regionZ())){disk=ChunkNbtDocument.read(f.read(child.at).orElseThrow());}
            var decoded=SavedChunkFeed.decodeStockForLighting(disk,DIM).world();
            cold.add(new Seen(child,docs.get(i),disk,decoded));
        }
        if(full!=null)full.stop();
        var digest=MessageDigest.getInstance("SHA-256");
        for(var seen:cold){
            byte[] raw=seen.cold.bytes();
            check(Arrays.equals(raw,seen.document.bytes()),"physical full NBT differs");
            var maps=(CompoundTag)seen.cold.tag().children().get("Heightmaps");
            for(int k=0;k<MAPS.length;k++){
                long[] words=((LongArrayTag)maps.children().get(MAPS[k].name())).value();
                check(Arrays.equals(words,seen.child.body.heightWords(MAPS[k])),"cold heightmap bytes differ");
                if(k!=0&&k!=2)check(Arrays.equals(words,seen.decoded.heightWords(MAPS[k])),"existing cold loader live map differs");
            }
            digest.update(raw);
        }
        check(children.size()==54,"expected 54 held siblings");
        return new Witness(checksum,HexFormat.of().formatHex(initialDigest.digest()),HexFormat.of().formatHex(digest.digest()));
    }
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void remove(Path dir)throws IOException{
        try(var walk=Files.walk(dir)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=3||!Set.of("scalar","shared").contains(args[0]))throw new IllegalArgumentException("scalar|shared warmup rounds");
        int warmup=Integer.parseInt(args[1]),rounds=Integer.parseInt(args[2]);
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup and rounds");
        Path root=Files.createTempDirectory("native-shared-heightmaps-ab");
        try{
            // Actual source witness is required independently before
            // timing both variants. This workload builds the existing
            // scalar uniform-ground reference outside measurement.
            var scalar=owners(false);var initial=sources(scalar);
            Path referenceDir=root.resolve("reference");
            Witness reference=turn(referenceDir,scalar,initial,null,null);remove(referenceDir);
            var selected=args[0].equals("shared")?owners(true):scalar;
            for(int i=0;i<warmup+rounds;i++){
                Path dir=root.resolve("turn-"+i);
                try{
                    var copy=new Clock();var full=new Clock();
                    Witness witness=turn(dir,selected,initial,copy,full);
                    check(reference.equals(witness),"actual flat copy/full witness differs");
                    if(i>=warmup){
                        copy.row("copy",args[0],i-warmup,witness.copySha);
                        full.row("full",args[0],i-warmup,witness.fullSha);
                    }
                }finally{remove(dir);}
            }
        }finally{remove(root);}
    }
}

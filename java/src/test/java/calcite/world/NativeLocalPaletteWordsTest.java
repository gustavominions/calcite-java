package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Exact native word-stream remap, dirty padding, duplicate and stale slots,
 * with the original ordinary named-palette writer and physical cold FULLs. */
public final class NativeLocalPaletteWordsTest {
    private static final int[] COUNTS={2,9,16,17,31,32,33,65,127,128,129,255,256};
    private static final int CELLS=4096;
    private static final RuntimePalette.Kind KIND=RuntimePalette.Kind.BLOCK_STATES;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STOCK=REG.blockStates().size();
    private static final String NATIVE_SHA="281676e4aa264cf1b64521d57141ace023a8a734c09219ebf134288628d144e6";
    private static RuntimePalette fixture(int n,int style){
        int bits=Math.max(4,32-Integer.numberOfLeadingZeros(n-1)),each=64/bits;
        int[] keys=new int[n];for(int i=0;i<n;i++)keys[i]=1+i*137;
        if(style==3){keys[n-1]=keys[0];keys[n/2]=keys[1];}
        long[] data=new long[(CELLS+each-1)/each];
        for(int i=0;i<CELLS;i++){
            int idx=switch(style){
                case 1->i<n?n-1-i:(i/(each*4))%n;
                case 2->(i*7+(i>>5))%Math.max(n/3,1);
                case 3->n-1-(i%n);
                case 5->n-1;
                default->i%n;
            };
            int word=i/each;data[word]|=(long)idx<<((i-word*each)*bits);
        }
        if(style==3||style==4)for(int w=0;w<data.length;w++){
            int used=Math.min(CELLS-w*each,each)*bits;
            if(used<64)data[w]|=-1L<<used;
        }
        var p=RuntimePalette.unpack(KIND,STOCK,new RuntimePalette.DiskData(keys,data));
        if(style==6)for(int at:new int[]{0,1,15,16,63,64,2047,4095})p.set(at,keys[n-1-(at%n)]);
        return p;
    }
    private static void same(RuntimePalette.DiskData a,RuntimePalette.DiskData b,String why){
        check(Arrays.equals(a.palette(),b.palette())&&Arrays.equals(a.data(),b.data()),why);
    }
    private static void disk(DataOutputStream out,RuntimePalette.DiskData p)throws IOException{
        int[] keys=p.palette();long[] words=p.data();
        out.writeInt(keys.length);for(int v:keys)out.writeInt(v);
        out.writeInt(words==null?0:words.length);if(words!=null)for(long w:words)out.writeLong(w);
    }
    private static void blob(DataOutputStream out,byte[] v)throws IOException{out.writeInt(v.length);out.write(v);}
    private static void write(Path regions,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var f=AnvilRegionFile.open(regions,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,17);}
    }
    private static ChunkNbtDocument read(Path regions,ChunkPos p)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(regions,p.regionX(),p.regionZ())){return ChunkNbtDocument.read(f.read(p).orElseThrow());}
    }
    private static ChunkNbtDocument document(int row,List<RuntimePalette> palettes,boolean candidate){
        var pos=new ChunkPos(-33+row,(row&1)==0?-1:0);
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var zero=new RuntimePalette(KIND,STOCK,0);
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),
                REG.biomes().decode(new StringTag("minecraft:plains")));
        for(int i=0;i<24;i++){
            var p=i<palettes.size()?palettes.get(i):zero;
            doc=doc.withSection(ChunkSectionNbt.create(i-4).withPalette(KIND,REG.blockStates(),p,candidate)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),plains));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("fixture_marker",new IntTag(row));return doc.withTag(new CompoundTag(fields));
    }
    private static byte[] cases(Path regions)throws Exception{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        out.writeInt(COUNTS.length*7);int row=0;
        for(int n:COUNTS){
            var palettes=new ArrayList<RuntimePalette>();var expected=new ArrayList<RuntimePalette.DiskData>();
            for(int style=0;style<7;style++){
                var p=fixture(n,style);palettes.add(p);
                byte[] before=p.wire();var scalar=p.pack();var candidate=p.pack(true);
                same(scalar,candidate,"local pack differs at "+n+"/"+style);
                check(Arrays.equals(before,p.wire()),"pack changed original live packed body");
                expected.add(candidate);out.writeInt(n);out.writeInt(style);blob(out,before);disk(out,candidate);
                var opened=RuntimePalette.unpack(KIND,STOCK,candidate);
                for(int i=0;i<CELLS;i++){
                    int state=p.get(i);check(opened.get(i)==state,"packed cold cell changed");
                    out.writeInt(state);
                }
            }
            var original=document(row,palettes,false);var candidate=document(row,palettes,true);
            check(original.tag().equals(candidate.tag()),"ordinary named NBT changed");
            check(Arrays.equals(StockPaletteSaveTables.write(new Named("",original.tag())),
                    StockPaletteSaveTables.write(new Named("",candidate.tag()))),"ordinary named NBT raw bytes changed");
            write(regions,candidate);var cold=read(regions,candidate.position());
            check(cold.tag().equals(candidate.tag()),"physical MCA changed full named NBT");
            for(int i=0;i<7;i++){
                var p=cold.section(i-4).orElseThrow().palette(KIND,REG.blockStates()).orElseThrow();
                same(expected.get(i),p.pack(),"physical cold disk data differs");
                for(int j=0;j<CELLS;j++)check(p.get(j)==palettes.get(i).get(j),"physical cold cell differs");
            }
            row++;
        }
        return bytes.toByteArray();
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
            long now=os==null?-1:os.getProcessCpuTime();process=p0<0||now<p0?-1:now-p0;
            allocation=alloc==null?0:alloc.getThreadAllocatedBytes(id)-a0;}
        void row(String phase,String variant,int turn,String sha){
            System.out.printf(java.util.Locale.ROOT,"%s\t%s\t%d\t%d\t%d\t%d\t%d\t%s%n",phase,variant,turn,wall,cpu,process,allocation,sha);
        }
    }
    private static void benchmark(Path root,boolean candidate,int warmup,int rounds)throws Exception{
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup/rounds required");
        // Establish the full independently pinned reference before timing.
        Path witnessDir=Files.createDirectories(root.resolve("witness"));
        byte[] witness=cases(witnessDir);remove(witnessDir);
        check(witness.length==2052168&&SavedWorldWritePlan.digest(witness).equals(NATIVE_SHA),"native witness changed");
        var profiles=new ArrayList<List<RuntimePalette>>();var expected=new ArrayList<RuntimePalette.DiskData>();var docs=new ArrayList<ChunkNbtDocument>();
        for(int n:COUNTS){
            var group=new ArrayList<RuntimePalette>();
            for(int style=0;style<7;style++){
                var p=fixture(n,style);group.add(p);expected.add(p.pack());
            }
            docs.add(document(profiles.size(),group,false));profiles.add(group);
        }
        String variant=candidate?"native-words":"scalar";
        for(int turn=0;turn<warmup+rounds;turn++){
            var pack=new Clock();var full=new Clock();
            var got=new RuntimePalette.DiskData[expected.size()];int i=0;
            pack.start();
            for(var group:profiles)for(var p:group)got[i++]=p.pack(candidate);
            pack.stop();
            for(int j=0;j<got.length;j++)same(got[j],expected.get(j),"bench packed body differs");
            Path dir=Files.createDirectories(root.resolve("turn-"+turn));var selected=new ArrayList<ChunkNbtDocument>();
            try{
                full.start();
                for(int row=0;row<profiles.size();row++)write(dir,document(row,profiles.get(row),candidate));
                for(var doc:docs)selected.add(read(dir,doc.position()));
                full.stop();
                var digest=java.security.MessageDigest.getInstance("SHA-256");
                for(int row=0;row<selected.size();row++){
                    check(docs.get(row).tag().equals(selected.get(row).tag()),"bench physical FULL differs");
                    digest.update(StockPaletteSaveTables.write(new Named("",selected.get(row).tag())));
                }
                if(turn>=warmup){
                    pack.row("pack",variant,turn-warmup,NATIVE_SHA);
                    full.row("full",variant,turn-warmup,HexFormat.of().formatHex(digest.digest()));
                }
            }finally{remove(dir);}
        }
    }
    private static void fallbackControls(){
        var global=new RuntimePalette(KIND,STOCK,0);
        for(int i=0;i<257;i++)global.set(i,i+1);
        same(global.pack(),global.pack(true),"global fallback changed");
        var custom=new RuntimePalette(KIND,120000,70000);
        for(int i=0;i<30;i++)custom.set(i,100000+i);
        same(custom.pack(),custom.pack(true),"foreign-size fallback changed");
        for(var kind:List.of(RuntimePalette.Kind.BIOMES,RuntimePalette.Kind.NOISE_BIOMES)){
            var p=new RuntimePalette(kind,68,0);for(int i=0;i<8;i++)p.set(i,i+1);
            same(p.pack(),p.pack(true),"biome fallback changed");
        }
        long[] words=new long[256];Arrays.fill(words,0x1010101010101010L);
        var narrow=RuntimePalette.generatedBlocks(STOCK,new int[]{1,2},2,4,words,true);
        same(narrow.pack(),narrow.pack(true),"generated compact fallback changed");
        narrow.set(0,2);same(narrow.pack(),narrow.pack(true),"edited Sub4 fallback changed");
    }
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void remove(Path dir)throws IOException{
        try(var walk=Files.walk(dir)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("native-local-palette-words");
        try{
            fallbackControls();
            if(args.length==4&&args[0].equals("--bench")){
                if(!args[1].equals("scalar")&&!args[1].equals("native-words"))throw new IllegalArgumentException("unknown pallet packing mode");
                benchmark(dir,args[1].equals("native-words"),Integer.parseInt(args[2]),Integer.parseInt(args[3]));return;
            }
            byte[] result=cases(dir);
            if(args.length==2&&args[0].equals("--emit"))Files.write(Path.of(args[1]),result);
            if(args.length==2&&args[0].equals("--native")){
                byte[] nativeBytes=Files.readAllBytes(Path.of(args[1]));
                check(Arrays.equals(nativeBytes,result),"actual native packing bytes differ: "+Arrays.mismatch(nativeBytes,result)+" lengths "+nativeBytes.length+"/"+result.length);
            }
            check(result.length==2052168&&SavedWorldWritePlan.digest(result).equals(NATIVE_SHA),"actual pinned native witness differs");
            System.out.println("native local block pack: 91 profiles, 372736 cells, 13 cold FULLs, "+result.length+" bytes, SHA-256 "+SavedWorldWritePlan.digest(result));
        }finally{remove(dir);}
    }
}

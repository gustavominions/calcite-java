package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.DataInputStream;
import java.util.zip.GZIPInputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.lang.management.ManagementFactory;

/** Physical stock chunk save, native shared SaveTables witness and scoped writer A/B. */
public final class StockPaletteSaveTablesTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final ChunkSectionNbt.Registry BLOCKS=STOCK.blockStates(), BIOMES=STOCK.biomes();
    private record Profile(ChunkPos at,RuntimePalette[] blocks,RuntimePalette[] biomes){}
    private static void check(boolean good,String message){if(!good)throw new AssertionError(message);}
    private static String hex(byte[] value){return HexFormat.of().formatHex(value);}
    private static byte[] hash(byte[] value)throws Exception{return MessageDigest.getInstance("SHA-256").digest(value);}
    private static RuntimePalette palette(RuntimePalette.Kind kind,ChunkSectionNbt.Registry registry,int[] keys){
        if(keys.length==1)return new RuntimePalette(kind,registry.size(),keys[0]);
        int bits=Math.max(kind.minBits,32-Integer.numberOfLeadingZeros(keys.length-1));
        BitStorage words=new BitStorage(bits,kind.entries());
        for(int i=0;i<kind.entries();i++)words.set(i,i%keys.length);
        return RuntimePalette.unpack(kind,registry.size(),new RuntimePalette.DiskData(keys,words.words()));
    }
    private static List<Profile> profiles(){
        // Actual stock default/string and non-default/property compounds, then mixed,
        // local 4/5/8-bit and global palettes. IDs stay within the pinned registry.
        var simple=new ArrayList<Integer>();var properties=new ArrayList<Integer>();
        for(int state=0;state<BLOCKS.size();state++){
            if(STOCK.defaultState(state)){if(simple.size()<300)simple.add(state);}
            else if(properties.size()<512)properties.add(state);
        }
        var rows=new ArrayList<Profile>();int[] widths={1,4,8,16,17,127,255,257};
        for(int p=0;p<widths.length;p++){
            var blocks=new RuntimePalette[24];var biomes=new RuntimePalette[24];
            for(int s=0;s<24;s++){
                int n=widths[p];int[] keys=new int[n];
                for(int j=0;j<n;j++){
                    List<Integer> pool=p==0||p==1?simple:p==2?properties:(j%3==0?simple:properties);
                    keys[j]=pool.get((s*3+j)%pool.size());
                }
                int k=p%4+1;int[] biome=new int[k];for(int j=0;j<k;j++)biome[j]=(s+j+p)%BIOMES.size();
                blocks[s]=palette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS,keys);biomes[s]=palette(RuntimePalette.Kind.BIOMES,BIOMES,biome);
            }
            rows.add(new Profile(new ChunkPos(p-4,3-p),blocks,biomes));
        }
        return List.copyOf(rows);
    }
    private static ChunkNbtDocument make(Profile p){
        var doc=ChunkNbtDocument.createFull(p.at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        var sections=new ArrayList<Tag>();var post=new ArrayList<Tag>();
        for(int s=0;s<p.blocks.length;s++){
            sections.add(ChunkSectionNbt.create(s-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS,p.blocks[s])
                    .withPalette(RuntimePalette.Kind.BIOMES,BIOMES,p.biomes[s]).nativeOrder().tag());
            post.add(new ListTag(0,List.of()));
        }
        fields.put("sections",new ListTag(10,sections));fields.put("PostProcessing",new ListTag(9,post));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void registryWitness()throws Exception {
        for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
            var registry=kind==RuntimePalette.Kind.BLOCK_STATES?BLOCKS:BIOMES;
            var digest=MessageDigest.getInstance("SHA-256");long size=0;
            for(int i=0;i<registry.size();i++){
                var row=StockPaletteSaveTables.palette(kind,registry,new int[]{i});
                var root=new Named("",new CompoundTag(Map.of("palette",row)));
                byte[] direct=StockPaletteSaveTables.write(root),uncached=NbtCodec.writeNamed(root);
                check(Arrays.equals(direct,uncached),"actual cached list entry differs "+kind+" "+i);
                byte[] bytes=NbtCodec.writeNetwork(row.elements().getFirst());
                check(Arrays.equals(bytes,NbtCodec.writeNetwork(registry.encode(i))),"trusted exact encoder "+kind+" "+i);
                digest.update(bytes);size+=bytes.length;
            }
            boolean blocks=kind==RuntimePalette.Kind.BLOCK_STATES;
            String actual=hex(digest.digest());
            check(registry.size()==(blocks?37840:68)&&size==(blocks?4430254:1700)&&actual.equals(blocks
                    ?"26a7b13ec5c2c4183a9855005a946f9313d49b26ba89045369b5da2d088942e0"
                    :"1c404b335e7ab46b44fbba2b359f7e86f2919792eca68fd1aecbf0521e3860be"),"all native registered payloads "+kind);
            System.out.printf("%s\t%d\t%d\t%s%n",blocks?"blocks":"biomes",registry.size(),size,actual);
        }
    }
    private static void guard()throws Exception{
        Tag authored=new CompoundTag(new LinkedHashMap<>(Map.of("id",new StringTag("fixture:unknown"),"properties",new CompoundTag(Map.of("b",new StringTag("x"))))));
        var registered=NbtCodec.cachePalettePayload(new StringTag("minecraft:stone"));
        var root=new Named("",new CompoundTag(Map.of("palette",new ListTag(10,List.of(authored)))));
        check(Arrays.equals(NbtCodec.writeNamed(root),NbtCodec.writeNamedWithPaletteCache(root,ignored->registered)),"foreign payload identity guard");
        // The same valid identity is not permission to skip the writer's depth limit.
        Tag leaf=new StringTag("minecraft:stone");var payload=NbtCodec.cachePalettePayload(leaf);
        Tag deep=new CompoundTag(Map.of("palette",new ListTag(8,List.of(leaf))));
        for(int i=0;i<64;i++)deep=new CompoundTag(Map.of("nested",deep));
        var bad=new Named("",deep);boolean refused=false;
        try{NbtCodec.writeNamedWithPaletteCache(bad,ignored->payload);}catch(IOException expected){refused=true;}
        check(refused,"cached payload cannot bypass depth");
        // Equal size/name is not the stock registry identity.
        var foreign=new ChunkSectionNbt.Registry(){public int size(){return BLOCKS.size();}public int decode(Tag value){return 0;}public Tag encode(int id){return authored;}};
        check(StockPaletteSaveTables.palette(RuntimePalette.Kind.BLOCK_STATES,foreign,new int[]{0})==null,"custom registry never interned");
        var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,foreign,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,foreign.size(),0));
        check(((ListTag)((CompoundTag)section.tag().children().get("block_states")).children().get("palette")).elements().getFirst()==authored,"custom owner unchanged");
    }
    private static void parallel()throws Exception {
        // Race the initial publication of the fixed entries rather than an already warm table.
        try(var pool=Executors.newFixedThreadPool(4)){
            var p=profiles();var start=new CountDownLatch(1);var jobs=new ArrayList<Callable<byte[]>>();
            for(int thread=0;thread<4;thread++)jobs.add(()->{start.await();var digest=MessageDigest.getInstance("SHA-256");
                for(var row:p){var doc=make(row);byte[] bytes=doc.bytes();check(Arrays.equals(bytes,NbtCodec.writeNamed(new Named("",doc.tag()))),"worker palette bytes");digest.update(bytes);}return digest.digest();});
            var futures=new ArrayList<Future<byte[]>>();for(var job:jobs)futures.add(pool.submit(job));start.countDown();
            var want=futures.getFirst().get();for(var f:futures)check(Arrays.equals(want,f.get()),"worker palette publication");
        }
    }
    private static void verify(Path folder)throws Exception {
        parallel();registryWitness();guard();
        Path java=Files.createDirectories(folder.resolve("java-region"));
        for(int i=0;i<8;i++){
            byte[] expected=Files.readAllBytes(folder.resolve("native-"+i+".nbt"));
            var original=ChunkNbtDocument.read(expected);var rebuilt=original;
            for(var section:original.sections()){
                section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS,section.palette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS).orElseThrow())
                        .withPalette(RuntimePalette.Kind.BIOMES,BIOMES,section.palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow()).nativeOrder();
                rebuilt=rebuilt.withSection(section);
            }
            byte[] actual=rebuilt.bytes();
            check(Arrays.equals(actual,NbtCodec.writeNamed(new Named("",rebuilt.tag()))),"cached raw differs from normal writer "+i);
            check(Arrays.equals(actual,expected),"native raw physical profile "+i+" "+actual.length+"/"+expected.length);
            var at=rebuilt.position();
            try(var file=AnvilRegionFile.open(java,at.regionX(),at.regionZ(),true)){rebuilt.writeTo(file,AnvilCompression.DEFLATE,123);}
            try(var javaFile=AnvilRegionFile.openReadOnly(java,at.regionX(),at.regionZ())){
                check(Arrays.equals(expected,javaFile.read(at).orElseThrow()),"cold Java physical "+i);
            }
            if(Files.isDirectory(folder.resolve("native-region")))try(var nativeFile=AnvilRegionFile.openReadOnly(folder.resolve("native-region"),at.regionX(),at.regionZ())){
                check(Arrays.equals(expected,nativeFile.read(at).orElseThrow()),"cold native physical "+i);
            }
            System.out.printf("chunk\t%d\t%d\t%s%n",i,actual.length,hex(hash(actual)));
        }
        System.out.println("cold\t8; identity/depth/custom guards; four concurrent writers");
    }
    private static byte[] once(List<Profile> profiles)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");for(var row:profiles)digest.update(make(row).bytes());return digest.digest();
    }
    private static void benchmark(int rounds,String group)throws Exception{
        var all=profiles();var p=switch(group){case "ordinary"->all.subList(0,5);case "dense"->all.subList(5,8);default->all;};var thread=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        thread.setThreadAllocatedMemoryEnabled(true);long id=Thread.currentThread().threadId();
        byte[] want=once(p);for(int i=0;i<8;i++)check(Arrays.equals(want,once(p)),"warm digest");
        for(int r=0;r<rounds;r++){
            long alloc=thread.getThreadAllocatedBytes(id),cpu=thread.getCurrentThreadCpuTime(),begin=System.nanoTime();
            for(int i=0;i<4;i++)check(Arrays.equals(want,once(p)),"measure digest");
            System.out.printf(Locale.ROOT,"%.3f\t%.3f\t%d\t%s%n",(System.nanoTime()-begin)/1e6,(thread.getCurrentThreadCpuTime()-cpu)/1e6,thread.getThreadAllocatedBytes(id)-alloc,hex(want));
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0){
            Path folder=Files.createTempDirectory("stock-save-tables-");
            try(var raw=StockPaletteSaveTablesTest.class.getResourceAsStream("/calcite/world/stock-save-tables-native.nbt.gz")){
                check(raw!=null,"bundled native stock palette saves");
                try(var in=new DataInputStream(new GZIPInputStream(raw))){
                    for(int i=0;i<8;i++){int n=in.readInt();check(n>0&&n<1<<20,"native fixture row size");byte[] row=in.readNBytes(n);check(row.length==n,"native fixture row truncation");Files.write(folder.resolve("native-"+i+".nbt"),row);}
                    check(in.read()==-1,"native fixture trailing data");
                }
                verify(folder);
            }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
            return;
        }
        switch(args[0]){
            case "emit"->{Path folder=Path.of(args[1]);Files.createDirectories(folder);var rows=profiles();
                for(int i=0;i<8;i++)Files.write(folder.resolve("input-"+i+".nbt"),make(rows.get(i)).bytes());}
            case "verify"->verify(Path.of(args[1]));
            case "bench"->benchmark(Integer.parseInt(args[1]),args.length>2?args[2]:"all");
            default->throw new IllegalArgumentException("mode");
        }
    }
}

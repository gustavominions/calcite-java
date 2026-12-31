package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/** Actual gzip storage parser, native complete raw roots and unchanged JDK modified UTF faults. */
public final class StockStorageUtfTest {
    private static final String RESOURCE="/calcite/runtime/stock-storage-utf-source.tsv";
    private static final String WORLD="MUTF café 世界😀";
    private static final long SEED=-123456789L;
    private record Expected(String label,int rawBytes,String rawSha,int storedBytes,String storedSha){}
    private static void check(boolean success,String what){if(!success)throw new AssertionError(what);}
    private static String hash(byte[] raw)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
    private static byte[] raw(Named root)throws IOException{return NbtCodec.writeNamed(root);}
    private static List<Expected> expected()throws IOException{
        try(var input=Objects.requireNonNull(StockStorageUtfTest.class.getResourceAsStream(RESOURCE))){
            var out=new ArrayList<Expected>();
            for(String line:new String(input.readAllBytes(),StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");out.add(new Expected(f[0],Integer.parseInt(f[1]),f[2],Integer.parseInt(f[3]),f[4]));
            }
            return List.copyOf(out);
        }
    }
    private static CompoundTag envelope(CompoundTag data){
        var root=new HashMap<String,Tag>();root.put("data",data);root.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        return new CompoundTag(root);
    }
    private static CompoundTag wide(){
        var data=new HashMap<String,Tag>();
        for(int i=0;i<12000;i++)data.put("entry_"+i+"_café_世界_😀",new StringTag("value_"+i+"_\u0000_é_世界_😀"));
        return envelope(new CompoundTag(data));
    }
    private static CompoundTag boundary(){
        var texts=new ArrayList<Tag>();
        for(int n:new int[]{0,1,63,64,65,8190,8191,8192,8193,32768,65535})texts.add(new StringTag("a".repeat(n)));
        texts.add(new StringTag("\u0000é世界😀"));texts.add(new StringTag("tail"));
        var data=new HashMap<String,Tag>();
        data.put("texts_\u0000_é_😀",new ListTag(8,texts));data.put("a".repeat(65535),new StringTag("maximum name"));
        data.put("empty",new StringTag(""));data.put("supplementary",new StringTag("日本語🚀"));
        return envelope(new CompoundTag(data));
    }
    private static LevelData level(){
        return new LevelData(WORLD,0,new LevelData.Difficulty("normal",false,false),false,0,
                new LevelData.Spawn("minecraft:overworld",new BlockPos(0,0,0),0,0),false,
                List.of(),false,List.of(),List.of(),Optional.empty(),Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of())),LevelData.VANILLA_FEATURES);
    }
    private static Named root(String label)throws Exception{
        return new Named("",switch(label){
            case "wide" -> wide();
            case "boundary" -> boundary();
            case "level" -> new CompoundTag(Map.of("Data",level().write(123456789L)));
            case "worldgen" -> envelope(StockWorldInitializer.presetSettings(SEED,"minecraft:normal",false,false,null));
            default -> throw new AssertionError(label);
        });
    }
    private static byte[] gzip(byte[] bytes,byte[] tail,boolean badTrailer)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var stream=new GZIPOutputStream(out)){stream.write(bytes);stream.write(tail);}
        byte[] compressed=out.toByteArray();if(badTrailer)compressed[compressed.length-8]^=1;
        return compressed;
    }
    private static Named read(Path path)throws IOException{
        return NbtCodec.readCompressedNamed(Files.newInputStream(path),NbtCodec.DEFAULT_LIMITS);
    }
    private static void exact(Named got,Named want,Expected expected)throws Exception{
        check(got.equals(want),"native typed root "+expected.label);
        byte[] bytes=raw(got);
        check(bytes.length==expected.rawBytes&&hash(bytes).equals(expected.rawSha),"native raw root "+expected.label);
    }

    // The unmodified JDK decoder remains the exact reference for complete
    // binary modified-UTF data, including Java's accepted noncanonical forms.
    private static byte[] prefix(byte[] payload,int declared){
        var out=new byte[payload.length+2];out[0]=(byte)(declared>>>8);out[1]=(byte)declared;
        System.arraycopy(payload,0,out,2,payload.length);return out;
    }
    private static byte[] stringRoot(byte[] encoded,boolean name)throws IOException{
        var out=new ByteArrayOutputStream();out.write(8);
        if(name){out.write(encoded);out.write(0);out.write(0);}
        else{out.write(0);out.write(0);out.write(encoded);}
        return out.toByteArray();
    }
    @FunctionalInterface private interface Reading{Named get()throws IOException;}
    private static void refusal(Reading attempt,Class<? extends IOException> type,String message)throws Exception{
        try{attempt.get();throw new AssertionError("expected stored refusal");}
        catch(IOException invalid){
            check(invalid.getClass().equals(type)&&Objects.equals(invalid.getMessage(),message),
                    "stored refusal changed: "+invalid.getClass()+"/"+invalid.getMessage()+" expected "+type+"/"+message);
        }
    }
    private static void jdkCase(byte[] payload)throws Exception{
        byte[] encoded=prefix(payload,payload.length);String expected;
        try(var input=new DataInputStream(new ByteArrayInputStream(encoded))){expected=input.readUTF();}
        catch(UTFDataFormatException malformed){
            for(boolean name:new boolean[]{false,true}){
                var compressed=gzip(stringRoot(encoded,name),new byte[0],false);
                refusal(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(compressed),NbtCodec.DEFAULT_LIMITS),
                        UTFDataFormatException.class,malformed.getMessage());
            }
            return;
        }
        for(boolean name:new boolean[]{false,true}){
            byte[] wire=stringRoot(encoded,name);
            var stored=NbtCodec.readCompressedNamed(new ByteArrayInputStream(gzip(wire,new byte[0],false)),NbtCodec.DEFAULT_LIMITS);
            var want=name?new Named(expected,new StringTag("")):new Named("",new StringTag(expected));
            check(stored.equals(want)&&stored.equals(NbtCodec.readNamed(wire,NbtCodec.DEFAULT_LIMITS)),"JDK modified UTF value/name");
        }
    }
    private static int utfCases()throws Exception{
        int cases=0;
        for(int a=0;a<256;a++){jdkCase(new byte[]{(byte)a});cases++;}
        for(int a:new int[]{0xc0,0xc2,0xdf,0xe0,0xed,0xef,0xf0,0xff})for(int b=0;b<256;b++){
            jdkCase(a>=0xe0&&a<0xf0?new byte[]{(byte)a,(byte)b,(byte)0x80}:new byte[]{(byte)a,(byte)b});cases++;
        }
        for(byte[] payload:List.of(new byte[0],new byte[]{(byte)0xc0,(byte)0x80},
                new byte[]{(byte)0xed,(byte)0xa0,(byte)0xbd,(byte)0xed,(byte)0xb8,(byte)0x80},
                new byte[]{(byte)0xe0,(byte)0x80,(byte)0x80},new byte[]{(byte)0xed,(byte)0xa0,(byte)0x80},
                new byte[]{(byte)0xed,(byte)0xb0,(byte)0x80},new byte[]{(byte)0xe2,(byte)0x82})){
            jdkCase(payload);cases++;
        }
        // Complete gzip with incomplete string bytes (not recovery/salvage).
        for(int n:new int[]{1,2,63,64,8192,65535}){
            byte[] incomplete=prefix(new byte[n-1],n);
            byte[] root=stringRoot(incomplete,false);
            byte[] compressed=gzip(root,new byte[0],false);
            refusal(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(compressed),NbtCodec.DEFAULT_LIMITS),
                    EOFException.class,null);
        }
        return cases;
    }
    private static final class Counted extends ByteArrayInputStream {
        long seen;Counted(byte[] bytes){super(bytes);}
        @Override public synchronized int read(byte[] bytes,int offset,int length){
            int n=super.read(bytes,offset,length);if(n>0)seen+=n;return n;
        }
        @Override public synchronized int read(){int c=super.read();if(c>=0)seen++;return c;}
    }
    private static long limitsAndTail(Named original)throws Exception{
        byte[] bytes=raw(original),tail=new byte[1<<20];new Random(17).nextBytes(tail);
        byte[] stored=gzip(bytes,tail,true);var count=new Counted(stored);
        var limits=new Limits(64,65536,bytes.length,1048576);
        check(NbtCodec.readCompressedNamed(count,limits).equals(original)&&count.seen<stored.length/4,"root prefix/trailer");
        Class<? extends IOException> limitType;
        try{
            NbtCodec.readCompressedNamed(new ByteArrayInputStream(stored),new Limits(64,65536,bytes.length-1,1048576));
            throw new AssertionError("byte quota did not reject");
        }catch(IOException e){
            check(e.getClass().getSimpleName().equals("StoredByteLimit"),"root quota type");
            check(e.getMessage().equals("stored NBT root exceeds configured byte budget"),"root quota message");
            limitType=e.getClass();
        }
        // The exact UTF-length allowance is checked before consuming or
        // allocating payload. Retain the same storage-specific refusal.
        byte[] string=gzip(stringRoot(prefix(new byte[500],500),false),new byte[0],false);
        refusal(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(string),new Limits(64,100,499,1048576)),
                limitType,"stored NBT root exceeds configured byte budget");
        return count.seen;
    }
    private static void physical(Path temp,Path sourceLevel,Path sourceGen)throws Exception{
        Path world=Files.createDirectory(temp.resolve("world")),level=world.resolve("level.dat"),
                gen=Files.createDirectories(world.resolve("data/minecraft")).resolve("world_gen_settings.dat");
        Files.copy(sourceLevel,level);Files.copy(sourceGen,gen);
        byte[] first=Files.readAllBytes(level),second=Files.readAllBytes(gen);
        var levelTime=Files.getLastModifiedTime(level);var genTime=Files.getLastModifiedTime(gen);
        check(LevelDatFile.readCurrent(world).name().equals(WORLD),"ordinary level metadata text");
        for(int i=0;i<2;i++){
            try(var held=SavedWorldStart.openForStockStartup(world,null,null,0)){
                check(held.metadata().name().equals(WORLD)&&held.commandSeed()==SEED&&!held.metadata().initialized(),"ordinary cold metadata");
            }
        }
        check(Arrays.equals(first,Files.readAllBytes(level))&&Arrays.equals(second,Files.readAllBytes(gen))
                &&levelTime.equals(Files.getLastModifiedTime(level))&&genTime.equals(Files.getLastModifiedTime(gen)),
                "read-only actual stock metadata changed");
    }
    private static void cleanup(Path root)throws IOException{
        try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
    }
    public static void main(String[] args)throws Exception{
        var wants=expected();check(wants.size()==4,"native source inventory");
        if(args.length==2&&args[0].equals("--bench")){benchmark(Path.of(args[1]),wants.getFirst());return;}
        Path temp=Files.createTempDirectory("stock-storage-utf");
        try{
            long nativeBytes=0;Path nativeDir=args.length==0?null:Path.of(args[0]);
            for(var row:wants){
                var want=root(row.label);Path local=temp.resolve(row.label+".dat");
                byte[] wire=raw(want);check(wire.length==row.rawBytes&&hash(wire).equals(row.rawSha),"native fixture construction "+row.label);
                Files.write(local,gzip(wire,new byte[0],false));
                exact(read(local),want,row);
                if(nativeDir!=null){
                    Path nativeFile=nativeDir.resolve(row.label+".dat");
                    byte[] nativeStored=Files.readAllBytes(nativeFile);
                    check(nativeStored.length==row.storedBytes&&hash(nativeStored).equals(row.storedSha),"native gzip image");
                    check(Arrays.equals(wire,Files.readAllBytes(nativeDir.resolve(row.label+".nbt"))),"actual native raw image");
                    exact(read(nativeFile),want,row);
                }
                nativeBytes+=wire.length;
            }
            physical(temp,nativeDir==null?temp.resolve("level.dat"):nativeDir.resolve("level.dat"),
                    nativeDir==null?temp.resolve("worldgen.dat"):nativeDir.resolve("worldgen.dat"));
            int cases=utfCases();long seen=limitsAndTail(root("boundary"));
            System.out.println("storage modified UTF: "+nativeBytes+" exact native decompressed bytes, actual level/generator and two cold opens; "
                    +(cases*2)+" JDK complete name/value cases, six truncations, quota and prefix read "+seen+" compressed bytes");
        }finally{cleanup(temp);}
    }

    private static void benchmark(Path nativeDir,Expected source)throws Exception{
        Path file=nativeDir.resolve("wide.dat");Named want=root("wide");
        var threads=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        check(threads.isThreadAllocatedMemorySupported(),"JVM allocation counters");
        if(!threads.isThreadAllocatedMemoryEnabled())threads.setThreadAllocatedMemoryEnabled(true);
        int reads=8;
        for(int i=0;i<5;i++){
            long tid=Thread.currentThread().threadId();
            long before=System.nanoTime(),cpuBefore=threads.getCurrentThreadCpuTime(),allocated=threads.getThreadAllocatedBytes(tid);
            Named got=null;for(int j=0;j<reads;j++)got=read(file);
            long wall=System.nanoTime()-before,cpu=threads.getCurrentThreadCpuTime()-cpuBefore,bytes=threads.getThreadAllocatedBytes(tid)-allocated;
            exact(got,want,source);
            if(i>=2)System.out.printf(Locale.ROOT,"%.3f\t%.3f\t%d\t%s%n",wall/1e6,cpu/1e6,bytes,source.rawSha);
        }
    }
}

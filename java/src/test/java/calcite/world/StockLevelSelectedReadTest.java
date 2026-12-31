package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Actual selected native LevelData read, physical current level.dat and
 * unchanged generic migration/recovery interpretation. */
public final class StockLevelSelectedReadTest {
    private static final int LAST=1729;
    private static volatile long sink;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag base(){return LevelData.parseSnbt("{LevelName:'selected',Time:42L,initialized:1b,ServerBrands:['vanilla'],DataPacks:{Enabled:['vanilla'],Disabled:[]}}").write(LAST);}
    private static CompoundTag with(CompoundTag original,String key,Tag value){var fields=new LinkedHashMap<>(original.children());fields.put(key,value);return new CompoundTag(fields);}
    private static CompoundTag with(CompoundTag original,Map<String,Tag> changes){var fields=new LinkedHashMap<>(original.children());fields.putAll(changes);return new CompoundTag(fields);}
    private static List<CompoundTag> cases(){
        var out=new ArrayList<CompoundTag>();var base=base();out.add(base);
        // Native Number conversions, including negative fractional truncation,
        // long low bits, NaN, infinities, and numeric booleans.
        for(Tag n:List.of(new ByteTag((byte)-1),new ShortTag((short)2),new IntTag(3),new LongTag(4294967297L),
                new FloatTag(-0.5f),new DoubleTag(-123.625),new DoubleTag(Double.NaN),new DoubleTag(Double.POSITIVE_INFINITY)))
            out.add(with(base,Map.of("GameType",n,"Time",n,"allowCommands",n,"initialized",n,"WasModded",n)));
        // Native mixed lists, numeric arrays, empty-array codec compatibility,
        // duplicate brands and removed flags, partial invalid history entries.
        var variants=List.of("{ServerBrands:['one','two','one',7],removed_features:['z','a','z',2],version_history:[1,2.9f,'bad',5L]}",
                "{ServerBrands:[B;1b,2b],removed_features:[I;0],version_history:[B;-7b,9b],singleplayer_uuid:[B;1b,2b,3b,4b]}",
                "{version_history:[L;4294967297L,-2L],singleplayer_uuid:[L;4294967297L,-2L,3L,4L]}",
                "{version_history:[I;],singleplayer_uuid:[I;1,2,3]}",
                "{version_history:[1.5f,-2.5d,3b,4s],singleplayer_uuid:[1.5f,-2.5d,3b,4s]}",
                "{version_history:'bad',ServerBrands:'bad',removed_features:'bad',singleplayer_uuid:[1,2,'bad',4]}",
                "{ServerBrands:[],version_history:[L;],removed_features:[L;]}",
                "{ServerBrands:['Aa','BB','one','two','Aa'],removed_features:['Aa','BB','xx','yy','Aa']}",
                "{DataPacks:{Enabled:[],Disabled:[I;]},enabled_features:[B;]}",
                "{DataPacks:{Enabled:['vanilla','file/example'],Disabled:['old']},enabled_features:['vanilla','minecraft:trade_rebalance']}",
                "{DataPacks:{Enabled:['vanilla',1],Disabled:[]},enabled_features:['unknown']}",
                "{DataPacks:{Enabled:[L;],Disabled:[B;]},enabled_features:[I;]}",
                "{DataPacks:{Enabled:'vanilla',Disabled:[]},enabled_features:['minecraft:redstone_experiments','minecart_improvements']}",
                "{DataPacks:{Enabled:['vanilla']},enabled_features:['vanilla','unknown']}",
                "{difficulty_settings:{difficulty:'hard',hardcore:1.5f,locked:-0.5d},spawn:{dimension:'the_end',pos:[L;4294967297L,-2L,3L],yaw:-180f,pitch:90d}}",
                "{difficulty_settings:{difficulty:'easy',hardcore:0b,locked:1s},spawn:{dimension:':overworld',pos:[1b,2s,-3.5f],yaw:180f,pitch:-90d}}",
                "{difficulty_settings:{difficulty:'invalid',hardcore:1b,locked:1b},spawn:{dimension:'invalid namespace:x',pos:[I;1,2,3],yaw:0f,pitch:0f}}",
                "{difficulty_settings:{difficulty:'easy',hardcore:0b},spawn:{dimension:'overworld',pos:[I;1,2,3,4],yaw:0f,pitch:0f}}",
                "{difficulty_settings:{difficulty:'hard',hardcore:'bad',locked:1b},spawn:{dimension:'minecraft:the_nether',pos:[I;1,2,3],yaw:181f,pitch:0f}}",
                "{spawn:{dimension:'fixture:deep',pos:[B;1b,-2b,3b],yaw:-0f,pitch:-0d}}",
                "{spawn:{dimension:'the_end',pos:[1,2,'bad'],yaw:1f,pitch:2f}}",
                "{LevelName:3,allowCommands:'true',initialized:'false',WasModded:'true'}");
        for(var text:variants)out.add(with(base,ChunkSidecarNbt.snbt(text).children()));
        out.add(with(base,"spawn",new CompoundTag(Map.of("dimension",new StringTag("overworld"),"pos",new IntArrayTag(new int[]{1,2,3}),"yaw",new FloatTag(Float.NaN),"pitch",new FloatTag(0)))));
        // Physical opaque unknown contents are never reinterpreted by the typed reader.
        int[] opaque=new int[32768];for(int i=0;i<opaque.length;i++)opaque[i]=i*1234567;
        out.add(with(base,"fixture:opaque",new CompoundTag(Map.of("array",new IntArrayTag(opaque),"value",new StringTag("keep exactly")))));
        return out;
    }
    private static void write(Path world,CompoundTag data)throws Exception{
        Files.createDirectories(world);var root=new CompoundTag(Map.of("Data",data,"fixture:envelope",new StringTag("keep")));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(world.resolve("level.dat")))){gzip.write(NbtCodec.writeNamed(new Named("current",root)));}
    }
    private static CompoundTag rawData(Path file)throws Exception{
        try(var in=Files.newInputStream(file)){return (CompoundTag)((CompoundTag)NbtCodec.readCompressedNamed(in,NbtCodec.DEFAULT_LIMITS).tag()).children().get("Data");}
    }
    private static byte[] unnamed(Tag data)throws Exception{
        return NbtCodec.writeNamed(new Named("",data));
    }
    private static void word(ByteArrayOutputStream b,int v){for(int i=0;i<4;i++)b.write(v>>>(8*i));}
    private static void fixtures(Path root)throws Exception{
        var cases=cases();var manifest=new ByteArrayOutputStream();word(manifest,cases.size());int i=0;
        for(var data:cases){
            var world=root.resolve("case"+i++);write(world,data);var raw=Files.readAllBytes(world.resolve("level.dat"));
            var physical=rawData(world.resolve("level.dat"));var expected=LevelData.parse(physical);var actual=LevelDatFile.readCurrentOrdinary(world);
            check(expected.equals(actual)&&expected.equals(LevelDatFile.readCurrent(world)),"selected physical parser differs case "+(i-1));
            check(Arrays.equals(raw,Files.readAllBytes(world.resolve("level.dat"))),"read mutated physical data");
            byte[] nativeInput=unnamed(physical);word(manifest,nativeInput.length);manifest.writeBytes(nativeInput);
        }
        Files.write(root.resolve("manifest.bin"),manifest.toByteArray());
        System.out.println(cases.size()+" physical current level.dat typed reads exact against retained generic owner");
    }
    private static void nativeProof(Path root,Path nativeFile)throws Exception{
        var expected=ByteBuffer.wrap(Files.readAllBytes(nativeFile)).order(ByteOrder.LITTLE_ENDIAN);int count=expected.getInt();check(count==cases().size(),"native case count");long bytes=0;
        for(int i=0;i<count;i++){
            byte[] nativeRow=new byte[expected.getInt()];expected.get(nativeRow);bytes+=nativeRow.length;
            var world=root.resolve("case"+i);byte[] javaRow=unnamed(LevelDatFile.readCurrentOrdinary(world).write(LAST));
            check(Arrays.equals(nativeRow,javaRow),"native canonical LevelData bytes differ "+i);
        }
        check(!expected.hasRemaining(),"native suffix");System.out.println(count+" native LevelData.parse/write rows, "+bytes+" canonical bytes exact");
    }
    private static void refusals(Path root)throws Exception{
        var cases=List.of(with(base(),"DataVersion",new IntTag(0)),with(base(),"version",new IntTag(LevelData.MCREGION_FORMAT)),
                with(base(),"Version",new CompoundTag(Map.of("Series",new StringTag("foreign")))));
        for(int i=0;i<cases.size()+1;i++){
            var path=root.resolve("refuse"+i);
            if(i==cases.size()){Files.createDirectories(path);Files.write(path.resolve("level.dat"),new byte[]{1,2,3});}
            else write(path,cases.get(i));
            byte[] raw=Files.readAllBytes(path.resolve("level.dat"));String old;
            try{LevelDatFile.readCurrent(path);throw new AssertionError("generic admitted invalid metadata");}catch(IOException rejected){old=rejected.getMessage();}
            try{LevelDatFile.readCurrentOrdinary(path);throw new AssertionError("selected read admitted invalid metadata");}
            catch(IOException rejected){check(Objects.equals(old,rejected.getMessage()),"different refusal");}
            check(Arrays.equals(raw,Files.readAllBytes(path.resolve("level.dat"))),"refusal wrote source");
        }
    }
    private static void physicalClock(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var path=root.resolve("level.dat");var data=rawData(path);var opaque=cases().getLast().children().get("fixture:opaque");
        write(root,with(data,"fixture:opaque",opaque));byte[] before=Files.readAllBytes(path);
        try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(root)){
            check(owner.dataPacks().enabled().equals(List.of("vanilla"))&&!owner.dataPacks().hasWorldChanges(),"ordinary pack gate");
            // A readable but different current primary is still stale before
            // clock acceptance. Restore exactly before the allowed call.
            write(root,with(rawData(path),"Time",new LongTag(12346)));
            try{owner.prepareStockClockSave();throw new AssertionError("accepted stale current clock source");}
            catch(IOException rejected){check(rejected.getMessage().contains("time save source changed"),rejected.toString());}
            Files.write(path,before);
            var clock=owner.prepareStockClockSave();var start=clock.start();
            check(start.metadata().equals(LevelDatFile.readCurrentOrdinary(root)),"actual clock receipt selected state");
            check(Arrays.equals(before,Files.readAllBytes(path)),"clock read wrote metadata");
            clock.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),LAST,null);
        }
        check(Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat_old"))),"previous raw image not preserved");
        check(opaque.equals(rawData(path).children().get("fixture:opaque")),"ordinary clock save lost opaque tag");
        try(var cold=SavedWorldStart.openWithPlayerPoseContinuity(root)){
            check(cold.stockClockStart().metadata().time()==12346,"cold clock time");
            check(opaque.equals(rawData(path).children().get("fixture:opaque")),"cold opaque loss");
        }
        System.out.println("actual stock clock source and ordinary checkpoint, stale current refusal, 4 invalid current controls, exact old opaque body preserved, cold current time");
    }
    private static long[] measured(List<Path> paths,boolean typed,int rounds)throws Exception{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long thread=Thread.currentThread().threadId();long alloc=bean.getThreadAllocatedBytes(thread),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();long sum=0;
        for(int i=0;i<rounds;i++)for(Path path:paths){var data=typed?LevelDatFile.readCurrentOrdinary(path):LevelDatFile.readCurrent(path);sum+=data.time()+data.brands().size();}
        long wall=System.nanoTime()-start,spent=bean.getCurrentThreadCpuTime()-cpu,allocated=bean.getThreadAllocatedBytes(thread)-alloc;sink=sum;return new long[]{wall,spent,allocated,sum};
    }
    private static void bench(Path root)throws Exception{
        int count=cases().size();var small=new ArrayList<Path>();for(int i=0;i<count-1;i++)small.add(root.resolve("case"+i));
        for(String profile:List.of("normal","opaque")){
            var paths=profile.equals("normal")?small:List.of(root.resolve("case"+(count-1)));int rounds=profile.equals("normal")?25:20;
            measured(paths,false,rounds/2);measured(paths,true,rounds/2);
            for(int i=0;i<8;i++){boolean typed=i%4==1||i%4==2;var r=measured(paths,typed,rounds);
                System.out.printf(Locale.ROOT,"%s\t%s\t%.3f\t%.3f\t%d\t%d%n",profile,typed?"B":"A",r[0]/1e6,r[1]/1e6,r[2],r[3]);}
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2){Path root=Path.of(args[1]);if(args[0].equals("--prove")){Files.createDirectories(root);fixtures(root);return;}if(args[0].equals("--bench")){bench(root);return;}}
        if(args.length==3&&args[0].equals("--native")){nativeProof(Path.of(args[1]),Path.of(args[2]));return;}
        Path root=Files.createTempDirectory("stock-level-selected");try{fixtures(root.resolve("fixtures"));refusals(root.resolve("invalid"));physicalClock(root.resolve("clock"));}
        finally{try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

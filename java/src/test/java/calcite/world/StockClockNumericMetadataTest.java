package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native nbt.tag number_float and number_bool as actual clock state codecs
 * use them, including physical global + realm metadata. */
public final class StockClockNumericMetadataTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end",DEEP="fixture:deep";
    private static final String CLOCK="data/minecraft/world_clocks.dat",
            BORDER="dimensions/fixture/deep/data/minecraft/world_border.dat";
    private static final StringTag EXTRA=new StringTag("keep numeric clock fixture");
    private static CompoundTag state(long total,Tag partial,Tag paused){
        return new CompoundTag(Map.of("total_ticks",new LongTag(total),"partial_tick",partial,"rate",new FloatTag(1),
                "paused",paused,"fixture:state",EXTRA));
    }
    private static CompoundTag bank(Tag partial,Tag paused,Tag endPartial,Tag endPaused){
        return new CompoundTag(Map.of("overworld",state(100,partial,paused),":the_end",state(-200,endPartial,endPaused)));
    }
    private static void write(Path path,CompoundTag body)throws IOException{
        Files.createDirectories(path.getParent());
        var fields=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",body,"fixture:envelope",EXTRA));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){gzip.write(NbtCodec.writeNamed(new Named("numeric clocks",fields)));}
    }
    private static CompoundTag body(Path path)throws IOException{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));assert doc.name().equals("numeric clocks");
        var root=(CompoundTag)doc.tag();assert EXTRA.equals(root.children().get("fixture:envelope"));
        return (CompoundTag)root.children().get("data");
    }
    private static void parsed(SavedWorldClocks clocks,boolean first,boolean second){
        var a=clocks.clocks().getFirst();var b=clocks.clocks().getLast();
        assert Float.floatToRawIntBits(a.partialTick())==0&&Float.floatToRawIntBits(b.partialTick())==0;
        assert a.paused()==first&&b.paused()==second;
        assert a.rate()==1f&&b.rate()==1f;
    }
    private static void packed(CompoundTag bank,boolean first,boolean second,long over,long end){
        assert bank.children().keySet().equals(Set.of(OVER,END));
        for(var name:List.of(OVER,END)){
            var state=(CompoundTag)bank.children().get(name);
            assert !state.children().containsKey("partial_tick")&&!state.children().containsKey("rate");
            assert new LongTag(name.equals(OVER)?over:end).equals(state.children().get("total_ticks"));
            boolean paused=name.equals(OVER)?first:second;
            assert paused?new ByteTag((byte)1).equals(state.children().get("paused")):!state.children().containsKey("paused");
            assert EXTRA.equals(state.children().get("fixture:state"));
        }
    }
    private static void vectors(){
        var rows=List.<Tag>of(new ByteTag((byte)1),new IntTag(256),new LongTag(Long.MIN_VALUE),new FloatTag(Float.NaN),
                new DoubleTag(Double.NaN),new FloatTag(Float.NEGATIVE_INFINITY),new DoubleTag(Double.POSITIVE_INFINITY),
                new DoubleTag(Double.MIN_VALUE),new FloatTag(-0f),new DoubleTag(-0d),new IntTag(0));
        for(int i=0;i<rows.size();i++){
            var bank=SavedWorldClocks.load(Optional.of(bank(new FloatTag(-0f),rows.get(i),new DoubleTag(-Double.MIN_VALUE),rows.get(i))));
            parsed(bank,i<8,i<8);
            for(var tag:bank.pack().children().values())assert !((CompoundTag)tag).children().containsKey("partial_tick");
        }
        try{SavedWorldClocks.load(Optional.of(bank(new FloatTag(0f),new StringTag("true"),new FloatTag(0f),new ByteTag((byte)0))));
            throw new AssertionError("nonnumeric bool accepted");}
        catch(IllegalArgumentException expected){assert expected.getMessage().contains("paused");}
    }
    public static void main(String[] args)throws Exception{
        vectors();
        var scratch=Files.createTempDirectory("stock-clock-numeric");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var shared=bank(new FloatTag(-0f),new DoubleTag(Double.NaN),new DoubleTag(-Double.MIN_VALUE),new FloatTag(Float.NEGATIVE_INFINITY));
            var local=bank(new DoubleTag(-0d),new IntTag(256),new FloatTag(-0f),new DoubleTag(-0d));
            var settings=new CompoundTag(Map.of("clocks",local,"fixture:settings",EXTRA));
            var border=new CompoundTag(Map.of("center_x",new DoubleTag(40),"center_z",new DoubleTag(-12),
                    "damage_per_block",new DoubleTag(.2),"safe_zone",new DoubleTag(5),"warning_blocks",new IntTag(8),
                    "warning_time",new IntTag(300),"size",new DoubleTag(3000),"lerp_time",new LongTag(0),
                    "lerp_target",new DoubleTag(0),"calcite:world_settings",settings));
            write(world.resolve(CLOCK),shared);write(world.resolve(BORDER),border);
            var before=new LinkedHashMap<String,byte[]>();
            for(var path:List.of("level.dat",CLOCK,BORDER))before.put(path,Files.readAllBytes(world.resolve(path)));
            var expected=new LinkedHashMap<String,byte[]>();
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                // Actual world-open metadata and network clocks see the same
                // normalized zero, not a signed zero carried into the wire.
                for(var c:owner.clocks())assert Float.floatToRawIntBits(c.partialTick())==0&&c.rate()==0f;
                var clock=owner.prepareStockClockSave();var initial=clock.start().clocks();
                parsed(initial.global(),true,true);parsed(initial.effective(DEEP),true,false);
                for(var image:before.entrySet())assert Arrays.equals(image.getValue(),Files.readAllBytes(world.resolve(image.getKey())));
                var next=initial.tick(true,true);owner.rescueTick(12346);
                clock.checkpoint(12346,next,20000,null,null,owner.borderSettings());
                packed(body(world.resolve(CLOCK)),true,true,100,-200);
                var savedSettings=(CompoundTag)body(world.resolve(BORDER)).children().get("calcite:world_settings");
                assert EXTRA.equals(savedSettings.children().get("fixture:settings"));
                packed((CompoundTag)savedSettings.children().get("clocks"),true,false,100,-199);
                for(var path:before.keySet())expected.put(path,Files.readAllBytes(world.resolve(path)));
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.torn()==0;
                var records=new HashMap<String,byte[]>();
                for(var batch:journal.batches())for(var record:batch.records())records.put(record.key(),record.payload());
                for(var image:expected.entrySet())assert Arrays.equals(image.getValue(),records.get(image.getKey())):image.getKey();
            }
            for(var image:before.entrySet())Files.write(world.resolve(image.getKey()),image.getValue());
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                for(var image:expected.entrySet())assert Arrays.equals(image.getValue(),Files.readAllBytes(world.resolve(image.getKey())));
                var reopened=owner.stockClockStart().clocks();
                parsed(reopened.global(),true,true);parsed(reopened.effective(DEEP),true,false);
                assert reopened.effective(DEEP).clocks().getLast().totalTicks()==-199;
            }
            System.out.println("stock clock numeric metadata: 11 native boolean/zero vectors, actual shared+realm canonical default omission, exact journal and cold replay");
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}

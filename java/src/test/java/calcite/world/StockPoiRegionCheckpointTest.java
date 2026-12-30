package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Natural stock load/repair/checkpoint; before and after physical rows can
 * also be replayed by the pinned native POI I/O owner. No fake list injection. */
public final class StockPoiRegionCheckpointTest {
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/";
    private static final List<ChunkPos> POS=positions();
    private static List<ChunkPos> positions(){
        var all=new ArrayList<ChunkPos>();
        for(int x=0;x<7;x++)all.add(new ChunkPos(-33-x,-63));
        for(int x=0;x<5;x++)all.add(new ChunkPos(32+x,17));
        for(int x=0;x<4;x++)all.add(new ChunkPos(-65-x,32));
        return List.copyOf(all);
    }
    private static final ChunkPos EXTRA=new ChunkPos(-62,-62);
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static CompoundTag initial(ChunkPos at){
        var row=new PoiChunkData.Record((at.x()<<4)+7,66,(at.z()<<4)+4,"minecraft:home",1);
        return PoiChunkData.writeCurrent(new PoiChunkData.Chunk(-4,24,Map.of(4,new PoiChunkData.Section(false,List.of(row)))));
    }
    private static byte[] expected(ChunkPos at)throws Exception{
        var next=new PoiChunkData.Record((at.x()<<4)+2,67,(at.z()<<4)+4,"minecraft:lodestone",0);
        return ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(-4,24,Map.of(4,new PoiChunkData.Section(true,List.of(next))))));
    }
    private static ChunkNbtDocument terrain(ChunkPos at)throws Exception{
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        palette.set(2,3,4,states.decode(new StringTag("minecraft:lodestone")));
        var bare=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(bare.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return bare.withTag(new CompoundTag(fields));
    }
    private static void put(Path dir,ChunkPos at,byte[] body)throws Exception{
        try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){file.write(at,body,AnvilCompression.DEFLATE,42);}
    }
    private static byte[] read(Path dir,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static Path poi(Path world){return world.resolve(FOLDER+"poi");}
    private static List<String> nativeRows()throws IOException{
        try(var in=StockPoiRegionCheckpointTest.class.getResourceAsStream("stock-poi-checkpoint-native.tsv")){
            if(in==null)throw new IOException("native POI checkpoint reference missing");
            return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();
        }
    }
    private static void fixture(Path world)throws Exception{
        Files.createDirectories(world);SavedWorldStartTest.setUp(world);
        var rows=nativeRows();check(rows.size()==POS.size(),"native row count");int i=0;
        for(var at:POS){
            var n=rows.get(i++).split("\t");
            check(n.length==4&&Integer.parseInt(n[0])==at.x()&&Integer.parseInt(n[1])==at.z()
                    &&Arrays.equals(HexFormat.of().parseHex(n[2]),ChunkSidecarNbt.write(initial(at)))
                    &&Arrays.equals(HexFormat.of().parseHex(n[3]),expected(at)),"native POI images/order "+at);
            put(world.resolve(FOLDER+"region"),at,terrain(at).bytes());
            put(poi(world),at,ChunkSidecarNbt.write(initial(at)));
        }
        put(poi(world),EXTRA,ChunkSidecarNbt.write(initial(EXTRA)));
    }
    private static void admit(SavedWorldStart owner,Path w,boolean repaired)throws Exception{
        var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(w.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        var store=owner.openStockChunkStorage(DIM,(CompoundTag)doc.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        for(var at:POS){
            check(store.load(at).isPresent(),"missing FULL "+at);
            var pending=owner.pendingStockPoi(DIM,at);
            if(repaired)check(pending.isEmpty(),"clean cold row rescheduled "+at);
            else check(Arrays.equals(ChunkSidecarNbt.write(pending.orElseThrow()),expected(at)),"wrong repaired row "+at);
        }
    }
    private static void verify(Path w)throws Exception{
        try(var owner=SavedWorldStart.open(w)){admit(owner,w,true);}
        for(var at:POS){
            check(Arrays.equals(read(poi(w),at),expected(at)),"cold POI "+at);
            check(Arrays.equals(read(w.resolve(FOLDER+"region"),at),terrain(at).bytes()),"terrain was rewritten "+at);
        }
        check(Arrays.equals(read(poi(w),EXTRA),ChunkSidecarNbt.write(initial(EXTRA))),"unrelated slot changed");
    }
    private static void snapshot(Path w,Path out,String phase)throws IOException{
        if(out==null)return;Path dir=Files.createDirectories(out.resolve(phase));for(var at:POS)
            Files.copy(poi(w).resolve(at.regionFilename()),dir.resolve(at.regionFilename()),StandardCopyOption.REPLACE_EXISTING);
    }
    private static void physical(Path root,Path out,int expectedForces)throws Exception{
        var w=root.resolve("world");fixture(w);snapshot(w,out,"before");
        Path capture=root.resolve("capture.jfr");var unique=new LinkedHashSet<Path>();for(var at:POS)unique.add(poi(w).resolve(at.regionFilename()));
        try(var owner=SavedWorldStart.open(w);var recording=new Recording()){
            admit(owner,w,false);
            recording.enable("jdk.FileForce").withThreshold(Duration.ZERO);
            recording.start();owner.checkpointStockPois();recording.stop();recording.dump(capture);
            check(owner.poiWait()==null,"POI wait not retired");
            for(var at:POS)check(owner.pendingStockPoi(DIM,at).isEmpty(),"accepted row still pending "+at);
        }
        int forces=0;
        for(var e:RecordingFile.readAllEvents(capture))if(e.getEventType().getName().equals("jdk.FileForce")
                &&unique.contains(Path.of(e.getString("path")).toAbsolutePath().normalize())){
            check(e.getBoolean("metaData"),"non-metadata force");forces++;
        }
        verify(w);snapshot(w,out,"after");
        check(forces==expectedForces,"expected "+expectedForces+" actual POI file forces, saw "+forces);
        System.out.println("16 pending canonical repairs across 3 signed regions, "+forces+" physical file forces, cold exact");
    }
    private static void stale(Path root)throws Exception{
        var w=root.resolve("stale");fixture(w);
        var changed=POS.get(4);var source=read(poi(w),changed);byte[] outside;
        try(var owner=SavedWorldStart.open(w)){
            admit(owner,w,false);
            var ext=new LinkedHashMap<>(initial(changed).children());ext.put("fixture:outside",new IntTag(172));
            outside=ChunkSidecarNbt.write(new CompoundTag(ext));put(poi(w),changed,outside);
            try{owner.checkpointStockPois();throw new AssertionError("stale row accepted");}
            catch(IOException rejected){check(rejected.getMessage().contains("changed after preparation"),rejected.toString());}
            for(int i=0;i<POS.size();i++){
                var at=POS.get(i);check(owner.pendingStockPoi(DIM,at).isEmpty()==(i<4),"prefix retirement "+i);
                check(Arrays.equals(read(poi(w),at),i<4?expected(at):i==4?outside:ChunkSidecarNbt.write(initial(at))),"stale physical prefix "+i);
            }
            put(poi(w),changed,source);owner.checkpointStockPois();
        }
        verify(w);System.out.println("stale fifth row preserves exactly four accepted rows, suffix retained, cold retry exact");
    }
    // Optional Linux real I/O fault, driven with this child alone subject to
    // RLIMIT_FSIZE == the current first MCA length. No world/test I/O hook.
    private static void capped(Path w)throws Exception{
        var path=poi(w).resolve(POS.getFirst().regionFilename());var file=Files.readAllBytes(path);
        try(var owner=SavedWorldStart.open(w)){
            admit(owner,w,false);
            try{owner.checkpointStockPois();throw new AssertionError("file size cap did not refuse body");}
            catch(SavedWorldStart.SaveWriteUncertain e){
                check(e.part()==SavedWorldStart.SaveWriteUncertain.Part.POI&&e.getCause() instanceof IOException,"wrong failure fence");
                check(e.getCause().toString().toLowerCase(Locale.ROOT).contains("file too large"),"not OS size limit "+e.getCause());
            }
            check(owner.poiWait()==null,"failed wait not retired");
            try{owner.checkpointStockPois();throw new AssertionError("uncertain POI writer continued");}
            catch(IOException e){check(e.getCause() instanceof SavedWorldStart.SaveWriteUncertain,"uncertain owner not sticky");}
        }
        check(Arrays.equals(file,Files.readAllBytes(path)),"partial body/header despite failure before first write");
        for(var at:POS)check(Arrays.equals(read(poi(w),at),ChunkSidecarNbt.write(initial(at))),"source lost "+at);
        System.out.println("real OS file-size failure retained complete source and fenced owner");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2){
            var w=Path.of(args[1]);
            switch(args[0]){
                case "--seed-fault"->{fixture(w);System.out.println(Files.size(poi(w).resolve(POS.getFirst().regionFilename())));}
                case "--capped"->capped(w);
                case "--cold-retry"->{try(var owner=SavedWorldStart.open(w)){admit(owner,w,false);owner.checkpointStockPois();}verify(w);}
                default->throw new IllegalArgumentException("unknown fault mode");
            }
            return;
        }
        var tmp=Files.createTempDirectory("stock-poi-region-checkpoint");
        try{
            int forces=Integer.getInteger("calcite.test.expectedPoiForces",9);
            physical(tmp,args.length==0?null:Path.of(args[0]),forces);stale(tmp);
        }finally{
            try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}

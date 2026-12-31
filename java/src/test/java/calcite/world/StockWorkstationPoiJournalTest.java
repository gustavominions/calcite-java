package calcite.world;

import calcite.game.BlockPos;
import calcite.runtime.StockDirectRegionHeldFixture;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Healthy local direct held workstation and matching existing canonical POI. */
public final class StockWorkstationPoiJournalTest {
    private static final String DIM="minecraft:overworld",BASE="dimensions/minecraft/overworld/";
    private static final ChunkPos AT=new ChunkPos(0,0),OTHER=new ChunkPos(2,2);
    private static final String[] NAMES={"cartography_table","fletching_table","stonecutter","loom","smithing_table","grindstone"};
    private static final int[] TYPES={2,6,9,10,11,12};
    private record NativeRow(byte[] before,byte[] after){}
    private record Cut(byte[] terrainBefore,byte[] terrainAfter,byte[] poiBefore,byte[] poiAfter){}
    private record Run(List<Cut> cuts,int poiForces,int terrainForces){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static byte[] raw(Path world,String kind,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(world.resolve(BASE+kind),at.regionX(),at.regionZ())){
            check(f.diagnostics().isEmpty(),"healthy ordinary source "+kind);return f.read(at).orElseThrow();
        }
    }
    private static byte[] packed(Path world,String kind)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(world.resolve(BASE+kind),0,0)){
            return f.readJournalRecord(AT).orElseThrow();
        }
    }
    private static List<NativeRow> nativeRows()throws IOException{
        var rows=new ArrayList<NativeRow>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockWorkstationPoiJournalTest.class
                    .getResourceAsStream("/calcite/runtime/stock-workstation-poi-journal-source.tsv"))))){
            for(String line;(line=in.readLine())!=null;){
                var f=line.split("\t");int i=rows.size();check(f.length==5&&Integer.parseInt(f[0])==i
                        &&Integer.parseInt(f[1])==4+i&&Integer.parseInt(f[2])==TYPES[i],"actual native fixture shape");
                rows.add(new NativeRow(HexFormat.of().parseHex(f[3]),HexFormat.of().parseHex(f[4])));
            }
        }
        check(rows.size()==NAMES.length,"native source row count");return List.copyOf(rows);
    }
    private static List<RescueJournalFrames.Batch> batches(Path logs)throws IOException{
        var decoded=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        check(decoded.problem()==null&&decoded.torn()==0,"complete ordinary durable intents");
        return decoded.batches();
    }
    private static List<RescueJournalFrames.Batch> pairs(Path logs,long tick)throws IOException{
        return batches(logs).stream().filter(b->b.tick()==tick&&b.records().size()==2&&b.records().get(1).key().equals(BASE+"poi/c.0.0.chunk")).toList();
    }
    private static RescueJournalFrames.Record record(RescueJournalFrames.Batch pair,boolean poi){
        var rec=pair.records().get(poi?1:0);
        check(rec.kind()==1&&rec.key().equals(BASE+(poi?"poi":"region")+"/c.0.0.chunk"),"existing spatial typed record");
        return rec;
    }
    private static int forces(Path replay,Path folder)throws IOException{
        int n=0;
        for(var event:RecordingFile.readAllEvents(replay))if(event.getEventType().getName().equals("jdk.FileForce")
                &&Path.of(event.getString("path")).toAbsolutePath().normalize().startsWith(folder)){
            check(event.getBoolean("metaData"),"ordinary held file metadata force");n++;
        }
        return n;
    }
    private static void init(Path world,Path logs)throws Exception{
        Files.createDirectories(world);Files.createDirectories(logs);StockDirectRegionHeldFixture.seed(world);
        // Existing native-kind POI sidecar from the prior ordinary direct owner.
        // No synthetic POI introduction, replacement, or replay.
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);
            var live=new StockDirectRegionHeldFixture(save,world)){
            save.rescueTick(7);live.editOrdinary(new BlockPos(3,64,3),"minecraft:cartography_table");
            check(live.packets()>0,"prior actual held stock edit publication");
        }
    }
    private static Run run(Path root,List<NativeRow> sources,boolean selected,Path output)throws Exception{
        var world=root.resolve("world");var logs=Files.createDirectories(root.resolve("rescue"));
        init(world,root.resolve("init-rescue"));
        var neighbor=raw(world,"region",OTHER);
        var holder=new AtomicReference<StockDirectRegionHeldFixture>();var cut=new AtomicReference<Cut>();
        var index=new int[]{-1};var phases=new ArrayList<String>();
        var descriptors=new HashMap<String,AnvilRegionFile>();
        var capture=root.resolve("forces.jfr");var cuts=new ArrayList<Cut>();
        int nPairs=0;
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            if(selected){
                check(save.coalesceJournaledOrdinaryRegionSync(),"existing ordinary false-sync policy");
                save.observeOrdinaryRegionFence((phase,held)->{
                    var latest=batches(logs).getLast();int i=index[0];
                    if(i<0||latest.records().size()!=2||!latest.records().get(1).key().equals(BASE+"poi/c.0.0.chunk"))return; // other already-owned terrain group
                    check(i>=0&&latest.tick()==29+i,"actual paired checkpoint tick");
                    var prior=cut.get();byte[] state=held.read(AT).orElseThrow();
                    boolean poi=ChunkSidecarNbt.read(state).children().containsKey("Sections");
                    String kind=poi?"poi":"terrain";var rec=record(latest,poi);
                    phases.add(phase+":"+kind);
                    if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                        descriptors.put(kind,held);
                        check(!held.late()&&Arrays.equals(state,poi?prior.poiBefore:prior.terrainBefore),
                                "both exact intents before mutable physical bytes "+kind);
                    }else{
                        check(descriptors.get(kind)==held&&Arrays.equals(rec.payload(),held.readJournalRecord(AT).orElseThrow()),
                                "same held exact native spatial bytes "+kind);
                        check(held.late()==(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN),"ordinary explicit fence late state");
                    }
                    // World state must not be acknowledged by the edit owner
                    // before the final paired receipt. Halo writes may have
                    // already updated their own independent document.
                    check(Arrays.equals(prior.terrainBefore,holder.get().authoritative())&&holder.get().packets()==0,
                            "workstation owner acknowledged before durable pair");
                });
            }
            try(var live=new StockDirectRegionHeldFixture(save,world);var recording=new Recording()){
                holder.set(live);recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                for(int i=0;i<NAMES.length;i++){
                    index[0]=i;phases.clear();descriptors.clear();var source=sources.get(i);
                    byte[] tb=raw(world,"region",AT),pb=raw(world,"poi",AT);
                    check(Arrays.equals(source.before,pb),"native prior physical POI "+i);
                    cut.set(new Cut(tb,null,pb,null));save.rescueTick(29+i);
                    live.editOrdinary(new BlockPos(4+i,64,3),"minecraft:"+NAMES[i]);
                    byte[] ta=raw(world,"region",AT),pa=raw(world,"poi",AT);
                    check(Arrays.equals(source.after,pa)&&Arrays.equals(ta,live.authoritative())&&live.packets()>0,
                            "native exact healthy physical edit and owner publication "+i);
                    check(Arrays.equals(neighbor,raw(world,"region",OTHER)),"unrelated healthy terrain unchanged");
                    var actual=PoiChunkData.readCurrent(-4,24,ChunkSidecarNbt.read(pa));
                    check(actual.diagnostics().isEmpty()&&actual.chunk().sections().get(4).records().size()==i+2,
                            "all healthy prior workstation records retained");
                    var row=StockPoiStates.record(4+i,64,3,TYPES[i]);
                    check(actual.chunk().sections().get(4).records().contains(row),"native stock addition exact type and free ticket");
                    var found=pairs(logs,29+i);
                    if(selected){
                        check(found.size()==1,"ordinary selected paired journal absent "+i+" phases="+phases);
                        var t=record(found.getFirst(),false);var p=record(found.getFirst(),true);
                        check(t.tick()==((LongTag)ChunkNbtDocument.read(ta).tag().children().get("LastUpdate")).value()
                                &&p.tick()==29+i&&Arrays.equals(t.payload(),packed(world,"region"))
                                &&Arrays.equals(p.payload(),packed(world,"poi")),"native typed entry and byte exact physical pair");
                        check(phases.equals(List.of("JOURNALED:terrain","JOURNALED:poi","WRITTEN:terrain",
                                "SYNCED:terrain","WRITTEN:poi","SYNCED:poi"))&&descriptors.size()==2
                                &&descriptors.get("poi")!=descriptors.get("terrain"),"paired held physical order "+phases);
                        nPairs++;
                    }else check(found.isEmpty(),"legacy default direct path changed");
                    if(output!=null){
                        Files.createDirectories(output);
                        Files.write(output.resolve("terrain-before-"+i+".nbt"),tb);
                        Files.write(output.resolve("terrain-after-"+i+".nbt"),ta);
                        Files.write(output.resolve("poi-before-"+i+".nbt"),pb);
                        Files.write(output.resolve("poi-after-"+i+".nbt"),pa);
                    }
                    cuts.add(new Cut(tb,ta,pb,pa));
                }
                recording.stop();recording.dump(capture);
            }
        }
        int pf=forces(capture,world.resolve(BASE+"poi")),tf=forces(capture,world.resolve(BASE+"region"));
        check(pf==NAMES.length*(selected?1:3),"actual POI forces "+pf+" selected="+selected);
        check(nPairs==(selected?NAMES.length:0),"complete actual selected paired receipts");
        try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);
            var live=new StockDirectRegionHeldFixture(cold,world)){
            var expected=cuts.getLast();
            check(Arrays.equals(expected.terrainAfter,live.authoritative())&&Arrays.equals(expected.poiAfter,raw(world,"poi",AT))
                    &&Arrays.equals(neighbor,raw(world,"region",OTHER))&&cold.pendingStockPoi(DIM,AT).isEmpty(),
                    "healthy cold owner and unrelated slot exact");
        }
        System.out.println("healthy "+(selected?"selected":"default")+" "+NAMES.length+" workstation edits, "+nPairs+" paired intents, "+pf+" POI + "+tf+" terrain forces; native POI, physical rows and cold FULL exact");
        return new Run(List.copyOf(cuts),pf,tf);
    }
    public static void main(String... args)throws Exception{
        if(System.getenv("CALCITE_TEST_FEATURE_FACTS")==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var root=Files.createTempDirectory("ordinary-workstation-poi");
        try{
            var nativeRows=nativeRows();
            var a=run(root.resolve("legacy"),nativeRows,false,null);
            var b=run(root.resolve("selected"),nativeRows,true,args.length==0?null:Path.of(args[0]));
            for(int i=0;i<NAMES.length;i++){
                var x=a.cuts.get(i);var y=b.cuts.get(i);
                check(Arrays.equals(x.terrainBefore,y.terrainBefore)&&Arrays.equals(x.terrainAfter,y.terrainAfter)
                        &&Arrays.equals(x.poiBefore,y.poiBefore)&&Arrays.equals(x.poiAfter,y.poiAfter),"exact legacy-vs-selected bytes "+i);
            }
            System.out.println("6 legacy-vs-selected healthy physical/cold cuts exact; POI forces "+a.poiForces+" -> "+b.poiForces+"; terrain "+a.terrainForces+" -> "+b.terrainForces);
        }finally{try(var walk=Files.walk(root)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}

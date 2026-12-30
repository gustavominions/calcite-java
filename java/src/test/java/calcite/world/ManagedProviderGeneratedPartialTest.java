package calcite.world;

import calcite.plugin.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.runtime.StockSpawnSettings;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/** D2648: actual trusted private source and actual provider saver, not a mocked queue. */
public final class ManagedProviderGeneratedPartialTest {
    private static final String ID="local:realm",TARGET="local:store",WORLD="102030405060708090a0b0c0d0e0f001",HOME="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(3,1),NEXT=new ChunkPos(4,1),BROKEN=new ChunkPos(5,2);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static CompoundTag descriptor(){return new CompoundTag(Map.of("dimension_type",new StringTag(HOME),"generator",new StringTag(HOME),"seed",new LongTag(0),"storage",new StringTag(TARGET)));}
    static Key key(ChunkPos at){return new Key(Kind.CHUNK,new Position(at.x(),at.z()));}
    static byte[] payload(ManagedProviderSaveQueue.Visible row){return row.row().payload().orElseThrow().bytes();}
    static byte[] full(Map<ChunkPos,byte[]> raw,Path assets)throws Exception{
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var entry:raw.entrySet()){
            var doc=ChunkNbtDocument.read(entry.getValue());var terrain=TerrainHandoff.retainedManagedPartWayForLighting(doc,BOUNDS);
            var bes=ManagedPartialBlockEntities.cold(ManagedPartialBlockEntities.raw(doc),terrain);
            columns.put(entry.getKey(),new FreshStockDecoration.Column(terrain,SavedChunkTicks.WORLDGEN.read(entry.getKey(),doc.tag()),(CompoundTag)doc.tag().children().get("structures"),bes));
        }
        require(StockSpawnSettings.load(assets.resolve("server-26.4.1.jar")).provesNoInitialFarm(0,CENTER,columns.get(CENTER).terrain().column()),"actual native negative center before FULL");
        return FreshStockLighting.finishManagedNoiseStorage(CENTER,columns,true,0).document().bytes();
    }
    static String hash(byte[] b)throws Exception{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));}
    static long countTakes(Path trace)throws Exception{return Files.readAllLines(trace).stream().filter(s->s.startsWith("take 0 ")).count();}
    static long countFlush(Path trace)throws Exception{return Files.readAllLines(trace).stream().filter(s->s.startsWith("flush ")).count();}
    static void await(ManagedProviderSaveQueue q)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
        while(q.generatedStatus().waiting()!=0||q.status().journaled()!=0){require(System.nanoTime()-deadline<0,"actual provider timer did not drain "+q.status());Thread.sleep(25);}
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");Path assets=Path.of(env);
        long halfMemory=32L<<20,halfJournal=ManagedProviderJournal.MAX_PAYLOAD/2;
        require(ManagedProviderSaveQueue.generatedMemoryRoom(halfMemory-1,1)&&!ManagedProviderSaveQueue.generatedMemoryRoom(halfMemory-1,2)&&
                !ManagedProviderSaveQueue.generatedMemoryRoom(halfMemory+1,0),"native Room.Half memory boundary");
        require(ManagedProviderSaveQueue.generatedJournalRoom(halfJournal-1,1,false)&&!ManagedProviderSaveQueue.generatedJournalRoom(halfJournal-1,2,false)&&
                ManagedProviderSaveQueue.generatedJournalRoom(halfJournal,1,true),"native Room.Half versus forced journal boundary");
        require(!ManagedProviderSaveQueue.generatedBatchReady(191)&&ManagedProviderSaveQueue.generatedBatchReady(192),"native distinct 192 handoff boundary");
        Path tmp=Files.createTempDirectory("managed-provider-generated"),root=tmp.resolve("world"),journal=tmp.resolve("journal"),trace=tmp.resolve("provider-trace");
        var expected=new LinkedHashMap<ChunkPos,byte[]>();
        try{
            StockWorldInitializer.createFlat(root,assets,99);var store=root.resolve("dimensions/local/realm/storage/local");Files.createDirectories(store);
            var folder=store.getParent().getParent();Files.writeString(store.getParent().resolve("pin.txt"),"calcite storage pin\nformat=1\nprovider=local\nprovider-format=7\nworld="+WORLD+"\n");
            try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){out.write(NbtCodec.writeNamed(new Named("",descriptor())));}
            Files.createDirectory(journal);System.setProperty("calcite.test.provider.trace",trace.toString());System.setProperty("calcite.test.provider.journal",journal.toString());
            try(var host=new PluginHost(tmp.resolve("plugin-data"),Set.of("local"))){
                host.loadTrusted(ManagedProviderRealmTest.jar(tmp));
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(),journal,host)){
                    var a=queue.prepareGenerated(CENTER,assets);var b=queue.prepareGenerated(NEXT,assets);
                    var ar=a.rows();var br=b.rows();require(a.number()<b.number()&&ar.size()==9&&br.size()==9,"real detached source receipts");
                    byte[] complete=full(ar,assets);require(ChunkNbtDocument.read(complete).status().orElseThrow().equals("minecraft:full"),"actual retained center FULL");
                    require(((ListTag)ChunkNbtDocument.read(ar.get(CENTER)).tag().children().get("block_entities")).elements().size()==2,"actual dungeon source BE rows");
                    var overlap=new LinkedHashSet<>(ar.keySet());overlap.retainAll(br.keySet());overlap.remove(CENTER);require(overlap.size()==5,"five overlapping independently generated positions");
                    long started=System.nanoTime(),writes=countTakes(trace);
                    synchronized(save){
                        var first=queue.handoffGenerated(a,overlap);require(first.retained()==5&&first.dropped()==0,"first actual handed source");
                        var newer=queue.handoffGenerated(b,overlap);require(newer.retained()==5&&newer.dropped()==0&&queue.generatedStatus().waiting()==5,"newest copy replacing same five source keys");
                        for(var at:overlap)require(queue.read(key(at)).stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE&&Arrays.equals(payload(queue.read(key(at))),br.get(at)),"read-through latest actual generated bytes");
                        require(countTakes(trace)==writes&&!Files.exists(journal.resolve("journal-1.bin")),"not physically saved before native company deadline");
                    }
                    await(queue);long elapsed=System.nanoTime()-started;
                    require(elapsed>=800_000_000L&&queue.generatedStatus().accepted()==5&&queue.generatedStatus().latestAccepted()==b.number(),"real one-second batch only acknowledges newest source");
                    require(countTakes(trace)==writes+5,"no writes for displaced older handoffs");
                    for(var at:overlap){require(queue.read(key(at)).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL&&Arrays.equals(payload(queue.read(key(at))),br.get(at)),"actual timer physical source");expected.put(at,br.get(at));}
                    var play=new LinkedHashSet<>(br.keySet());play.removeAll(overlap);play.remove(BROKEN);require(play.contains(CENTER)&&play.size()==3,"play coalescing positions");
                    long beforePlay=countTakes(trace),beforeFlush=countFlush(trace);
                    synchronized(save){
                        require(queue.handoffGenerated(b,play).retained()==3,"actual generated play queue");
                        var current=queue.read(key(CENTER));require(current.stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE,"generated center waiting before level FULL");
                        require(queue.offer(List.of(new ManagedProviderRealm.Edit(key(CENTER),current.row().revision(),Optional.of(new CalciteV1StorageSections.Value(complete))))).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL,"level FULL drives actual saver batch");
                    }
                    require(countTakes(trace)==beforePlay+3&&countFlush(trace)==beforeFlush+1,"next ordinary save drained together, not duplicate writes or separate flush");
                    for(var at:play){byte[] want=at.equals(CENTER)?complete:br.get(at);require(Arrays.equals(payload(queue.read(key(at))),want),"actual play-coalesced physical row");expected.put(at,want);}
                    var old=queue.handoffGenerated(a,List.of(CENTER));require(old.retained()==0&&old.dropped()==1&&Arrays.equals(payload(queue.read(key(CENTER))),complete),"late old partial cannot restore FULL");
                    var refused=new LinkedHashSet<>(ar.keySet());refused.removeAll(br.keySet());require(refused.size()==3,"three untouched generated source keys");
                    System.setProperty("calcite.test.provider.refuseX","2");
                    try{
                        require(queue.handoffGenerated(a,refused).retained()==3,"actual generated provider refusal source");
                        ManagedProviderRealmTest.refused(queue::flush);
                        require(Files.isRegularFile(journal.resolve("journal-1.bin"))&&queue.status().journaled()>0,"provider refusal leaves complete durable generated journal");
                        for(var at:refused)require(Arrays.equals(payload(queue.read(key(at))),ar.get(at)),"generated IO retains exact bytes across refusal");
                        ManagedProviderRealmTest.refused(queue::close);require(!queue.status().closed(),"held generated journal keeps actual lease");
                    }finally{System.clearProperty("calcite.test.provider.refuseX");}
                    queue.flush();for(var at:refused){require(queue.read(key(at)).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL&&Arrays.equals(payload(queue.read(key(at))),ar.get(at)),"actual refused generated physical drain");expected.put(at,ar.get(at));}
                    require(!Files.exists(journal.resolve("journal-1.bin")),"generated journal retired after durable provider flush");
                    // A physical provider revision becomes unreadable after source handoff. Like
                    // D2648's expendable half-made chunk, it is discarded and flush stays valid.
                    synchronized(save){
                        require(queue.handoffGenerated(b,List.of(BROKEN)).retained()==1,"actual source queued before corrupt revision");
                        require(Arrays.equals(payload(queue.read(key(BROKEN))),br.get(BROKEN)),"read-through pending source before corruption");
                        var invalid=ByteBuffer.allocate(20).put(new byte[16]).putInt(0x12345678).array();
                        Path corrupt=store.resolve("0."+BROKEN.x()+"."+BROKEN.z()+".dat");Files.write(corrupt,invalid);
                        queue.flush();require(queue.generatedStatus().waiting()==0&&queue.generatedStatus().warning()!=null&&Arrays.equals(invalid,Files.readAllBytes(corrupt)),"unreadable generated row dropped once, no physical overwrite or failed flush");
                    }
                    ManagedProviderRealmTest.refused(()->queue.offer(List.of(new ManagedProviderRealm.Edit(key(CENTER),queue.read(key(CENTER)).row().revision(),Optional.of(new CalciteV1StorageSections.Value(ar.get(CENTER)))))));
                    ManagedProviderRealmTest.refused(()->queue.prepareGenerated(CENTER,assets));
                    require(save.commandSeed()==99&&save.metadata().time()==0,"root metadata unchanged");
                    System.out.println("actual D2648 trusted source handoffs: "+expected.size()+" physical rows, newest 5 timer acknowledgements after "+elapsed/1_000_000+"ms, 3 play-coalesced/1 FULL dominance, 3 durable refusal recoveries, permanent broken drop/flush, native half-room + 192 boundary");
                }
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(),journal,host)){
                    for(var entry:expected.entrySet())require(Arrays.equals(payload(queue.read(key(entry.getKey()))),entry.getValue()),"cold provider exact source row");
                    require(save.commandSeed()==99,"root seed unchanged cold");
                }
            }
        }finally{
            System.clearProperty("calcite.test.provider.refuseX");System.clearProperty("calcite.test.provider.trace");System.clearProperty("calcite.test.provider.journal");
            try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}
        }
    }
}

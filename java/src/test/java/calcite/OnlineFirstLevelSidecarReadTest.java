package calcite;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual current entity and POI sidecar reads under the accepted D2670 first-level saver. */
public final class OnlineFirstLevelSidecarReadTest {
    static final String OVER="minecraft:overworld";
    static final ChunkPos FIRST=new ChunkPos(2,2),CHANGED=new ChunkPos(35,2),IDENTITY=new ChunkPos(66,2),UNHELD=new ChunkPos(99,2);
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static void write(Path folder,ChunkPos pos,byte[] raw)throws IOException{
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){file.write(pos,raw,AnvilCompression.DEFLATE,1);}
    }
    static byte[] raw(Path folder,ChunkPos pos)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){return file.read(pos).orElseThrow();}
    }
    static byte[] encode(CompoundTag root)throws IOException{return NbtCodec.writeNamed(new Named("",root));}
    static CompoundTag terrain(ChunkPos pos){
        var fields=new LinkedHashMap<>(ChunkNbtDocument.createFull(pos,-4).tag().children());fields.put("isLightOn",new ByteTag((byte)1));return new CompoundTag(fields);
    }
    static CompoundTag entity(ChunkPos pos,int marker){
        var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"fixture_marker",new IntTag(marker)));
        var fields=new LinkedHashMap<>(EntityChunkData.writeCurrent(pos,List.of(row)).children());
        fields.put("fixture_marker",new IntTag(marker));return new CompoundTag(fields);
    }
    static CompoundTag poi(int marker){
        var section=new CompoundTag(Map.of("Valid",new ByteTag((byte)0),"Records",new ListTag(10,List.of())));
        return new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "Sections",new CompoundTag(Map.of("0",section)),"fixture_marker",new IntTag(marker)));
    }
    static CompoundTag ticket(ChunkPos pos){return new CompoundTag(Map.of("type",new StringTag("minecraft:forced"),
            "level",new IntTag(31),"chunk_pos",new IntArrayTag(new int[]{pos.x(),pos.z()})));}
    static CompoundTag decode(byte[] bytes)throws IOException{return (CompoundTag)NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS).tag();}
    static boolean replaceIdentity(Path folder,ChunkPos pos)throws IOException{
        var path=folder.resolve(pos.regionFilename());var before=Files.readAttributes(path,BasicFileAttributes.class);
        var tmp=Files.createTempFile(folder,"replacement-",".mca");
        Files.write(tmp,Files.readAllBytes(path));Files.setLastModifiedTime(tmp,before.lastModifiedTime());
        Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);
        var after=Files.readAttributes(path,BasicFileAttributes.class);
        return before.fileKey()!=null&&after.fileKey()!=null&&!Objects.equals(before.fileKey(),after.fileKey());
    }
    static void full(TicketedStockChunks.Storage storage,ChunkPos pos)throws IOException{
        var result=storage.readForTicket(pos,new AtomicBoolean(true),p->{throw new AssertionError("unexpected generation");},null);
        check(result instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isPresent(),"expected physical current FULL");
    }
    static void sameMarker(CompoundTag root,int value,String why){check(new IntTag(value).equals(root.children().get("fixture_marker")),why+" "+root);}
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-level-sidecar");var root=tmp.resolve("world");var logs=tmp.resolve("logs");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var dimension=root.resolve("dimensions/minecraft/overworld");
            var region=Files.createDirectories(dimension.resolve("region"));var entities=Files.createDirectories(dimension.resolve("entities"));
            var pois=Files.createDirectories(dimension.resolve("poi"));
            var positions=List.of(FIRST,CHANGED,IDENTITY,UNHELD);int marker=11;
            for(var pos:positions){write(region,pos,encode(terrain(pos)));write(entities,pos,encode(entity(pos,marker)));write(pois,pos,encode(poi(marker)));marker++;}
            var ticketData=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(ticket(FIRST),ticket(CHANGED),ticket(IDENTITY)))));
            var tickets=Files.createDirectories(dimension.resolve("data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(tickets,AnvilCompression.GZIP.compress(encode(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",ticketData)))));
            var settings=(CompoundTag)decode(AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat")))).children().get("data");
            byte[] level=Files.readAllBytes(root.resolve("level.dat"));
            var oldEntity=new LinkedHashMap<ChunkPos,byte[]>();var oldPoi=new LinkedHashMap<ChunkPos,byte[]>();
            for(var pos:positions){oldEntity.put(pos,raw(entities,pos));oldPoi.put(pos,raw(pois,pos));}
            var release=new CountDownLatch(1);
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,logs,"sidecars",16L<<20,888L);
                 var lane=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException failure){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"first writer admitted");
                    reader.submit(()->{factory.prepareStartupReads(owner);return null;}).get(15,TimeUnit.SECONDS);
                    var before=owner.startupSidecarStats();
                    check(before.entityCaptured()==3&&before.poiCaptured()==3&&before.entityReused()==0&&before.poiReused()==0&&
                            before.entityBytes()==oldEntity.get(FIRST).length+oldEntity.get(CHANGED).length+oldEntity.get(IDENTITY).length&&
                            before.poiBytes()==oldPoi.get(FIRST).length+oldPoi.get(CHANGED).length+oldPoi.get(IDENTITY).length,
                            "only demanded current physical sidecars captured:"+before);
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat")))&&!Files.exists(logs.resolve("journal-1.bin")),"first saver held");
                    for(var pos:positions)check(Arrays.equals(oldEntity.get(pos),raw(entities,pos))&&Arrays.equals(oldPoi.get(pos),raw(pois,pos)),"no early sidecar writes");
                    // Fixture adversary changes one physical record and independently replaces
                    // the exact original bytes of another MCA with a different file identity.
                    write(entities,CHANGED,encode(entity(CHANGED,42)));write(pois,CHANGED,encode(poi(42)));
                    boolean identityEntity=replaceIdentity(entities,IDENTITY),identityPoi=replaceIdentity(pois,IDENTITY);
                    var firstOwner=reader.submit(()->owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project));
                    Thread.sleep(50);check(!firstOwner.isDone(),"no actual owner before first saver completed");
                    release.countDown();var storage=firstOwner.get(10,TimeUnit.SECONDS);
                    check(owner.prepareStockChunkTickets(OVER).data().equals(ticketData),"ticket source exact");
                    var entityOwner=owner.stockEntityStorage(OVER);
                    marker=11;
                    for(var pos:positions){
                        var expected=pos.equals(CHANGED)?42:marker;marker++;
                        full(storage,pos);
                        sameMarker(entityOwner.read(pos).root(),expected,"actual entity read with revalidation");
                        sameMarker(decode(raw(pois,pos)),expected,"POI read cannot publish before checkpoint");
                    }
                    var after=owner.startupSidecarStats();
                    boolean identityKnown=Files.readAttributes(entities.resolve(FIRST.regionFilename()),BasicFileAttributes.class).fileKey()!=null;
                    check(after.entityCaptured()==3&&after.poiCaptured()==3&&after.entityReused()==(identityKnown?1:0)&&after.poiReused()==(identityKnown?1:0)&&
                            after.entityChanged()==(identityKnown?2:3)&&after.poiChanged()==(identityKnown?2:3)&&after.entityBytes()==0&&after.poiBytes()==0,
                            "exact source/body and file-identity receipts "+after+" replacement "+identityEntity+"/"+identityPoi);
                    check(Arrays.equals(oldEntity.get(FIRST),raw(entities,FIRST))&&Arrays.equals(oldEntity.get(IDENTITY),raw(entities,IDENTITY))&&
                            Arrays.equals(oldEntity.get(UNHELD),raw(entities,UNHELD)),"entity owner reads only");
                    owner.checkpointStockPois();
                    marker=11;
                    for(var pos:positions){
                        var read=decode(raw(pois,pos));sameMarker(read,pos.equals(CHANGED)?42:marker,"real POI checkpoint retains current source");marker++;
                        var section=(CompoundTag)((CompoundTag)read.children().get("Sections")).children().get("0");
                        check(new ByteTag((byte)1).equals(section.children().get("Valid")),"actual post-first POI repair");
                    }
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat_old")))&&Files.exists(logs.resolve("journal-1.bin")),"first saver identity before repair");
                }finally{release.countDown();}
            }
            System.out.println("stock first-level sidecars: 3 entity + 3 POI physical reads before saver, unchanged receipt reused, changed body/identical bytes-new MCA identity refreshed, unheld ordinary, post-barrier POI repairs only");
        }finally{try(var all=Files.walk(tmp)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

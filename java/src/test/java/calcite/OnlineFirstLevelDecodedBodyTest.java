package calcite;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual D2670 no-rescue startup decoder: never admits a column before the first saver. */
public final class OnlineFirstLevelDecodedBodyTest {
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos ANCHOR=new ChunkPos(32,32),UNHELD=new ChunkPos(120,32);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=REG.blockStates().decode(new StringTag("minecraft:air")),
            STONE=REG.blockStates().decode(new StringTag("minecraft:stone")),
            DIRT=REG.blockStates().decode(new StringTag("minecraft:dirt")),
            PLAINS=REG.biomes().decode(new StringTag("minecraft:plains")),
            DESERT=REG.biomes().decode(new StringTag("minecraft:desert"));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object actual,Object expected){check(Objects.equals(actual,expected),actual+" != "+expected);}
    private static ChunkNbtDocument full(ChunkPos pos,int variant,boolean lit,boolean mixed)throws IOException{
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)(lit?1:0)));fields.put("LastUpdate",new LongTag(variant));
        doc=doc.withTag(new CompoundTag(fields));
        if(!mixed)return doc;
        for(int y=-4;y<20;y++){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),AIR);
            var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),PLAINS);
            for(int i=0;i<4096;i++){
                int b=Math.floorMod(i*7+y*11+variant,19);
                if(b<5)blocks.set(i,STONE);else if(b==7)blocks.set(i,DIRT);
                if(Math.floorMod(i*3+y+variant,13)<4)biomes.set(i,DESERT);
            }
            var sky=new byte[2048];var block=new byte[2048];
            for(int i=0;i<2048;i++){
                sky[i]=(byte)(i*5+y*17+variant);
                block[i]=(byte)(i*11-y*3-variant);
            }
            var sec=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),biomes)
                    .withLight(true,NibbleLayer.fromBytes(sky)).withLight(false,NibbleLayer.fromBytes(block));
            doc=doc.withSection(sec);
        }
        // Valid persisted heightmaps, including OCEAN_FLOOR which is
        // not a client heightmap. Native physical parser compares all four.
        var body=SavedChunkFeed.decodeStockForLighting(doc,DIM);
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(body.world().heightWords(kind)));
        fields=new LinkedHashMap<>(doc.tag().children());fields.put("Heightmaps",new CompoundTag(heights));
        return doc.withTag(new CompoundTag(fields));
    }
    private static String hex(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static String proof(byte[] raw,SavedChunkFeed.LoadedChunk body)throws Exception{
        var b=new ByteArrayOutputStream();var bi=new ByteArrayOutputStream();var light=new ByteArrayOutputStream();var h=new ByteArrayOutputStream();
        var data=new DataOutputStream(b);var heights=new DataOutputStream(h);
        for(int section=-4;section<20;section++){
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int by=16*section+y;
                data.writeInt(body.world().block(x,by,z));
                int biome=body.world().biome(x,by,z);check(biome==DESERT||biome==PLAINS,"non-native fixture biome");
                bi.write(biome==DESERT?1:0);
            }
            int index=section+5;
            light.write(body.sky().get(index).toBytes());light.write(body.block().get(index).toBytes());
        }
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            for(long word:body.world().heightWords(kind))heights.writeLong(word);
        return body.position().x()+" "+body.position().z()+" "+hex(raw)+" "+hex(b.toByteArray())+" "+hex(bi.toByteArray())+" "+hex(light.toByteArray())+" "+hex(h.toByteArray());
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{
        try(var file=AnvilRegionFile.open(region,doc.position().regionX(),doc.position().regionZ(),true)){
            doc.writeTo(file,AnvilCompression.DEFLATE,1);
        }
    }
    private static byte[] raw(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static FreshStockLighting.Full read(TicketedStockChunks.Storage storage,ChunkPos at)throws IOException{
        return OnlineFirstLevelRegionReadTest.read(storage,at);
    }
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-level-decoded-body");var root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(OnlineFirstLevelRegionReadTest.ticket(ANCHOR)))));
            var demand=TicketedStockWorld.startupReadDemand(tickets,true);
            var fulls=demand.reads().stream().filter(demand.full()::contains).toList();
            eq(fulls.size(),25);eq(fulls.getFirst(),ANCHOR);check(!demand.full().contains(UNHELD),"unheld control");
            var first=fulls.get(0);var changed=fulls.get(1);var neighbor=fulls.get(2);
            var withdrawn=fulls.get(3);var unlit=fulls.get(4);
            var before=new LinkedHashMap<ChunkPos,byte[]>();
            for(int i=0;i<fulls.size();i++){
                var at=fulls.get(i);write(folder,full(at,10+i,!at.equals(unlit),i<4));before.put(at,raw(folder,at));
            }
            write(folder,full(UNHELD,99,true,true));before.put(UNHELD,raw(folder,UNHELD));
            var ticketPath=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(ticketPath,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets))))));
            var ticketImage=Files.readAllBytes(ticketPath);var oldLevel=Files.readAllBytes(root.resolve("level.dat"));
            var settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(
                    Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),NbtCodec.DEFAULT_LIMITS)
                    .tag()).children().get("data");
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            var release=new CountDownLatch(1);var proofs=new ArrayList<String>();
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,null,"decoded",0,777L);
                var lane=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"accepted first saver");
                    reader.submit(()->{factory.prepareStartupReads(owner);return null;}).get(30,TimeUnit.SECONDS);
                    var capture=owner.startupBodyReadStats();
                    eq(capture.captured(),20);eq(capture.reused(),0);eq(capture.discarded(),0);
                    eq(capture.retainedCharge(),20L*65536L*25L);
                    eq(owner.startupRegionReadStats().captured(),25);
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat")))&&Arrays.equals(ticketImage,Files.readAllBytes(ticketPath)),"first writer held, no ticket write");
                    for(var at:before.keySet())check(Arrays.equals(before.get(at),raw(folder,at)),"prepared body changed disk "+at);
                    // The actual owner will reread exact content after the
                    // first-level barrier. A replacement cannot borrow old body.
                    write(folder,full(changed,77,true,true));
                    var opening=reader.submit(()->owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project));
                    Thread.sleep(50);check(!opening.isDone(),"storage escaped first saver");
                    release.countDown();var storage=opening.get(10,TimeUnit.SECONDS);
                    eq(owner.prepareStockChunkTickets(OVER).data(),tickets);
                    var noDemand=storage.readForTicket(withdrawn,new AtomicBoolean(false),p->{throw new AssertionError("withdrawn generator");},null);
                    check(noDemand instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty(),"withdrawn read admitted");
                    eq(owner.startupBodyReadStats(),capture);
                    for(var at:before.keySet()){
                        var physical=raw(folder,at);var full=read(storage,at);
                        var baseline=SavedChunkFeed.decodeStockForLighting(full.document(),DIM);
                        check(Arrays.equals(baseline.packet().encode(),full.packet().encode()),"actual prepared FULL packet mismatch "+at);
                        var loaded=full.lightingBody(DIM);
                        check(Arrays.equals(baseline.packet().encode(),loaded.packet().encode()),"live lighting input mismatch "+at);
                        if(at.equals(first)||at.equals(changed)||at.equals(neighbor))proofs.add(proof(physical,loaded));
                        if(at.equals(first)){
                            check(full.handoff()!=null,"actual native read did not transfer body");
                            // Returned mutable body belongs to the lighting caller
                            // only once. Another decoder must see pristine NBT.
                            loaded.world().setBlock(0,-64,0,loaded.world().block(0,-64,0)==AIR?STONE:AIR);
                            var again=full.lightingBody(DIM);
                            check(again!=loaded&&Arrays.equals(baseline.packet().encode(),again.packet().encode()),"body reused after mutable transfer");
                        }
                        if(at.equals(changed)||at.equals(UNHELD)||at.equals(unlit))check(full.handoff()==null,"unproved body handoff "+at);
                        check(Arrays.equals(physical,raw(folder,at)),"actual read modified physical body "+at);
                    }
                    eq(owner.startupBodyReadStats(),new SavedWorldStart.StartupBodyReadStats(20,19,1,0));
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat_old"))),"first level backup exact before admission");
                }finally{release.countDown();}
            }
            // Real cold reopen via ordinary load, not the startup receipts.
            try(var cold=SavedWorldStart.open(root)){
                var actual=cold.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var recovered=new ArrayList<String>();
                for(var at:List.of(first,changed,neighbor)){
                    var body=read(actual,at).lightingBody(DIM);recovered.add(proof(raw(folder,at),body));
                }
                eq(recovered,proofs);
            }
            var nativeRows=OnlineFirstLevelDecodedBodyTest.class.getResourceAsStream("/calcite/world/first-level-decoded-body-native.tsv");
            if(nativeRows!=null)try(var in=new BufferedReader(new InputStreamReader(nativeRows,java.nio.charset.StandardCharsets.US_ASCII))){
                eq(in.lines().toList(),proofs);
            }else if(args.length!=1)throw new AssertionError("native source receipt absent");
            if(args.length==1){
                Path export=Files.createDirectories(Path.of(args[0]));
                try(var paths=Files.list(folder)){for(var file:paths.toList())if(file.toString().endsWith(".mca"))Files.copy(file,export.resolve(file.getFileName()),StandardCopyOption.REPLACE_EXISTING);}
                Files.write(export.resolve("java.tsv"),proofs);
            }
            System.out.println("stock first level decoded body: 20 bounded private captures, 19 exact physical one-use handoffs, changed/unheld/unlit/withdrawn gates, 294912 cells and light/heightmaps native + cold body hashes");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

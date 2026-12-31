package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import java.util.concurrent.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** CAL-3243's persisted retrogen contract, within the FULL-neighbor stock resume owner. */
public final class InterruptedBelowZeroRetrogenTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag RETRO=new CompoundTag(Map.of(
            "target_status",new StringTag("minecraft:spawn"),
            "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"),
                    new StringTag("minecraft:terrain"),new StringTag("minecraft:features"))),
            "has_below_zero_retrogen",new ByteTag((byte)1)));
    private static final CompoundTag UPGRADE=new CompoundTag(Map.of("Sides",new ByteTag((byte)3)));
    private static final CompoundTag BLENDING=new CompoundTag(Map.of(
            "min_section",new IntTag(0),"max_section",new IntTag(16)));
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();

    private static void settings(Path root,boolean emptyInitialSpawn)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains"))))))));
        fields.put("dimensions",new CompoundTag(dims));
        fields.put("generate_structures",new ByteTag((byte)0));
        // Choose a seed for which the conservative ordinary spawn guard is false.
        // A parked spawn-target retrogen must still be admitted (upgrading=true).
        long seed=0;
        for(;;seed++){
            var random=WorldgenRandom.legacy(0);
            random.setDecorationSeed(seed,0,0);
            if((random.nextFloat()>=0.1f)==emptyInitialSpawn)break;
        }
        fields.put("seed",new LongTag(seed));
        WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
    }

    private static ChunkNbtDocument input(ChunkPos p,boolean terrain){
        var fields=new LinkedHashMap<>(ChunkNbtDocument.createFull(p,-4).tag().children());
        fields.put("status",new StringTag(terrain?"minecraft:terrain":"minecraft:full"));
        fields.put("isLightOn",new ByteTag((byte)(terrain?0:1)));
        if(terrain){
            fields.put("retrogen",RETRO);fields.put("UpgradeData",UPGRADE);fields.put("blending_data",BLENDING);
            fields.put("fixture:kept",new IntTag(3243));
        }
        int biome=REG.biomes().decode(new StringTag("minecraft:plains"));
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),biome);
        var blockBiomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),biome);
        var sections=new ArrayList<Tag>();
        int stone=SurfaceAssets.state("minecraft:stone"),deep=SurfaceAssets.state("minecraft:deepslate");
        int dirt=SurfaceAssets.state("minecraft:dirt"),grass=SurfaceAssets.state("minecraft:grass_block");
        for(int y=-4;y<20;y++){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),
                    terrain?(y<0?deep:y<4?stone:0):SurfaceAssets.state("minecraft:bedrock"));
            if(terrain&&y==4)for(int j=0;j<7;j++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                blocks.set(x,j,z,j==6?grass:j>=3?dirt:stone);
            if(terrain&&y==-3)blocks.set(8,12,8,SurfaceAssets.state("minecraft:gold_block"));
            var section=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),quart);
            if(!terrain)section=section.withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),blockBiomes);
            sections.add(section.tag());
        }
        fields.put("sections",new ListTag(10,sections));
        return ChunkNbtDocument.createFull(p,-4).withTag(new CompoundTag(fields));
    }

    private static byte[] read(Path folder,ChunkPos at)throws Exception {
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws Exception{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
    }
    private static void expectRejected(ChunkNbtDocument doc){
        assert !LegacyProtoCompletion.parkedRetrogen(doc,-64,24);
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var f=new LinkedHashMap<>(doc.tag().children());f.put(key,value);return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument parkedFeatures(ChunkNbtDocument before,FreshStockDecoration.Column column){
        var f=new LinkedHashMap<>(before.tag().children());
        f.put("status",new StringTag("minecraft:features"));
        var sections=new ArrayList<Tag>();
        for(int y=-4;y<20;y++)sections.add(column.terrain().storageSection(y,GeneratedBlockRegistry.stock(),true).tag());
        f.put("sections",new ListTag(10,sections));
        var post=new ArrayList<Tag>();
        for(var offsets:column.terrain().postProcessing()){
            var values=new ArrayList<Tag>();
            for(int offset:offsets)values.add(new ShortTag((short)offset));
            post.add(new ListTag(values.isEmpty()?0:2,values));
        }
        f.put("PostProcessing",new ListTag(9,post));
        f.putAll(SavedChunkTicks.WORLDGEN.pack(0L,column.ticks()).children());
        // Proto writes retain both terrain heightmaps and the already decorated final maps.
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())
            heights.put(kind.name(),new LongArrayTag(column.terrain().column().heightWords(kind)));
        f.put("Heightmaps",new CompoundTag(heights));
        assert column.entities().isEmpty()&&column.blockEntities().isEmpty();
        return before.withTag(new CompoundTag(f));
    }

    private static void nativeSpawnCut()throws Exception{
        var table=new StringBuilder();int refused=0;
        var positions=List.of(new ChunkPos(0,0),new ChunkPos(1,-1),new ChunkPos(-17,31),
                new ChunkPos(173,-291),new ChunkPos(-10000,10000));
        for(long seed=-32;seed<32;seed++)for(var at:positions){
            boolean empty=LegacyProtoCompletion.initialStockSpawnEmpty(seed,at);
            if(!empty)refused++;
            table.append(seed).append('|').append(at.x()).append('|').append(at.z()).append('|').append(empty).append('\n');
        }
        String digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(table.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assert digest.equals("007519a983484a1d4d58c8f522dc36cbbb0d19eb047a5ec0cba1beb2fca81466")&&refused==36;
        System.out.println("CAL-3243 native spawn cut: 320 exact first-draw rows, 36 refused");
    }
    private static final class Jobs extends AbstractExecutorService{
        final ArrayDeque<Runnable> pending=new ArrayDeque<>();
        void drain(){while(!pending.isEmpty())pending.removeFirst().run();}
        public void execute(Runnable task){pending.addLast(task);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
    private static byte[] parkThroughBorder(Path root,Path folder,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    ChunkNbtDocument original,ChunkPos neighbor,int control)throws Exception{
        return parkThroughBorder(root,folder,surfaces,carvers,facts,original,neighbor,control,null);
    }
    private static byte[] parkThroughBorder(Path root,Path folder,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    ChunkNbtDocument original,ChunkPos neighbor,int control,StockWorldGeneration.Structures assets)throws Exception{
        var center=original.position();write(folder,original);
        var before=read(folder,center);
        var prior=ChunkNbtDocument.read(read(folder,neighbor));
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var graph=new ChunkDistanceManager();var jobs=new Jobs();
            try(var chunks=new TicketedStockChunks(graph,disk,generator,jobs,true,TICKS,()->0L)){
                graph.addTicket(center.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                chunks.advance(center);assert !jobs.pending.isEmpty();
                if(control!=3)jobs.drain(); // 3: withdraw before the worker completes
                assert Arrays.equals(before,read(folder,center)): "worker published an unaccepted border";
                if(control==1)write(folder,with(original,"fixture:cut",new IntTag(14)));
                if(control==2)write(folder,with(prior,"fixture:cut",new IntTag(14)));
                var expected=read(folder,center);
                graph.removeTicket(center.pack(),Type.PREGEN,34);while(graph.update()){}
                chunks.reap();
                jobs.drain();
                var after=read(folder,center);
                if(control!=0)assert Arrays.equals(expected,after):"stale or withdrawn border saved";
            }
        }
        if(control==2)write(folder,prior);
        return read(folder,center);
    }

    private static void renewThroughTickets(Path root,Path folder,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    ChunkNbtDocument ordinary,ChunkNbtDocument full,boolean newer)throws Exception{
        write(folder,ordinary);
        byte[] expectedPark=ordinary.bytes();
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var graph=new ChunkDistanceManager();var jobs=new Jobs();
            try(var chunks=new TicketedStockChunks(graph,disk,generator,jobs,true,TICKS,()->0L)){
                for(int i=0;i<2;i++){
                    graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                    chunks.advance(CENTER);jobs.drain();chunks.advance(CENTER);
                    assert chunks.ready(CENTER).isEmpty()&&Arrays.equals(expectedPark,read(folder,CENTER));
                    if(i==0){graph.removeTicket(CENTER.pack(),Type.PREGEN,34);while(graph.update()){}
                        chunks.reap();assert Arrays.equals(expectedPark,read(folder,CENTER));}
                }
                if(newer){
                    var replacement=with(ordinary,"fixture:renewed",new IntTag(1821));
                    write(folder,replacement);
                }
                graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                chunks.advance(CENTER);jobs.drain();chunks.advance(CENTER);
                var expected=newer?with(full,"fixture:renewed",new IntTag(1821)):full;
                var found=chunks.full(CENTER).orElseThrow().document();
                assert Arrays.equals(expected.bytes(),found.bytes())&&Arrays.equals(expected.bytes(),read(folder,CENTER));
            }
        }
    }

    private static void directEarlyBorderPromotion(Path root,Path folder,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    ChunkNbtDocument initial,FreshStockLighting.Full expected,boolean staleHalo)throws Exception{
        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,initial,expected,staleHalo,null);
    }
    private static void directEarlyBorderPromotion(Path root,Path folder,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    ChunkNbtDocument initial,FreshStockLighting.Full expected,boolean staleHalo,StockWorldGeneration.Structures assets)throws Exception{
        var center=initial.position();write(folder,initial);
        var neighbor=new ChunkPos(center.x()+(center.equals(CENTER)?1:8),center.z());var prior=ChunkNbtDocument.read(read(folder,neighbor));
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            // Observe through the unchanged physical owner, forwarding every
            // storage call including starts/lease/park and the real FULL cut.
            int[] receipts={0,0};
            var observed=(TicketedStockChunks.Storage)java.lang.reflect.Proxy.newProxyInstance(
                    TicketedStockChunks.Storage.class.getClassLoader(),new Class<?>[]{TicketedStockChunks.Storage.class},
                    (proxy,method,args)->{
                        try{
                            var result=method.invoke(disk,args);
                            if(result instanceof TicketedStockChunks.SavedRead.Promote)receipts[0]++;
                            if(result instanceof TicketedStockChunks.SavedRead.Resume)receipts[1]++;
                            return result;
                        }catch(java.lang.reflect.InvocationTargetException error){throw error.getCause();}
                    });
            var graph=new ChunkDistanceManager();var jobs=new Jobs();
            try(var chunks=new TicketedStockChunks(graph,observed,generator,jobs,true,TICKS,()->0L)){
                graph.addTicket(center.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                chunks.advance(center);jobs.drain();chunks.advance(center);
                assert chunks.ready(center).isEmpty()&&Arrays.equals(initial.bytes(),read(folder,center));
                if(staleHalo)write(folder,with(prior,"fixture:newer",new IntTag(1821)));
                graph.addTicket(center.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                chunks.advance(center);jobs.drain();chunks.advance(center);
                var found=chunks.full(center).orElseThrow();
                assert Arrays.equals(expected.document().bytes(),found.document().bytes())
                        &&Arrays.equals(expected.packet().encode(),found.packet().encode());
                assert Arrays.equals(expected.document().bytes(),read(folder,center));
                assert receipts[0]==(staleHalo?0:1)&&receipts[1]==(staleHalo?1:0)
                        :"wrong real ticket receipt "+Arrays.toString(receipts);
            }
        }finally{if(staleHalo)write(folder,prior);}
    }

    /** Physical pre-terrain early targets: compare the complete generated body to a
     * marked SPAWN-target run under the very same stock seed, terrain and halo. */
    private static void preTerrainTargets(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        settings(root,true);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var halo=new HashMap<ChunkPos,byte[]>();
        for(var pos:required)if(!pos.equals(CENTER)){write(folder,input(pos,false));halo.put(pos,read(folder,pos));}
        var old=input(CENTER,true);
        for(int y=-4;y<0;y++){
            var section=old.section(y).orElseThrow();
            old=old.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),
                    new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0)));
        }
        var ground=old.section(0).orElseThrow();
        var blocks=ground.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        blocks.set(5,0,4,SurfaceAssets.state("minecraft:bedrock"));
        old=old.withSection(ground.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks));
        var marker=new LinkedHashMap<>(RETRO.children());marker.put("missing_bedrock",new LongArrayTag(new long[]{1L}));
        int accepted=0;ChunkNbtDocument early=null;
        for(String stage:List.of("empty","noise_biomes")){
            var source=with(old,"status",new StringTag("minecraft:"+stage));
            FreshStockLighting.Full baseline=null;
            for(String target:List.of("spawn","features","initialize_light","light")){
                marker.put("target_status",new StringTag("minecraft:"+target));
                // Native MoveNoiseBiomesFix's ordered rerun interval, with
                // every stage from the saved status up to the old target.
                var order=List.of("empty","structure_starts","structure_references","noise_biomes","biomes",
                        "terrain","features","initialize_light","light","spawn");
                marker.put("statuses_to_rerun",new ListTag(8,order.subList(order.indexOf(stage)+1,order.indexOf(target)+1)
                        .stream().map(n->(Tag)new StringTag("minecraft:"+n)).toList()));
                var initial=with(source,"retrogen",new CompoundTag(marker));
                boolean isEarly=!target.equals("spawn");
                assert LegacyProtoCompletion.earlyRetrogenInput(initial,-64,24)==isEarly;
                if(isEarly)early=initial;
                write(folder,initial);byte[] before=read(folder,CENTER);
                FreshStockLighting.Full body;ChunkNbtDocument expectedPark=null;
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var border=disk.borderProbe().orElseThrow().inspect(CENTER);
                    assert border instanceof TicketedStockChunks.TerrainInput candidate&&candidate.strictLegacyBorder()!=isEarly;
                    var cancelled=(TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(false),generator,null);
                    assert cancelled.body().isEmpty()&&Arrays.equals(before,read(folder,CENTER));
                    if(isEarly){
                        try{disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator");},null);
                            throw new AssertionError("foreign early retrogen admitted");}
                        catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
                    }
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    int passes=0;
                    for(;;){
                        if(CENTER.equals(resumed.cohort().nextDecoration()))passes++;
                        if(!resumed.cohort().advance())break;
                    }
                    assert passes==1:"pre-terrain feature pass count";
                    assert Arrays.equals(before,read(folder,CENTER)):"detached generation published early";
                    var columns=resumed.cohort().take().orElseThrow();
                    if(isEarly&&target.equals("light")&&stage.equals("empty")){
                        // A changed neighbor invalidates the detached closure.
                        var pos=new ChunkPos(1,0);var prior=ChunkNbtDocument.read(halo.get(pos));
                        write(folder,with(prior,"InhabitedTime",new LongTag(3L)));
                        try{resumed.finish().save(columns);throw new AssertionError("stale halo published");}
                        catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
                        assert Arrays.equals(before,read(folder,CENTER));
                        write(folder,prior);
                        resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                        while(resumed.cohort().advance()){}
                        columns=resumed.cohort().take().orElseThrow();
                    }
                    if(isEarly){
                        expectedPark=with(parkedFeatures(initial,columns.get(CENTER)),"status",new StringTag("minecraft:initialize_light"));
                        if(!target.equals("light")){
                            var fields=new LinkedHashMap<>(expectedPark.tag().children());fields.remove("retrogen");
                            expectedPark=expectedPark.withTag(new CompoundTag(fields));
                        }
                    }
                    body=resumed.finish().save(columns).orElseThrow();
                    assert Arrays.equals(body.document().bytes(),read(folder,CENTER));
                }
                assert body.document().status().orElseThrow().equals("minecraft:full");
                assert !body.document().tag().children().containsKey("retrogen");
                assert body.document().tag().children().get("UpgradeData").equals(UPGRADE)
                        &&body.document().tag().children().get("blending_data").equals(BLENDING);
                if(isEarly){
                    assert baseline!=null&&Arrays.equals(baseline.document().bytes(),body.document().bytes());
                    assert Arrays.equals(baseline.packet().encode(),body.packet().encode());
                    accepted++;
                    var neighbor=new ChunkPos(1,0);
                    var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,initial,neighbor,0));
                    assert parked.status().orElseThrow().equals("minecraft:initialize_light");
                    assert expectedPark!=null&&parked.tag().equals(expectedPark.tag()):"parked body differs from independent decorated cut";
                    if(target.equals("light")){
                        assert parked.tag().children().get("retrogen").equals(initial.tag().children().get("retrogen"));
                        assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24);
                    }else{
                        assert !parked.tag().children().containsKey("retrogen");
                        assert LegacyProtoCompletion.reachedLegacyDecoration(parked,-64,24);
                    }
                    assert parked.tag().children().get("UpgradeData").equals(UPGRADE)
                            &&parked.tag().children().get("blending_data").equals(BLENDING);
                    try(var owner=SavedWorldStart.open(root)){
                        var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                        var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                        var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                        int passes=0;
                        for(;;){
                            if(CENTER.equals(resumed.cohort().nextDecoration()))passes++;
                            if(!resumed.cohort().advance())break;
                        }
                        assert passes==0:"parked early retrogen replayed its feature pass";
                        var reloaded=resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow();
                        assert Arrays.equals(baseline.document().bytes(),reloaded.document().bytes())
                                &&Arrays.equals(baseline.packet().encode(),reloaded.packet().encode());
                    }
                    if(target.equals("light")){
                        renewThroughTickets(root,folder,surfaces,carvers,facts,parked,baseline.document(),false);
                        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,initial,baseline,false);
                        if(stage.equals("empty"))directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,initial,baseline,true);
                    }
                    if(stage.equals("empty")&&target.equals("light"))
                        for(int control=1;control<=3;control++)parkThroughBorder(root,folder,surfaces,carvers,facts,initial,neighbor,control);
                    write(folder,body.document());
                    System.out.println("pre-terrain border "+stage+" -> "+target+": "+parked.bytes().length+" parked bytes, exact cold FULL, no feature replay");
                }else{
                    baseline=body;
                    int[] input=SavedTerrainColumns.blocks(source,LEVEL),actual=SavedTerrainColumns.blocks(body.document(),LEVEL);
                    int air=SurfaceAssets.state("minecraft:air"),deep=SurfaceAssets.state("minecraft:deepslate");
                    int count=0;
                    for(int y=-64;y<0;y++){
                        assert actual[(y+64)*256]==air:"saved missing-bedrock column";
                        for(int j=0;j<256;j++)if(actual[(y+64)*256+j]!=input[(y+64)*256+j])count++;
                    }
                    assert count>0:"no negative-Y regeneration";
                    for(int i=64*256;i<actual.length;i++)assert actual[i]==(i==64*256+(4<<4)+5?deep:input[i])
                            :"changed old terrain at "+i;
                    System.out.println("early-retrogen "+stage+" SPAWN reference: "+count+" regenerated blocks, "+baseline.document().bytes().length
                            +" FULL bytes, "+baseline.packet().encode().length+" packet bytes");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var reloaded=disk.load(CENTER).orElseThrow();
                    assert Arrays.equals(body.document().bytes(),reloaded.document().bytes())
                            &&Arrays.equals(body.packet().encode(),reloaded.packet().encode());
                }
                for(var entry:halo.entrySet())assert Arrays.equals(entry.getValue(),read(folder,entry.getKey()));
            }
        }
        assert accepted==6&&early!=null;
        var bad=List.of(with(early,"isLightOn",new ByteTag((byte)1)),
                with(early,"blending_data",new CompoundTag(Map.of("min_section",new IntTag(-4),"max_section",new IntTag(16)))),
                with(early,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),
                with(early,"retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:light"),
                        "has_below_zero_retrogen",new ByteTag((byte)1),"statuses_to_rerun",RETRO.children().get("statuses_to_rerun"),
                        "missing_bedrock",new LongArrayTag(new long[5])))));
        for(var doc:bad){
            assert !LegacyProtoCompletion.earlyRetrogenInput(doc,-64,24);write(folder,doc);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("malformed early retrogen");}
                catch(IOException refused){}
                assert Arrays.equals(doc.bytes(),read(folder,CENTER));
            }
        }
        write(folder,early);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var reduced=new ArrayList<>(disk.neighbors(CENTER));
            reduced.removeIf(doc->doc.position().equals(new ChunkPos(1,0)));
            try{generator.resume(CENTER,reduced);throw new AssertionError("missing FULL dependency admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
            assert Arrays.equals(early.bytes(),read(folder,CENTER));
        }
        // A physically partial dependency must not get a border grant by
        // merely looking like a readable slot.
        var incomplete=new ChunkPos(2,0);var prior=ChunkNbtDocument.read(halo.get(incomplete));
        var partial=with(prior,"status",new StringTag("minecraft:terrain"));
        write(folder,partial);
        assert Arrays.equals(early.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,early,new ChunkPos(1,0),0));
        assert Arrays.equals(partial.bytes(),read(folder,incomplete));
        write(folder,prior);
        settings(root,false);
        assert Arrays.equals(early.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,early,new ChunkPos(1,0),0));
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
            try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("positive original-mob seed admitted");}
            catch(IOException refused){}
            try{generator.resume(CENTER,disk.neighbors(CENTER));throw new AssertionError("direct positive mob seed admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("initial-mob generation proof");}
            assert Arrays.equals(early.bytes(),read(folder,CENTER));
        }
        System.out.println("six physical EMPTY/NOISE_BIOMES early-target exact FULL/cold packets, "+halo.size()
                +" unchanged neighboring slots per run; six actual border parks, two held FULL receipts, one stale-halo regeneration; "
                +"staleness/withdrawal/partial neighbor, foreign owner, four malformed sources and positive mob seed refused");
    }

    private static ChunkNbtDocument addedStage(ChunkNbtDocument source,String stage,String target){
        var fields=new LinkedHashMap<>(RETRO.children());
        fields.put("target_status",new StringTag("minecraft:"+target));
        var order=List.of("structure_starts","structure_references","noise_biomes","biomes","terrain",
                "features","initialize_light","light","spawn","full");
        // The original EMPTY marker may remain intact as the saved prefix
        // progresses; a saved BIOMES stage must retain its noise quarts even
        // when the original rerun interval still includes BIOMES.
        fields.put("statuses_to_rerun",new ListTag(8,order.subList(0,order.indexOf(target)+1).stream()
                .map(n->(Tag)new StringTag("minecraft:"+n)).toList()));
        return with(with(source,"status",new StringTag("minecraft:"+stage)),"retrogen",new CompoundTag(fields));
    }

    /** Native saved_of admits all statuses before TERRAIN. Distinct saved
     * quart palettes make a read-vs-regenerate regression observable. */
    private static void additionalPreTerrainStages(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var halo=new HashMap<ChunkPos,byte[]>();
        for(var pos:required)if(!pos.equals(CENTER)){write(folder,input(pos,false));halo.put(pos,read(folder,pos));}
        int plains=REG.biomes().decode(new StringTag("minecraft:plains")),ocean=REG.biomes().decode(new StringTag("minecraft:ocean"));
        var old=input(CENTER,true);
        for(int y=-4;y<20;y++){
            var sec=old.section(y).orElseThrow();
            var quart=sec.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
            if(y<0){
                sec=sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),
                        new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
                // Distinct old cave-range quart; it is deliberately not one
                // of the five retained fresh cave biomes.
                quart.set(1,1,1,ocean);
            }
            sec=sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),quart)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains));
            old=old.withSection(sec);
        }
        settings(root,true);
        int exact=0,quarts=0;var references=new HashMap<String,FreshStockLighting.Full>();
        for(String stage:List.of("structure_starts","structure_references","biomes")){
            FreshStockLighting.Full baseline=null;
            boolean retained=stage.equals("biomes");
            for(String target:List.of("spawn","features","initialize_light","light")){
                var source=addedStage(old,stage,target);
                assert LegacyProtoCompletion.guardedPreTerrainInput(source,-64,24)
                        &&LegacyProtoCompletion.earlyRetrogenInput(source,-64,24)==!target.equals("spawn");
                write(folder,source);FreshStockLighting.Full result;
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    var co=(FreshStockDecoration)resumed.cohort();var observed=co.quart(CENTER);
                    for(int y=-4;y<20;y++)for(int x=0;x<4;x++)for(int q=0;q<4;q++)for(int z=0;z<4;z++){
                        int expected=retained&&y<0&&x==1&&q==1&&z==1?ocean:plains;
                        assert observed.get(y+4).get(x,q,z)==expected:"wrong saved/generated quart at "+stage+":"+y+","+x+","+q+","+z;
                        quarts++;
                    }
                    int passes=0;
                    for(;;){if(CENTER.equals(co.nextDecoration()))passes++;if(!co.advance())break;}
                    assert passes==1;
                    result=resumed.finish().save(co.take().orElseThrow()).orElseThrow();
                    var savedQuarts=SavedTerrainColumns.quarts(result.document(),LEVEL);
                    for(int y=0;y<24;y++)for(int i=0;i<64;i++)assert savedQuarts.get(y).get(i)==observed.get(y).get(i);
                    int[] before=SavedTerrainColumns.blocks(source,LEVEL),after=SavedTerrainColumns.blocks(result.document(),LEVEL);
                    assert !Arrays.equals(before,after);
                    for(int i=64*256;i<after.length;i++)assert before[i]==after[i];
                }
                assert Arrays.equals(result.document().bytes(),read(folder,CENTER));
                if(target.equals("spawn")){
                    baseline=result;references.put(stage,baseline);
                    System.out.println("pre-terrain "+stage+" saved-quart cut: "+result.document().bytes().length
                            +" FULL / "+result.packet().encode().length+" packet bytes; retained old lower quarts="+retained);
                }else{
                    assert Arrays.equals(baseline.document().bytes(),result.document().bytes())
                            &&Arrays.equals(baseline.packet().encode(),result.packet().encode());
                    exact++;
                }
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var cold=disk.load(CENTER).orElseThrow();
                    assert Arrays.equals(result.document().bytes(),cold.document().bytes())
                            &&Arrays.equals(result.packet().encode(),cold.packet().encode());
                }
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
            }
        }
        assert exact==9&&quarts==18432;
        assert Arrays.equals(references.get("structure_starts").document().bytes(),references.get("structure_references").document().bytes());
        assert !Arrays.equals(references.get("biomes").document().bytes(),references.get("structure_starts").document().bytes());
        // In the native job a past-SPAWN marker bypasses the initial-mob
        // draw, whereas an earlier target under this same seed still owes it.
        settings(root,false);
        for(String stage:List.of("structure_starts","structure_references","biomes")){
            FreshStockLighting.Full expected=null;
            for(String target:List.of("spawn","full")){
                var source=addedStage(old,stage,target);write(folder,source);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    while(resumed.cohort().advance()){}
                    var baseline=resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow();
                    if(expected==null)expected=baseline;
                    else assert Arrays.equals(expected.document().bytes(),baseline.document().bytes())
                            &&Arrays.equals(expected.packet().encode(),baseline.packet().encode());
                }
                var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,source,new ChunkPos(1,0),0));
                assert parked.status().orElseThrow().equals("minecraft:initialize_light")
                        &&parked.tag().children().get("retrogen").equals(source.tag().children().get("retrogen"));
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    for(;;){assert resumed.cohort().nextDecoration()==null;if(!resumed.cohort().advance())break;}
                    var result=resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow();
                    assert result.document().status().orElseThrow().equals("minecraft:full")&&!result.document().tag().children().containsKey("retrogen");
                    assert Arrays.equals(expected.document().bytes(),result.document().bytes())
                            &&Arrays.equals(expected.packet().encode(),result.packet().encode())
                            &&Arrays.equals(result.document().bytes(),read(folder,CENTER));
                }
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
            }
            var early=addedStage(old,stage,"light");
            assert Arrays.equals(early.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,early,new ChunkPos(1,0),0));
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("positive unspawned stage accepted");}
                catch(IOException refused){}
            }
            assert Arrays.equals(early.bytes(),read(folder,CENTER));
        }
        settings(root,true);
        var valid=addedStage(old,"biomes","light");
        write(folder,valid);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var copied=new LinkedHashMap<>(generator.settings().children());
            var dims=new LinkedHashMap<>(((CompoundTag)copied.get("dimensions")).children());
            var stem=new LinkedHashMap<>(((CompoundTag)dims.get(DIM)).children());
            stem.put("type",new StringTag("fixture:overworld_like"));dims.put(DIM,new CompoundTag(stem));
            copied.put("dimensions",new CompoundTag(dims));
            var custom=StockWorldGeneration.open(new CompoundTag(copied),DIM,surfaces,carvers,facts,null,BOUNDS);
            try{custom.resume(CENTER,disk.neighbors(CENTER));throw new AssertionError("foreign dimension type admitted");}
            catch(IOException refused){}
            try{custom.begin(CENTER,disk.neighbors(CENTER));throw new AssertionError("foreign direct begin admitted");}
            catch(UnsupportedOperationException refused){}
        }
        var noBlocks=valid.section(-4).orElseThrow();
        var without=new LinkedHashMap<>(noBlocks.tag().children());without.remove("block_states");
        var noBiome=new LinkedHashMap<>(noBlocks.tag().children());noBiome.remove("biomes");
        var unsupported=List.of(with(valid,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(
                "minecraft:shipwreck",new CompoundTag(Map.of("id",new StringTag("minecraft:shipwreck")))))))),
                valid.withSection(new ChunkSectionNbt(new CompoundTag(without))),
                valid.withSection(new ChunkSectionNbt(new CompoundTag(noBiome))));
        for(var doc:unsupported){
            assert !LegacyProtoCompletion.guardedPreTerrainInput(doc,-64,24);
            assert Arrays.equals(doc.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,doc,new ChunkPos(1,0),0));
        }
        System.out.println("three native preterrain statuses: "+quarts+" exact quart values and saved output grids, nine early-target FULL comparisons, six past-SPAWN positive-seed exact parks, unspawned/foreign type/structure/palette controls refused");
    }

    private static ChunkNbtDocument terrainOnlyCut(ChunkNbtDocument source,StockWorldGeneration generator,
                    FreshStockDecoration cohort,List<ChunkNbtDocument> neighbors)throws Exception{
        // Independent actual terrain function, before the first feature pass.
        var base=generator.retrogen(source,neighbors);
        return terrainCutFromBase(source,base,cohort,((LongTag)generator.settings().children().get("seed")).value());
    }

    private static ChunkNbtDocument terrainCutFromBase(ChunkNbtDocument source,NoiseTerrain.Chunk base,
                    FreshStockDecoration cohort,long seed){
        var quarts=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        for(var pos:FeatureDependencyPlan.window(source.position(),1))quarts.put(pos,cohort.quart(pos));
        var handoff=FeatureRegion.handoffPrepared(source.position(),new FeatureRegion.Chunk(base),seed,quarts);
        var column=new FreshStockDecoration.Column(handoff.terrain(),handoff.ticks());
        var cut=parkedFeatures(source,column);
        var fields=new LinkedHashMap<>(cut.tag().children());fields.remove("retrogen");
        fields.put("status",new StringTag("minecraft:terrain"));
        var maps=(CompoundTag)fields.get("Heightmaps");
        fields.put("Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE_WG",maps.children().get("WORLD_SURFACE_WG"),
                "OCEAN_FLOOR_WG",maps.children().get("OCEAN_FLOOR_WG"))));
        return cut.withTag(new CompoundTag(fields));
    }

    private static void terrainTargetFamily(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var halo=new HashMap<ChunkPos,byte[]>();
        for(var pos:required)if(!pos.equals(CENTER)){write(folder,input(pos,false));halo.put(pos,read(folder,pos));}
        settings(root,true);
        var old=input(CENTER,true);int plains=REG.biomes().decode(new StringTag("minecraft:plains"));
        for(int y=-4;y<20;y++){
            var section=old.section(y).orElseThrow();
            if(y<0)section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),
                    new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
            old=old.withSection(section.withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),
                    new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains)));
        }
        int[] before=SavedTerrainColumns.blocks(old,LEVEL);
        FreshStockLighting.Full reference=null;ChunkNbtDocument reached=null;int changedAbove=0,changedBelow=0;
        for(String stage:List.of("empty","structure_starts","structure_references","noise_biomes","biomes")){
            var initial=addedStage(old,stage,"terrain");write(folder,initial);
            assert LegacyProtoCompletion.guardedPreTerrainInput(initial,-64,24)
                    &&LegacyProtoCompletion.preFeaturesTargetRetrogen(initial);
            FreshStockLighting.Full body;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                if(reached==null)reached=terrainOnlyCut(initial,generator,(FreshStockDecoration)read.cohort(),disk.neighbors(CENTER));
                int passes=0;
                for(;;){if(CENTER.equals(read.cohort().nextDecoration()))passes++;if(!read.cohort().advance())break;}
                assert passes==1;
                body=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            }
            if(reference==null){
                reference=body;int[] after=SavedTerrainColumns.blocks(body.document(),LEVEL);
                for(int i=0;i<after.length;i++)if(before[i]!=after[i]){
                    if(i<64*256)changedBelow++;else changedAbove++;
                }
                assert changedBelow>0&&changedAbove>0:"TERRAIN target did not actually decorate the old upper range";
            }else assert Arrays.equals(reference.document().bytes(),body.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),body.packet().encode());
            assert Arrays.equals(body.document().bytes(),read(folder,CENTER));
            for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        }
        assert reference!=null&&reached!=null&&LegacyProtoCompletion.reachedLegacyTerrain(reached,-64,24);
        assert !reached.tag().children().containsKey("retrogen");
        // The same old column whose target reached TERRAIN is not past features.
        write(folder,reached);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            int passes=0;
            for(;;){if(CENTER.equals(read.cohort().nextDecoration()))passes++;if(!read.cohort().advance())break;}
            assert passes==1;
            var body=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            assert Arrays.equals(reference.document().bytes(),body.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),body.packet().encode());
        }
        var target=addedStage(old,"empty","terrain");
        for(var initial:List.of(target,reached)){
            var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,initial,new ChunkPos(1,0),0));
            assert !parked.tag().children().containsKey("retrogen")&&LegacyProtoCompletion.reachedLegacyDecoration(parked,-64,24);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
                var body=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                assert Arrays.equals(reference.document().bytes(),body.document().bytes())
                        &&Arrays.equals(reference.packet().encode(),body.packet().encode());
            }
        }
        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,target,reference,false);
        // The FEATURES-target counterpart protects all original above-zero cells.
        var pastFeatures=addedStage(old,"empty","features");write(folder,pastFeatures);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            while(read.cohort().advance()){}
            var body=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            var after=SavedTerrainColumns.blocks(body.document(),LEVEL);
            for(int i=64*256;i<after.length;i++)assert before[i]==after[i];
        }
        // A physical FULL halo that can actually receive an ore/feature write
        // must not be silently treated as a mutable detached neighbor.
        var writableHalo=new LinkedHashMap<ChunkPos,byte[]>();
        for(var pos:FeatureDependencyPlan.window(CENTER,1))if(!pos.equals(CENTER)){
            var candidate=input(pos,true);
            var fields=new LinkedHashMap<>(candidate.tag().children());
            fields.remove("retrogen");fields.remove("UpgradeData");fields.remove("blending_data");
            fields.put("status",new StringTag("minecraft:full"));fields.put("isLightOn",new ByteTag((byte)1));
            var neighbor=candidate.withTag(new CompoundTag(fields));
            for(int y=-4;y<20;y++)neighbor=neighbor.withSection(neighbor.section(y).orElseThrow()
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains)));
            write(folder,neighbor);writableHalo.put(pos,read(folder,pos));
        }
        write(folder,target);boolean refused=false;
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            try{while(read.cohort().advance()){}}
            catch(UnsupportedOperationException expected){assert expected.getMessage().contains("imposter");refused=true;}
            assert refused:"test failed to exercise an actual FULL-neighbor feature write";
            assert read.cohort().take().isEmpty();
            assert Arrays.equals(target.bytes(),read(folder,CENTER));
            for(var entry:writableHalo.entrySet())assert Arrays.equals(entry.getValue(),read(folder,entry.getKey()));
        }finally{for(var pos:writableHalo.keySet())write(folder,ChunkNbtDocument.read(halo.get(pos)));}
        var wronglyMarked=with(reached,"retrogen",target.tag().children().get("retrogen"));
        var malformedTerrain=with(reached,"Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE_WG",new LongArrayTag(new long[1]))));
        for(var denied:List.of(wronglyMarked,malformedTerrain)){
            assert !LegacyProtoCompletion.savedPrefix(denied,-64,24);
            assert Arrays.equals(denied.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,denied,new ChunkPos(1,0),0));
        }
        settings(root,false);
        for(var denied:List.of(target,reached)){
            assert Arrays.equals(denied.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,denied,new ChunkPos(1,0),0));
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("positive-mob terrain target admitted");}
                catch(IOException expected){}
                assert Arrays.equals(denied.bytes(),read(folder,CENTER));
            }
        }
        for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        System.out.println("native TERRAIN target: five direct stages and marker-free reached terrain, "+changedBelow+" below-zero and "
                +changedAbove+" above-zero writes; "+reference.document().bytes().length+" FULL / "+reference.packet().encode().length
                +" packet bytes exact, two cold parks and held FULL, past-features/positive-mob/malformed/live-imposter controls");
    }

    /** Produce the actual 5013 -> 5116 -> 5122 lost-terrain layout, not
     * an invented empty modern marker. The owner still accepts only the
     * already-current physical image, as the other guarded retrogen cuts do. */
    private static ChunkNbtDocument migratedLostTerrain(String oldStatus,String oldTarget,boolean sparse)throws Exception{
        var original=input(CENTER,true);
        var fields=new LinkedHashMap<>(original.tag().children());
        fields.remove("status");fields.remove("retrogen");fields.remove("UpgradeData");
        fields.put("DataVersion",new IntTag(5012));
        fields.put("Status",new StringTag("minecraft:"+oldStatus));
        fields.put("below_zero_retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:"+oldTarget),
                "missing_bedrock",new LongArrayTag(new long[]{1L}))));
        var sections=new ArrayList<Tag>();
        for(var sec:original.sections()){
            if(sparse&&Math.floorMod(sec.y(),3)!=0)continue;
            var stale=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),
                    REG.biomes().decode(new StringTag("minecraft:desert")));
            var s=new LinkedHashMap<>(sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),stale).tag().children());
            s.put("biomes",s.remove("noise_biomes"));sections.add(new CompoundTag(s));
        }
        fields.put("sections",new ListTag(sections.isEmpty()?0:10,sections));
        var legacy=original.withTag(new CompoundTag(fields));
        var modern=legacy.historicalChunkWithItemsThrough(ChunkNbtDocument.DATA_VERSION_26_4_1,DIM,"minecraft:noise").document();
        modern=with(modern,"DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1));
        assert !modern.tag().children().containsKey("Heightmaps")&&!modern.tag().children().containsKey("blending_data");
        assert !modern.tag().children().containsKey("below_zero_retrogen");
        for(var sec:modern.sections())assert !sec.tag().children().containsKey("block_states");
        assert LegacyProtoCompletion.lostTerrainRetrogenInput(modern,-64,24)
                &&LegacyProtoCompletion.guardedPreTerrainInput(modern,-64,24);
        return modern;
    }

    private static void lostTerrainFamily(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var halo=new HashMap<ChunkPos,byte[]>();
        for(var pos:required)if(!pos.equals(CENTER)){write(folder,input(pos,false));halo.put(pos,read(folder,pos));}
        settings(root,true);
        int plains=REG.biomes().decode(new StringTag("minecraft:plains"));
        FreshStockLighting.Full reference=null;ChunkNbtDocument sample=null;int count=0;
        int quarts=0,newBlocks=0;
        for(String oldStatus:List.of("empty","structure_starts","structure_references","biomes")){
            for(String target:List.of("noise","surface")){
                var source=migratedLostTerrain(oldStatus,target,oldStatus.equals("biomes"));write(folder,source);
                if(sample==null)sample=source;
                assert source.status().orElseThrow().equals("minecraft:"+(oldStatus.equals("biomes")?"noise_biomes":oldStatus));
                FreshStockLighting.Full body;
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                    var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    var cohort=(FreshStockDecoration)read.cohort();
                    for(var quart:cohort.quart(CENTER))for(int i=0;i<64;i++){assert quart.get(i)==plains;quarts++;}
                    var terrain=generator.retrogen(source,disk.neighbors(CENTER));
                    for(int y=0;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                        assert terrain.state(x,y,z)==0:"lost old terrain reconstructed above zero";
                    int passes=0;
                    for(;;){if(CENTER.equals(read.cohort().nextDecoration()))passes++;if(!read.cohort().advance())break;}
                    assert passes==1;
                    body=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                    assert body.document().status().orElseThrow().equals("minecraft:full")
                            &&!body.document().tag().children().containsKey("retrogen")&&!body.document().tag().children().containsKey("blending_data");
                    for(var quart:SavedTerrainColumns.quarts(body.document(),LEVEL))for(int i=0;i<64;i++)assert quart.get(i)==plains;
                    assert Arrays.equals(body.document().bytes(),read(folder,CENTER));
                }
                if(reference==null){
                    reference=body;var states=SavedTerrainColumns.blocks(body.document(),LEVEL);
                    for(int i=0;i<64*256;i++)if(states[i]!=0)newBlocks++;
                    assert newBlocks>0;
                    for(int y=-64;y<0;y++)assert states[(y+64)*256]==0:"missing bedrock column not air";
                }else{
                    assert Arrays.equals(reference.packet().encode(),body.packet().encode());
                    assert Arrays.equals(reference.document().bytes(),body.document().bytes());
                }
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var cold=disk.load(CENTER).orElseThrow();
                    assert Arrays.equals(body.document().bytes(),cold.document().bytes())
                            &&Arrays.equals(body.packet().encode(),cold.packet().encode());
                }
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
                count++;
            }
        }
        assert count==8&&reference!=null&&sample!=null&&quarts==12288;
        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,sample,reference,false);
        var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,sample,new ChunkPos(1,0),0));
        assert LegacyProtoCompletion.ordinaryDecoratedDependency(parked,-64,24)&&!parked.tag().children().containsKey("retrogen");
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
            var completed=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            assert Arrays.equals(reference.document().bytes(),completed.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),completed.packet().encode());
        }
        write(folder,parked);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var graph=new ChunkDistanceManager();var jobs=new Jobs();
            try(var chunks=new TicketedStockChunks(graph,disk,generator,jobs,true,TICKS,()->0L)){
                graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                chunks.advance(CENTER);jobs.drain();chunks.advance(CENTER);
                var found=chunks.full(CENTER).orElseThrow();
                assert Arrays.equals(reference.document().bytes(),found.document().bytes())
                        &&Arrays.equals(reference.packet().encode(),found.packet().encode()):"ordinary lost terrain cold FULL differs";
            }
        }
        assert Arrays.equals(reference.document().bytes(),read(folder,CENTER));
        for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        // Ordinary complete decoration is not new authority for a missing
        // dependency. With an incomplete farther halo, the existing ordinary
        // FULL/light promotion still works, without calling generation.
        var farther=new ChunkPos(3,0);var saved=ChunkNbtDocument.read(halo.get(farther));
        var partial=with(saved,"status",new StringTag("minecraft:terrain"));write(folder,partial);write(folder,parked);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var legacy=disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            assert legacy instanceof TicketedStockChunks.SavedRead.Loaded loaded&&loaded.body().isPresent();
            assert Arrays.equals(partial.bytes(),read(folder,farther));
        }finally{write(folder,saved);}
        // Even without its own old area the scheduler still gets the
        // neighbor's blender. The stale desert in the lost source must not
        // be used as a retained old grid; this real blended halo uses ocean.
        var blendedPos=new ChunkPos(1,0);var originalHalo=ChunkNbtDocument.read(halo.get(blendedPos));
        var blended=with(originalHalo,"blending_data",BLENDING);
        int ocean=REG.biomes().decode(new StringTag("minecraft:ocean"));
        for(int y=-4;y<20;y++)blended=blended.withSection(blended.section(y).orElseThrow()
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),ocean))
                .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),ocean)));
        write(folder,blended);write(folder,sample);
        int blendedCount=0;
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            var cohort=(FreshStockDecoration)read.cohort();
            var blend=new LegacyTerrainBlender.Region(disk.neighbors(CENTER),LEVEL).at(CENTER);
            long seed=((LongTag)generator.settings().children().get("seed")).value();
            var fallback=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"))
                    .resolver(new ClimateRouter("minecraft:overworld",seed));
            var q=cohort.quart(CENTER);
            for(int y=-4;y<20;y++)for(int x=0;x<4;x++)for(int dy=0;dy<4;dy++)for(int z=0;z<4;z++){
                String want=blend.biomeAtQuart(x,y*4+dy,z,fallback);int expected=REG.biomes().decode(new StringTag(want));
                assert q.get(y+4).get(x,dy,z)==expected;
                if(expected==ocean)blendedCount++;
            }
            assert blendedCount>0:"neighbor blend did not exercise native fresh-biome input";
            assert Arrays.equals(sample.bytes(),read(folder,CENTER))&&Arrays.equals(blended.bytes(),read(folder,blendedPos));
        }finally{write(folder,originalHalo);}
        // The live imposter guard is also exercised in the lost-target owner.
        var writableHalo=new LinkedHashMap<ChunkPos,byte[]>();
        for(var pos:FeatureDependencyPlan.window(CENTER,1))if(!pos.equals(CENTER)){
            var neighbor=input(pos,true);
            var fields=new LinkedHashMap<>(neighbor.tag().children());
            fields.remove("retrogen");fields.remove("UpgradeData");fields.remove("blending_data");
            fields.put("status",new StringTag("minecraft:full"));fields.put("isLightOn",new ByteTag((byte)1));
            neighbor=neighbor.withTag(new CompoundTag(fields));
            for(int y=-4;y<20;y++)neighbor=neighbor.withSection(neighbor.section(y).orElseThrow()
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains)));
            write(folder,neighbor);writableHalo.put(pos,read(folder,pos));
        }
        write(folder,sample);boolean imposter=false;
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            try{while(read.cohort().advance()){}}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("imposter");imposter=true;}
            assert imposter&&read.cohort().take().isEmpty();
            assert Arrays.equals(sample.bytes(),read(folder,CENTER));
            for(var row:writableHalo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        }finally{for(var pos:writableHalo.keySet())write(folder,ChunkNbtDocument.read(halo.get(pos)));}
        var misplaced=sample.withSection(input(CENTER,true).section(0).orElseThrow());
        var bad=List.of(misplaced,with(sample,"blending_data",BLENDING),with(sample,"Heightmaps",new CompoundTag(Map.of())),
                with(sample,"retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:biomes"),
                        "has_below_zero_retrogen",new ByteTag((byte)1),"statuses_to_rerun",RETRO.children().get("statuses_to_rerun")))));
        for(var doc:bad){
            assert !LegacyProtoCompletion.guardedPreTerrainInput(doc,-64,24);
            assert Arrays.equals(doc.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,doc,new ChunkPos(1,0),0));
        }
        settings(root,false);
        assert Arrays.equals(sample.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,sample,new ChunkPos(1,0),0));
        System.out.println("native lost-terrain BIOMES target: 8 physical 5013/5116/5122 migrated cuts, "+quarts
                +" fresh quarts, "+newBlocks+" generated lower cells, "+reference.document().bytes().length+" FULL / "
                +reference.packet().encode().length+" packet bytes exact; "+blendedCount+" neighbor-blended quarts, held FULL and cold marker-free park,"
                +" malformed/positive mob/live-imposter refused");
    }

    /** The historically supported direct FULL path is still the baseline.
     * Only a separate strict level-34 receipt may now park its completed
     * old preterrain SPAWN/FULL marker. */
    private static void legacyPastSpawnBorder(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var halo=new HashMap<ChunkPos,byte[]>();
        for(var pos:required)if(!pos.equals(CENTER)){write(folder,input(pos,false));halo.put(pos,read(folder,pos));}
        settings(root,false); // ordinary initial-mob draw is positive; marked past-SPAWN skips it.
        var old=input(CENTER,true);int plains=REG.biomes().decode(new StringTag("minecraft:plains"));
        for(int y=-4;y<0;y++)old=old.withSection(old.section(y).orElseThrow()
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0)));
        int[] before=SavedTerrainColumns.blocks(old,LEVEL);
        FreshStockLighting.Full reference=null;ChunkNbtDocument sample=null;int parkedCount=0;
        for(String stage:List.of("empty","noise_biomes"))for(String target:List.of("spawn","full")){
            var source=addedStage(old,stage,target);if(sample==null)sample=source;write(folder,source);
            assert LegacyProtoCompletion.supported(source)&&LegacyProtoCompletion.strictLegacyBorderInput(source,-64,24)
                    &&!LegacyProtoCompletion.guardedPreTerrainInput(source,-64,24);
            FreshStockLighting.Full baseline;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var observed=disk.borderProbe().orElseThrow().inspect(CENTER);
                assert observed instanceof TicketedStockChunks.TerrainInput input&&input.strictLegacyBorder();
                var direct=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                while(direct.cohort().advance()){}
                baseline=direct.finish().save(direct.cohort().take().orElseThrow()).orElseThrow();
            }
            if(reference==null)reference=baseline;
            else assert Arrays.equals(reference.document().bytes(),baseline.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),baseline.packet().encode());
            var after=SavedTerrainColumns.blocks(baseline.document(),LEVEL);
            for(int i=64*256;i<after.length;i++)assert before[i]==after[i];
            var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,source,new ChunkPos(1,0),0));
            assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24)
                    &&parked.status().orElseThrow().equals("minecraft:initialize_light")
                    &&parked.tag().children().get("retrogen").equals(source.tag().children().get("retrogen"));
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
                var completed=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                assert Arrays.equals(baseline.document().bytes(),completed.document().bytes())
                        &&Arrays.equals(baseline.packet().encode(),completed.packet().encode());
            }
            directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,baseline,false);
            if(stage.equals("empty")&&target.equals("spawn")){
                directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,baseline,true);
                for(int control=1;control<=3;control++)parkThroughBorder(root,folder,surfaces,carvers,facts,source,new ChunkPos(1,0),control);
            }
            for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
            System.out.println("strict legacy border "+stage+" -> "+target+": "+parked.bytes().length+" marked bytes");
            parkedCount++;
        }
        assert parkedCount==4&&reference!=null&&sample!=null;
        // Existing direct legacy FULL receipt remains available without the
        // complete strict border halo; the new border never gains authority.
        var farther=new ChunkPos(3,0);var saved=ChunkNbtDocument.read(halo.get(farther));
        var partial=with(saved,"status",new StringTag("minecraft:terrain"));write(folder,partial);write(folder,sample);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
            assert disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null) instanceof TicketedStockChunks.SavedRead.Resume;
            try{generator.resumeStrictLegacyBorder(CENTER,disk.neighbors(CENTER));throw new AssertionError("strict partial halo admitted");}
            catch(UnsupportedOperationException refused){}
            assert Arrays.equals(sample.bytes(),read(folder,CENTER));assert Arrays.equals(partial.bytes(),read(folder,farther));
        }finally{write(folder,saved);}
        // Actual feature attempt on a FULL stone neighbor cannot publish.
        var writableHalo=new LinkedHashMap<ChunkPos,byte[]>();
        for(var pos:FeatureDependencyPlan.window(CENTER,1))if(!pos.equals(CENTER)){
            var neighbor=input(pos,true);
            var fields=new LinkedHashMap<>(neighbor.tag().children());
            fields.remove("retrogen");fields.remove("UpgradeData");fields.remove("blending_data");
            fields.put("status",new StringTag("minecraft:full"));fields.put("isLightOn",new ByteTag((byte)1));
            neighbor=neighbor.withTag(new CompoundTag(fields));
            for(int y=-4;y<20;y++)neighbor=neighbor.withSection(neighbor.section(y).orElseThrow()
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains)));
            write(folder,neighbor);writableHalo.put(pos,read(folder,pos));
        }
        write(folder,sample);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var co=generator.resumeStrictLegacyBorder(CENTER,disk.neighbors(CENTER));boolean refused=false;
            try{while(co.advance()){}}
            catch(UnsupportedOperationException failure){assert failure.getMessage().contains("imposter");refused=true;}
            assert refused&&co.take().isEmpty();
            assert Arrays.equals(sample.bytes(),read(folder,CENTER));
            for(var row:writableHalo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        }finally{for(var pos:writableHalo.keySet())write(folder,ChunkNbtDocument.read(halo.get(pos)));}
        var rawFields=new LinkedHashMap<>(sample.tag().children());rawFields.remove("isLightOn");
        var legacy=sample.withTag(new CompoundTag(rawFields));write(folder,legacy);
        assert LegacyProtoCompletion.supported(legacy)&&!LegacyProtoCompletion.strictLegacyBorderInput(legacy,-64,24);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
            assert disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null) instanceof TicketedStockChunks.SavedRead.Resume;
            assert Arrays.equals(legacy.bytes(),read(folder,CENTER));
        }
        System.out.println("strict legacy preterrain border: four repeated marked parks and held FULL under positive ordinary spawn draw, "
                +reference.document().bytes().length+" FULL / "+reference.packet().encode().length+" packet bytes exact, stale/partial/withdrawn/imposter/legacy fallback controls");
    }

    private static void structuredSettings(Path root,long seed,boolean structures,CompoundTag biome)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",biome)))));
        fields.put("dimensions",new CompoundTag(dims));fields.put("generate_structures",new ByteTag((byte)(structures?1:0)));
        fields.put("seed",new LongTag(seed));WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
    }

    private static Map<ChunkPos,byte[]> structureHalo(Path folder,ChunkPos at,ChunkPos omit)throws Exception{
        var receipt=new LinkedHashMap<ChunkPos,byte[]>();
        for(int z=at.z()-8;z<=at.z()+8;z++)for(int x=at.x()-8;x<=at.x()+8;x++){
            var pos=new ChunkPos(x,z);
            if(pos.equals(at)||pos.equals(omit))continue;
            var doc=input(pos,false);write(folder,doc);receipt.put(pos,read(folder,pos));
        }
        return receipt;
    }

    private static ChunkNbtDocument retrogenAt(ChunkPos pos,String stage,String target){
        var doc=input(pos,true);var blocks=REG.blockStates();
        for(int y=-4;y<0;y++)doc=doc.withSection(doc.section(y).orElseThrow()
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0)));
        return addedStage(doc,stage,target);
    }

    /** Real native FULL at every ordinary required slot, no 17x17 start
     * proof or extra physical source. Compare old independent two-palette
     * path for active guarded preterrain, TERRAIN, and strict past-SPAWN. */
    private static void plainNativeFullHalo(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts,Path nativeRows)throws Exception{
        byte[] witness=Files.readAllBytes(nativeRows);
        assert HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(witness))
                .equals("10195e6b2352f57cc0a1ee0c6cf194ceab32fb7692eb7f598685fd86d86bdae1");
        var b=ByteBuffer.wrap(witness).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var bytes=new byte[b.getInt()];b.get(bytes);var nativeFull=ChunkNbtDocument.read(bytes);
        assert LegacyProtoCompletion.ordinaryStructuredFullDependency(nativeFull,BOUNDS)
                &&LegacyProtoCompletion.emptyStructures(nativeFull.tag().children().get("structures"));
        var at=new ChunkPos(4,10);
        long seed=0;while(!LegacyProtoCompletion.initialStockSpawnEmpty(seed,at))seed++;
        long pastSeed=0;while(LegacyProtoCompletion.initialStockSpawnEmpty(pastSeed,at))pastSeed++;
        var biome=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void")));
        var terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1));
        var edge=terrain.stream().filter(p->Math.abs(p.x()-at.x())>8||Math.abs(p.z()-at.z())>8)
                .sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).findFirst().orElseThrow();
        var unrelated=new ChunkPos(at.x()-8,at.z()-8);assert !terrain.contains(unrelated)&&terrain.size()==225;
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var halo=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        var quarts=SavedTerrainColumns.quarts(nativeFull,LEVEL);var sections=new ArrayList<Tag>();
        for(var sec:nativeFull.sections()){
            int i=sec.y()-(LEVEL.minY()>>4);
            sections.add(i<0||i>=quarts.size()?sec.tag():sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),quarts.get(i)).tag());
        }
        var control=with(nativeFull,"sections",new ListTag(10,sections));
        for(var p:terrain)if(!p.equals(at)){
            halo.put(p,with(with(nativeFull,"xPos",new IntTag(p.x())),"zPos",new IntTag(p.z())));
            write(folder,with(with(control,"xPos",new IntTag(p.x())),"zPos",new IntTag(p.z())));
        }
        var sources=List.of(retrogenAt(at,"noise_biomes","light"),input(at,true),retrogenAt(at,"noise_biomes","spawn"));
        var expected=new ArrayList<FreshStockLighting.Full>();
        for(int i=0;i<sources.size();i++){
            var source=sources.get(i);assert LegacyProtoCompletion.activeEmptyStructureTerrainSource(source,-64,24);
            structuredSettings(root,i==2?pastSeed:seed,false,biome);write(folder,source);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                while(read.cohort().advance()){}
                expected.add(read.finish().save(read.cohort().take().orElseThrow()).orElseThrow());
            }
        }
        for(var row:halo.values())write(folder,row);
        for(int i=0;i<sources.size();i++){
            var source=sources.get(i);var wanted=expected.get(i);
            structuredSettings(root,i==2?pastSeed:seed,false,biome);write(folder,source);
            if(i==2){
                assert LegacyProtoCompletion.strictLegacyBorderInput(source,-64,24);
                var good=halo.get(edge);
                var ref=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
                        "References",new CompoundTag(Map.of("minecraft:shipwreck",new LongArrayTag(new long[]{edge.pack()})))));
                var mixed=with(with(control,"xPos",new IntTag(edge.x())),"zPos",new IntTag(edge.z()));
                for(var bad:List.of(with(good,"DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1-1)),
                        with(good,"calcite:provider_biomes",new ListTag(0,List.of())),with(good,"structures",ref),mixed)){
                    write(folder,bad);
                    try(var owner=SavedWorldStart.open(root)){
                        var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                        var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid finalized plain FULL admitted");}
                        catch(UnsupportedOperationException|IOException refused){assert refused.getMessage().contains("physical FULL dependency")
                                ||refused.getMessage().contains("current physical slot"):refused;}
                    }
                    assert Arrays.equals(source.bytes(),read(folder,at))&&Arrays.equals(bad.bytes(),read(folder,edge));
                    write(folder,good);
                }
                try(var file=AnvilRegionFile.open(folder,edge.regionX(),edge.regionZ(),true)){file.clear(edge,71);}
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                    try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("missing finalized plain FULL admitted");}
                    catch(UnsupportedOperationException refused){assert refused.getMessage().contains("physical FULL dependency"):refused;}
                }
                write(folder,good);assert Arrays.equals(source.bytes(),read(folder,at));
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                assert disk.neighborsForPlainRetrogenBorder(at).size()==225;
                if(i==2){
                    assert disk.borderProbe().orElseThrow().inspect(at) instanceof TicketedStockChunks.TerrainInput t&&t.strictLegacyBorder();
                    try{disk.readForTicket(at,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator called");},null);
                        throw new AssertionError("foreign finalized plain owner admitted");}
                    catch(IOException refused){assert refused.getMessage().contains("stock generation owner");}
                }
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                int features=0;for(;;){
                    var next=read.cohort().nextDecoration();if(next!=null){assert next.equals(at);features++;}
                    if(!read.cohort().advance())break;
                }
                assert features==1&&read.cohort().lateDecorations().isEmpty();
                var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                assert Arrays.equals(wanted.document().bytes(),found.document().bytes())
                        &&Arrays.equals(wanted.packet().encode(),found.packet().encode());
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var cold=disk.load(at).orElseThrow();
                assert Arrays.equals(wanted.document().bytes(),cold.document().bytes())
                        &&Arrays.equals(wanted.packet().encode(),cold.packet().encode());
            }
            for(var row:halo.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey()));
            try(var file=AnvilRegionFile.openReadOnly(folder,unrelated.regionX(),unrelated.regionZ())){
                assert file.read(unrelated).isEmpty();
            }
            System.out.printf("rank6 plain native FULL %s %s: %d/%d NBT/packet; 224 unchanged slots%n",
                    source.status().orElseThrow(),i==2?"past-SPAWN":"",wanted.document().bytes().length,wanted.packet().encode().length);
            if(i==0){
                assert Arrays.equals(source.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,source,edge,2));
                var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,source,edge,0));
                assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24)
                        &&parked.status().orElseThrow().equals("minecraft:initialize_light");
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                    var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
                    var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                    assert Arrays.equals(wanted.document().bytes(),found.document().bytes())
                            &&Arrays.equals(wanted.packet().encode(),found.packet().encode());
                }
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey()));
                System.out.println("rank6 plain guarded stale park refused; physical park and cold FULL exact");
            }else if(i==2){
                // This positive initial-mob-draw seed has a strict held
                // result that the existing physical park eligibility does
                // not admit. Never expand that gate to save it; demanded
                // FULL can consume its exact same held result.
                assert Arrays.equals(source.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,source,edge,0));
                directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,wanted,false);
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey()));
                System.out.println("rank6 strict-legacy park refusal preserved; held FULL exact");
            }
        }
    }

    /** One exact rank-6 zero owner: all required terrain slots are the
     * genuine native ordinary FULL fixture, and the 17x17 start cut is
     * independently empty. The previous native village witness fixes this
     * rank dependency geometry; nothing outside it may be generated. */
    private static void zeroNativeFullHalo(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts,Path nativeRows)throws Exception{
        byte[] witness=Files.readAllBytes(nativeRows);
        assert HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(witness))
                .equals("10195e6b2352f57cc0a1ee0c6cf194ceab32fb7692eb7f598685fd86d86bdae1");
        var nativeBuffer=ByteBuffer.wrap(witness).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var bytes=new byte[nativeBuffer.getInt()];nativeBuffer.get(bytes);
        var nativeFull=ChunkNbtDocument.read(bytes);
        assert LegacyProtoCompletion.ordinaryStructuredFullDependency(nativeFull,BOUNDS)
                &&LegacyProtoCompletion.emptyStructures(nativeFull.tag().children().get("structures"));
        var archive=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_VANILLA_BUNDLE")));
        var assets=new StockWorldGeneration.Structures(
                StructureAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"))),archive),
                JigsawPools.openStock(archive),StockStructureTemplates.open(archive));
        var at=new ChunkPos(4,10);
        long seed=0;while(!LegacyProtoCompletion.initialStockSpawnEmpty(seed,at))seed++;
        var zeroBiome=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void")));
        var world=FreshWorldTerrain.withStructures(DIM,seed,LEVEL,
                ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:the_void")),
                surfaces,carvers,assets.assets(),assets.pools());
        var proof=world.structureProof(at);
        assert LegacyProtoCompletion.emptyStructures(proof.structures())&&!proof.adapted();
        var terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1));
        var all=new LinkedHashSet<>(FeatureDependencyPlan.window(at,8));all.addAll(terrain);all.remove(at);
        var outside=terrain.stream().filter(p->Math.abs(p.x()-at.x())>8||Math.abs(p.z()-at.z())>8)
                .sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
        assert terrain.size()==225&&outside.size()==15&&all.size()==303;
        var edge=outside.getFirst();
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var halo=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        var projectedQuarts=SavedTerrainColumns.quarts(nativeFull,LEVEL);
        var sections=new ArrayList<Tag>();
        for(var sec:nativeFull.sections()){
            int i=sec.y()-(LEVEL.minY()>>4);
            sections.add(i<0||i>=projectedQuarts.size()?sec.tag():sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,
                    REG.biomes(),projectedQuarts.get(i)).tag());
        }
        var oldControl=with(nativeFull,"sections",new ListTag(10,sections));
        for(var p:all){
            halo.put(p,with(with(nativeFull,"xPos",new IntTag(p.x())),"zPos",new IntTag(p.z())));
            write(folder,with(with(oldControl,"xPos",new IntTag(p.x())),"zPos",new IntTag(p.z())));
        }
        var sources=List.of(retrogenAt(at,"noise_biomes","light"),input(at,true));
        var expected=new ArrayList<FreshStockLighting.Full>();
        structuredSettings(root,seed,false,zeroBiome);
        // The old independent disabled owner receives its original
        // transient quart input, derived from the exact same FULL rows.
        for(var source:sources){
            assert LegacyProtoCompletion.activeEmptyStructureTerrainSource(source,-64,24);
            write(folder,source);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                while(read.cohort().advance()){}
                expected.add(read.finish().save(read.cohort().take().orElseThrow()).orElseThrow());
            }
        }
        for(var row:halo.values())write(folder,row);
        structuredSettings(root,seed,true,zeroBiome);
        for(int i=0;i<sources.size();i++){
            var source=sources.get(i);var wanted=expected.get(i);write(folder,source);
            if(i==0){
                var good=halo.get(edge);
                var savedReference=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
                        "References",new CompoundTag(Map.of("minecraft:shipwreck",new LongArrayTag(new long[]{edge.pack()})))));
                for(var denied:List.of(with(good,"DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1-1)),
                        with(good,"calcite:provider_biomes",new ListTag(0,List.of())),
                        with(good,"structures",savedReference))){
                    write(folder,denied);
                    try(var owner=SavedWorldStart.open(root)){
                        var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                        var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid outer zero current FULL admitted");}
                        catch(UnsupportedOperationException|IOException refused){assert refused.getMessage().contains("physical FULL dependency")
                                ||refused.getMessage().contains("current physical slot"):refused;}
                    }
                    assert Arrays.equals(source.bytes(),read(folder,at))&&Arrays.equals(denied.bytes(),read(folder,edge));
                    write(folder,good);
                }
                try(var file=AnvilRegionFile.open(folder,edge.regionX(),edge.regionZ(),true)){file.clear(edge,71);}
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                    try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("missing outer zero FULL admitted");}
                    catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency"):refused;}
                }
                write(folder,good);assert Arrays.equals(source.bytes(),read(folder,at));
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                assert disk.neighborsForZeroStructureBorder(at).size()==304;
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                int features=0;
                for(;;){
                    var next=read.cohort().nextDecoration();if(next!=null){assert next.equals(at);features++;}
                    if(!read.cohort().advance())break;
                }
                assert features==1&&read.cohort().lateDecorations().isEmpty();
                var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                assert Arrays.equals(wanted.document().bytes(),found.document().bytes())
                        &&Arrays.equals(wanted.packet().encode(),found.packet().encode());
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var cold=disk.load(at).orElseThrow();
                assert Arrays.equals(wanted.document().bytes(),cold.document().bytes())
                        &&Arrays.equals(wanted.packet().encode(),cold.packet().encode());
            }
            for(var row:halo.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey()));
            System.out.printf("rank6 zero native FULL %s: %d/%d NBT/packet; 303 unchanged physical slots%n",
                    source.status().orElseThrow(),wanted.document().bytes().length,wanted.packet().encode().length);
            if(i==0){
                assert Arrays.equals(source.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,source,edge,2,assets));
                var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,source,edge,0,assets));
                assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24)
                        &&parked.status().orElseThrow().equals("minecraft:initialize_light");
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                    var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
                    var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                    assert Arrays.equals(wanted.document().bytes(),found.document().bytes())
                            &&Arrays.equals(wanted.packet().encode(),found.packet().encode());
                }
                directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,wanted,false,assets);
                for(var row:halo.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey()));
                System.out.println("rank6 zero actual outer stale park refused, cold park and held FULL exact");
            }
        }
    }

    private static void zeroStructureRetrogenFamily(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var archive=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_VANILLA_BUNDLE")));
        var assets=new StockWorldGeneration.Structures(
                StructureAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"))),archive),
                JigsawPools.openStock(archive),StockStructureTemplates.open(archive));
        var pos=new ChunkPos(20,20);var outer=new ChunkPos(28,20);
        long seed=0;while(!LegacyProtoCompletion.initialStockSpawnEmpty(seed,pos))seed++;
        var zeroBiome=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void")));
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var halo=structureHalo(folder,pos,outer);
        var source=retrogenAt(pos,"noise_biomes","light");write(folder,source);
        structuredSettings(root,seed,true,zeroBiome);
        // Missing physical data outside the feature closure but inside native's
        // 8-chunk starts window must not infer that no saved structure exists.
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(pos,new AtomicBoolean(true),generator,null);throw new AssertionError("missing outer start slot admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("17x17 slot");}
            assert Arrays.equals(source.bytes(),read(folder,pos));
        }
        assert Arrays.equals(source.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,source,new ChunkPos(21,20),0,assets));
        write(folder,input(outer,false));halo.put(outer,read(folder,outer));
        assert halo.size()==288;
        // Read-only proof uses the actual generator's starts/references and
        // density adapter -- not the saved generate_structures flag alone.
        var biomeSource=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:the_void"));
        var world=FreshWorldTerrain.withStructures(DIM,seed,LEVEL,biomeSource,surfaces,carvers,assets.assets(),assets.pools());
        var proof=world.structureProof(pos);
        assert LegacyProtoCompletion.emptyStructures(proof.structures())&&!proof.adapted();
        var emptyControl=ChunkNbtDocument.read(halo.get(outer));
        var savedRef=with(emptyControl,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
                "References",new CompoundTag(Map.of("minecraft:shipwreck",new LongArrayTag(new long[]{outer.pack()}))))));
        write(folder,savedRef);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(pos,new AtomicBoolean(true),generator,null);throw new AssertionError("saved outer reference admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("17x17 slot");}
            assert Arrays.equals(source.bytes(),read(folder,pos))&&Arrays.equals(savedRef.bytes(),read(folder,outer));
        }
        assert Arrays.equals(source.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,source,outer,0,assets));
        write(folder,emptyControl);
        // Prior noncurrent outer source is not a known current starts/ref slot.
        var previousVersion=with(emptyControl,"DataVersion",new IntTag(5012));write(folder,previousVersion);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(pos,new AtomicBoolean(true),generator,null);throw new AssertionError("historical outer reference admitted");}
            catch(IOException refused){assert refused.getMessage().contains("current physical slot");}
            assert Arrays.equals(source.bytes(),read(folder,pos))&&Arrays.equals(previousVersion.bytes(),read(folder,outer));
        }
        write(folder,emptyControl);
        FreshStockLighting.Full reference;
        structuredSettings(root,seed,false,zeroBiome);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
            while(read.cohort().advance()){}
            reference=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
        }
        structuredSettings(root,seed,true,zeroBiome);write(folder,source);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var border=disk.borderProbe().orElseThrow().inspect(pos);
            assert border instanceof TicketedStockChunks.TerrainInput t&&t.zeroStructureBorder();
            try{disk.readForTicket(pos,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator");},null);throw new AssertionError("foreign generator accepted");}
            catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
            while(read.cohort().advance()){}
            var columns=read.cohort().take().orElseThrow();
            write(folder,with(emptyControl,"fixture:newer",new IntTag(1821)));
            try{read.finish().save(columns);throw new AssertionError("stale outer structure receipt published");}
            catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
            assert Arrays.equals(source.bytes(),read(folder,pos));
            write(folder,emptyControl);
            read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
            while(read.cohort().advance()){}
            var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            assert Arrays.equals(reference.document().bytes(),found.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),found.packet().encode());
        }
        for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var cold=disk.load(pos).orElseThrow();
            assert Arrays.equals(reference.document().bytes(),cold.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),cold.packet().encode());
        }
        // Actual level-34 body has a distinct zero-structure receipt;
        // both withdrawal and held FULL promotion retain its entire ring.
        var parked=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,source,outer,0,assets));
        assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24)
                &&parked.status().orElseThrow().equals("minecraft:initialize_light")
                &&parked.tag().children().get("retrogen").equals(source.tag().children().get("retrogen"));
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
            for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
            var found=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
            assert Arrays.equals(reference.document().bytes(),found.document().bytes())
                    &&Arrays.equals(reference.packet().encode(),found.packet().encode());
        }
        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,reference,false,assets);
        directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,source,reference,true,assets);
        for(int control=1;control<=3;control++)parkThroughBorder(root,folder,surfaces,carvers,facts,source,outer,control,assets);
        for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        // The same actual proof also admits an old target whose marker
        // already disappeared at TERRAIN/FEATURES, and the disjoint lost
        // BIOMES datafix source. Compare physical direct disabled references.
        for(String target:List.of("terrain","features","biomes")){
            ChunkNbtDocument initial;
            if(target.equals("biomes")){
                initial=with(with(migratedLostTerrain("empty","noise",true),"xPos",new IntTag(pos.x())),"zPos",new IntTag(pos.z()));
            }else initial=retrogenAt(pos,"noise_biomes",target);
            structuredSettings(root,seed,false,zeroBiome);write(folder,initial);
            FreshStockLighting.Full expected;ChunkNbtDocument reached=initial;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
                if(target.equals("terrain")){
                    var co=(FreshStockDecoration)read.cohort();var inputs=disk.neighbors(pos);
                    var carver=new CarverTerrain(surfaces,carvers,DIM,seed,biomeSource,null,null);
                    var base=carver.blendedRetrogen(pos.x(),pos.z(),LEVEL,ChunkRetrogen.read(initial,LEVEL),null,
                            LegacyCarvingFilter.fromDocuments(pos,inputs),new LegacyTerrainBlender.Region(inputs,LEVEL).at(pos),
                            (x,y,z)->((StringTag)REG.biomes().encode(co.quart(new ChunkPos(x>>2,z>>2))
                                    .get((y-(LEVEL.minY()>>2))>>2).get(x&3,y&3,z&3))).value());
                    reached=terrainCutFromBase(initial,base,co,seed);
                    assert LegacyProtoCompletion.reachedLegacyTerrain(reached,-64,24);
                }
                while(read.cohort().advance()){}
                var columns=read.cohort().take().orElseThrow();
                if(target.equals("features")){
                    reached=LegacyProtoCompletion.parkAtInitializeLight(initial,columns.get(pos),BOUNDS,true,false).orElseThrow();
                    assert LegacyProtoCompletion.reachedLegacyDecoration(reached,-64,24)&&!reached.tag().children().containsKey("retrogen");
                }
                expected=read.finish().save(columns).orElseThrow();
            }
            structuredSettings(root,seed,true,zeroBiome);write(folder,reached);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
                int passes=0;
                for(;;){if(pos.equals(read.cohort().nextDecoration()))passes++;if(!read.cohort().advance())break;}
                assert passes==(target.equals("features")?0:1);
                var actualBody=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                assert Arrays.equals(expected.document().bytes(),actualBody.document().bytes())
                        &&Arrays.equals(expected.packet().encode(),actualBody.packet().encode()):"zero-structure "+target;
            }
            for(var row:halo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
            if(target.equals("features")){
                directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,reached,expected,false,assets);
            }else{
                var ordinaryPark=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,reached,outer,0,assets));
                assert !ordinaryPark.tag().children().containsKey("retrogen");
                assert target.equals("biomes")?LegacyProtoCompletion.ordinaryDecoratedDependency(ordinaryPark,-64,24)
                        :LegacyProtoCompletion.reachedLegacyDecoration(ordinaryPark,-64,24);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var read=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(pos,new AtomicBoolean(true),generator,null);
                    for(;;){assert read.cohort().nextDecoration()==null;if(!read.cohort().advance())break;}
                    var result=read.finish().save(read.cohort().take().orElseThrow()).orElseThrow();
                    assert Arrays.equals(expected.document().bytes(),result.document().bytes())
                            &&Arrays.equals(expected.packet().encode(),result.packet().encode());
                }
                if(target.equals("biomes")){
                    // Marker-free ordinary complete body retains its older
                    // FULL/light promotion if the outer proof cannot be made.
                    var partial=with(emptyControl,"status",new StringTag("minecraft:terrain"));
                    write(folder,partial);write(folder,ordinaryPark);
                    try(var owner=SavedWorldStart.open(root)){
                        var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                        var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                        assert disk.readForTicket(pos,new AtomicBoolean(true),generator,null) instanceof TicketedStockChunks.SavedRead.Loaded;
                        assert Arrays.equals(partial.bytes(),read(folder,outer));
                    }finally{write(folder,emptyControl);}
                }
            }
        }
        long positiveSeed=0;while(LegacyProtoCompletion.initialStockSpawnEmpty(positiveSeed,pos))positiveSeed++;
        structuredSettings(root,positiveSeed,true,zeroBiome);write(folder,source);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(pos,new AtomicBoolean(true),generator,null);throw new AssertionError("zero structure proof bypassed a positive mob draw");}
            catch(IOException denied){}
            assert Arrays.equals(source.bytes(),read(folder,pos));
        }
        // Known normal stock shipwreck source from the independent checker.
        // The disk has all 289 physical slots but the ACTUAL fresh influence
        // is positive; never treat an empty saved list as enough proof.
        var positive=new ChunkPos(-46,28);
        var positiveBiome=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag("minecraft:overworld")));
        structuredSettings(root,42L,true,positiveBiome);
        var positiveHalo=structureHalo(folder,positive,null);var positiveSource=retrogenAt(positive,"structure_starts","spawn");write(folder,positiveSource);
        var realBiome=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var actual=FreshWorldTerrain.withStructures(DIM,42L,LEVEL,realBiome,surfaces,carvers,assets.assets(),assets.pools());
        var positiveProof=actual.structureProof(positive);
        assert !LegacyProtoCompletion.emptyStructures(positiveProof.structures());
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(positive,new AtomicBoolean(true),generator,null);throw new AssertionError("positive fresh structure admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("nonzero fresh structure influence");}
        }
        assert Arrays.equals(positiveSource.bytes(),read(folder,positive));
        assert Arrays.equals(positiveSource.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,positiveSource,
                new ChunkPos(positive.x()+1,positive.z()),0,assets));
        for(var row:positiveHalo.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        System.out.println("structure-enabled retrogen zero proof: 289 actual slots, empty fresh starts/refs/density, "+reference.document().bytes().length
                +" FULL / "+reference.packet().encode().length+" packet bytes exact to disabled owner; three parks/cold and held FULL, reached TERRAIN/FEATURES/lost BIOMES exact,"
                +" stale/withdrawn outer/old/positive mob/saved ref/fresh shipwreck refused");
    }

    private static ChunkNbtDocument terminalBody(ChunkPos at,String status,boolean marked){
        var raw=input(at,false);
        var fields=new LinkedHashMap<>(raw.tag().children());
        fields.put("status",new StringTag("minecraft:"+status));
        var heights=new BitStorage(9,256);
        for(int i=0;i<256;i++)heights.set(i,384);
        var maps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            maps.put(kind.name(),new LongArrayTag(heights.words()));
        fields.put("Heightmaps",new CompoundTag(maps));
        var sections=new ArrayList<Tag>();
        for(var sec:raw.sections()){
            var tags=new LinkedHashMap<>(sec.tag().children());tags.remove("noise_biomes");
            sections.add(new CompoundTag(tags));
        }
        fields.put("sections",new ListTag(10,sections));
        if(marked){fields.put("retrogen",RETRO);fields.put("UpgradeData",UPGRADE);fields.put("blending_data",BLENDING);}
        else if(status.equals("light")){fields.put("blending_data",BLENDING);fields.put("UpgradeData",UPGRADE);}
        var result=raw.withTag(new CompoundTag(fields));
        // Explicit zero rows are preserved verbatim in the physical neighbour.
        return status.equals("full")?result:result.withSection(ChunkSectionNbt.create(-5).withLight(false,new NibbleLayer(0)));
    }

    private static void terminalLightingFamily(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        settings(root,false);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var old=input(CENTER,true);
        var quart=SavedTerrainColumns.quarts(old,LEVEL);
        var neighbors=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(var at:FeatureDependencyPlan.window(CENTER,1))neighbors.put(at,quart);
        var oldTerrain=TerrainHandoff.assemble(CENTER,SavedTerrainColumns.terrain(old,LEVEL),0L,neighbors);
        var stone=REG.blockTypeId("minecraft:stone");
        var queues=new SavedChunkTicks.Queues(List.of(new calcite.game.ScheduledBlockTicks.Saved(stone,
                    new calcite.game.BlockPos(2,65,3),0,-1)),List.of());
        var decorated=parkedFeatures(old,new FreshStockDecoration.Column(oldTerrain,queues));
        assert LegacyProtoCompletion.markedTerminalLightingCenter(decorated,BOUNDS);
        for(var at:required)write(folder,at.equals(CENTER)?decorated:input(at,false));
        byte[] reference,referencePacket;long seed;
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);seed=generator.seed();
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            while(resumed.cohort().advance())assert resumed.cohort().nextDecoration()==null;
            var full=resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow();
            reference=full.document().bytes();referencePacket=full.packet().encode();
        }
        var marked=new ChunkPos(1,0);var spawn=new ChunkPos(-1,-1);
        var due=required.stream().filter(p->!p.equals(CENTER)&&!p.equals(marked)&&!p.equals(spawn)
                &&!LegacyProtoCompletion.initialStockSpawnEmpty(seed,p)).findFirst().orElseThrow();
        var before=new HashMap<ChunkPos,ByteBuffer>();
        for(var at:required){
            var doc=at.equals(CENTER)?decorated:at.equals(marked)?terminalBody(at,"light",true)
                    :at.equals(spawn)?terminalBody(at,"spawn",false)
                    :at.equals(due)?terminalBody(at,"light",false):terminalBody(at,"full",false);
            if(!at.equals(CENTER))assert LegacyProtoCompletion.terminalLightingDependency(doc,BOUNDS):at;
            write(folder,doc);before.put(at,ByteBuffer.wrap(read(folder,at)));
        }
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(due,new AtomicBoolean(true),generator,null);throw new AssertionError("positive due-mob neighbour promoted");}
            catch(IOException refused){}
            var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            int steps=0;
            while(resumed.cohort().advance()){steps++;assert resumed.cohort().nextDecoration()==null;}
            assert steps==9:"unexpected terrain/feature work "+steps;
            var cols=resumed.cohort().take().orElseThrow();
            assert cols.size()==9&&cols.get(marked).terrain().noiseBiomes().isEmpty();
            var full=resumed.finish().save(cols).orElseThrow();
            assert Arrays.equals(reference,full.document().bytes()):"terminal retained source changed physical center";
            assert Arrays.equals(referencePacket,full.packet().encode()):"terminal retained source changed center packet";
            for(var at:required)if(!at.equals(CENTER))assert before.get(at).equals(ByteBuffer.wrap(read(folder,at))):at;
        }
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            assert Arrays.equals(reference,disk.load(CENTER).orElseThrow().document().bytes());
            for(var at:required)if(!at.equals(CENTER))assert before.get(at).equals(ByteBuffer.wrap(read(folder,at))):at;
        }
        write(folder,decorated);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            // Even a metadata-only physical neighbour change must defeat the
            // ordinary capture CAS after reading its light projection.
            var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
            while(resumed.cohort().advance()){}
            var cols=resumed.cohort().take().orElseThrow();
            var changed=with(terminalBody(marked,"light",true),"fixture:changed",new IntTag(3243));
            write(folder,changed);
            try{resumed.finish().save(cols);throw new AssertionError("stale terminal source committed");}
            catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
            assert Arrays.equals(decorated.bytes(),read(folder,CENTER))&&Arrays.equals(changed.bytes(),read(folder,marked));
        }
        write(folder,terminalBody(marked,"light",true));
        // A still-active center cannot use this light-only receipt to skip its features.
        write(folder,old);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("active center accepted terminal-only halo");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
        }
        assert Arrays.equals(old.bytes(),read(folder,CENTER));
        write(folder,decorated);
        // Malformed terminal light arrays and retrogen retained at its target
        // are not classified as a typed terminal source.
        for(var bad:List.of(with(terminalBody(marked,"light",true),"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),
                with(terminalBody(marked,"light",true),"isLightOn",new ByteTag((byte)0)),
                terminalBody(marked,"light",true).withSection(new ChunkSectionNbt(new CompoundTag(
                        Map.of("Y",new ByteTag((byte)-5),"BlockLight",new ByteArrayTag(new byte[1]))))),
                with(terminalBody(marked,"light",true),"status",new StringTag("minecraft:spawn")))){
            assert !LegacyProtoCompletion.terminalLightingDependency(bad,BOUNDS);
            write(folder,bad);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("malformed terminal dependency accepted");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
                assert Arrays.equals(decorated.bytes(),read(folder,CENTER))&&Arrays.equals(bad.bytes(),read(folder,marked));
            }
        }
        System.out.println("CAL-3243 direct retained terminal light: 9 columns, 3 terminal proto neighbours, "+(required.size()-1)
                +" exact physical neighbours and "+reference.length+"/"+referencePacket.length
                +" reference FULL/packet bytes, stale/active/malformed/positive-mob refusals");
    }

    private static ChunkNbtDocument decoratedLightingBody(ChunkPos at,String mode,boolean tick){
        var raw=input(at,false);
        var quart=SavedTerrainColumns.quarts(raw,LEVEL);
        var neighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(var pos:FeatureDependencyPlan.window(at,1))neighborhood.put(pos,quart);
        var body=TerrainHandoff.assemble(at,SavedTerrainColumns.terrain(raw,LEVEL),0L,neighborhood);
        var queues=tick?new SavedChunkTicks.Queues(List.of(new calcite.game.ScheduledBlockTicks.Saved(
                REG.blockTypeId("minecraft:stone"),new calcite.game.BlockPos((at.x()<<4)+2,-20,(at.z()<<4)+3),0,-1)),List.of())
                :new SavedChunkTicks.Queues(List.of(),List.of());
        var source=with(raw,"isLightOn",new ByteTag((byte)0));
        if(!mode.equals("ordinary"))source=with(with(source,"blending_data",BLENDING),"UpgradeData",UPGRADE);
        if(mode.equals("marked"))source=with(source,"retrogen",new CompoundTag(Map.of(
                "target_status",new StringTag("minecraft:light"),
                "statuses_to_rerun",RETRO.children().get("statuses_to_rerun"),"has_below_zero_retrogen",new ByteTag((byte)1))));
        var doc=parkedFeatures(source,new FreshStockDecoration.Column(body,queues));
        if(!mode.equals("reached"))doc=with(doc,"status",new StringTag("minecraft:initialize_light"));
        // The saved final block biomes remain plains independent of the old
        // noise grid, and must not be reconstituted from a representative quart.
        var sec=doc.section(-4).orElseThrow();
        var q=sec.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
        q.set(0,REG.biomes().decode(new StringTag("minecraft:lush_caves")));
        return doc.withSection(sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),q));
    }

    private static void mixedLightingFamily(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        settings(root,true);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        var old=input(CENTER,true);
        var quart=SavedTerrainColumns.quarts(old,LEVEL);
        var neighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(var at:FeatureDependencyPlan.window(CENTER,1))neighborhood.put(at,quart);
        var ownTerrain=TerrainHandoff.assemble(CENTER,SavedTerrainColumns.terrain(old,LEVEL),0L,neighborhood);
        var earlyMarker=new CompoundTag(Map.of("target_status",new StringTag("minecraft:light"),
                "statuses_to_rerun",RETRO.children().get("statuses_to_rerun"),"has_below_zero_retrogen",new ByteTag((byte)1)));
        var early=with(parkedFeatures(with(old,"retrogen",earlyMarker),new FreshStockDecoration.Column(
                ownTerrain,new SavedChunkTicks.Queues(List.of(),List.of()))),"status",new StringTag("minecraft:initialize_light"));
        var reachedFields=new LinkedHashMap<>(early.tag().children());reachedFields.remove("retrogen");
        var reached=early.withTag(new CompoundTag(reachedFields));
        assert LegacyProtoCompletion.retainedLegacyLightingCenter(early,BOUNDS,true)
                &&LegacyProtoCompletion.retainedLegacyLightingCenter(reached,BOUNDS,true);
        assert !LegacyProtoCompletion.retainedLegacyLightingCenter(early,BOUNDS,false)
                &&!LegacyProtoCompletion.retainedLegacyLightingCenter(reached,BOUNDS,false);
        var marked=new ChunkPos(1,-1);var markerFree=new ChunkPos(-1,0);var ordinary=new ChunkPos(0,1);
        var lit=new ChunkPos(1,0);
        var saved=new HashMap<ChunkPos,ChunkNbtDocument>();
        saved.put(marked,decoratedLightingBody(marked,"marked",true));
        saved.put(markerFree,decoratedLightingBody(markerFree,"reached",true));
        saved.put(ordinary,decoratedLightingBody(ordinary,"ordinary",true));
        long seed;
        try(var owner=SavedWorldStart.open(root)){
            seed=owner.stockGeneration(DIM,surfaces,carvers,facts,null).seed();
        }
        assert LegacyProtoCompletion.initialStockSpawnEmpty(seed,CENTER);
        var due=required.stream().filter(p->!p.equals(CENTER)&&!saved.containsKey(p)&&!p.equals(lit)
                &&!LegacyProtoCompletion.initialStockSpawnEmpty(seed,p)).findFirst().orElseThrow();
        saved.put(due,decoratedLightingBody(due,"reached",true));
        for(var doc:saved.values())assert LegacyProtoCompletion.decoratedLightingDependency(doc,BOUNDS):doc.position();
        for(var center:List.of(early,reached)){
            for(var at:required)write(folder,at.equals(CENTER)?center:saved.getOrDefault(at,input(at,false)));
            byte[] reference,referencePacket;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var oldCohort=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                while(oldCohort.cohort().advance())assert oldCohort.cohort().nextDecoration()==null;
                var full=oldCohort.finish().save(oldCohort.cohort().take().orElseThrow()).orElseThrow();
                reference=full.document().bytes();referencePacket=full.packet().encode();
            }
            var before=new HashMap<ChunkPos,ByteBuffer>();
            for(var at:required){
                var doc=at.equals(CENTER)?center:saved.containsKey(at)?saved.get(at):at.equals(lit)?
                        terminalBody(at,"light",true):terminalBody(at,"full",false);
                write(folder,doc);before.put(at,ByteBuffer.wrap(read(folder,at)));
            }
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(due,new AtomicBoolean(true),generator,null);throw new AssertionError("read-only neighbour original mob step skipped");}
                catch(IOException refused){}
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                int steps=0;
                while(resumed.cohort().advance()){steps++;assert resumed.cohort().nextDecoration()==null;}
                assert steps==9:steps;
                var cols=resumed.cohort().take().orElseThrow();
                for(var at:List.of(marked,markerFree,ordinary,lit)){
                    assert cols.get(at).terrain().noiseBiomes().isEmpty():at;
                    assert cols.get(at).ticks().blocks().isEmpty():at; // neighbour save retains its actual waiting ticks
                }
                var full=resumed.finish().save(cols).orElseThrow();
                assert Arrays.equals(reference,full.document().bytes())&&Arrays.equals(referencePacket,full.packet().encode());
                for(var at:required)if(!at.equals(CENTER))assert before.get(at).equals(ByteBuffer.wrap(read(folder,at))):at;
            }
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert Arrays.equals(reference,disk.load(CENTER).orElseThrow().document().bytes());
                for(var at:required)if(!at.equals(CENTER))assert before.get(at).equals(ByteBuffer.wrap(read(folder,at))):at;
            }
            System.out.println("CAL-3243 "+(center.tag().children().containsKey("retrogen")?"marked LIGHT target":"reached marker-free")
                    +": 9 direct lighting columns; 4 parked Saved.Decorated and 1 lit terminal dependency, waits/quarts/224 raw neighbours unchanged; "
                    +reference.length+"/"+referencePacket.length+" exact FULL/packet bytes");
        }
        // Positive own original-mob step must still refuse under the actual seed.
        settings(root,false);write(folder,early);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            assert !LegacyProtoCompletion.initialStockSpawnEmpty(generator.seed(),CENTER);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("positive original mob center accepted");}
            catch(IOException|UnsupportedOperationException refused){}
        }
        assert Arrays.equals(early.bytes(),read(folder,CENTER));
        settings(root,true);
        var active=with(saved.get(marked),"status",new StringTag("minecraft:terrain"));write(folder,active);
        assert !LegacyProtoCompletion.decoratedLightingDependency(active,BOUNDS);
        try(var owner=SavedWorldStart.open(root)){
            var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("active dependency skipped");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
        }
        assert Arrays.equals(early.bytes(),read(folder,CENTER))&&Arrays.equals(active.bytes(),read(folder,marked));
    }

    /** Genuine native FULL saves with ordinary typed stored containers:
     * the native read-only imposter retains their rows and uses final heights.
     * The only subsequent center operation is light, not feature work. */
    private static void fullImposterRows(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts,boolean baseline)throws Exception{
        settings(root,true);
        byte[] witness;
        try(var in=new java.util.zip.GZIPInputStream(Objects.requireNonNull(InterruptedBelowZeroRetrogenTest.class
                .getResourceAsStream("stock-full-imposter-rows-26.4.1.bin.gz")))){witness=in.readAllBytes();}
        assert HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(witness))
                .equals("76df766228b9d76e7322e3b1431da9b565a2e27d3b5b382c119a5f8097417f8c");
        var b=ByteBuffer.wrap(witness).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var nativeDocs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        int rowCount=0,active=0,packed=0,rawBytes=0;
        for(int sample=0;sample<4;sample++){
            byte[] raw=new byte[b.getInt()];b.get(raw);rawBytes+=raw.length;
            var doc=ChunkNbtDocument.read(raw);var at=doc.position();
            nativeDocs.put(at,doc);write(folder,doc);
            var exact=read(folder,at);assert Arrays.equals(raw,exact):"native FULL physical bytes";
            var cold=ChunkNbtDocument.read(exact);
            byte[] rows=new byte[b.getInt()];b.get(rows);
            var actual=(ListTag)calcite.wire.NbtCodec.readNetwork(rows);
            assert actual.equals(cold.tag().children().get("block_entities")):"native imposter retained original rows";
            if(!baseline){
                assert !LegacyProtoCompletion.ordinaryStructuredFullDependency(cold,BOUNDS)
                        &&!LegacyProtoCompletion.terminalLightingDependency(cold,BOUNDS);
                var light=LegacyProtoCompletion.retainedFullImposterLightProjection(cold,BOUNDS).orElseThrow();
                var projected=new LinkedHashMap<>(cold.tag().children());projected.remove("block_entities");
                assert light.tag().equals(new CompoundTag(projected))&&LegacyProtoCompletion.retainedLightingDependency(cold,BOUNDS);
                var foreign=new LinkedHashMap<>(((CompoundTag)actual.elements().getFirst()).children());
                foreign.put("example:unknown",new IntTag(1));
                var otherRows=new ArrayList<Tag>(actual.elements());otherRows.set(0,new CompoundTag(foreign));
                assert LegacyProtoCompletion.retainedFullImposterLightProjection(with(cold,"block_entities",
                        new ListTag(10,otherRows)),BOUNDS).isEmpty();
                assert LegacyProtoCompletion.retainedFullImposterLightProjection(with(cold,"calcite:provider_biomes",
                        new ListTag(0,List.of())),BOUNDS).isEmpty();
                // Normalization of an earlier physical version must not
                // manufacture this newly supported current-only receipt.
                var older=ChunkNbtDocument.read(with(cold,"DataVersion",
                        new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1-1)).bytes());
                var normalized=with(older,"DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1));
                assert normalized.tag().equals(cold.tag())&&LegacyProtoCompletion.retainedFullImposterLightProjection(normalized,BOUNDS).isEmpty();
                assert normalized.withSection(normalized.section(-4).orElseThrow()).sourceDataVersion()==older.sourceDataVersion();
            }
            for(var tag:actual.elements()){
                var f=((CompoundTag)tag).children();rowCount++;
                if(new ByteTag((byte)0).equals(f.get("keepPacked")))active++;else packed++;
            }
            var world=SavedChunkFeed.decodeStock(cold,BOUNDS).world();
            for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                assert world.block(x,y,z)==b.getInt():"native imposter block";
            for(var q:SavedTerrainColumns.quarts(cold,LEVEL))
                for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)
                    assert q.get(x,y,z)==b.getInt():"native imposter quart source";
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR))
                for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    assert world.height(kind,x,z)==b.getInt();
        }
        assert !b.hasRemaining()&&rowCount==28&&active==12&&packed==16;
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
        assert required.containsAll(nativeDocs.keySet());
        var source=decoratedLightingBody(CENTER,"reached",true);
        assert LegacyProtoCompletion.retainedLegacyLightingCenter(source,BOUNDS,true);
        // Same exact terrain and heights, without BE metadata alone.
        var before=new LinkedHashMap<ChunkPos,byte[]>();
        for(var at:required){
            var doc=at.equals(CENTER)?source:nativeDocs.containsKey(at)?
                    with(nativeDocs.get(at),"block_entities",new ListTag(0,List.of())):terminalBody(at,"full",false);
            write(folder,doc);
        }
        FreshStockLighting.Full reference;
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
            int steps=0;while(resume.cohort().advance()){steps++;assert resume.cohort().nextDecoration()==null;}
            assert steps==9;
            reference=resume.finish().save(resume.cohort().take().orElseThrow()).orElseThrow();
        }
        write(folder,source);
        for(var row:nativeDocs.values())write(folder,row);
        for(var at:required)if(!at.equals(CENTER))before.put(at,read(folder,at));
        if(baseline){
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);throw new AssertionError("baseline already admits");}
                catch(UnsupportedOperationException|IOException refused){System.out.println("baseline refusal: "+refused);}
            }
            assert Arrays.equals(source.bytes(),read(folder,CENTER));
            System.out.println("native physical imposter receipts: "+rawBytes+" FULL bytes, "+rowCount+" rows, 393216 block states, 6144 quart IDs, 2048 heights");
            return;
        }
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
            int steps=0;while(resume.cohort().advance()){steps++;assert resume.cohort().nextDecoration()==null;}
            assert steps==9&&resume.cohort().lateDecorations().isEmpty();
            var columns=resume.cohort().take().orElseThrow();
            for(var at:nativeDocs.keySet())if(columns.containsKey(at)){
                assert columns.get(at).blockEntities().isEmpty()&&columns.get(at).ticks().blocks().isEmpty();
                var nativeWorld=SavedChunkFeed.decodeStock(nativeDocs.get(at),BOUNDS).world();
                var world=columns.get(at).terrain().column();
                for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    assert world.block(x,y,z)==nativeWorld.block(x,y,z);
            }
            var full=resume.finish().save(columns).orElseThrow();
            assert Arrays.equals(full.document().bytes(),reference.document().bytes())
                    &&Arrays.equals(full.packet().encode(),reference.packet().encode());
        }
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            var cold=disk.load(CENTER).orElseThrow();
            assert Arrays.equals(cold.document().bytes(),reference.document().bytes())
                    &&Arrays.equals(cold.packet().encode(),reference.packet().encode());
            for(var row:before.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        }
        // The normal active terrain route must still refuse these read-only
        // rows: no permission to start features or write an imposter.
        var activeCenter=input(CENTER,true);write(folder,activeCenter);
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);throw new AssertionError("active center admitted");}
            catch(UnsupportedOperationException|IOException refused){}
        }
        assert Arrays.equals(activeCenter.bytes(),read(folder,CENTER));
        for(var row:before.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
        // A metadata-only physical change after direct acquisition still
        // invalidates the source, rather than silently saving stale light.
        write(folder,source);
        var at=nativeDocs.keySet().iterator().next();
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
            var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
            while(resume.cohort().advance()){}
            var columns=resume.cohort().take().orElseThrow();
            var changed=with(nativeDocs.get(at),"LastUpdate",new LongTag(42));write(folder,changed);
            try{resume.finish().save(columns);throw new AssertionError("stale imposter source published");}
            catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
            assert Arrays.equals(source.bytes(),read(folder,CENTER))&&Arrays.equals(changed.bytes(),read(folder,at));
        }
        System.out.println("native FULL imposter container dependency: "+rawBytes+" native FULL bytes, "+rowCount
                +" typed rows ("+active+" active/"+packed+" packed), 393216 states, 6144 quart IDs, 2048 heights; "
                +before.size()+" unchanged physical neighboring saves, zero feature/late writes, "
                +reference.document().bytes().length+"/"+reference.packet().encode().length+" exact cold center FULL/packet, active and stale refused");
    }

    /** The saved start/ref proof is independent of the terrain light read.
     * This also exercises the actual level-34 receipt carried into FULL. */
    private static void zeroStructureTerminalLighting(Path root,SurfaceAssets surfaces,CarverAssets carvers,Path facts)throws Exception{
        var archive=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_VANILLA_BUNDLE")));
        var assets=new StockWorldGeneration.Structures(
                StructureAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"))),archive),
                JigsawPools.openStock(archive),StockStructureTemplates.open(archive));
        var biome=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void")));
        var emptyStructures=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),"References",new CompoundTag(Map.of())));
        var center=new ChunkPos(20,20);long seed=0;
        while(!LegacyProtoCompletion.initialStockSpawnEmpty(seed,center))seed++;
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var lit=new ChunkPos(21,20);var decorated=new ChunkPos(19,20);
        var outer=new ChunkPos(28,20);var outerDecorated=new ChunkPos(28,22);
        var prior=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(int z=12;z<=28;z++)for(int x=12;x<=28;x++){
            var at=new ChunkPos(x,z);if(at.equals(center))continue;
            var body=at.equals(lit)?terminalBody(at,"light",true):
                    at.equals(decorated)?decoratedLightingBody(at,"reached",true):
                    at.equals(outer)?terminalBody(at,"spawn",false):
                    at.equals(outerDecorated)?decoratedLightingBody(at,"ordinary",true):
                    terminalBody(at,"full",false);
            body=with(body,"structures",emptyStructures);
            assert LegacyProtoCompletion.retainedLightingDependency(body,BOUNDS):at;
            prior.put(at,body);write(folder,body);
        }
        assert prior.size()==288;
        for(var mode:List.of("marked","reached")){
            var own=with(decoratedLightingBody(center,mode,true),"structures",emptyStructures);
            assert LegacyProtoCompletion.retainedLegacyLightingCenter(own,BOUNDS,true);
            structuredSettings(root,seed,false,biome);write(folder,own);
            FreshStockLighting.Full reference;
            try(var owner=SavedWorldStart.open(root)){
                var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
                var r=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(center,new AtomicBoolean(true),g,null);
                while(r.cohort().advance()){}
                reference=r.finish().save(r.cohort().take().orElseThrow()).orElseThrow();
            }
            structuredSettings(root,seed,true,biome);write(folder,own);
            try(var owner=SavedWorldStart.open(root)){
                var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
                var r=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(center,new AtomicBoolean(true),g,null);
                int steps=0;
                while(r.cohort().advance()){steps++;assert r.cohort().nextDecoration()==null;}
                assert steps==9:steps;
                var cols=r.cohort().take().orElseThrow();
                assert cols.get(lit).terrain().noiseBiomes().isEmpty()&&cols.get(decorated).ticks().blocks().isEmpty();
                // Even an outer start-only mutation invalidates the complete
                // physical proof before the real owner publishes FULL.
                var changed=with(prior.get(outer),"fixture:newer",new IntTag(3243));write(folder,changed);
                try{r.finish().save(cols);throw new AssertionError("stale zero-structure proof published");}
                catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
                assert Arrays.equals(own.bytes(),read(folder,center))&&Arrays.equals(changed.bytes(),read(folder,outer));
                write(folder,prior.get(outer));
            }
            // Actual level34 held proof -> level33 FULL; no duplicate
            // generation, no outer/inner terminal dependency write.
            directEarlyBorderPromotion(root,folder,surfaces,carvers,facts,own,reference,false,assets);
            try(var owner=SavedWorldStart.open(root)){
                var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
                var cold=disk.load(center).orElseThrow();
                assert Arrays.equals(reference.document().bytes(),cold.document().bytes())
                        &&Arrays.equals(reference.packet().encode(),cold.packet().encode());
            }
            for(var row:prior.entrySet())assert Arrays.equals(row.getValue().bytes(),read(folder,row.getKey())):row.getKey();
            System.out.println("zero structure "+mode+": 289 physical slots, 9 direct light inputs, one held FULL cut, 288 unchanged, "+
                    reference.document().bytes().length+"/"+reference.packet().encode().length+" exact native-owner FULL/packet bytes");
        }
        var own=with(decoratedLightingBody(center,"marked",true),"structures",emptyStructures);write(folder,own);
        // An empty saved origin is not enough when the physical reference
        // window contains even one nonempty structured terminal.
        var outerBad=with(prior.get(outer),"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
                "References",new CompoundTag(Map.of("minecraft:shipwreck",new LongArrayTag(new long[]{outer.pack()}))))));
        write(folder,outerBad);
        try(var owner=SavedWorldStart.open(root)){
            var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(center,new AtomicBoolean(true),g,null);throw new AssertionError("nonempty reference admitted");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("17x17 slot");}
            assert Arrays.equals(own.bytes(),read(folder,center))&&Arrays.equals(outerBad.bytes(),read(folder,outer));
        }
        write(folder,prior.get(outer));var active=retrogenAt(center,"noise_biomes","light");write(folder,active);
        try(var owner=SavedWorldStart.open(root)){
            var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(center,new AtomicBoolean(true),g,null);throw new AssertionError("active terrain admitted terminal halo");}
            catch(UnsupportedOperationException refused){assert refused.getMessage().contains("17x17 slot");}
            assert Arrays.equals(active.bytes(),read(folder,center));
        }
        // The marked early center still owns its actual original mob draw.
        while(LegacyProtoCompletion.initialStockSpawnEmpty(seed,center))seed++;
        structuredSettings(root,seed,true,biome);write(folder,own);
        try(var owner=SavedWorldStart.open(root)){
            var g=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            var disk=owner.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
            try{disk.readForTicket(center,new AtomicBoolean(true),g,null);throw new AssertionError("positive original mob admitted");}
            catch(IOException|UnsupportedOperationException refused){}
            assert Arrays.equals(own.bytes(),read(folder,center));
        }
    }

    public static void main(String[] args)throws Exception{
        nativeSpawnCut();
        var surfaces=SurfaceAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))));
        var carvers=CarverAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_CARVER_ASSETS"))));
        var facts=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var root=Files.createTempDirectory("interrupted-below-zero");
        try {
            SavedWorldStartTest.setUp(root);
            if(args.length==1&&args[0].equals("early")){preTerrainTargets(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("stages")){additionalPreTerrainStages(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("terrain_target")){terrainTargetFamily(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("lost_terrain")){lostTerrainFamily(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("legacy_border")){legacyPastSpawnBorder(root,surfaces,carvers,facts);return;}
            if(args.length==2&&args[0].equals("plain_native_full")){plainNativeFullHalo(root,surfaces,carvers,facts,Path.of(args[1]));return;}
            if(args.length==2&&args[0].equals("zero_native_full")){zeroNativeFullHalo(root,surfaces,carvers,facts,Path.of(args[1]));return;}
            if(args.length==1&&args[0].equals("zero_structures")){zeroStructureRetrogenFamily(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("zero_terminal_lighting")){zeroStructureTerminalLighting(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("terminal_lighting")){terminalLightingFamily(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("mixed_lighting")){mixedLightingFamily(root,surfaces,carvers,facts);return;}
            if(args.length==1&&args[0].equals("full_imposter_baseline")){fullImposterRows(root,surfaces,carvers,facts,true);return;}
            if(args.length==1&&args[0].equals("full_imposter_rows")){fullImposterRows(root,surfaces,carvers,facts,false);return;}
            settings(root,false);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
            var previous=new HashMap<ChunkPos,ByteBuffer>();
            var original=input(CENTER,true);
            for(var p:required){write(folder,p.equals(CENTER)?original:input(p,false));previous.put(p,ByteBuffer.wrap(read(folder,p)));}
            assert LegacyProtoCompletion.parkedRetrogen(original,-64,24);
            assert LegacyProtoCompletion.supported(with(original,"status",new StringTag("minecraft:empty")));
            var fullTarget=new LinkedHashMap<>(RETRO.children());fullTarget.put("target_status",new StringTag("minecraft:full"));
            assert LegacyProtoCompletion.parkedRetrogen(with(original,"retrogen",new CompoundTag(fullTarget)),-64,24);
            expectRejected(with(original,"isLightOn",new ByteTag((byte)1)));
            expectRejected(with(original,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))));
            expectRejected(with(original,"retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:terrain"),
                    "statuses_to_rerun",RETRO.children().get("statuses_to_rerun"),"has_below_zero_retrogen",new ByteTag((byte)1)))));
            ChunkNbtDocument full,decorated;
            var retainedA=new ChunkPos(1,0);var retainedB=new ChunkPos(-1,-1);
            Map<ChunkPos,ChunkNbtDocument> retainedNeighbors;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                try {
                    disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator ran");},null);
                    throw new AssertionError("foreign generator was admitted");
                }catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
                assert previous.get(CENTER).equals(ByteBuffer.wrap(read(folder,CENTER)));
                // Refuse a parked partial neighbor, preserving both the center and the dependency.
                var neighbors=new ArrayList<>(disk.neighbors(CENTER));
                var other=neighbors.stream().filter(d->!d.position().equals(CENTER)&&required.contains(d.position())).findFirst().orElseThrow();
                neighbors.set(neighbors.indexOf(other),with(other,"status",new StringTag("minecraft:terrain")));
                try{generator.resume(CENTER,neighbors);throw new AssertionError("parked neighbor admitted");}
                catch(UnsupportedOperationException refused){}
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                int passes=0;
                for(;;){
                    if(CENTER.equals(resumed.cohort().nextDecoration()))passes++;
                    if(!resumed.cohort().advance())break;
                }
                assert passes==1:"terrain did not run exactly one feature pass";
                var columns=resumed.cohort().take().orElseThrow();
                decorated=parkedFeatures(original,columns.get(CENTER));
                var retained=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
                for(var p:List.of(retainedA,retainedB)){
                    var old=with(with(with(input(p,false),"retrogen",RETRO),"blending_data",BLENDING),"isLightOn",new ByteTag((byte)0));
                    var parked=parkedFeatures(old,columns.get(p));
                    // Preserve mixed real cave quart IDs, distinct from the fixed plains generator
                    // and from this neighbor's existing final per-block biome palette.
                    var caveIds=List.of("lush_caves","dripstone_caves","deep_dark").stream()
                            .map(n->REG.biomes().decode(new StringTag("minecraft:"+n))).toList();
                    for(int y=-4;y<0;y++){
                        var section=parked.section(y).orElseThrow();
                        var q=section.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
                        for(int i=0;i<64;i++)q.set(i,caveIds.get(Math.floorMod(i+y+p.x(),3)));
                        parked=parked.withSection(section.withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),q));
                    }
                    if(p.equals(retainedB))parked=with(parked,"status",new StringTag("minecraft:initialize_light"));
                    assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24);
                    retained.put(p,parked);
                }
                retainedNeighbors=Map.copyOf(retained);
                assert LegacyProtoCompletion.parkedRetrogen(decorated,-64,24);
                full=resumed.finish().save(columns).orElseThrow().document();
                assert full.status().orElseThrow().equals("minecraft:full")&&!full.tag().children().containsKey("retrogen");
                assert full.tag().children().get("UpgradeData").equals(UPGRADE)&&full.tag().children().get("blending_data").equals(BLENDING);
                int[] before=SavedTerrainColumns.blocks(original,LEVEL),after=SavedTerrainColumns.blocks(full,LEVEL);
                for(int i=64*256;i<after.length;i++)assert before[i]==after[i]:"above-zero edit "+i;
                int differences=0;
                for(int i=0;i<64*256;i++)if(before[i]!=after[i])differences++;
                assert differences>0:"no actual below-zero feature work";
                assert SavedTerrainColumns.blocks(full,LEVEL)[(28<<8)|(8<<4)|8]==SurfaceAssets.state("minecraft:gold_block"):
                        "parked terrain was generated again";
                assert Arrays.equals(full.bytes(),read(folder,CENTER));
                for(var p:required)if(!p.equals(CENTER))assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p))):p;
                System.out.println("CAL-3243 terrain resume: "+differences+" changed below-zero blocks, 81920 old above-zero blocks retained; FULL "+full.bytes().length+" bytes");
            }
            // The native level-34 holder parks an already decorated body at
            // INITIALIZE_LIGHT; this is also a Saved.Decorated prefix, not fresh terrain.
            var initialized=with(decorated,"status",new StringTag("minecraft:initialize_light"));
            assert LegacyProtoCompletion.parkedRetrogen(initialized,-64,24);
            expectRejected(with(initialized,"isLightOn",new ByteTag((byte)1)));
            expectRejected(with(initialized,"status",new StringTag("minecraft:light")));
            expectRejected(with(initialized,"status",new StringTag("minecraft:spawn")));
            var initializedFull=with(initialized,"retrogen",new CompoundTag(fullTarget));
            assert LegacyProtoCompletion.parkedRetrogen(initializedFull,-64,24);
            for(var stage:List.of(decorated,initialized,initializedFull)){
                write(folder,stage);
                assert ChunkNbtDocument.read(read(folder,CENTER)).tag().children().get("retrogen")
                        .equals(stage.tag().children().get("retrogen"));
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    int passes=0;
                    for(;;){
                        if(resumed.cohort().nextDecoration()!=null)passes++;
                        if(!resumed.cohort().advance())break;
                    }
                    assert passes==0:"parked features replayed a decoration job";
                    var columns=resumed.cohort().take().orElseThrow();
                    var completed=resumed.finish().save(columns).orElseThrow().document();
                    assert completed.tag().equals(full.tag()):"decorated restart differs";
                    assert Arrays.equals(completed.bytes(),full.bytes());
                    for(var p:required)if(!p.equals(CENTER))assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p))):p;
                    assert Arrays.equals(completed.bytes(),read(folder,CENTER));
                    System.out.println("CAL-3243 "+stage.status().orElseThrow()+" target "+((CompoundTag)stage.tag().children().get("retrogen")).children().get("target_status")+" restart: same FULL bytes "+completed.bytes().length+", no feature replay, "+(required.size()-1)+" unchanged FULL neighbors");
                }
            }
            // Native SAVED_DECORATED is a saved-terrain dependency with no
            // decoration to replay. In an already-decorated resume cohort, two
            // real neighboring parked slices are read only and not promoted.
            var automaticallyParked=parkThroughBorder(root,folder,surfaces,carvers,facts,original,retainedA,0);
            var parked=ChunkNbtDocument.read(automaticallyParked);
            assert parked.status().orElseThrow().equals("minecraft:initialize_light");
            assert parked.tag().equals(initialized.tag()):"automatic parking differs from expected decorated prefix";
            assert LegacyProtoCompletion.parkedRetrogen(parked,-64,24);
            assert parked.tag().children().get("retrogen").equals(RETRO);
            for(var p:required)if(!p.equals(CENTER))assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p))):p;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                int passes=0;
                for(;;){if(resume.cohort().nextDecoration()!=null)passes++;if(!resume.cohort().advance())break;}
                assert passes==0&&Arrays.equals(full.bytes(),resume.finish().save(resume.cohort().take().orElseThrow()).orElseThrow().document().bytes());
            }
            for(int control=1;control<=3;control++)parkThroughBorder(root,folder,surfaces,carvers,facts,original,retainedA,control);
            System.out.println("level-34 retrogen owner: actual ticket withdrawal parks "+automaticallyParked.length+" bytes; exact cold FULL; stale center, halo and withdrawn worker refused");

            write(folder,decorated);
            var retainedBytes=new HashMap<ChunkPos,ByteBuffer>();
            for(var entry:retainedNeighbors.entrySet()){
                write(folder,entry.getValue());
                retainedBytes.put(entry.getKey(),ByteBuffer.wrap(read(folder,entry.getKey())));
            }
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                int passes=0;
                for(;;){if(resumed.cohort().nextDecoration()!=null)passes++;if(!resumed.cohort().advance())break;}
                assert passes==0;
                assert resumed.cohort().lateDecorations().isEmpty();
                var cols=resumed.cohort().take().orElseThrow();
                assert resumed.cohort().lateDecorations().isEmpty();
                int quartChecks=0;
                for(var entry:retainedNeighbors.entrySet()){
                    var retained=cols.get(entry.getKey()).terrain();
                    for(int y=-4;y<20;y++){
                        var expectedQ=entry.getValue().section(y).orElseThrow()
                                .palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
                        var actualQ=retained.storageSection(y,GeneratedBlockRegistry.stock(),true)
                                .palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
                        for(int i=0;i<64;i++){assert expectedQ.get(i)==actualQ.get(i);quartChecks++;}
                    }
                }
                assert quartChecks==3072;
                var result=resumed.finish().save(cols).orElseThrow().document();
                assert Arrays.equals(result.bytes(),full.bytes())&&Arrays.equals(read(folder,CENTER),full.bytes());
                for(var p:required)if(!p.equals(CENTER)){
                    var want=retainedBytes.getOrDefault(p,previous.get(p));
                    assert want.equals(ByteBuffer.wrap(read(folder,p))):p;
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert Arrays.equals(disk.load(CENTER).orElseThrow().document().bytes(),full.bytes());
                for(var p:retainedNeighbors.keySet()){
                    var actual=ChunkNbtDocument.read(read(folder,p));
                    assert LegacyProtoCompletion.parkedRetrogen(actual,-64,24);
                    assert retainedBytes.get(p).equals(ByteBuffer.wrap(actual.bytes()));
                }
            }
            // Native saved_of classifies a LIGHT-target decorated dependency as SAVED_DECORATED
            // without requiring that dependency to have finished its own later mob step.
            // Two near mixed-quart dependencies plus an outer dependency whose seed requires mobs.
            var lightTarget=new LinkedHashMap<>(RETRO.children());
            lightTarget.put("target_status",new StringTag("minecraft:light"));
            var positiveNeighbor=new ChunkPos(-3,-2);
            assert required.contains(positiveNeighbor);
            var positiveOriginal=ChunkNbtDocument.read(read(folder,positiveNeighbor));
            var positiveParked=with(with(with(positiveOriginal,"status",new StringTag("minecraft:initialize_light")),
                    "isLightOn",new ByteTag((byte)0)),"retrogen",new CompoundTag(lightTarget));
            assert LegacyProtoCompletion.parkedRetrogen(positiveParked,-64,24);
            write(folder,decorated);
            write(folder,positiveParked);
            var earlyBytes=new HashMap<ChunkPos,ByteBuffer>();
            earlyBytes.put(positiveNeighbor,ByteBuffer.wrap(read(folder,positiveNeighbor)));
            for(var entry:retainedNeighbors.entrySet()){
                var earlyDecorated=with(entry.getValue(),"retrogen",new CompoundTag(lightTarget));
                write(folder,earlyDecorated);
                earlyBytes.put(entry.getKey(),ByteBuffer.wrap(read(folder,entry.getKey())));
            }
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                assert !LegacyProtoCompletion.initialStockSpawnEmpty(generator.seed(),positiveNeighbor);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(positiveNeighbor)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{generator.resume(positiveNeighbor,disk.neighbors(CENTER));throw new AssertionError("promoted positive mob step");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("initial-mob");}
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                for(;;){assert resumed.cohort().nextDecoration()==null;if(!resumed.cohort().advance())break;}
                assert Arrays.equals(full.bytes(),resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow().document().bytes());
                for(var p:required)if(!p.equals(CENTER))assert earlyBytes.getOrDefault(p,previous.get(p)).equals(ByteBuffer.wrap(read(folder,p))):p;
            }
            write(folder,original);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("active pass over early target");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
                assert Arrays.equals(original.bytes(),read(folder,CENTER));
                for(var entry:earlyBytes.entrySet())assert entry.getValue().equals(ByteBuffer.wrap(read(folder,entry.getKey())));
            }
            write(folder,positiveOriginal);
            for(var entry:retainedNeighbors.entrySet())write(folder,entry.getValue());
            System.out.println("read-only retrogen dependencies: three LIGHT-target neighbors, one positive unadmitted mob step, all raw neighbors retained, exact center FULL");
            // Native Saved.Decorated also covers ordinary and reached-target marker-free
            // bodies. Build two from real previously detached inner peers and another
            // from the physically saved outer peer; this last seed still requires mobs.
            write(folder,decorated);
            var markerFreeBytes=new HashMap<ChunkPos,ByteBuffer>();
            for(var entry:retainedNeighbors.entrySet()){
                var fields=new LinkedHashMap<>(entry.getValue().tag().children());fields.remove("retrogen");
                if(entry.getKey().equals(retainedB)){fields.remove("blending_data");fields.remove("UpgradeData");}
                var markerFree=entry.getValue().withTag(new CompoundTag(fields));
                assert entry.getKey().equals(retainedA)?LegacyProtoCompletion.reachedLegacyDecoration(markerFree,-64,24)
                        :LegacyProtoCompletion.ordinaryDecoratedDependency(markerFree,-64,24);
                write(folder,markerFree);markerFreeBytes.put(entry.getKey(),ByteBuffer.wrap(read(folder,entry.getKey())));
            }
            var quartNeighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
            var outerQuarts=SavedTerrainColumns.quarts(positiveOriginal,LEVEL);
            for(var p:FeatureDependencyPlan.window(positiveNeighbor,1))quartNeighborhood.put(p,outerQuarts);
            var outer=new FreshStockDecoration.Column(TerrainHandoff.assemble(positiveNeighbor,
                    SavedTerrainColumns.terrain(positiveOriginal,LEVEL),0L,quartNeighborhood),new SavedChunkTicks.Queues(List.of(),List.of()));
            var ordinary=parkedFeatures(with(positiveOriginal,"isLightOn",new ByteTag((byte)0)),outer);
            assert LegacyProtoCompletion.ordinaryDecoratedDependency(ordinary,-64,24);
            write(folder,ordinary);markerFreeBytes.put(positiveNeighbor,ByteBuffer.wrap(read(folder,positiveNeighbor)));
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                assert !LegacyProtoCompletion.initialStockSpawnEmpty(generator.seed(),positiveNeighbor);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(positiveNeighbor)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{disk.readForTicket(positiveNeighbor,new AtomicBoolean(true),generator,null);throw new AssertionError("ordinary positive mob step promoted");}
                catch(IOException refused){}
                var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                do{assert resume.cohort().nextDecoration()==null;}while(resume.cohort().advance());
                assert Arrays.equals(full.bytes(),resume.finish().save(resume.cohort().take().orElseThrow()).orElseThrow().document().bytes());
                for(var p:required)if(!p.equals(CENTER))assert markerFreeBytes.getOrDefault(p,previous.get(p)).equals(ByteBuffer.wrap(read(folder,p))):p;
            }
            write(folder,original);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("active center admitted ordinary dependency");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
                assert Arrays.equals(original.bytes(),read(folder,CENTER));
                for(var entry:markerFreeBytes.entrySet())assert entry.getValue().equals(ByteBuffer.wrap(read(folder,entry.getKey())));
            }
            write(folder,positiveOriginal);
            for(var entry:retainedNeighbors.entrySet())write(folder,entry.getValue());
            System.out.println("ordinary Saved.Decorated dependencies: 3 marker-free physical neighbors, positive own mob step refused, exact center FULL, no active feature writes");

            // A changed parked neighbor invalidates the detached cohort before
            // the center can be committed, even if only its metadata changed.
            write(folder,decorated);byte[] staleCenter=read(folder,CENTER);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                while(resumed.cohort().advance()){}
                var cols=resumed.cohort().take().orElseThrow();
                var newer=with(retainedNeighbors.get(retainedA),"fixture:neighbor_cut",new IntTag(3243));
                write(folder,newer);byte[] newerBytes=read(folder,retainedA);
                try{resumed.finish().save(cols);throw new AssertionError("stale neighboring proof committed");}
                catch(IOException refused){assert refused.getMessage().contains("neighborhood changed");}
                assert Arrays.equals(staleCenter,read(folder,CENTER))&&Arrays.equals(newerBytes,read(folder,retainedA));
                write(folder,retainedNeighbors.get(retainedA));
            }
            // A feature pass still due may write into the adjacent protochunk.
            // Without that owner this is refused instead of treating it as FULL.
            write(folder,original);byte[] activeCenter=read(folder,CENTER);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("active decoration with retained dependency admitted");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
                assert Arrays.equals(activeCenter,read(folder,CENTER));
                for(var p:retainedNeighbors.keySet())assert retainedBytes.get(p).equals(ByteBuffer.wrap(read(folder,p)));
            }
            write(folder,decorated);
            var undecorated=with(retainedNeighbors.get(retainedA),"status",new StringTag("minecraft:terrain"));
            write(folder,undecorated);byte[] undecoratedBytes=read(folder,retainedA);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("undecorated dependency admitted");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("FULL dependency");}
                assert Arrays.equals(decorated.bytes(),read(folder,CENTER))&&Arrays.equals(undecoratedBytes,read(folder,retainedA));
            }
            for(var p:retainedNeighbors.keySet()){
                write(folder,input(p,false));
                assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p)));
            }
            System.out.println("CAL-3243 retained decorated dependencies: 2 real parked neighbor bodies unchanged, 222 FULL neighbors unchanged, exact "+full.bytes().length+" center FULL, 3072 exact retained quarts, two active-decoration refusals and stale neighbor CAS refusal");
            // The already-lit native owner holds the saved layers and schedules,
            // skips initial mobs because it is upgrading, and clears retrogen at FULL.
            var queues=new SavedChunkTicks.Queues(List.of(
                    new calcite.game.ScheduledBlockTicks.Saved(SurfaceAssets.state("minecraft:stone"),
                            new calcite.game.BlockPos(2,65,3),17,-1)),
                    List.of(new calcite.game.ScheduledBlockTicks.Saved(1,
                            new calcite.game.BlockPos(3,-20,4),31,2)));
            var fullFields=new LinkedHashMap<>(full.tag().children());
            fullFields.putAll(TICKS.pack(123L,queues).children());
            fullFields.put("InhabitedTime",new LongTag(456));
            var expected=full.withTag(new CompoundTag(fullFields));
            var expectedPacket=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
            var oldMaps=new LinkedHashMap<>(((CompoundTag)fullFields.get("Heightmaps")).children());
            oldMaps.put("WORLD_SURFACE_WG",oldMaps.get("WORLD_SURFACE"));
            oldMaps.put("OCEAN_FLOOR_WG",oldMaps.get("OCEAN_FLOOR"));
            var parkedLit=with(with(expected,"status",new StringTag("minecraft:light")),"Heightmaps",new CompoundTag(oldMaps));
            parkedLit=with(parkedLit,"retrogen",RETRO);
            var litFull=with(parkedLit,"retrogen",new CompoundTag(fullTarget));
            var spawnedFull=with(litFull,"status",new StringTag("minecraft:spawn"));
            assert LegacyProtoCompletion.litRetrogen(parkedLit,BOUNDS)&&LegacyProtoCompletion.litRetrogen(litFull,BOUNDS)
                    &&LegacyProtoCompletion.litRetrogen(spawnedFull,BOUNDS);
            assert !LegacyProtoCompletion.litRetrogen(with(spawnedFull,"retrogen",RETRO),BOUNDS);
            assert !LegacyProtoCompletion.litRetrogen(with(parkedLit,"isLightOn",new ByteTag((byte)0)),BOUNDS);
            assert !LegacyProtoCompletion.litRetrogen(with(parkedLit,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),BOUNDS);
            assert !LegacyProtoCompletion.litRetrogen(with(parkedLit,"Heightmaps",new CompoundTag(Map.of())),BOUNDS);
            for(var stage:List.of(parkedLit,litFull,spawnedFull)){
                write(folder,stage);byte[] before=read(folder,CENTER);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var border=disk.borderProbe().orElseThrow().inspect(CENTER);
                    assert stage.status().orElseThrow().equals("minecraft:spawn")?border instanceof TicketedStockChunks.SavedSpawn
                            :border instanceof TicketedStockChunks.SavedDecoration;
                    var cancelled=(TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(false),generator,null);
                    assert cancelled.body().isEmpty()&&Arrays.equals(before,read(folder,CENTER));
                    try{
                        disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator activated");},null);
                        throw new AssertionError("foreign generator admitted lit retrogen");
                    }catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
                    assert Arrays.equals(before,read(folder,CENTER));
                    var loaded=(TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    var body=loaded.body().orElseThrow();
                    assert body.ticks().equals(queues):body.ticks();
                    assert body.document().tag().equals(expected.tag()):"lit retrogen changed more than its stage";
                    assert Arrays.equals(body.document().bytes(),expected.bytes());
                    assert Arrays.equals(body.packet().encode(),expectedPacket);
                    assert Arrays.equals(read(folder,CENTER),expected.bytes());
                    for(var p:required)if(!p.equals(CENTER))assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p))):p;
                    System.out.println("CAL-3243 lit "+stage.status().orElseThrow()+" target "+((CompoundTag)stage.tag().children().get("retrogen")).children().get("target_status")
                            +": exact "+expected.bytes().length+" FULL bytes, "+expectedPacket.length+" packet bytes, retained two delayed ticks, no generation");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert Arrays.equals(disk.load(CENTER).orElseThrow().document().bytes(),expected.bytes());
                }
            }
            // Past features and past spawn are separate native flags. Before SPAWN the
            // original mob step is due, so the unsafe original seed must refuse this target.
            var earlyTarget=new LinkedHashMap<>(RETRO.children());earlyTarget.put("target_status",new StringTag("minecraft:features"));
            var early=with(original,"retrogen",new CompoundTag(earlyTarget));
            assert LegacyProtoCompletion.parkedRetrogen(early,-64,24)&&LegacyProtoCompletion.parkedNeedsSpawnProof(early);
            write(folder,early);byte[] beforeEarly=read(folder,CENTER);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("unproven mob step accepted");}
                catch(IOException refused){assert refused.getMessage().contains("unsupported retrogen");}
                try{generator.resume(CENTER,disk.neighbors(CENTER));throw new AssertionError("unproven direct generation accepted");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("initial-mob generation");}
                assert Arrays.equals(beforeEarly,read(folder,CENTER));
            }
            earlyTarget.put("target_status",new StringTag("minecraft:light"));
            var unprovedLight=with(original,"retrogen",new CompoundTag(earlyTarget));
            assert Arrays.equals(unprovedLight.bytes(),parkThroughBorder(root,folder,surfaces,carvers,facts,unprovedLight,retainedA,0))
                    :"unproved original-mob step parked";
            // Same actual saved terrain, new stock settings whose exact first draw is
            // empty. Make a full spawn-target baseline under that seed, then compare
            // each earlier target that is strictly ahead of the interrupted stage.
            settings(root,true);
            write(folder,original);
            ChunkNbtDocument safeFull,safeDecorated;
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                while(resumed.cohort().advance()){}
                var columns=resumed.cohort().take().orElseThrow();
                safeDecorated=parkedFeatures(original,columns.get(CENTER));
                safeFull=resumed.finish().save(columns).orElseThrow().document();
            }
            // The LIGHT target marker must remain at INITIALIZE_LIGHT, with the
            // stock seed's original-mob proof. A reached target still refuses.
            var parkTarget=new LinkedHashMap<>(RETRO.children());parkTarget.put("target_status",new StringTag("minecraft:light"));
            var lightInput=with(original,"retrogen",new CompoundTag(parkTarget));
            var lightPark=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,lightInput,retainedA,0));
            var wantLightPark=with(with(safeDecorated,"status",new StringTag("minecraft:initialize_light")),"retrogen",new CompoundTag(parkTarget));
            assert lightPark.tag().equals(wantLightPark.tag())&&LegacyProtoCompletion.parkedNeedsSpawnProof(lightPark);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                for(;;){assert resumed.cohort().nextDecoration()==null;if(!resumed.cohort().advance())break;}
                assert Arrays.equals(safeFull.bytes(),resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow().document().bytes());
            }
            // At these targets native updateRetroGenStatus removes the old marker.
            // Exact cold-admissible ordinary decoration still carries the legacy metadata.
            var expectedFields=new LinkedHashMap<>(wantLightPark.tag().children());expectedFields.remove("retrogen");
            var wantReached=wantLightPark.withTag(new CompoundTag(expectedFields));
            assert LegacyProtoCompletion.reachedLegacyDecoration(wantReached,-64,24);
            for(String reached:List.of("features","initialize_light")){
                parkTarget.put("target_status",new StringTag("minecraft:"+reached));
                var reachedInput=with(original,"retrogen",new CompoundTag(parkTarget));
                var reachedPark=ChunkNbtDocument.read(parkThroughBorder(root,folder,surfaces,carvers,facts,reachedInput,retainedA,0));
                assert reachedPark.tag().equals(wantReached.tag())&&!reachedPark.tag().children().containsKey("retrogen");
                assert LegacyProtoCompletion.reachedLegacyDecoration(reachedPark,-64,24);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                    try{disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator");},null);
                        throw new AssertionError("foreign marker-free generator admitted");}
                    catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    for(;;){assert resumed.cohort().nextDecoration()==null;if(!resumed.cohort().advance())break;}
                    assert Arrays.equals(safeFull.bytes(),resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow().document().bytes());
                }
            }
            // Repeated real level-34 epochs keep the same cold ordinary decoration
            // until FULL is held; a changed physical source must replace the old receipt.
            renewThroughTickets(root,folder,surfaces,carvers,facts,wantReached,safeFull,false);
            renewThroughTickets(root,folder,surfaces,carvers,facts,wantReached,safeFull,true);
            System.out.println("level-34 marker-free rehold: two real FULL ticket promotions, stale center reread retained");
            // Scheduler parking can also leave the ordinary FEATURES stage.
            var markerFreeFeatures=with(wantReached,"status",new StringTag("minecraft:features"));
            write(folder,markerFreeFeatures);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                do{assert resumed.cohort().nextDecoration()==null;}while(resumed.cohort().advance());
                assert Arrays.equals(safeFull.bytes(),resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow().document().bytes());
            }
            var malformed=List.of(
                    with(wantReached,"blending_data",new CompoundTag(Map.of("min_section",new IntTag(-4),"max_section",new IntTag(16)))),
                    with(wantReached,"UpgradeData",new CompoundTag(Map.of("Sides",new ByteTag((byte)3),"Indices",new CompoundTag(Map.of("0",new IntArrayTag(new int[]{1})))))),
                    with(wantReached,"Heightmaps",new CompoundTag(Map.of())),
                    with(wantReached,"isLightOn",new ByteTag((byte)1)),
                    with(wantReached,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of("minecraft:village",new CompoundTag(Map.of())))))),
                    with(wantReached,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))));
            for(var refused:malformed){
                assert !LegacyProtoCompletion.reachedLegacyDecoration(refused,-64,24);
                write(folder,refused);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                    try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("malformed legacy stage admitted");}
                    catch(IOException denied){}
                    assert Arrays.equals(refused.bytes(),read(folder,CENTER));
                }
            }
            System.out.println("level-34 reached targets: "+wantReached.bytes().length+" marker-free bytes, three cold stage resumes exact "+safeFull.bytes().length+" FULL bytes; six malformed and foreign generators refused");
            var safeInitialized=with(safeDecorated,"status",new StringTag("minecraft:initialize_light"));
            var matrix=List.of(original,safeDecorated,safeInitialized);
            var targets=List.of("features","initialize_light","light");
            int admitted=0,rejected=0;
            for(int stage=0;stage<3;stage++)for(int target=0;target<3;target++){
                var raw=new LinkedHashMap<>(RETRO.children());
                raw.put("target_status",new StringTag("minecraft:"+targets.get(target)));
                var input=with(matrix.get(stage),"retrogen",new CompoundTag(raw));
                boolean want=stage<=target;
                assert LegacyProtoCompletion.parkedRetrogen(input,-64,24)==want;
                if(!want){rejected++;continue;} // native marker has already reached target
                admitted++;
                write(folder,input);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput;
                    var resumed=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    int passes=0;
                    for(;;){
                        if(resumed.cohort().nextDecoration()!=null)passes++;
                        if(!resumed.cohort().advance())break;
                    }
                    assert passes==(stage==0?1:0):"past-features replay "+passes;
                    var completed=resumed.finish().save(resumed.cohort().take().orElseThrow()).orElseThrow().document();
                    assert Arrays.equals(completed.bytes(),safeFull.bytes());
                    assert Arrays.equals(read(folder,CENTER),safeFull.bytes());
                    for(var pos:required)if(!pos.equals(CENTER))assert previous.get(pos).equals(ByteBuffer.wrap(read(folder,pos))):pos;
                    int[] old=SavedTerrainColumns.blocks(original,LEVEL),now=SavedTerrainColumns.blocks(completed,LEVEL);
                    for(int at=64*256;at<old.length;at++)assert old[at]==now[at];
                }
            }
            // Reaching the LIGHT target clears Retrogen without relighting or
            // replaying decoration. Its ordinary mob step still needs the empty
            // stock seed receipt. Keep the exact already-lit body and delayed ticks.
            var litFields=new LinkedHashMap<>(safeFull.tag().children());
            litFields.putAll(TICKS.pack(123L,queues).children());litFields.put("InhabitedTime",new LongTag(456));
            var reachedLitFull=safeFull.withTag(new CompoundTag(litFields));
            var wgMaps=new LinkedHashMap<>(((CompoundTag)litFields.get("Heightmaps")).children());
            wgMaps.put("WORLD_SURFACE_WG",wgMaps.get("WORLD_SURFACE"));
            wgMaps.put("OCEAN_FLOOR_WG",wgMaps.get("OCEAN_FLOOR"));
            var reachedLight=with(with(reachedLitFull,"status",new StringTag("minecraft:light")),"Heightmaps",new CompoundTag(wgMaps));
            assert !reachedLight.tag().children().containsKey("retrogen")&&LegacyProtoCompletion.reachedLegacyLight(reachedLight,BOUNDS);
            assert !LegacyProtoCompletion.promoteReachedLegacyLight(reachedLight,BOUNDS,false).isPresent();
            var reachedPacket=SavedChunkFeed.decodeStock(reachedLitFull,BOUNDS).packet().encode();
            for(var stage:List.of(reachedLight,with(reachedLight,"Heightmaps",litFields.get("Heightmaps")))){
                write(folder,stage);byte[] before=read(folder,CENTER);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.SavedDecoration;
                    var cancelled=(TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(false),generator,null);
                    assert cancelled.body().isEmpty()&&Arrays.equals(before,read(folder,CENTER));
                    try{disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator");},null);
                        throw new AssertionError("foreign marker-free lit owner admitted");}
                    catch(IOException refused){assert refused.getMessage().contains("requires its stock generation owner");}
                    assert Arrays.equals(before,read(folder,CENTER));
                    var loaded=(TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    var body=loaded.body().orElseThrow();
                    assert body.ticks().equals(queues)&&Arrays.equals(body.packet().encode(),reachedPacket);
                    assert Arrays.equals(body.document().bytes(),reachedLitFull.bytes())&&Arrays.equals(read(folder,CENTER),reachedLitFull.bytes());
                }
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    var body=disk.load(CENTER).orElseThrow();
                    assert body.ticks().equals(queues)&&Arrays.equals(body.packet().encode(),reachedPacket);
                    assert Arrays.equals(body.document().bytes(),reachedLitFull.bytes());
                }
            }
            renewThroughTickets(root,folder,surfaces,carvers,facts,reachedLight,reachedLitFull,false);
            var malformedLight=List.of(with(reachedLight,"isLightOn",new ByteTag((byte)0)),
                    with(reachedLight,"blending_data",new CompoundTag(Map.of("min_section",new IntTag(-4),"max_section",new IntTag(16)))),
                    with(reachedLight,"UpgradeData",new CompoundTag(Map.of("Sides",new ByteTag((byte)3),"Indices",new CompoundTag(Map.of("0",new IntArrayTag(new int[]{1})))))),
                    with(reachedLight,"Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE",new LongArrayTag(new long[1])))),
                    with(reachedLight,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),
                    reachedLight.withSection(reachedLight.section(-4).orElseThrow().withLight(true,new NibbleLayer(0)).withPalette(
                            RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),0))));
            for(var unsupported:malformedLight){
                assert !LegacyProtoCompletion.reachedLegacyLight(unsupported,BOUNDS);
                write(folder,unsupported);
                try(var owner=SavedWorldStart.open(root)){
                    var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                    assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                    try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("malformed marker-free light promoted");}
                    catch(IOException denied){}
                    assert Arrays.equals(unsupported.bytes(),read(folder,CENTER));
                }
            }
            System.out.println("reached LIGHT marker-free owner: two exact physical cold promotions + actual repeated border/FULL ticket, "
                    +reachedLitFull.bytes().length+" FULL bytes / "+reachedPacket.length+" packet bytes, two delayed ticks, six malformed refusals");
            // The marker-free body is not authority to skip a positive initial mob seed.
            settings(root,false);write(folder,wantReached);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{generator.resume(CENTER,disk.neighbors(CENTER));throw new AssertionError("marker-free positive spawn admitted");}
                catch(UnsupportedOperationException refused){assert refused.getMessage().contains("initial-mob");}
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("marker-free positive spawn published");}
                catch(IOException denied){}
                assert Arrays.equals(wantReached.bytes(),read(folder,CENTER));
            }
            write(folder,reachedLight);
            try(var owner=SavedWorldStart.open(root)){
                var generator=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
                assert disk.borderProbe().orElseThrow().inspect(CENTER)==TicketedStockChunks.BorderSlot.OCCUPIED;
                try{disk.readForTicket(CENTER,new AtomicBoolean(true),generator,null);throw new AssertionError("positive marker-free LIGHT mob step skipped");}
                catch(IOException denied){}
                assert Arrays.equals(reachedLight.bytes(),read(folder,CENTER));
            }
            preTerrainTargets(root,surfaces,carvers,facts);
            additionalPreTerrainStages(root,surfaces,carvers,facts);
            terrainTargetFamily(root,surfaces,carvers,facts);
            lostTerrainFamily(root,surfaces,carvers,facts);
            legacyPastSpawnBorder(root,surfaces,carvers,facts);
            assert admitted==6&&rejected==3;
            System.out.println("CAL-3243 past-features/pre-SPAWN: six physical earlier-target resumes exact "+safeFull.bytes().length+" FULL bytes, three reached-target refusals, unproved seed refused by disk and direct generation");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

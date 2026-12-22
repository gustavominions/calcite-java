package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

public final class FlatSavedBorderTest {
    private static final ChunkPos CENTER=new ChunkPos(48,48);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

    private enum Source {
        FLAT("minecraft:overworld",CENTER,true), NETHER("fixture:deep",new ChunkPos(-48,-48),true),
        NETHER_PACK("fixture:deep",new ChunkPos(45,44),false), OVERRIDDEN_NETHER("fixture:deep",CENTER,false),
        OVERWORLD("minecraft:overworld",CENTER,true), OVERWORLD_PACK("minecraft:overworld",new ChunkPos(45,44),false),
        END("minecraft:the_end",CENTER,true), OVERRIDDEN_END("minecraft:the_end",CENTER,false),
        DEBUG_CLEAR("fixture:deep",new ChunkPos(-48,-48),true), DEBUG_GRID("fixture:deep",new ChunkPos(-3,-3),false);
        final String dimension; final ChunkPos center; final boolean supported;
        Source(String dimension,ChunkPos center,boolean supported){
            this.dimension=dimension;this.center=center;this.supported=supported;
        }
    }

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("flat-saved-border");
        try {
            String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
            if(bundle!=null)checkStockChanceBound(Path.of(bundle));
            check(root.resolve("unlit"),"initialize_light",Source.FLAT,false);
            check(root.resolve("lit"),"light",Source.FLAT,false);
            check(root.resolve("missing"),"initialize_light",Source.FLAT,true);
            // With seed 42 the first floats are 0.15427148 at (-48,-48), 0.66594225 at (48,48),
            // and 0.00747174 at (45,44). A prospective pack must not become a silent no-op.
            check(root.resolve("nether"),"initialize_light",Source.NETHER,false);
            check(root.resolve("nether-pack"),"light",Source.NETHER_PACK,false);
            check(root.resolve("overworld"),"light",Source.OVERWORLD,false);
            check(root.resolve("overworld-missing"),"initialize_light",Source.OVERWORLD,true);
            check(root.resolve("overworld-pack"),"initialize_light",Source.OVERWORLD_PACK,false);
            check(root.resolve("end"),"initialize_light",Source.END,false);
            check(root.resolve("debug"),"initialize_light",Source.DEBUG_CLEAR,false);
            check(root.resolve("debug-grid"),"light",Source.DEBUG_GRID,false);
            if(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")!=null){
                check(root.resolve("overridden"),"light",Source.OVERRIDDEN_END,false);
                check(root.resolve("pack-biome"),"light",Source.OVERRIDDEN_NETHER,false);
            }
        }finally{try(var paths=Files.walk(root)){
            for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
        }}
        System.out.println("FlatSavedBorderTest: flat, stock noise spawn decisions and empty debug grid; persisted border light and unsupported spawn guards");
    }

    // Verify the bound that lets the storage path decide without resolving any potentially missing biome.
    private static void checkStockChanceBound(Path serverBundle)throws Exception{
        int biomes=0,types=0;
        try(var bundle=new java.util.zip.ZipFile(serverBundle.toFile());
            var jar=new java.util.zip.ZipInputStream(bundle.getInputStream(
                    Objects.requireNonNull(bundle.getEntry("META-INF/versions/26.4.1/server-26.4.1.jar"))))){
            for(var e=jar.getNextEntry();e!=null;e=jar.getNextEntry()){
                var name=e.getName();
                boolean biome=name.startsWith("data/minecraft/worldgen/biome/");
                if(!name.endsWith(".json")||!biome&&!name.startsWith("data/minecraft/dimension_type/"))continue;
                var row=(Map<?,?>)calcite.data.JsonReader.parseTree(new String(jar.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                var attrs=(Map<?,?>)row.get("attributes");
                var chance=attrs==null?null:attrs.get("minecraft:gameplay/creature_world_gen_spawn_probability");
                if(biome){
                    biomes++;
                    assert chance==null||chance instanceof calcite.data.JsonReader.NumberToken n
                            &&Float.parseFloat(n.text())<=0.1f:name;
                }else{types++;assert chance==null:name;}
            }
        }
        assert biomes==68&&types==4:biomes+"/"+types;
    }

    private static void check(Path root,String stage,Source source,boolean missing)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        String id=source.dimension;
        var center=source.center;
        boolean flat=source==Source.FLAT, debug=source==Source.DEBUG_CLEAR||source==Source.DEBUG_GRID;
        boolean overworld=source==Source.OVERWORLD||source==Source.OVERWORLD_PACK;
        boolean override=source==Source.OVERRIDDEN_END||source==Source.OVERRIDDEN_NETHER, allowed=source.supported;
        if(debug||overworld){
            var file=root.resolve("data/minecraft/world_gen_settings.dat");
            Named named;
            try(var in=new GZIPInputStream(Files.newInputStream(file))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
            var envelope=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
            var data=new LinkedHashMap<>(((CompoundTag)envelope.get("data")).children());
            var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
            var stem=new LinkedHashMap<>(((CompoundTag)dimensions.get(id)).children());
            stem.put("generator",debug?new CompoundTag(Map.of("type",new StringTag("minecraft:debug")))
                    :new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:overworld"),
                            "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains"))))));
            dimensions.put(id,new CompoundTag(stem));data.put("dimensions",new CompoundTag(dimensions));envelope.put("data",new CompoundTag(data));
            try(var out=new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))){
                out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(envelope))));
            }
        }
        if(override){
            var pack=Files.createDirectories(root.resolve("datapacks/spawn-changes"));
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"spawn changes\",\"min_format\":129,\"max_format\":129}}");
            if(source==Source.OVERRIDDEN_NETHER){
                var dir=Files.createDirectories(pack.resolve("data/minecraft/worldgen/biome"));
                Files.writeString(dir.resolve("plains.json"),"""
                        {"has_precipitation":false,"temperature":0.5,"downfall":0,"effects":{"water_color":"#3463ab"},"carvers":[],"features":[]}
                        """);
            }else{
                var dir=Files.createDirectories(pack.resolve("data/minecraft/worldgen/noise_settings"));
                Files.writeString(dir.resolve("end.json"),"{\"disable_mob_generation\":false}");
            }
        }
        var folder=root.resolve("dimensions/"+id.replace(':','/')+"/region");
        var bounds=flat||overworld?new SavedChunkFeed.Dimension(-64,24,true):new SavedChunkFeed.Dimension(0,16,false);
        int y=bounds.minY()>>4;boolean init=stage.equals("initialize_light");
        try(var region=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),false)){
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                if(dx==1&&dz==1&&missing)continue;
                var p=new ChunkPos(center.x()+dx,center.z()+dz);
                var doc=ChunkNbtDocument.createFull(p,y);
                var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("isLightOn",new ByteTag((byte)(init&&p.equals(center)?0:1)));
                if(p.equals(center)){
                    fields.put("status",new StringTag("minecraft:"+stage));
                    fields.put("fixture:unchanged",new IntTag(1729));
                    fields.put("block_ticks",new ListTag(10,List.of(new CompoundTag(Map.of("i",new StringTag("minecraft:stone"),
                            "x",new IntTag(center.x()<<4),"y",new IntTag(8),"z",new IntTag(center.z()<<4),
                            "t",new IntTag(19),"p",new IntTag(-1))))));
                    if(init){
                        var states=VanillaWorldRegistries.v26_4_1().blockStates();
                        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),states.decode(new StringTag("minecraft:air")));
                        blocks.set(15,8,8,states.decode(new StringTag("minecraft:torch")));
                        var section=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks);
                        fields.put("sections",new ListTag(10,List.of(section.tag())));
                    }
                }
                doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,1);
            }
        }
        try(var owner=SavedWorldStart.open(root);
            var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var settings=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            if(override)owner.registry(calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
            if(debug&&System.getenv("CALCITE_TEST_SURFACE_ASSETS")!=null&&System.getenv("CALCITE_TEST_FEATURE_FACTS")!=null){
                var gen=owner.stockGeneration(id,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),null,
                        Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
                if(allowed){
                    var cohort=gen.begin(center);while(cohort.advance()){}
                    assert cohort.take().orElseThrow().containsKey(center);
                }else{
                    try{gen.begin(center);throw new AssertionError("unimplemented debug spawn admitted");}
                    catch(UnsupportedOperationException expected){assert expected.getMessage().contains("entity grid");}
                }
            }
            var storage=owner.openStockChunkStorage(id,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
            var before=files(root);
            var probe=storage.borderProbe().orElseThrow().inspect(center);
            if(flat)assert probe instanceof TicketedStockChunks.SavedFlatDecoration;
            else if(allowed)assert probe instanceof TicketedStockChunks.SavedDecoration;
            else assert probe==TicketedStockChunks.BorderSlot.OCCUPIED;
            var graph=new ChunkDistanceManager();
            try(var workers=Executors.newSingleThreadExecutor();
                var chunks=new TicketedStockChunks(graph,storage,p->{throw new AssertionError("saved terrain was generated again");},
                        workers,bounds.hasSky(),TICKS,()->0L,bounds,p->{},e->{})){
                graph.addTicket(center.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                assert chunks.advance(center,true);workers.submit(()->{}).get();
                assert !chunks.advance(center,false)&&chunks.ready(center).isEmpty()&&chunks.full(center).isEmpty();
                assert files(root).equals(before);
                if(allowed&&!missing){
                    var release=new CountDownLatch(1);
                    workers.submit(()->{release.await();return null;});
                    try{
                        graph.addTicket(center.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                        assert chunks.advance(center,true);
                        graph.removeTicket(center.pack(),Type.PREGEN,33);while(graph.update()){}
                        chunks.reap();
                    }finally{release.countDown();}
                    workers.submit(()->{}).get();
                    assert files(root).equals(before)&&chunks.ready(center).isEmpty();
                }
                graph.addTicket(center.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                assert chunks.advance(center,true);workers.submit(()->{}).get();
                if(missing||!allowed){
                    try{chunks.advance(center,false);throw new AssertionError("unsupported promotion accepted");}
                    catch(IOException e){assert e.getMessage().contains(missing?"existing full neighbor":"unsupported retrogen"):e;}
                    assert chunks.ready(center).isEmpty()&&files(root).equals(before);
                }else {
                    chunks.advance(center,false);
                    assert chunks.ready(center).isPresent()&&chunks.ready(new ChunkPos(center.x()+1,center.z())).isEmpty();
                    var saved=storage.load(center).orElseThrow().document();
                    assert saved.status().orElseThrow().equals("minecraft:full");
                    assert saved.tag().children().get("fixture:unchanged").equals(new IntTag(1729));
                    assert saved.tag().children().get("isLightOn").equals(new ByteTag((byte)1));
                    var tick=storage.load(center).orElseThrow().ticks().blocks().getFirst();
                    assert tick.delay()==(init?0:19)&&tick.priority()==-1;
                    if(init){
                        assert saved.section(y).orElseThrow().light(false).orElseThrow().get(15,8,8)==14;
                        var east=storage.load(new ChunkPos(center.x()+1,center.z())).orElseThrow().document();
                        assert east.section(y).orElseThrow().light(false).orElseThrow().get(0,8,8)==13;
                    }
                }
            }
        }
    }

    private static Map<Path,ByteBuffer> files(Path root)throws IOException {
        var result=new HashMap<Path,ByteBuffer>();
        try(var paths=Files.walk(root)){
            for(var p:paths.filter(Files::isRegularFile).toList())result.put(root.relativize(p),ByteBuffer.wrap(Files.readAllBytes(p)));
        }
        return result;
    }
}

package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

public final class DebugBlockDisplayTest {
    private static final String DIM="minecraft:overworld";
    private static final int COUNT=37840,WIDTH=195,HEIGHT=195;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private record At(int x,int y,int z){
        @Override public int hashCode(){return (y+z*31)*31+x;}
    }
    private record Expected(List<At> markers,Set<PoiChunkData.Record> pois,List<Integer> marks){}
    private static int state(int x,int z){
        if(x<=0||z<=0||x%2==0||z%2==0)return 0;
        int gx=x/2,gz=z/2,index=gx*WIDTH+gz;
        return gx>=WIDTH||gz>=HEIGHT||index>=COUNT?0:index;
    }
    private static Expected expected(ChunkPos pos,FeatureFacts facts){
        var pending=new HashMap<At,Boolean>();
        var pois=new HashSet<PoiChunkData.Record>();
        var marks=new ArrayList<Integer>();
        for(int dx=0;dx<16;dx++)for(int dz=0;dz<16;dz++){
            int x=pos.x()*16+dx,z=pos.z()*16+dz,s=state(x,z);
            if(facts.blockEntity(s))pending.put(new At(x,70,z),true);
            int type=facts.poi(s);
            if(type>=0)pois.add(StockPoiStates.record(x,70,z,type));
            String block=FeatureFacts.block(s);
            int y=switch(block){
                case "minecraft:brown_mushroom","minecraft:red_mushroom"->70;
                case "minecraft:soul_sand","minecraft:magma_block"->71;
                default->-1;
            };
            if(y>=0)marks.add(dx|((y&15)<<4)|(dz<<8));
        }
        // CAL-1305: Proto pending map, reserve and copy into LevelChunk's map,
        // then the HashSet of marker positions, preserving its bucket iteration.
        var waiting=HashMap.<At,Boolean>newHashMap(pending.size());
        for(At p:pending.keySet())waiting.put(p,true);
        var set=HashSet.<At>newHashSet(Math.max(12,waiting.size()));set.addAll(waiting.keySet());
        return new Expected(List.copyOf(set),Set.copyOf(pois),List.copyOf(marks));
    }
    private static void debugSettings(Path path)throws Exception{
        Named named;
        try(var in=new GZIPInputStream(Files.newInputStream(path))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var root=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)root.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var stem=new LinkedHashMap<>(((CompoundTag)dims.get(DIM)).children());
        stem.put("generator",new CompoundTag(Map.of("type",new StringTag("minecraft:debug"))));
        dims.put(DIM,new CompoundTag(stem));data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)0));
        root.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(root))));}
    }
    private static List<At> markers(Tag tag){
        var result=new ArrayList<At>();
        for(var each:((ListTag)tag).elements()){
            var m=((CompoundTag)each).children();
            assert m.get("id").equals(new StringTag("DUMMY"))&&m.get("keepPacked").equals(new ByteTag((byte)1));
            result.add(new At(((IntTag)m.get("x")).value(),((IntTag)m.get("y")).value(),((IntTag)m.get("z")).value()));
        }
        return result;
    }
    private static Set<PoiChunkData.Record> pois(Map<Integer,PoiChunkData.Section> data){
        var out=new HashSet<PoiChunkData.Record>();
        data.values().forEach(s->{assert s.valid();out.addAll(s.records());});
        return out;
    }
    public static void main(String[] args)throws Exception{
        Path surface=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        Path factsFile=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var facts=FeatureFacts.open(factsFile);var assets=SurfaceAssets.open(surface);
        var targets=new LinkedHashSet<ChunkPos>();ChunkPos marker=null,poi=null,mark=null;
        for(int x=0;x<24;x++)for(int z=0;z<24;z++){
            if(x<=3&&z<=3)continue; // existing spawn fixture
            var p=new ChunkPos(x,z);var e=expected(p,facts);
            if(marker==null&&e.markers.size()>=4)marker=p;
            if(poi==null&&e.pois.size()>=4)poi=p;
            if(mark==null&&!e.marks.isEmpty())mark=p;
        }
        assert marker!=null&&poi!=null&&mark!=null : List.of(marker,poi,mark);
        targets.add(marker);targets.add(poi);targets.add(mark);
        Path root=Files.createTempDirectory("calcite-debug-display");
        int markerCount=0,poiCount=0,markCount=0;
        try{
            SavedWorldStartTest.setUp(root);debugSettings(root.resolve("data/minecraft/world_gen_settings.dat"));
            var ticks=SavedChunkTicks.stockOwner();
            Path folder=root.resolve("dimensions/minecraft/overworld");
            try(var owner=SavedWorldStart.open(root)){
                var generation=owner.stockGeneration(DIM,assets,null,factsFile,null);
                var disk=owner.openStockChunkStorage(DIM,generation.settings(),ticks,FreshStockLighting::project);
                for(var p:targets){
                    var expected=expected(p,facts);
                    assert disk.load(p).isEmpty() : "existing fixture "+p;
                    var job=generation.begin(p);
                    while(job.advance()){}
                    var columns=job.take().orElseThrow();
                    var column=columns.get(p);var terrain=column.terrain().column();
                    int barrier=SurfaceAssets.state("minecraft:barrier");
                    for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int s=state(p.x()*16+x,p.z()*16+z);
                        assert terrain.block(x,60,z)==barrier&&terrain.block(x,70,z)==s;
                        assert terrain.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z)==(s==0?61:71);
                        assert terrain.height(WorldChunk.Heightmap.WORLD_SURFACE_WG,x,z)==-64;
                    }
                    assert markers(new ListTag(10,new ArrayList<Tag>(column.blockEntities()))).equals(expected.markers):p;
                    assert pois(column.pois()).equals(expected.pois):p;
                    assert column.terrain().postProcessing().get((70+64)>>4).equals(expected.marks):p;
                    var body=FreshStockLighting.finish(p,columns,true,ticks,0);
                    var stored=disk.publishIfAbsent(p,body,new AtomicBoolean(true)).orElseThrow().document();
                    assert markers(stored.tag().children().get("block_entities")).equals(expected.markers):p;
                    assert SavedPostProcessing.offsets(stored,-64,24).get((70+64)>>4).equals(expected.marks);
                    try(var file=AnvilRegionFile.openReadOnly(folder.resolve("region"),p.regionX(),p.regionZ())){
                        var persisted=ChunkNbtDocument.readFrom(file,p).orElseThrow();
                        assert Arrays.equals(persisted.bytes(),stored.bytes());
                    }
                    if(!expected.pois.isEmpty()){
                        try(var file=AnvilRegionFile.openReadOnly(folder.resolve("poi"),p.regionX(),p.regionZ())){
                            var saved=ChunkSidecarNbt.read(file.read(p).orElseThrow());
                            assert pois(PoiChunkData.readCurrent(-4,24,saved).chunk().sections()).equals(expected.pois);
                        }
                    }
                    markerCount+=expected.markers.size();poiCount+=expected.pois.size();markCount+=expected.marks.size();
                }
                // The generated mob/entity display owner is deliberately still outside this block-only scope.
                try{generation.begin(new ChunkPos(-1,-1));throw new AssertionError("negative entity display admitted");}
                catch(UnsupportedOperationException expected){}
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("DebugBlockDisplayTest: "+targets.size()+" physical FULL columns, "+markerCount
                +" ordered pending block entities, "+poiCount+" persisted POIs, "+markCount+" postprocess marks");
    }
}

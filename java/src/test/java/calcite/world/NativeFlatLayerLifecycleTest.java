package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native scheduled initial/later flat source and loaded physical
 * ordinary snow/village start metadata, no retained regeneration. */
public final class NativeFlatLayerLifecycleTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final List<FlatWorldSettings.Layer> LAYERS=List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
            new FlatWorldSettings.Layer(126,"minecraft:stone"),new FlatWorldSettings.Layer(1,"minecraft:grass_block"),new FlatWorldSettings.Layer(1,"minecraft:snow"));
    private static final FlatWorldSettings FLAT=new FlatWorldSettings(LAYERS,"minecraft:plains",List.of("minecraft:villages"),false,false);
    record Case(ChunkPos at,List<CompoundTag> initial,List<CompoundTag> later){}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static List<CompoundTag> tags(List<StructureStarts.Start> starts){
        var out=new ArrayList<CompoundTag>();for(var s:starts){var m=new HashMap<>(s.tag().children());m.put("id",new StringTag(s.id()));out.add(new CompoundTag(m));}return out;
    }
    private static List<CompoundTag> read(ByteBuffer in)throws Exception{
        var rows=new ArrayList<CompoundTag>();int n=in.getInt();for(int i=0;i<n;i++){byte[] raw=new byte[in.getInt()];in.get(raw);rows.add((CompoundTag)NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag());}return rows;
    }
    private static Object field(Object owner,String name)throws Exception{var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
    private static CompoundTag config(boolean features){
        var rows=new ArrayList<Tag>();for(var layer:LAYERS)rows.add(new CompoundTag(Map.of("height",new IntTag(layer.height()),"block",new StringTag(layer.block()))));
        var settings=new CompoundTag(Map.of("layers",new ListTag(10,rows),"biome",new StringTag("minecraft:plains"),
                "features",new ByteTag((byte)(features?1:0)),"lakes",new ByteTag((byte)0),
                "structure_overrides",new ListTag(8,List.of(new StringTag("minecraft:villages")))));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",settings));
        var dim=new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",gen));
        return new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)1),
                "dimensions",new CompoundTag(Map.of("minecraft:overworld",dim))));
    }
    private static void checkStart(FreshFlatDecoration cohort,ChunkPos at,List<CompoundTag> expected)throws Exception{
        var owner=(StructureStarts)field(cohort,"starts");check(tags(owner.startsAt(at.x(),at.z())).equals(expected),"actual cohort phase start "+at);
    }
    private static ChunkNbtDocument physical(FreshFlatDecoration cohort,Case data,boolean adjusted,Path root)throws Exception{
        while(cohort.advance()){}
        var finished=FreshStockLighting.finishStorage(data.at(),cohort.take().orElseThrow(),true,SavedChunkTicks.stockOwner(),42,GeneratedBlockRegistry.stock());
        var doc=finished.document();Path dir=Files.createDirectory(root.resolve(adjusted?"later":"initial"));
        var at=data.at();try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,42);}
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){
            var cold=ChunkNbtDocument.readFrom(file,at).orElseThrow();check(Arrays.equals(cold.bytes(),doc.bytes()),"cold full byte preservation "+at);
            var stored=(CompoundTag)((CompoundTag)cold.tag().children().get("structures")).children().get("starts");
            for(var start:adjusted?data.later():data.initial()){
                var map=new HashMap<>(start.children());var name=(StringTag)map.remove("id");
                check(new CompoundTag(map).equals(stored.children().get(name.value())),"cold native phase start "+at);
            }
            check(SavedChunkFeed.decodeStock(cold,new SavedChunkFeed.Dimension(-64,24,true)).world()!=null,"ordinary physical FULL decoded");
        }
        return doc;
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        byte[] raw;try(var in=new GZIPInputStream(Objects.requireNonNull(NativeFlatLayerLifecycleTest.class.getResourceAsStream("native-flat-layer-lifecycle.bin.gz")))){raw=in.readAllBytes();}
        var buffer=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);var cases=new ArrayList<Case>();int pieces=0;
        for(int i=0;i<4;i++){
            var at=new ChunkPos(buffer.getInt(),buffer.getInt());var before=read(buffer);var after=read(buffer);
            check(before.size()==1&&after.size()==1&&!before.equals(after),"native initial/later real difference "+at);
            for(var tag:List.of(before.getFirst(),after.getFirst()))pieces+=((ListTag)tag.children().get("Children")).elements().size();
            cases.add(new Case(at,before,after));
        }
        int startsBefore=buffer.getInt(),startsAfter=buffer.getInt();check(startsBefore==36&&startsAfter==1,"actual native dispatch transition");
        for(boolean adjusted:new boolean[]{false,true}){
            var terrain=FLAT.terrain(LEVEL,adjusted);
            // Native RegionChunk.of trims trailing all-air sections.
            // The original snow reaches section nine; adjusted grass is
            // the top of section eight. The remaining world is native air.
            var states=terrain.copyBlocks();int retained=(adjusted?8:9)*4096;
            for(int i=0;i<states.length;i++)check(states[i]==(i<retained?buffer.getInt():0),"native actual terrain state phase "+adjusted);
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)check(terrain.oceanFloor(x,z)==buffer.getInt(),"native floor phase "+adjusted);
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)check(terrain.worldSurface(x,z)==buffer.getInt(),"native surface phase "+adjusted);
        }
        check(!buffer.hasRemaining(),"native source receipt extent");
        Path dir=Path.of(path);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var owner=StockWorldGeneration.open(config(false),"minecraft:overworld",surfaces,null,dir.resolve("features.gz"),assets);
        var phase=(FreshFlatDecoration.LayerPhase)field(owner,"flatLayerPhase");check(phase!=null&&!phase.adjusted(),"fresh actual owner initial phase");
        var first=(FreshFlatDecoration)owner.begin(cases.get(0).at(),List.of());
        var inFlight=(FreshFlatDecoration)owner.begin(cases.get(1).at(),List.of());
        checkStart(first,cases.get(0).at(),cases.get(0).initial());checkStart(inFlight,cases.get(1).at(),cases.get(1).initial());
        while(first.nextDecoration()==null)check(first.advance(),"terrain required before first decoration");
        check(!phase.adjusted(),"terrain alone cannot advance phase");check(first.advance()&&phase.adjusted(),"first existing decoration dispatch flips phase");
        checkStart(inFlight,cases.get(1).at(),cases.get(1).initial()); // already-dispatched starts retain their source
        var later=(FreshFlatDecoration)owner.begin(cases.get(2).at(),List.of());
        checkStart(later,cases.get(2).at(),cases.get(2).later());
        var lateControl=(FreshFlatDecoration)owner.begin(cases.get(3).at(),List.of());
        checkStart(lateControl,cases.get(3).at(),cases.get(3).later());
        var root=Files.createTempDirectory("flat-layer-lifecycle");
        try{
            var old=physical(first,cases.get(0),false,root);var laterDoc=physical(later,cases.get(2),true,root);
            check(!Arrays.equals(old.bytes(),laterDoc.bytes()),"independent physical cuts");
            var renewed=StockWorldGeneration.open(config(false),"minecraft:overworld",surfaces,null,dir.resolve("features.gz"),assets);
            check(!((FreshFlatDecoration.LayerPhase)field(renewed,"flatLayerPhase")).adjusted(),"independent scheduler lifetime starts fresh");
            var retainedGuard=(FreshFlatDecoration)renewed.begin(cases.get(3).at(),List.of(old));
            check(field(retainedGuard,"phase")==null,"retained inputs keep the unchanged adjusted owner");
            var other=StockWorldGeneration.open(config(true),"minecraft:overworld",surfaces,null,dir.resolve("features.gz"),assets);
            check(field(other,"flatLayerPhase")==null,"nonproved extra feature setting unchanged");
            System.out.println("native flat initial/later: "+startsBefore+"/"+startsAfter+" scheduler dispatches, 8 starts with "+pieces+" native pieces, 196608 terrain states/1024 heights, two actual cold FULLs "+old.bytes().length+"/"+laterDoc.bytes().length+" bytes");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

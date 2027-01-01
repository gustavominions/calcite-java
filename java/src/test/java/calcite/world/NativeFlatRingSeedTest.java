package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import java.lang.reflect.Field;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual flat Worker ring/ordinary seed separation, on the existing Java
 * cohort's real StructureStarts owner and two cold physical starts. */
public final class NativeFlatRingSeedTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void eq(Object expected,Object actual,String label){
        if(!expected.equals(actual))throw new AssertionError(label+": expected "+expected+" actual "+actual);
    }
    private static Object field(Object owner,String name)throws Exception{
        Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);
    }
    private static ChunkPos pos(ByteBuffer in){return new ChunkPos(in.getInt(),in.getInt());}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(NativeFlatRingSeedTest.class.getResourceAsStream("native-flat-ring-seed.bin.gz")))){raw=in.readAllBytes();}
        var buffer=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        Path dir=Path.of(path);
        var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var assets=StructureAssets.open(dir.resolve("structures.json.gz"),bundle);
        var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));
        var held=new StockWorldGeneration.Structures(assets,JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var selected=Set.of("minecraft:strongholds","minecraft:villages");
        var config=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                new FlatWorldSettings.Layer(2,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),
                "minecraft:plains",List.of("minecraft:strongholds","minecraft:villages"),false,false);
        var level=new NoiseTerrain.Level(-64,384);
        var fixed=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        int count=0,pieces=0,spreads=0;
        Path root=Files.createTempDirectory("native-flat-ring-seed");
        try{
            List<ChunkPos> prior=null,priorSpreads=null;CompoundTag priorStart=null;
            for(long seed:new long[]{42,-43}){
                int n=buffer.getInt();eq(128,n,"native ring extent");
                var expected=new ArrayList<ChunkPos>(n);for(int i=0;i<n;i++)expected.add(pos(buffer));
                var at=expected.getFirst();
                var cohort=FreshFlatDecoration.withStructures(at,seed,level,config,surfaces,dir.resolve("features.gz"),held);
                // Observe the actual cohort's owner, without executing unsupported
                // feature placement or weakening the current terrain admission.
                var starts=(StructureStarts)field(cohort,"starts");
                var owner=(StructurePlacements)field(starts,"placement");
                eq(selected,Set.copyOf(owner.eligible().stream().map(StructurePlacements.Entry::name).toList()),"flat selected sets");
                var entry=owner.concentricSets().getFirst();
                eq("minecraft:strongholds",entry.name(),"flat ring set");
                cohort.stageCpuRings();
                for(int i=0;i<n;i++)check(cohort.hasPendingStage()&&cohort.nextDecoration()==null&&cohort.advance(),"missing staged ring "+i);
                check(((Integer)field(cohort,"terrainNext"))==0,"ring search advanced terrain");
                check(((Map<?,?>)field(owner,"ringLocations")).containsKey(entry.name()),"ring list not ready at last search");
                var positions=owner.ringPositions(entry);
                eq(expected,positions,"actual seed "+seed+" flat rings");count+=n;
                if(prior!=null)eq(prior,positions,"flat ring seed independent of world seed");prior=positions;
                var normal=new StructurePlacements(assets,"minecraft:overworld",seed,fixed,new ChunkPos(0,0),selected);
                check(!normal.ringPositions(normal.concentricSets().getFirst()).equals(positions),"normal ring seed remains world seed");
                byte[] tag=new byte[buffer.getInt()];buffer.get(tag);
                var nativeStart=(CompoundTag)NbtCodec.readNamed(tag,NbtCodec.DEFAULT_LIMITS).tag();
                var start=starts.startsAt(at.x(),at.z()).stream().filter(s->s.id().equals("minecraft:stronghold")).findFirst().orElseThrow();
                eq(nativeStart,start.tag(),"actual native flat start "+seed);pieces+=start.pieces().size();
                if(priorStart!=null)check(!priorStart.equals(nativeStart),"piece RNG still world seeded");priorStart=nativeStart;
                var startsTag=new CompoundTag(Map.of("starts",StructureStarts.keyedTags(List.of(start)),"References",new CompoundTag(Map.of())));
                var doc=ChunkNbtDocument.createStructureStarts(at,-4,24,startsTag);
                Path folder=Files.createDirectory(root.resolve(Long.toString(seed)));
                try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
                try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                    var cold=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                    check(Arrays.equals(doc.bytes(),cold.bytes()),"physical cold starts bytes");
                    eq(nativeStart,((CompoundTag)((CompoundTag)cold.tag().children().get("structures")).children().get("starts")).children().get("minecraft:stronghold"),"cold native flat start");
                }
                var village=owner.eligible().stream().filter(e->e.name().equals("minecraft:villages")).findFirst().orElseThrow();
                var actualSpreads=new ArrayList<ChunkPos>();
                for(var cell:List.of(new ChunkPos(0,0),new ChunkPos(-1,-1),new ChunkPos(100,-100),new ChunkPos(-321,257),new ChunkPos(13,-7))){
                    var nativeSpread=pos(buffer);
                    eq(nativeSpread,StructurePlacements.potential(seed,(StructurePlacements.RandomSpread)village.placement(),cell.x(),cell.z()),"native world-seeded spread "+seed+" "+cell);
                    check(owner.canStart(village,nativeSpread.x(),nativeSpread.z()),"actual village placement keeps world seed");
                    actualSpreads.add(nativeSpread);spreads++;
                }
                if(priorSpreads!=null)check(!priorSpreads.equals(actualSpreads),"ordinary spread depends on world seed");priorSpreads=actualSpreads;
            }
            check(!buffer.hasRemaining()&&count==256&&spreads==10&&pieces>0,"native flat source extent");
            System.out.println("native flat ring seed: "+count+" ordered positions, "+spreads+" ordinary world-spread decisions, "+pieces+" native pieces, two physical cold STRUCTURE_STARTS saves");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

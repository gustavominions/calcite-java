package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmPartialChunksTest {
    static final String NAME="local:end",TYPE="minecraft:the_end",GEN="minecraft:end";
    static final ChunkPos CENTER=new ChunkPos(100,100);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),
            "dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));}
    private static Path create(Path root,long seed)throws IOException{
        Path folder=root.resolve("dimensions/local/end");
        for(String name:List.of("region","entities","poi"))Files.createDirectories(folder.resolve(name));
        Files.createFile(folder.resolve("calcite-world-managed"));
        try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){
            out.write(NbtCodec.writeNamed(new Named("",descriptor(seed))));
        }
        return folder;
    }
    private static Map<ChunkPos,byte[]> read(Path folder)throws IOException{
        var rows=new LinkedHashMap<ChunkPos,byte[]>();
        try(var file=AnvilRegionFile.openReadOnly(folder.resolve("region"),CENTER.regionX(),CENTER.regionZ())){
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                var at=new ChunkPos(CENTER.x()+dx,CENTER.z()+dz);rows.put(at,file.read(at).orElseThrow());
            }
        }
        return rows;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-partial-chunks"),root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            Path folder=create(root,5);byte[] original;
            // Independent uninterrupted generation with the same actual realm owner.
            try(var save=SavedWorldStart.open(root)){
                var source=save.prepareManagedRealm("local",NAME,descriptor(5),SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
                var generator=source.generation();var task=generator.begin(CENTER);
                while(task.advance()){}
                var columns=task.take().orElseThrow();
                original=FreshStockLighting.finishStorage(CENTER,columns,generator.sky(),SavedChunkTicks.WORLDGEN,
                        save.metadata().time(),GeneratedBlockRegistry.stock()).document().bytes();
            }
            String[] stage={"--stage-managed-chunk",root.toString(),NAME,TYPE,GEN,"5",assets.toString(),"100","100"};
            String[] finish=stage.clone();finish[0]="--finish-managed-chunk";
            check(ServerMain.run(stage)==0,"actual managed stage CLI");
            var partial=read(folder);
            for(byte[] bytes:partial.values()){
                var doc=ChunkNbtDocument.read(bytes);
                check(doc.status().orElseThrow().equals("minecraft:initialize_light")&&
                        new ByteTag((byte)0).equals(doc.tag().children().get("isLightOn")),"unlit actual stage");
                check(doc.sections().stream().allMatch(s->s.palette(RuntimePalette.Kind.NOISE_BIOMES,VanillaWorldRegistries.v26_4_1().biomes()).isPresent()),
                        "actual generated quart palette retained");
            }
            // A foreign write to one dependency invalidates the exact receipt.
            var region=folder.resolve("region");
            Path mca=region.resolve("r."+CENTER.regionX()+"."+CENTER.regionZ()+".mca");
            byte[] originalRegion=Files.readAllBytes(mca);
            var neighbor=new ChunkPos(CENTER.x()-1,CENTER.z());
            try(var file=AnvilRegionFile.open(region,CENTER.regionX(),CENTER.regionZ(),true)){
                var doc=ChunkNbtDocument.read(partial.get(neighbor));
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("foreign",new IntTag(1));
                doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,2);
            }
            byte[] altered=Files.readAllBytes(mca);
            check(ServerMain.run(finish)!=0&&Arrays.equals(altered,Files.readAllBytes(mca)),"stale dependency receipt mutated physical region");
            Files.write(mca,originalRegion);
            // Cold reopen: no generator advance; only retained nine physical columns feed the light phase.
            check(ServerMain.run(finish)==0,"actual managed FULL CLI");
            var full=read(folder);
            check(Arrays.equals(original,full.get(CENTER)),"resumed physical FULL differs from independent uninterrupted generation");
            for(var pos:partial.keySet())if(!pos.equals(CENTER))check(Arrays.equals(partial.get(pos),full.get(pos)),"neighbor mutated");
            check(ServerMain.run(stage)!=0&&ServerMain.run(finish)!=0,"old stage receipt cannot overwrite FULL");
            var after=read(folder);for(var pos:full.keySet())check(Arrays.equals(full.get(pos),after.get(pos)),"refused stale operation changed region");
            try(var entities=Files.list(folder.resolve("entities"));var poi=Files.list(folder.resolve("poi"))){check(entities.findAny().isEmpty()&&poi.findAny().isEmpty(),"no fabricated sidecar");}
            System.out.println("managed half-made physical End: nine INITIALIZE_LIGHT columns, one exact uninterrupted FULL and eight untouched rows; stale stage refused");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

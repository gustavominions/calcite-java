package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.pack.ServerDataPacks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.RetainedStockScatteredTest.*;
import static calcite.world.RetainedVillageGapsTest.outerFullTemplate;

/** Actual native selected authored camp pieces read with deliberately stale BBs. */
public final class NativeStockCampLoadedBoundsTest {
    private static final String DIM="minecraft:overworld";
    private record Row(long seed,ChunkPos at,String id,CompoundTag before,CompoundTag after){}
    private static Tag tag(ByteBuffer in)throws Exception{
        byte[] b=new byte[in.getInt()];in.get(b);return NbtCodec.readNetwork(b);
    }
    private static CompoundTag compound(Tag t){return (CompoundTag)t;}
    private static CompoundTag starts(CompoundTag t){return compound(t.children().get("starts"));}
    private static CompoundTag start(Row row){return compound(starts(row.before).children().get(row.id));}
    private static List<Tag> pieces(CompoundTag start){return ((ListTag)start.children().get("Children")).elements();}
    private static CompoundTag replace(CompoundTag t,String key,Tag v){
        var m=new LinkedHashMap<>(t.children());m.put(key,v);return new CompoundTag(m);
    }
    private static CompoundTag altered(Row row,int index,String key,Tag v){
        var children=new ArrayList<>(pieces(start(row)));
        children.set(index,replace(compound(children.get(index)),key,v));
        return replace(row.before,"starts",replace(starts(row.before),row.id,replace(start(row),"Children",new ListTag(10,children))));
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");
        if(args.length>1)throw new IllegalArgumentException("optional raw native transcript");
        byte[] raw;
        if(args.length==1)raw=Files.readAllBytes(Path.of(args[0]));
        else try(var zip=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockCampLoadedBoundsTest.class.getResourceAsStream("stock-camp-loaded-bounds-native.bin.gz")))){raw=zip.readAllBytes();}
        check(sha(raw).equals("9ceb972437478798faccb17d4c595d2e8befcd0330f18f962f83000f3b39b588"),"native stale BB receipt");
        var input=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);var rows=new ArrayList<Row>();
        while(input.hasRemaining())rows.add(new Row(input.getLong(),new ChunkPos(input.getInt(),input.getInt()),
                ((StringTag)tag(input)).value(),compound(tag(input)),compound(tag(input))));
        check(rows.size()==30&&rows.stream().map(Row::id).distinct().count()==15&&rows.stream().map(Row::seed).distinct().count()==2,"actual stock camp lane");
        Path dir=Path.of(env);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carver=CarverAssets.open(dir.resolve("carvers.json.gz"));var facts=dir.resolve("features.gz");
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var catalog=assets.assets().savedCampCatalog();
        check(catalog!=null&&catalog.elements().size()==57&&catalog.connectorPools().size()==297,"actual stock authored source projection");
        var root=Files.createTempDirectory("stock-camp-loaded-bounds");
        try{
            SavedWorldStartTest.setUp(root);settings(root,42,"minecraft:plains");
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            SavedTemplateGeometry geometry;
            try(var owner=SavedWorldStart.open(root)){geometry=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));}
            var stockFacts=FeatureFacts.open(facts);int count=0,features=0,physical=0;long bytes=0;
            for(var row:rows){
                String biome="minecraft:"+row.id.substring("minecraft:abandoned_camp_".length());
                var before=with(outerFullTemplate(row.at,biome),"structures",row.before);
                var loaded=SavedTemplateStarts.reload(before,geometry,OptionalLong.of(42));
                check(row.after.equals(loaded.tag().children().get("structures")),"native authored camp BB "+row.id+"/"+row.seed);
                var verified=compound(starts(row.after).children().get(row.id));
                check(SavedTemplateStarts.exactStockJigsawStart(row.id,row.at,verified,geometry,assets.templates(),stockFacts).isPresent(),"strict native saved camp "+row.id);
                for(var child:pieces(verified)){
                    var p=compound(child);int[] b=((IntArrayTag)p.children().get("BB")).value();
                    check(geometry.index(loaded).contains(row.id,b[0],b[1],b[2],true)&&geometry.index(loaded).contains(row.id,b[3],b[4],b[5],true),"native corrected geometry");
                    String type=SavedStructureIndex.text(compound(p.children().get("pool_element")).children(),"element_type");
                    if(type.equals("minecraft:feature_pool_element"))features++;
                    count++;
                }
                var neighbor=new ChunkPos(row.at.x()+1,row.at.z());var other=outerFullTemplate(neighbor,biome);
                write(folder,other);write(folder,before);
                byte[] complete,packet;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());
                    var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);var storage=disk(owner,gen);
                    var got=storage.load(row.at).orElseThrow();
                    check(row.after.equals(got.document().tag().children().get("structures")),"actual saved native corrected BB");
                    check(Arrays.equals(read(folder,row.at),before.bytes()),"read wrote persisted camp");
                    var updated=with(got.document(),"InhabitedTime",new LongTag(1+physical));
                    storage.save(row.at,got.document(),updated,new AtomicBoolean(true));
                    complete=updated.bytes();packet=got.packet().encode();
                    check(Arrays.equals(read(folder,row.at),complete),"actual full save");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var got=disk(owner,gen).load(row.at).orElseThrow();
                    check(Arrays.equals(got.document().bytes(),complete)&&Arrays.equals(got.packet().encode(),packet),"cold exact corrected camp packet");
                }
                check(Arrays.equals(read(folder,neighbor),other.bytes()),"unrelated physical slot");
                physical++;bytes+=complete.length;
            }
            var first=rows.getFirst();var base=with(outerFullTemplate(first.at,"minecraft:plains"),"structures",first.before);
            var rootPiece=compound(pieces(start(first)).getFirst());var element=compound(rootPiece.children().get("pool_element"));
            // Different actual stock camp family, unavailable template, noncanonical metadata or wrong processor.
            var foreign=compound(pieces(start(rows.get(1))).getFirst()).children().get("pool_element");
            for(var rootTag:List.of(altered(first,0,"pool_element",foreign),
                    altered(first,0,"pool_element",replace(element,"location",new StringTag("minecraft:abandoned_camp/missing_template_control"))),
                    altered(first,0,"pool_element",replace(element,"processors",new StringTag("minecraft:missing_processor_control"))),
                    altered(first,0,"UnownedMetadata",new StringTag("preserve")))){
                var rejected=with(base,"structures",rootTag);
                check(SavedTemplateStarts.reload(rejected,geometry,OptionalLong.of(42))==rejected,"foreign/ambiguous camp normalization");
            }
            // A real selected feature from another camp's tree pool is not
            // a valid inferred replacement for this selected template.
            var dappled=rows.stream().filter(r->r.id.endsWith("dappled_forest")&&pieces(start(r)).size()>2).findFirst().orElseThrow();
            var taiga=rows.stream().filter(r->r.id.endsWith("camp_taiga")&&pieces(start(r)).size()>2).findFirst().orElseThrow();
            var wrongFeature=compound(pieces(start(taiga)).get(2)).children().get("pool_element");
            var mismatch=with(outerFullTemplate(dappled.at,"minecraft:dappled_forest"),"structures",altered(dappled,2,"pool_element",wrongFeature));
            check(SavedTemplateStarts.reload(mismatch,geometry,OptionalLong.of(42))==mismatch,"unreachable authored tree pool");
            try(var owner=SavedWorldStart.open(root)){
                var unbound=new SavedTemplateGeometry(StructureAssets.open(dir.resolve("structures.json.gz")),owner.dataPacks(),root.resolve("generated"));
                check(SavedTemplateStarts.reload(base,unbound,OptionalLong.of(42))==base,"unbound authored catalog");
            }
            // A genuine generated template override must remain refused
            // even if its content is exactly the original official entry.
            String location=((StringTag)element.children().get("location")).value().substring(10);
            var generated=root.resolve("generated/minecraft/structure/"+location+".nbt");
            Files.createDirectories(generated.getParent());
            boolean copied=false;
            try(var jar=bundle.worldEntries()){
                for(var e=jar.getNextEntry();e!=null;e=jar.getNextEntry())if(e.getName().equals("data/minecraft/structure/"+location+".nbt")){
                    Files.write(generated,jar.readAllBytes());copied=true;break;
                }
            }
            check(copied,"actual generated override template");
            check(SavedTemplateStarts.reload(base,geometry,OptionalLong.of(42))==base,"generated override normalized");
            Files.delete(generated);
            var pack=root.resolve("datapacks/override");
            Files.createDirectories(pack.resolve("data/minecraft/structure/"+location).getParent());
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"override\",\"min_format\":121,\"max_format\":121}}");
            Files.write(pack.resolve("data/minecraft/structure/"+location+".nbt"),new byte[]{1});
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/override"),List.of())),LevelData.VANILLA_FEATURES);
            var overridden=new SavedTemplateGeometry(assets.assets(),packs,root.resolve("generated"));
            check(SavedTemplateStarts.reload(base,overridden,OptionalLong.of(42))==base,"selected pack normalized");
            check(count==68&&features==8&&physical==30,"native exact source coverage");
            System.out.printf("15 authored camp families, 57 pools/297 connector maps, %d real native BBs incl %d named feature points, %d FULL saves/cold packets/%d untouched neighbors, %d named bytes; native SHA %s%n",
                    count,features,physical,physical,bytes,sha(raw));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

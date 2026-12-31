package calcite.world;

import calcite.pack.ServerDataPacks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.RetainedStockScatteredTest.*;
import static calcite.world.RetainedVillageGapsTest.outerFullTemplate;

/** Native stock registry and real ordinary saved starts, through the actual FULL read/save owner. */
public final class NativeStockSavedStartCatalogTest {
    private static final String DIM="minecraft:overworld";
    private static final long SEED=20261110;
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private record Row(ChunkPos at,String id,CompoundTag before,CompoundTag after,boolean camp){}
    private static Tag tag(ByteBuffer in)throws Exception{
        var data=new byte[in.getInt()];in.get(data);return NbtCodec.readNetwork(data);
    }
    private static CompoundTag fields(Tag value){return (CompoundTag)value;}
    private static CompoundTag starts(CompoundTag structures){return fields(structures.children().get("starts"));}
    private static List<Tag> pieces(CompoundTag start){return ((ListTag)start.children().get("Children")).elements();}
    private static CompoundTag replace(CompoundTag tag,String key,Tag value){
        var map=new LinkedHashMap<>(tag.children());map.put(key,value);return new CompoundTag(map);
    }
    private static Tag missingTemplate(Tag raw){
        if(!(raw instanceof CompoundTag e))return raw;
        var type=e.children().get("element_type");
        if(Set.of(new StringTag("minecraft:single_pool_element"),new StringTag("minecraft:legacy_single_pool_element")).contains(type))
            return replace(e,"location",new StringTag("minecraft:abandoned_camp/nonexistent_stock_template_control"));
        if(e.children().get("elements") instanceof ListTag list){
            var children=new ArrayList<>(list.elements());
            for(int i=0;i<children.size();i++){
                Tag child=children.get(i),missing=missingTemplate(child);
                if(missing!=child){children.set(i,missing);return replace(e,"elements",new ListTag(list.elementType(),children));}
            }
        }
        return raw;
    }
    private static int geometry(ChunkNbtDocument doc,CompoundTag expected,String id,SavedTemplateGeometry geometry){
        var index=geometry.index(doc);
        var all=starts(expected);
        check(index.startNames().equals(all.children().keySet()),"cold actual loaded stock names "+id);
        check(new HashSet<>(index.referenceNames()).equals(fields(expected.children().get("References")).children().keySet()),"native stock ref names "+id);
        if(all.children().isEmpty())return 0;
        var children=pieces(fields(all.children().get(id)));
        for(var raw:children){
            int[] b=((IntArrayTag)fields(raw).children().get("BB")).value();
            check(index.contains(id,b[0],b[1],b[2],true)&&index.contains(id,b[3],b[4],b[5],true),"native loaded piece geometry "+id);
        }
        if(id.startsWith("minecraft:abandoned_camp_")){
            var key=doc.position().pack();
            check(index.references(id).equals(List.of(key)),"actual native self reference "+id);
        }
        return children.size();
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");
        if(args.length>1)throw new IllegalArgumentException("optional fresh native transcript");
        byte[] raw;
        if(args.length==1)raw=Files.readAllBytes(Path.of(args[0]));
        else try(var z=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockSavedStartCatalogTest.class.getResourceAsStream("stock-saved-start-catalog-native.bin.gz")))){raw=z.readAllBytes();}
        check(sha(raw).equals("1d9d6920279d54e8e613dd7aeb2153a8659d4119cece1884403523708c4de63c"),"native source receipt identity");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int names=in.getInt();check(names==52,"actual stock structure registry");
        var ids=new HashSet<String>();
        for(int i=0;i<names;i++){
            String id=((StringTag)tag(in)).value();
            check(ids.add(id)&&id.equals(SavedStructureIndex.stock(id))&&id.equals(SavedStructureIndex.stock(id.substring(10))),"stock registry member "+id);
        }
        check(SavedStructureIndex.stock("minecraft:abandoned_camp_unknown")==null&&SavedStructureIndex.stock("foreign:village_plains")==null,"foreign registry name");
        var rows=new ArrayList<Row>();var camps=new HashSet<String>();
        for(int i=0;i<18;i++){
            var at=new ChunkPos(in.getInt(),in.getInt());String id=((StringTag)tag(in)).value();
            var structure=fields(tag(in));check(id.startsWith("minecraft:abandoned_camp_")&&camps.add(id),"actual camp family");
            rows.add(new Row(at,id,structure,structure,true));
        }
        for(int i=0;i<3;i++){
            var at=new ChunkPos(in.getInt(),in.getInt());String id=((StringTag)tag(in)).value();
            rows.add(new Row(at,id,fields(tag(in)),fields(tag(in)),false));
        }
        check(!in.hasRemaining(),"native catalog trailer");
        Path dir=Path.of(env);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carver=CarverAssets.open(dir.resolve("carvers.json.gz"));var facts=dir.resolve("features.gz");
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        check(ids.equals(Set.copyOf(assets.assets().registryOrder()))&&ids.stream().filter(x->x.startsWith("minecraft:abandoned_camp_")).count()==18,"actual Java/native pinned registry");
        var root=Files.createTempDirectory("actual-stock-start-catalog");
        try{
            SavedWorldStartTest.setUp(root);settings(root,SEED,"minecraft:plains");
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));}
            var stockFacts=FeatureFacts.open(facts);int campPieces=0,retained=0,deleted=0,cold=0,neighbors=0;
            long fullBytes=0;
            for(var row:rows){
                String biome=row.camp?"minecraft:"+row.id.substring("minecraft:abandoned_camp_".length()):"minecraft:plains";
                var original=with(outerFullTemplate(row.at,biome),"structures",row.before);
                var expected=SavedTemplateStarts.reload(original,geom,OptionalLong.of(SEED));
                check(row.after.equals(expected.tag().children().get("structures")),"exact native loaded structure NBT "+row.id);
                int actualPieces=geometry(expected,row.after,row.id,geom);
                if(row.camp){
                    campPieces+=actualPieces;
                    var canonical=fields(starts(row.after).children().get(row.id));
                    check(SavedTemplateStarts.exactStockJigsawStart(row.id,row.at,canonical,geom,assets.templates(),stockFacts).isPresent(),"complete actual camp loader "+row.id);
                }else if(actualPieces==0)deleted++;else retained+=actualPieces;

                // One genuine neighboring FULL source must remain byte-identical.
                var neighbor=new ChunkPos(row.at.x()+1,row.at.z());
                var neighborBody=outerFullTemplate(neighbor,biome);
                write(folder,neighborBody);write(folder,original);
                byte[] saved,packet;var permitted=new AtomicBoolean(true);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());
                    var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var storage=disk(owner,gen);
                    var full=storage.load(row.at).orElseThrow();
                    check(row.after.equals(full.document().tag().children().get("structures")),"ordinary FULL saved-start loader "+row.id);
                    check(Arrays.equals(read(folder,row.at),original.bytes()),"read wrote persistent source");
                    var update=with(full.document(),"InhabitedTime",new LongTag(1L+cold));
                    storage.save(row.at,full.document(),update,permitted);
                    saved=update.bytes();packet=full.packet().encode();
                    check(Arrays.equals(read(folder,row.at),saved),"actual exact ordinary FULL save "+row.id);
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());
                    var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var again=disk(owner,gen).load(row.at).orElseThrow();
                    check(Arrays.equals(again.document().bytes(),saved)&&Arrays.equals(again.packet().encode(),packet),"cold FULL and packet "+row.id);
                    geometry(again.document(),row.after,row.id,geom);cold++;fullBytes+=saved.length;
                }
                check(Arrays.equals(read(folder,neighbor),neighborBody.bytes()),"unrelated physical neighbor changed");neighbors++;
                System.out.printf("stock %s %s: %d pieces, %d full bytes, exact cold packet%n",row.id,row.at,actualPieces,saved.length);
            }

            // An unresolved sibling prevents even a certain known rejection
            // from deleting any original physical child.
            var mine=rows.get(18);var original=fields(starts(mine.before).children().get(mine.id));
            var foreign=new ArrayList<>(pieces(original));foreign.add(new CompoundTag(Map.of("id",new StringTag("foreign:unknown_piece"))));
            var unknown=replace(mine.before,"starts",replace(starts(mine.before),mine.id,replace(original,"Children",new ListTag(10,foreign))));
            var source=with(outerFullTemplate(mine.at,"minecraft:plains"),"structures",unknown);
            check(SavedTemplateStarts.reload(source,geom,OptionalLong.of(SEED))==source,"ambiguous foreign sibling discarded");
            var unknownHeader=replace(mine.before,"starts",replace(starts(mine.before),mine.id,
                    replace(original,"PrivateMetadata",new StringTag("retain"))));
            var oddHeader=with(outerFullTemplate(mine.at,"minecraft:plains"),"structures",unknownHeader);
            check(SavedTemplateStarts.reload(oddHeader,geom,OptionalLong.of(SEED))==oddHeader,"unowned start metadata discarded");
            var altered=new ArrayList<>(pieces(original));var invalid=fields(altered.getLast());
            altered.set(altered.size()-1,replace(invalid,"PrivateMetadata",new StringTag("retain")));
            var unknownChild=replace(mine.before,"starts",replace(starts(mine.before),mine.id,replace(original,"Children",new ListTag(10,altered))));
            var oddChild=with(outerFullTemplate(mine.at,"minecraft:plains"),"structures",unknownChild);
            check(SavedTemplateStarts.reload(oddChild,geom,OptionalLong.of(SEED))==oddChild,"unowned rejected child metadata discarded");

            // A missing real stock template is unavailable, not a definite
            // malformed hand-built codec failure.
            var camp=rows.getFirst();var campStart=fields(starts(camp.before).children().get(camp.id));
            var campChildren=new ArrayList<>(pieces(campStart));boolean missing=false;
            for(int i=0;i<campChildren.size();i++){
                var pc=fields(campChildren.get(i));var e=pc.children().get("pool_element");var changedElement=missingTemplate(e);
                if(changedElement!=e){campChildren.set(i,replace(pc,"pool_element",changedElement));missing=true;break;}
            }
            check(missing,"actual absent template control");
            var missingRoot=replace(camp.before,"starts",replace(starts(camp.before),camp.id,replace(campStart,"Children",new ListTag(10,campChildren))));
            var missingSource=with(outerFullTemplate(camp.at,"minecraft:plains"),"structures",missingRoot);
            check(SavedTemplateStarts.reload(missingSource,geom,OptionalLong.of(SEED))==missingSource,"unavailable stock template discarded");
            var pack=root.resolve("datapacks/foreign");
            var path=pack.resolve("data/minecraft/worldgen/structure/mineshaft.json");
            Files.createDirectories(path.getParent());Files.writeString(path,"{}");
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"override\",\"min_format\":121,\"max_format\":121}}");
            var selected=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/foreign"),List.of())),LevelData.VANILLA_FEATURES);
            var unowned=new SavedTemplateGeometry(assets.assets(),selected,root.resolve("generated"));
            var bad=with(outerFullTemplate(mine.at,"minecraft:plains"),"structures",mine.before);
            check(SavedTemplateStarts.reload(bad,unowned,OptionalLong.of(SEED))==bad,"selected pack discard");
            try(var files=Files.walk(pack)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
            // A physical change after native canonical load cannot be
            // overwritten by the now-stale normalized document.
            var physical=with(outerFullTemplate(mine.at,"minecraft:plains"),"structures",mine.before);
            var changed=with(physical,"InhabitedTime",new LongTag(73));
            write(folder,physical);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());
                var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                var storage=disk(owner,gen);var loaded=storage.load(mine.at).orElseThrow().document();
                write(folder,changed);
                try{storage.save(mine.at,loaded,with(loaded,"InhabitedTime",new LongTag(74)),new AtomicBoolean(true));
                    throw new AssertionError("stale normalized source overwrote changed physical record");}
                catch(IOException expectedFailure){}
                check(Arrays.equals(read(folder,mine.at),changed.bytes()),"stale rejected save changed original physical row");
            }
            check(cold==21&&neighbors==21&&deleted==1&&campPieces==37&&retained==160&&fullBytes==123334,"native source coverage");
            System.out.printf("52 verified native registry names, 18 camp starts/%d pieces, %d retained hand-built pieces and %d removed empty start; %d physical FULL saves/cold reopens, %d unchanged neighbors, %d raw saved bytes; native %s%n",
                    campPieces,retained,deleted,cold,neighbors,fullBytes,sha(raw));
        }finally{try(var tree=Files.walk(root)){for(var p:tree.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

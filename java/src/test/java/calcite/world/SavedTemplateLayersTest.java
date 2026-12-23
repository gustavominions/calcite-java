package calcite.world;

import calcite.pack.ServerDataPacks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

public final class SavedTemplateLayersTest {
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if(path==null)StandaloneSkip.missing("stock structure assets");
        var root=Files.createTempDirectory("saved-template-layers");
        try {
            var assets=StructureAssets.open(Path.of(path));
            var pack=root.resolve("datapacks/shapes");
            Files.createDirectories(pack);
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"saved templates\",\"min_format\":121,\"max_format\":121}}");
            String name="village/plains/houses/plains_small_house_1";
            var packed=pack.resolve("data/minecraft/structure/"+name+".nbt");
            template(packed,5,3,9);
            var generated=root.resolve("generated/minecraft/structure/"+name+".nbt");
            template(generated,2,8,4);
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/shapes"),List.of())),LevelData.VANILLA_FEATURES);
            var doc=fixture("minecraft:"+name);
            var loader=new SavedTemplateGeometry(assets,packs,root.resolve("generated"));
            check(loader.index(doc).contains("minecraft:village_plains",11,27,13,true),"generated layer wins");
            check(!loader.index(doc).contains("minecraft:village_plains",12,20,10,true),"generated hides pack");
            check(loader.index(doc)==loader.index(doc),"loaded geometry index reused");
            Files.delete(generated);
            // The cached template is a resource snapshot. A new loader is a resource reload.
            var reloaded=new SavedTemplateGeometry(assets,packs,root.resolve("generated"));
            check(reloaded.index(doc).contains("minecraft:village_plains",14,22,18,true),"pack wins over stock");
            check(!reloaded.index(doc).contains("minecraft:village_plains",15,20,10,true),"pack hides stock");
            Files.write(generated,new byte[]{1,2,3});
            var fallback=new SavedTemplateGeometry(assets,packs,root.resolve("generated"));
            check(fallback.index(doc).contains("minecraft:village_plains",14,22,18,true),"unreadable generated template falls through");
            Files.write(packed,new byte[]{1,2,3});
            packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/shapes"),List.of())),LevelData.VANILLA_FEATURES);
            var invalid=new SavedTemplateGeometry(assets,packs,root.resolve("generated"));
            check(invalid.index(doc).contains("minecraft:village_plains",9,19,9,true)
                    &&!invalid.index(doc).contains("minecraft:village_plains",11,20,10,true),"broken resource produces empty template");
        }finally{
            try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}
        }
        System.out.println("saved-template sizes: generated, pack and stock precedence, malformed fallback and reload cache");
    }

    private static void template(Path file,int x,int y,int z)throws Exception{
        Files.createDirectories(file.getParent());
        try(var out=new GZIPOutputStream(Files.newOutputStream(file))){
            out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1),
                    "size",new ListTag(3,List.of(new IntTag(x),new IntTag(y),new IntTag(z))),
                    "blocks",new ListTag(10,List.of()),"palette",new ListTag(10,List.of()))))));
        }
    }
    private static ChunkNbtDocument fixture(String location){
        var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
                "projection",new StringTag("rigid"),"location",new StringTag(location),"processors",new StringTag("minecraft:empty")));
        var piece=new CompoundTag(Map.of("id",new StringTag("minecraft:jigsaw"),"BB",new IntArrayTag(new int[]{0,0,0,1,1,1}),
                "PosX",new IntTag(10),"PosY",new IntTag(20),"PosZ",new IntTag(10),"rotation",new StringTag("NONE"),
                "pool_element",element));
        var start=new CompoundTag(Map.of("id",new StringTag("minecraft:village_plains"),"Children",new ListTag(10,List.of(piece))));
        var doc=ChunkNbtDocument.createFull(new ChunkPos(0,0),0);
        var fields=new java.util.LinkedHashMap<>(doc.tag().children());
        fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of("minecraft:village_plains",start)))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}

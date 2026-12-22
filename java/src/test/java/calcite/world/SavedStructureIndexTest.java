package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SavedStructureIndexTest {
    private static final String SHAFT="minecraft:mineshaft",OUTPOST="minecraft:pillager_outpost";
    private static final ChunkPos POS=new ChunkPos(2,1);
    private static final String ROOM="{id:MSROOM,BB:[I;42,56,26,34,50,18],GD:0,O:-1,MST:0,Entrances:[]}";
    private static final String SHAFT_START="{id:'Bad Namespace:ignored',Children:["+ROOM+"]}";
    public static void main(String[] args) throws Exception {
        var dir=Files.createTempDirectory("saved-structure-test");
        try {
            var feed=SavedChunkFeed.vanilla(dir,new SavedChunkFeed.Dimension(0,1,false),FreshStockLighting::project);
            String starts="'minecraft:mineshaft':{id:INVALID},mineshaft:"+SHAFT_START+",foo:"+SHAFT_START+",'minecraft:foo':"+SHAFT_START;
            long edge=new ChunkPos(-6,9).pack(),far=new ChunkPos(11,1).pack(),self=POS.pack();
            var original=doc(starts,Map.of("mineshaft",new LongArrayTag(new long[]{self,edge,edge,far}),"foo",new LongArrayTag(new long[]{self})));
            try(var anvil=AnvilRegionFile.open(dir,0,0,false)) {original.writeTo(anvil,AnvilCompression.DEFLATE,7);}
            var path=dir.resolve(POS.regionFilename());
            var before=Files.readAllBytes(path);
            var loaded=feed.readLoaded(POS).orElseThrow().originalDocument();
            var index=loaded.stockStructures();
            assert index.contains(SHAFT,34,50,18,true) && index.contains(SHAFT,42,56,26,false);
            assert !index.contains(SHAFT,33,50,18,false) && !index.contains("minecraft:foo",34,50,18,true);
            assert index.references(SHAFT).size()==2 && index.references(SHAFT).containsAll(List.of(self,edge));
            assert index.references("minecraft:foo").isEmpty();
            assert Arrays.equals(before,Files.readAllBytes(path)) && Arrays.equals(loaded.bytes(),original.bytes());

            var duplicate=doc("mineshaft:"+SHAFT_START+",'minecraft:mineshaft':"+SHAFT_START,Map.of());
            try {feed.fromDocument(duplicate);throw new AssertionError("two loaded aliases passed");}
            catch(IOException fail){assert fail.getCause().getMessage().contains("Multiple entries with same key: "+SHAFT);}
            var bad=doc("mineshaft:{Children:["+ROOM+",{id:'invalid ?'}]}",Map.of());
            assert !feedIndex(bad).contains(SHAFT,34,50,18,true);
            // Missing boxes, unknown pieces and failing door codecs drop the piece, not the start.
            var gaps=doc("mineshaft:{Children:["+ROOM+",{id:mystery,BB:[I;0,0,0,80,80,80]},{id:shcc,BB:[I;0,0,0,80,80,80]},"
                    +"{id:msroom,BB:[I;1,2,3]},{id:msroom,BB:[I;51,50,18,52,56,26]}]}",Map.of());
            var g=feedIndex(gaps);
            assert g.contains(SHAFT,48,50,18,false)&&!g.contains(SHAFT,48,50,18,true);
            assert !g.contains(SHAFT,4,4,4,false);
            String box="BB:[I;0,0,0,4,4,4],rotation:NONE";
            String one="{element_type:single_pool_element,projection:rigid,location:'minecraft:outpost',processors:'minecraft:empty'}";
            String empty="{element_type:empty_pool_element}";
            String list="{element_type:list_pool_element,projection:rigid,elements:["+empty+","+one+"]}";
            assert feedIndex(doc("pillager_outpost:{Children:[{id:'PCP',"+box+",pool_element:"+list+"}]}",Map.of())).contains(OUTPOST,1,1,1,true);
            assert !feedIndex(doc("pillager_outpost:{Children:[{id:jigsaw,"+box+",pool_element:"+empty+"}]}",Map.of())).contains(OUTPOST,1,1,1,true);
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("saved full chunk: aliases, read failures, piece bounds, pool elements, references and original region bytes");
    }
    private static SavedStructureIndex feedIndex(ChunkNbtDocument doc)throws IOException {
        return SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,1,false)).originalDocument().stockStructures();
    }
    private static ChunkNbtDocument doc(String starts,Map<String,Tag> refs) {
        var doc=ChunkNbtDocument.createFull(POS,0);
        var fields=new HashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("structures",new CompoundTag(Map.of("starts",ChunkSidecarNbt.snbt("{"+starts+"}"),"References",new CompoundTag(refs))));
        return doc.withTag(new CompoundTag(fields));
    }
}

package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.util.*;

public final class CustomBlockEntityClientTagTest {
    public static void main(String[] args)throws Exception{
        var name=new StringTag("demo:box");
        var registry=GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(name,new ChunkProperties.CustomState(false,false,false,false,true))));
        var view=StockChunkBlockView.of(registry,Map.of(name,"chest"))
                .withBlockEntities(List.of(new StockBlockEntityView.Type("demo:container",List.of("demo:box"))));
        var pos=new ChunkPos(-2,1);var dim=new SavedChunkFeed.Dimension(0,1,false);
        var folder=Files.createTempDirectory("custom-block-entity-client");
        var doc=ChunkNbtDocument.createFull(pos,0);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        // Explicit override may be any native Tag, including a non-compound; an empty
        // compound is an explicit override, not a request to fall back to saved fields.
        Tag[] client={null,new CompoundTag(Map.of("public",new StringTag("only visible"))),
                new CompoundTag(Map.of()),new StringTag("scalar")};
        var rows=new ArrayList<Tag>();var expected=new ArrayList<Tag>();
        for(int i=0;i<client.length;i++){
            var row=new LinkedHashMap<String,Tag>();
            row.put("id",new StringTag("demo:container"));row.put("x",new IntTag((pos.x()<<4)+i));
            row.put("y",new IntTag(3));row.put("z",new IntTag(pos.z()<<4));row.put("keepPacked",new ByteTag((byte)1));
            row.put("calcite:placed",new ByteTag((byte)1));row.put("saved",new StringTag("durable"));
            if(client[i]!=null)row.put("calcite:client",client[i]);
            var saved=new CompoundTag(row);rows.add(saved);
            Tag want=client[i]==null?new CompoundTag(Map.of("saved",new StringTag("durable"))):client[i];
            expected.add(want);
            require(StockBlockEntityView.customUpdateTag(saved).equals(want),"direct tag "+i);
        }
        fields.put("block_entities",new ListTag(10,rows));doc=doc.withTag(new CompoundTag(fields));
        try{
            try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
            var packet=SavedChunkFeed.forStockClient(folder,dim,view).read(pos).orElseThrow();
            var decoded=ChunkPacket.decode(packet.encode());
            require(decoded.blockEntities().size()==client.length,"custom FULL packet rows");
            for(int i=0;i<client.length;i++){
                var e=decoded.blockEntities().get(i);
                require(e.x()==i&&e.y()==3&&e.z()==0&&e.kind()==1&&e.data().equals(expected.get(i)),"projected wire tag "+i);
            }
            var reopened=SavedChunkFeed.readStored(folder,dim,pos,registry).orElseThrow().document();
            require(reopened.tag().children().get("block_entities").equals(fields.get("block_entities")),"saved fields changed");
        }finally{try(var all=Files.walk(folder)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("4 native custom_update_tag branches, exact FULL wire projection and untouched Anvil fields");
    }
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
}

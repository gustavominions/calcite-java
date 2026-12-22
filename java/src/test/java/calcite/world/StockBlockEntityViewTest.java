package calcite.world;

import calcite.runtime.StockBlockDeltaViewTest;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class StockBlockEntityViewTest {
    private record Vector(byte[] input,byte[] a,byte[] b) {}
    private static Map<String,Vector> nativeRows() throws IOException {
        var rows=new LinkedHashMap<String,Vector>();
        try(var in=StockBlockEntityViewTest.class.getResourceAsStream("stock-block-entity-view-26.4.1.tsv")) {
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(line.startsWith("#"))continue;
                var p=line.split("\t");rows.put(p[0],new Vector(unpack(p[1]),unpack(p[2]),unpack(p[3])));
            }
        }
        return rows;
    }
    private static byte[] unpack(String text)throws IOException {
        try(var gz=new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(text)))) { return gz.readAllBytes(); }
    }
    public static void main(String[] args)throws Exception {
        var facts=new ChunkProperties.CustomState(false,false,false,false,true);
        var box=new StringTag("demo:box");var gears=new StringTag("demo:gears");
        var mixedA=state("a");var mixedB=state("b");
        var names=List.<Tag>of(box,gears,mixedA,mixedB);
        var registry=GeneratedBlockRegistry.withAppendedStates(names.stream().map(n->new GeneratedBlockRegistry.State(n,facts)).toList());
        var declared=List.of(new StockBlockEntityView.Type("demo:container",List.of("demo:box")),
                new StockBlockEntityView.Type("demo:machine",List.of("demo:gears")),
                new StockBlockEntityView.Type("demo:shared",List.of("demo:mixed")),
                new StockBlockEntityView.Type("demo:orphaned",List.of()));
        var noEntities=StockChunkBlockView.of(registry,Map.of(box,"chest",gears,"stone",mixedA,"chest",mixedB,"barrel"));
        var a=noEntities.withBlockEntities(declared);
        var b=a.withStockEntityRemap(Map.of(1,26,26,1));
        try { StockChunkBlockView.of(registry,Map.of(box,"chest")).withBlockEntities(declared);throw new AssertionError("incomplete shown-state table"); }
        catch(IllegalArgumentException expected){}
        try { b.withStockEntityRemap(Map.of(1,70000));throw new AssertionError("non-stock wire target"); } catch(IllegalArgumentException expected){}
        var vectors=nativeRows();
        var full=vectors.get("full");
        var original=ChunkPacket.decode(full.input());
        check(Arrays.equals(a.project(original).encode(),full.a())&&Arrays.equals(b.project(original).encode(),full.b()),"native FULL");
        check(Arrays.equals(original.encode(),full.input()),"source changed");
        for(String key:List.of("type49","type50","type51","type26")) {
            var v=vectors.get(key);
            check(Arrays.equals(a.projectDelta(v.input()),v.a())&&Arrays.equals(b.projectDelta(v.input()),v.b()),"native delta "+key);
        }
        var folder=Files.createTempDirectory("block-entity-view");
        try {
            var pos=new ChunkPos(-2,1);var dim=new SavedChunkFeed.Dimension(0,1,false);
            var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));
            var entries=new ArrayList<Tag>();
            int x=0;
            for(var type:List.of("demo:machine","demo:container","demo:shared","demo:orphaned","minecraft:barrel")) {
                var row=new LinkedHashMap<String,Tag>();
                row.put("id",new StringTag(type));row.put("x",new IntTag((pos.x()<<4)+x++));row.put("y",new IntTag(3));
                row.put("z",new IntTag(pos.z()<<4));row.put("keepPacked",new ByteTag((byte)1));row.put("marker",new ByteTag((byte)42));
                entries.add(new CompoundTag(row));
            }
            fields.put("block_entities",new ListTag(10,entries));doc=doc.withTag(new CompoundTag(fields));
            try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,4);}
            var first=SavedChunkFeed.forStockClient(folder,dim,a).read(pos).orElseThrow();
            var second=SavedChunkFeed.forStockClient(folder,dim,b).read(pos).orElseThrow();
            for(var packet:List.of(first,second)) {
                var e=packet.blockEntities();
                check(e.size()==2&&e.getFirst().x()==1&&e.getFirst().y()==3&&e.getFirst().z()==0,"missing/incorrect position");
                check(e.getFirst().kind()==(packet==first?1:26)&&e.getLast().kind()==(packet==first?26:1),"wrong customer type");
                check(e.getFirst().data().equals(new CompoundTag(Map.of("marker",new ByteTag((byte)42)))),"custom update projection leaked storage keys");
            }
            var reopened=SavedChunkFeed.readStored(folder,dim,pos,registry).orElseThrow().document();
            check(reopened.tag().children().get("block_entities").equals(fields.get("block_entities")),"storage changed");
            for(var view:List.of(a,b)) {
                List<byte[]> inputs=List.of(vectors.get("type50").input(),vectors.get("type49").input(),vectors.get("type51").input(),vectors.get("type26").input());
                List<byte[]> outputs=view==a?List.of(vectors.get("type49").a(),vectors.get("type26").a()):List.of(vectors.get("type49").b(),vectors.get("type26").b());
                StockBlockDeltaViewTest.checkPublication(folder,view,inputs,outputs);
                StockBlockDeltaViewTest.checkPublication(folder,view,List.of(vectors.get("type50").input()),List.of());
            }
        } finally {
            try(var all=Files.walk(folder)){for(var path:all.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("stock block entities: 2 native FULL bodies and 8 native delta results, explicit stock permutation, physical Anvil and 4 live packet-writer groups");
    }
    private static CompoundTag state(String name) {
        return new CompoundTag(Map.of("id",new StringTag("demo:mixed"),"properties",new CompoundTag(Map.of("kind",new StringTag(name)))));
    }
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
}

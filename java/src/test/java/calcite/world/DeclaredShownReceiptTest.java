package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class DeclaredShownReceiptTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos POS=new ChunkPos(0,0);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void reject(Runnable run){try{run.run();throw new AssertionError("invalid shown/approval accepted");}catch(IllegalArgumentException expected){}}
    private static CompoundTag tag(Map<String,Tag> data){return new CompoundTag(data);}
    private static ListTag words(String... values){return new ListTag(8,Arrays.stream(values).map(v->(Tag)new StringTag(v)).toList());}
    private static ListTag states(CompoundTag... rows){return new ListTag(10,List.of(rows));}
    private static CompoundTag when(String property,String value,String shown){
        return tag(Map.of("when",tag(Map.of(property,new StringTag(value))),"shown",new StringTag(shown)));
    }
    private static GeneratedBlockDeclarations.Definition def(String name,Map<String,Tag> fields){
        return new GeneratedBlockDeclarations.Definition(name,tag(fields));
    }
    private static int stock(String name){return STOCK.blockStates().decode(new StringTag(name));}
    private static int stock(String name,String... properties){
        var values=new HashMap<String,Tag>();
        for(int i=0;i<properties.length;i+=2)values.put(properties[i],new StringTag(properties[i+1]));
        return STOCK.blockStates().decode(tag(Map.of("id",new StringTag(name),"properties",tag(values))));
    }
    private static byte[] update(int state){return new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,"block_update")).i64(0).varInt(state).toByteArray();}
    private static byte[] event(int type){return new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,"block_event")).i64(0).u8(2).u8(3).varInt(type).toByteArray();}
    private static void bytes(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("wire differs");}
    public static void main(String[] args)throws Exception{
        var slab=def("probe:slab",Map.of("template",new StringTag("oak_slab"),
                "properties",tag(Map.of("type",words("bottom","top"),"waterlogged",words("false","true"))),
                "default",tag(Map.of("type",new StringTag("top"),"waterlogged",new StringTag("true"))),
                "shown",new StringTag("oak_slab[type=top]"),"states",states(
                        when("type","bottom","oak_slab[type=bottom]"),
                        when("waterlogged","true","oak_slab"))));
        var surface=def("probe:face",Map.of("template",new StringTag("stone"),
                "properties",tag(Map.of("model",words("stone","granite"))),
                "default",tag(Map.of("model",new StringTag("granite"))),
                "shown",new StringTag("stone"),"states",states(when("model","granite","granite"))));
        var lamp=def("probe:lamp",Map.of("template",new StringTag("redstone_lamp"),
                "properties",tag(Map.of("lit",words("false","true"))),
                "default",tag(Map.of("lit",new StringTag("true")))));
        var bound=GeneratedBlockDeclarations.bind(List.of(slab,surface,lamp));
        var reg=bound.registry();var codec=reg.stateCodec();
        int slabType=codec.blockType("probe:slab"),surfaceType=codec.blockType("probe:face"),lampType=codec.blockType("probe:lamp");
        int first=codec.firstState(slabType);
        int[] expected={
                stock("minecraft:oak_slab","type","bottom","waterlogged","false"),
                stock("minecraft:oak_slab","type","bottom","waterlogged","true"),
                stock("minecraft:oak_slab","type","top","waterlogged","false"),
                stock("minecraft:oak_slab","type","top","waterlogged","true"),
                stock("minecraft:stone"),stock("minecraft:granite"),
                stock("minecraft:redstone_lamp","lit","false"),stock("minecraft:redstone_lamp","lit","true")};
        // Expectations are independent stock state IDs, never read from bound.shown
        // to construct the approval receipt. Templates remain the actual facts.
        var approvals=new LinkedHashMap<Tag,Integer>();
        for(int i=0;i<expected.length;i++){
            eq(bound.shown(first+i),expected[i]);approvals.put(codec.encode(first+i),expected[i]);
        }
        eq(bound.template(codec.defaultState(surfaceType)),stock("minecraft:stone"));
        eq(bound.shown(codec.defaultState(surfaceType)),stock("minecraft:granite"));
        eq(bound.shown(codec.defaultState(lampType)),bound.template(codec.defaultState(lampType)));
        reject(()->GeneratedBlockDeclarations.bind(List.of(def("probe:bad_base",Map.of(
                "template",new StringTag("stone"),"shown",new StringTag("stone[missing=true]"),
                "states",states(tag(Map.of("shown",new StringTag("stone")))))))));
        reject(()->GeneratedBlockDeclarations.bind(List.of(def("probe:bad_effective",Map.of(
                "template",new StringTag("stone"),"states",states(tag(Map.of("shown",new StringTag("not_a_known_block")))))))));
        reject(()->GeneratedBlockDeclarations.bind(List.of(def("probe:bad_field",Map.of("shown",new ByteTag((byte)1))))));
        reject(()->StockChunkBlockView.ofApprovedDeclarations(bound,Map.of()));
        var wrong=new LinkedHashMap<>(approvals);wrong.put(codec.encode(codec.defaultState(surfaceType)),stock("minecraft:stone"));
        reject(()->StockChunkBlockView.ofApprovedDeclarations(bound,wrong));
        var alias=new LinkedHashMap<>(approvals);int defaultSlab=codec.defaultState(slabType);
        alias.remove(codec.encode(defaultSlab));alias.put(codec.encodeFull(defaultSlab),bound.shown(defaultSlab));
        reject(()->StockChunkBlockView.ofApprovedDeclarations(bound,alias));
        var view=StockChunkBlockView.ofApprovedDeclarations(bound,approvals);
        for(int i=0;i<expected.length;i++){
            eq(view.clientState(first+i),expected[i]);bytes(view.projectDelta(update(first+i)),update(expected[i]));
        }
        bytes(view.projectDelta(event(surfaceType)),event(STOCK.blockTypeId("minecraft:granite")));

        var world=new WorldChunk(0,1,reg.properties());
        var body=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,codec.size(),first);
        for(int n=0;n<4096;n++)body.set(n,first+n%expected.length);
        world.restoreSection(0,body,null);
        var doc=ChunkNbtDocument.createFull(POS,0);
        var data=new HashMap<String,Tag>(doc.tag().children());data.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(tag(data)).withSection(world.copySectionPalettes(ChunkSectionNbt.create(0),reg.names(),STOCK.biomes()));
        var folder=Files.createTempDirectory("declared-shown");
        try{
            try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
            var dim=new SavedChunkFeed.Dimension(0,1,false);
            var packet=SavedChunkFeed.forStockClient(folder,dim,view).read(POS).orElseThrow();
            var r=new PacketReader(packet.sections());r.i32();eq(r.u8(),4);
            var local=new int[r.varInt()];for(int n=0;n<local.length;n++)local[n]=r.varInt();
            long bits=0;
            for(int n=0;n<4096;n++){
                if(n%16==0)bits=r.i64();
                eq(local[(int)(bits>>>(4*(n%16)))&15],expected[n%expected.length]);
            }
            eq(r.u8(),0);r.varInt();r.finish();
            var stored=SavedChunkFeed.readStored(folder,dim,POS,reg).orElseThrow();
            for(int n=0;n<4096;n++)eq(stored.world().block(n&15,n>>8,(n>>4)&15),first+n%expected.length);
        }finally{try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("declared shown receipt: 8 state values, ordered overrides, independent exact complete approval, 8 deltas, default block event and 4096 physical host/client cells");
    }
}

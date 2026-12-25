package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class DeclaredStockBlockViewTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos POS=new ChunkPos(0,0);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void bytes(byte[] actual,byte[] expected){if(!Arrays.equals(actual,expected))throw new AssertionError("packet bytes differ");}
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static ListTag words(String... values){return new ListTag(8,Arrays.stream(values).map(s->(Tag)new StringTag(s)).toList());}
    private static int state(String name,Map<String,Tag> properties){
        return STOCK.blockStates().decode(tag(Map.of("id",new StringTag(name),"properties",tag(properties))));
    }
    private static int state(String name){return STOCK.blockStates().decode(new StringTag(name));}
    private static int packet(String name){return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);}
    private static byte[] update(int state){
        return new PacketWriter().varInt(packet("block_update")).i64(0).varInt(state).toByteArray();
    }
    private static byte[] event(int type){
        return new PacketWriter().varInt(packet("block_event")).i64(0).u8(2).u8(3).varInt(type).toByteArray();
    }
    public static void main(String[] args)throws Exception {
        var lamp=new GeneratedBlockDeclarations.Definition("probe:lamp",tag(Map.of("template",new StringTag("redstone_lamp"),
                "properties",tag(Map.of("lit",words("false","true"))),"default",tag(Map.of("lit",new StringTag("true"))))));
        var slab=new GeneratedBlockDeclarations.Definition("probe:slab",tag(Map.of("template",new StringTag("oak_slab"),
                "properties",tag(Map.of("type",words("bottom","top"),"waterlogged",words("false","true"))),
                "default",tag(Map.of("type",new StringTag("top"),"waterlogged",new StringTag("true"))))));
        var palette=new GeneratedBlockDeclarations.Definition("probe:palette",tag(Map.of("template",new StringTag("stone"),
                "properties",tag(Map.of("appearance",words("stone","granite"))),
                "default",tag(Map.of("appearance",new StringTag("granite"))))));
        var bound=GeneratedBlockDeclarations.bind(List.of(lamp,slab,palette));
        var registry=bound.registry();var codec=registry.stateCodec();
        int lampType=codec.blockType("probe:lamp"),slabType=codec.blockType("probe:slab"),paletteType=codec.blockType("probe:palette");
        int lampDefault=codec.defaultState(lampType),slabDefault=codec.defaultState(slabType),paletteDefault=codec.defaultState(paletteType);
        int lit=state("minecraft:redstone_lamp",Map.of("lit",new StringTag("true")));
        int wetTop=state("minecraft:oak_slab",Map.of("type",new StringTag("top"),"waterlogged",new StringTag("true")));
        var approved=new HashMap<Tag,String>();
        for(int i=codec.firstState(lampType);i<codec.firstState(slabType);i++)approved.put(codec.encode(i),"redstone_lamp");
        for(int i=codec.firstState(slabType);i<codec.firstState(paletteType);i++)approved.put(codec.encode(i),"oak_slab");
        approved.put(codec.encode(codec.firstState(paletteType)),"stone");
        approved.put(codec.encode(paletteDefault),"granite");
        eq(codec.encode(lampDefault),new StringTag("probe:lamp"));
        eq(codec.encode(slabDefault),new StringTag("probe:slab"));
        // Native ClientFacts.shown matches shared values, even where durable
        // default naming has no properties. The untyped constructor still works.
        var direct=StockChunkBlockView.of(registry,approved);
        eq(direct.clientState(lampDefault),lit);
        eq(direct.clientState(slabDefault),wetTop);
        eq(direct.clientState(lampDefault),bound.template(lampDefault));
        eq(direct.clientState(slabDefault),bound.template(slabDefault));
        var forced=new HashMap<>(approved);forced.put(codec.encode(slabDefault),"oak_slab[waterlogged=false]");
        eq(StockChunkBlockView.of(registry,forced).clientState(slabDefault),
                state("minecraft:oak_slab",Map.of("type",new StringTag("top"),"waterlogged",new StringTag("false"))));
        var missing=new HashMap<>(approved);missing.remove(codec.encode(lampDefault));
        try{StockChunkBlockView.of(registry,missing).clientState(lampDefault);throw new AssertionError("unapproved template used");}
        catch(ProtocolException expected){}
        try{StockChunkBlockView.ofDeclared(bound,missing);throw new AssertionError("incomplete approval accepted");}
        catch(IllegalArgumentException expected){}
        var view=StockChunkBlockView.ofDeclared(bound,approved);
        int graniteType=STOCK.blockTypeId("minecraft:granite");
        eq(view.clientType(paletteType),graniteType); // not the first state's stone type
        bytes(view.projectDelta(update(lampDefault)),update(lit));
        bytes(view.projectDelta(update(slabDefault)),update(wetTop));
        bytes(view.projectDelta(event(paletteType)),event(graniteType));
        var remapped=view.withFallbacks(Map.of(lit,state("minecraft:stone")));
        bytes(remapped.projectDelta(update(lampDefault)),update(state("minecraft:stone")));
        bytes(remapped.projectDelta(event(paletteType)),event(graniteType));
        var tags=ConfigurationPackets.writeTags(List.of(new ConfigurationPackets.RegistryTags("minecraft:block",
                List.of(new ConfigurationPackets.TagIds("probe:mixed",List.of(paletteType,graniteType,lampType,graniteType))))));
        eq(ConfigurationPackets.readTags(view.configurationBlockTags(tags)).getFirst().tags().getFirst().ids(),
                List.of(graniteType,graniteType));
        eq(ConfigurationPackets.readTags(remapped.configurationBlockTags(tags)).getFirst().tags().getFirst().ids(),
                List.of(graniteType));

        var world=new WorldChunk(0,1,registry.properties());
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,codec.size(),lampDefault);
        int[] host={lampDefault,slabDefault,paletteDefault,codec.firstState(lampType)};
        int[] recipient={lit,wetTop,state("minecraft:granite"),state("minecraft:redstone_lamp")};
        for(int i=0;i<4096;i++)states.set(i,host[i%4]);
        world.restoreSection(0,states,null);
        var doc=ChunkNbtDocument.createFull(POS,0);
        var fields=new HashMap<String,Tag>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(tag(fields)).withSection(world.copySectionPalettes(ChunkSectionNbt.create(0),registry.names(),STOCK.biomes()));
        var folder=Files.createTempDirectory("declared-stock-view");
        try {
            try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
            var dim=new SavedChunkFeed.Dimension(0,1,false);
            var packet=SavedChunkFeed.forStockClient(folder,dim,view).read(POS).orElseThrow();
            var r=new PacketReader(packet.sections());r.i32();eq(r.u8(),4);
            var local=new int[r.varInt()];for(int n=0;n<local.length;n++)local[n]=r.varInt();
            long bits=0;
            for(int i=0;i<4096;i++){
                if(i%16==0)bits=r.i64();
                eq(local[(int)(bits>>>(4*(i%16)))&15],recipient[i%4]);
            }
            eq(r.u8(),0);r.varInt();r.finish();
            // The host's decoded physical palette still names the custom states and
            // is not rewritten with the recipient's representations.
            var loaded=SavedChunkFeed.readStored(folder,dim,POS,registry).orElseThrow();
            for(int i=0;i<4096;i++)eq(loaded.world().block(i&15,i>>8,(i>>4)&15),host[i%4]);
        }finally{try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("declared block view: full default property inheritance, explicit complete approval, true type defaults, 4096 host and client cells, deltas/tags");
    }
}

package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.*;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockPlaceTemplateCommandOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int axis(String axis){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bone_block"),"properties",new CompoundTag(Map.of("axis",new StringTag(axis))))));}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list)tag=(CompoundTag)list.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var reg=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-template-command");Path root=temp.resolve("world");
        var expected=new LinkedHashMap<BlockPos,Integer>();
        for(int y=80;y<84;y++){expected.put(new BlockPos(8,y,8),axis("y"));expected.put(new BlockPos(8,y,7),id("air"));}
        expected.put(new BlockPos(8,84,8),id("air"));expected.put(new BlockPos(8,84,7),axis("z"));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(reg);var publications=new LiveBlockPublications();
                try(var owner=LocatorStockWorldFixture.factory(assets,reg,publications,new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        eq(owner.stockTemplateAvailable(),true);
                        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withStockTemplate(StockCommandTree.player(2),2,true)));
                        var place=tree.nodes().get(tree.root()).children().stream().map(tree.nodes()::get)
                                .filter(n->n.kind().equals(new CommandTreePacket.Literal("place"))).findFirst().orElseThrow();
                        eq(place.children().size(),1);var template=tree.nodes().get(place.children().getFirst());
                        eq(template.kind(),new CommandTreePacket.Literal("template"));
                        var argument=(CommandTreePacket.Argument)tree.nodes().get(template.children().getFirst()).kind();
                        eq(argument.suggestion().orElseThrow().kind(),0);
                        eq(tree.nodes().stream().map(CommandTreePacket.Node::kind).filter(k->k instanceof CommandTreePacket.Argument a&&(a.parser()==56||a.parser()==57)).count(),2L);
                        live.replace(new BlockPos(8,80,7),id("stone")).orElseThrow();
                        var source=StockLocalCommandInputTest.player(new Vec3(8.25,80,8.75),30,15);
                        var admins=new ArrayList<byte[]>();
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void notifyAdmins(UUID from,byte[] packet){admins.add(packet);}
                        };
                        String command="place template nether_fossils/fossil_5 8 80 8 clockwise_90 front_back";
                        eq(StockPlaceTemplateCommand.execute(command,1,true,source,owner,access),Optional.empty());
                        eq(key(StockPlaceTemplateCommand.execute(command,2,true,source,owner,access).orElseThrow()),"commands.place.template.success");
                        eq(admins.size(),1);
                        for(var row:expected.entrySet())eq(live.state(row.getKey()).orElseThrow(),row.getValue());
                        eq(key(StockPlaceTemplateCommand.execute("place template nether_fossils/fossil_5 500 80 500",2,true,source,owner,access).orElseThrow()),"argument.pos.unloaded");
                        live.replace(new BlockPos(9,80,8),id("water")).orElseThrow();
                        eq(key(StockPlaceTemplateCommand.execute(command,2,true,source,owner,access).orElseThrow()),"commands.place.template.failed");
                        for(var row:expected.entrySet())eq(live.state(row.getKey()).orElseThrow(),row.getValue());
                        var suggestions=StockTemplateSuggestions.suggestions(new PlayCommandSuggestions.Request(9,"/place template nether_fossils/fossil_5 8 80 8 clockwise_90 "),2,()->true).orElseThrow();
                        eq(suggestions.suggestions(),List.of("front_back","left_right","none"));
                        eq(StockTemplateSuggestions.suggestions(new PlayCommandSuggestions.Request(9,"/place template "),1,()->true),Optional.empty());
                        var names=StockTemplateSuggestions.suggestions(new PlayCommandSuggestions.Request(9,"/place template "),2,()->true).orElseThrow();
                        eq(names.suggestions().size(),30);
                        Files.createDirectory(root.resolve("generated"));eq(owner.stockTemplateAvailable(),false);
                        eq(StockPlaceTemplateCommand.execute(command,2,true,source,owner,access),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,new ChunkPos(0,0)).orElseThrow();
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                for(var row:expected.entrySet()){var p=row.getKey();eq(world.block(p.x(),p.y(),p.z()),row.getValue());}
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}

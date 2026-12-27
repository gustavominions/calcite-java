package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual saved-chunk owner, local setblock, ordinary save/publication, reopened Anvil. */
public final class StockLocalBlockCommandOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos FIRST=new BlockPos(8,64,10),SECOND=new BlockPos(6,64,9),
            EYES=new BlockPos(8,65,11),WORLD_RELATIVE=new BlockPos(8,64,12),
            RESET=new BlockPos(8,64,7),STAIRS=new BlockPos(9,64,14),SUGGESTED=new BlockPos(9,64,8);
    private static final BlockPos CONDITION_SELECTED=new BlockPos(11,64,10),CLONED=new BlockPos(12,64,10),CLONE_SKIPPED=new BlockPos(12,64,11),
            FILTERED=new BlockPos(13,64,10),FILTER_SKIPPED=new BlockPos(14,64,10);
    private static final String STAIR_STATE="minecraft:oak_stairs[facing=north,half=top,shape=straight,waterlogged=false]";
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final SavedChunkTicks TICKS=new SavedChunkTicks(new SavedChunkTicks.Names(){
        public String name(int id){String s=REG.commandText(id);int n=s.indexOf('[');return n<0?s:s.substring(0,n);}
        public int id(String name){return REG.blockStates().decode(new StringTag(name));}
    },new SavedChunkTicks.Names(){
        public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException();};}
        public int id(String name){return switch(name){case "minecraft:water","minecraft:flowing_water"->1;case "minecraft:lava","minecraft:flowing_lava"->2;default->-1;};}
    });
    public static void main(String[] args)throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var facts=StockFluidFacts.open(Path.of(path));
        var root=Files.createTempDirectory("stock-local-block-command");
        try {
            SavedWorldStartTest.setUp(root);
            seed(root);
            var pubs=new LiveBlockPublications();
            var random=new Random(42);
            var spec=new TicketedStockWorld.Spec(DIM,settings(root),TICKS,
                    at->{throw new IOException("fixture unexpectedly generated "+at);},
                    owner->new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),facts,TICKS,
                            name->REG.blockStates().decode(new StringTag(name)),family->family==1||family==2?family:0,
                            1,2,false,true,false,random,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos at,int limit){throw new AssertionError();}
                        public void event(BlockPos at,int type,int data){}
                        public void sound(BlockPos at,String key){}
                        public void blockChanged(BlockPos at){}
                    },pubs.sink(DIM)),
                    2,2,true,1,1,()->false,ignored->{});
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))) {
                // Actual owner opens only Overworld. Completion must not fabricate the
                // other two vanilla dimensions or start any generation.
                if(!StockExecuteCommand.completionDimensions(owner).equals(List.of(DIM)))
                    throw new AssertionError("unexpected dimension suggestion owner");
                var named=calcite.command.StockScalarSuggestions.suggestions(
                        new PlayCommandSuggestions.Request(27,"/execute in "),2,
                        ()->StockExecuteCommand.completionDimensions(owner),
                        ()->{throw new AssertionError("unrelated registry lookup");}).orElseThrow();
                if(!named.suggestions().equals(List.of(DIM)))throw new AssertionError("owner dimension completion");
                var level=owner.level(DIM);
                var holds=new ArrayList<AutoCloseable>();
                try {
                    // Only already-saved FULL neighbors. The normal generator is forbidden.
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)load(level,new ChunkPos(dx,dz));
                    var live=owner.liveHooks(DIM).orElseThrow().world();
                    var p=StockLocalCommandInputTest.player(new Vec3(8.5,64,8.5),0,0);
                    var q=StockLocalCommandInputTest.player(new Vec3(8.5,64,8.5),90,0);
                    if(live.state(FIRST).orElseThrow()!=0||live.state(SECOND).orElseThrow()!=0)throw new AssertionError("fixture not empty");
                    if(StockWorldCommands.execute("setblock ^ ^ ^2 minecraft:stone",1,true,p,owner).isPresent())
                        throw new AssertionError("permission changed");
                    checkReply(StockWorldCommands.execute("setblock ^ ^ ^2 minecraft:stone",2,true,p,owner).orElseThrow());
                    checkReply(StockWorldCommands.execute("setblock ^1 ^ ^2 minecraft:dirt",2,true,q,owner).orElseThrow());
                    // An anchored nested command carries local eye lift only. Relative world
                    // coordinates still use feet; positioned resets the anchor.
                    var dispatcher=(StockExecuteCommand.Dispatcher)(command,source,players)->
                            StockWorldCommands.execute(command,2,true,source,owner);
                    checkReply(StockExecuteCommand.execute("execute anchored eyes run setblock ^ ^ ^3 minecraft:stone",
                            2,true,p,List.of(p),owner,dispatcher).orElseThrow());
                    checkReply(StockExecuteCommand.execute("execute anchored eyes run setblock ~ ~ ~4 minecraft:dirt",
                            2,true,p,List.of(p),owner,dispatcher).orElseThrow());
                    checkReply(StockExecuteCommand.execute("execute anchored eyes positioned ~ ~ ~ run setblock ^ ^ ^-1 minecraft:stone",
                            2,true,p,List.of(p),owner,dispatcher).orElseThrow());
                    // Exercise the nested coordinate suggestion using its actual replacement
                    // span, then dispatch the completed command through the same saved owner.
                    String partial="/execute anchored eyes run setblock 9 64";
                    var coordinate=calcite.command.StockCoordinateSuggestions.suggestions(
                            new PlayCommandSuggestions.Request(29,partial),2).orElseThrow();
                    if(!coordinate.suggestions().equals(List.of("9 64 ~"))
                            ||coordinate.start()+coordinate.length()!=partial.length()
                            ||live.state(SUGGESTED).orElseThrow()!=0)throw new AssertionError("nested coordinate suggestion");
                    String nested=partial.substring(1,coordinate.start())+coordinate.suggestions().getFirst()+" minecraft:dirt";
                    if(StockExecuteCommand.execute(nested,1,true,p,List.of(p),owner,dispatcher).isPresent())
                        throw new AssertionError("permission changed by completion");
                    checkReply(StockExecuteCommand.execute(nested,2,true,p,List.of(p),owner,dispatcher).orElseThrow());
                    if(live.state(SUGGESTED).orElseThrow()!=id("dirt"))throw new AssertionError("coordinate completion not written by owner");
                    // Complete the property's value using the exact packet range, then
                    // execute the admitted block-state command through the real owner.
                    String incomplete="/setblock 9 64 14 oak_stairs[facing=north,half=top,shape=straight,waterlogged=f";
                    var material=calcite.command.StockScalarSuggestions.suggestions(
                            new PlayCommandSuggestions.Request(28,incomplete),2).orElseThrow();
                    if(!material.suggestions().equals(List.of("false","true")))throw new AssertionError("stock state values");
                    String completed=incomplete.substring(1,material.start())+material.suggestions().getFirst()+"]";
                    checkReply(StockWorldCommands.execute(completed,2,true,p,owner).orElseThrow());
                    if(!REG.commandText(live.state(STAIRS).orElseThrow()).equals(STAIR_STATE))
                        throw new AssertionError("suggested state not written by owner");
                    if(live.state(FIRST).orElseThrow()!=id("stone")||live.state(SECOND).orElseThrow()!=id("dirt")
                            ||live.state(EYES).orElseThrow()!=id("stone")||live.state(WORLD_RELATIVE).orElseThrow()!=id("dirt")
                            ||live.state(RESET).orElseThrow()!=id("stone")||live.state(new BlockPos(8,64,11)).orElseThrow()!=0)
                        throw new AssertionError("wrong local-world or eye-anchored block positions");
                    // Exact existing type-only block predicate owner, selected from
                    // native block-name completion without property/tag/NBT expansion.
                    String ifBlock=completeType("/execute if block 8 64 10 sto","minecraft:stone");
                    var ifReply=StockExecuteCommand.execute(ifBlock+" run setblock 11 64 10 dirt",2,true,p,List.of(p),owner,dispatcher).orElseThrow();
                    checkReply(ifReply);
                    String unlessBlock=completeType("/execute unless block 8 64 10 sto","minecraft:stone");
                    var unlessReply=StockExecuteCommand.execute(unlessBlock+" run setblock 11 64 10 stone",2,true,p,List.of(p),owner,dispatcher).orElseThrow();
                    if(!unlessReply.isEmpty()||live.state(CONDITION_SELECTED).orElseThrow()!=id("dirt"))
                        throw new AssertionError("selected block condition did not preserve false branch");
                    for(var target:List.of(CLONED,CLONE_SKIPPED,FILTERED,FILTER_SKIPPED))if(live.state(target).orElseThrow()!=0)
                        throw new AssertionError("type-filter fixture not empty");
                    String clone=completeType("/clone 8 64 10 8 64 11 12 64 10 filtered sto","minecraft:stone");
                    checkTranslation(StockWorldCommands.execute(clone,2,true,p,owner).orElseThrow(),"commands.clone.success");
                    if(live.state(CLONED).orElseThrow()!=id("stone")||live.state(CLONE_SKIPPED).orElseThrow()!=0)
                        throw new AssertionError("projected clone filter source");
                    checkReply(StockWorldCommands.execute("setblock 13 64 10 stone",2,true,p,owner).orElseThrow());
                    checkReply(StockWorldCommands.execute("setblock 14 64 10 dirt",2,true,p,owner).orElseThrow());
                    String fill=completeType("/fill 13 64 10 14 64 10 glass replace sto","minecraft:stone");
                    if(StockWorldCommands.execute(fill,1,true,p,owner).isPresent())throw new AssertionError("type filter permission changed");
                    checkTranslation(StockWorldCommands.execute(fill,2,true,p,owner).orElseThrow(),"commands.fill.success");
                    if(live.state(FILTERED).orElseThrow()!=id("glass")||live.state(FILTER_SKIPPED).orElseThrow()!=id("dirt"))
                        throw new AssertionError("projected fill filter state");
                    if(StockWorldCommands.execute("setblock ^ ~ ^ minecraft:stone",2,true,p,owner).isPresent())
                        throw new AssertionError("mixed local/world accepted");
                    var updates=pubs.drain();
                    if(updates.isEmpty())throw new AssertionError("no owner publication");
                    System.out.println("owner block publications="+updates.size());
                }finally {for(var hold:holds)hold.close();}
            }
            Path region=root.resolve("dimensions/minecraft/overworld/region");
            try(var file=AnvilRegionFile.openReadOnly(region,CENTER.regionX(),CENTER.regionZ())){
                var doc=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
                var states=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
                if(!REG.commandText(states.get(STAIRS.x()&15,STAIRS.y()&15,STAIRS.z()&15)).equals(STAIR_STATE))
                    throw new AssertionError("suggested state not preserved in reopened save");
                if(states.get(FIRST.x()&15,FIRST.y()&15,FIRST.z()&15)!=id("stone")||
                        states.get(SECOND.x()&15,SECOND.y()&15,SECOND.z()&15)!=id("dirt")||
                        states.get(EYES.x()&15,EYES.y()&15,EYES.z()&15)!=id("stone")||
                        states.get(WORLD_RELATIVE.x()&15,WORLD_RELATIVE.y()&15,WORLD_RELATIVE.z()&15)!=id("dirt")||
                        states.get(RESET.x()&15,RESET.y()&15,RESET.z()&15)!=id("stone")
                        ||states.get(SUGGESTED.x()&15,SUGGESTED.y()&15,SUGGESTED.z()&15)!=id("dirt"))
                    throw new AssertionError("local/anchor edits not preserved in reopened save");
                if(states.get(CONDITION_SELECTED.x()&15,CONDITION_SELECTED.y()&15,CONDITION_SELECTED.z()&15)!=id("dirt")||
                        states.get(CLONED.x()&15,CLONED.y()&15,CLONED.z()&15)!=id("stone")||
                        states.get(CLONE_SKIPPED.x()&15,CLONE_SKIPPED.y()&15,CLONE_SKIPPED.z()&15)!=0||
                        states.get(FILTERED.x()&15,FILTERED.y()&15,FILTERED.z()&15)!=id("glass")||
                        states.get(FILTER_SKIPPED.x()&15,FILTER_SKIPPED.y()&15,FILTER_SKIPPED.z()&15)!=id("dirt"))
                    throw new AssertionError("completed block filters not preserved in reopened save");
            }
        }finally {try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("local block commands: seven baseline edits, selected execute/clone/fill type-filter queries and five additional real edits, Anvil reopen");
    }

    static String completeType(String text,String choice){
        var response=calcite.command.StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(28,text),2).orElseThrow();
        if(!response.suggestions().contains(choice))throw new AssertionError("missing block type: "+response);
        return text.substring(1,response.start())+choice+text.substring(response.start()+response.length());
    }
    static void checkTranslation(List<byte[]> packets,String expected)throws Exception{
        if(packets.size()!=1)throw new AssertionError("reply count");
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(!new StringTag(expected).equals(n.children().get("translate")))throw new AssertionError(n);
    }
    static void checkReply(List<byte[]> packets)throws Exception {
        if(packets.size()!=1)throw new AssertionError("reply count");
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(!new StringTag("commands.setblock.success").equals(n.children().get("translate")))throw new AssertionError(n);
    }
    static void load(TicketedStockLevel level,ChunkPos pos)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(pos)){
            level.settleBetweenTicks();level.startWork(pos,true);level.startWork(pos,false);
            if(System.nanoTime()>end)throw new IOException("saved fixture unavailable "+pos);
            Thread.sleep(1);
        }
    }
    static CompoundTag settings(Path root)throws IOException{
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var tag=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            return (CompoundTag)tag.children().get("data");
        }
    }
    static void seed(Path root)throws Exception {
        var sections=new ArrayList<Tag>();
        for(int y=-5;y<=20;y++)
            sections.add(ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0)).tag());
        var chunk=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(chunk.heightWords(kind)));
        Path region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("sections",new ListTag(10,sections));fields.put("Heightmaps",new CompoundTag(heights));
            fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
}

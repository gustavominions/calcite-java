package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** The existing held, ordinary block read owner feeding durable command storage and macro args. */
public final class StockBlockStorageSourceOwnerTest {
    private static final String DIM="minecraft:overworld",ID="fixture:from_block";
    private static final BlockPos SOURCE=new BlockPos(4,80,8),OPAQUE=new BlockPos(8,80,8);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private record Ref(String result,Tag value){}
    private static Map<String,Ref> reference()throws Exception{
        var result=new LinkedHashMap<String,Ref>();
        try(var in=Objects.requireNonNull(StockBlockStorageSourceOwnerTest.class.getResourceAsStream("stock-block-storage-source-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",3);var value=CommandSnbtPrefix.read(f[2],0).orElseThrow();
                eq(value.end(),f[2].length());eq(value.translation(),null);
                result.put(f[0],new Ref(f[1],value.value()));
            }
        }
        return result;
    }
    private static CompoundTag message(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var content=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(content.children().get("extra") instanceof ListTag list&&content.children().get("translate")==null)content=(CompoundTag)list.elements().getFirst();
        return content;
    }
    private static String key(List<byte[]> p)throws Exception{return ((StringTag)message(p).children().get("translate")).value();}
    private static Tag arg(List<byte[]> p,int n)throws Exception{
        return calcite.command.BlockSavedText.unwrap(((ListTag)message(p).children().get("with")).elements().get(n));
    }
    private static void put(Path root,String name,String value)throws Exception{
        var p=root.resolve(name);Files.createDirectories(p.getParent());Files.writeString(p,value);
    }
    private static Optional<List<byte[]>> no(String command)throws java.io.IOException{throw new AssertionError("unowned command "+command);}
    private static String cmd(String tail){return "data modify storage "+ID+" "+tail;}
    private static final class Runner{
        final SavedWorldStart save;final PreparedCohortService.TicketedWorld world;final StockDataCommands storage;
        final PreparedCohortService.Player player;final StockFunctionCommands functions=new StockFunctionCommands();
        final Map<String,Ref> refs;final Path savedFile;int writes,tick;
        Runner(SavedWorldStart save,PreparedCohortService.TicketedWorld world,Path root,Map<String,Ref> refs)throws Exception{
            this.save=save;this.world=world;this.refs=refs;storage=new StockDataCommands(root);storage.bind(save);
            player=StockLocalCommandInputTest.player(new Vec3(4.5,80,8.5),0,0);
            savedFile=root.resolve("data/fixture/command_storage.dat");
        }
        Optional<List<byte[]>> dispatch(String command,int permission,boolean feedback)throws java.io.IOException{
            var macro=functions.execute(command,permission,feedback,world.functions(),
                    (line,level)->dispatch(line,level,false),
                    (target,path)->storage.functionArguments(target,path,player,List.of(player),world));
            if(macro.isPresent())return macro;
            var execute=StockExecuteCommand.execute(command,permission,feedback,player,List.of(player),world,null,storage,null,
                    (nested,p,players)->no(nested));
            if(execute.isPresent())return execute;
            return storage.execute(command,permission,feedback,player,List.of(player),world);
        }
        void state(String label)throws Exception{
            var got=storage.functionArguments("storage "+ID,null,player,List.of(player),world).orElseThrow();
            check(StockStoragePath.logicalEquals(got,refs.get(label).value),label+": "+CommandSnbtPrefix.print(got)+" != "+CommandSnbtPrefix.print(refs.get(label).value));
            // A cold saved namespace reader must see that same committed image, not synthetic data.
            check(StockStoragePath.logicalEquals(save.commandStorageReader().read("fixture","from_block"),got),"owner reader "+label);
        }
        byte[] bytes()throws Exception{return Files.exists(savedFile)?Files.readAllBytes(savedFile):new byte[0];}
        void verify(String label,String command,int expectedWrites)throws Exception{
            Ref ref=refs.get(label);byte[] before=bytes();save.rescueTick(++tick);
            var parsed=StockDataCommands.parseStorageBlockSource(command,2);
            if(parsed.isPresent()&&!label.equals("snapshot")){
                // Same production typed owner, exposing native command result count.
                var r=storage.storageBlockSource(parsed.orElseThrow(),StockCommandPose.player(player),world,true).orElseThrow();
                if(ref.result.matches("[0-9]+")){eq(r.success(),true);eq(r.result(),Integer.valueOf(ref.result));eq(key(r.packets()),"commands.data.storage.modified");}
                else{eq(r.success(),false);eq(r.result(),0);eq(key(r.packets()),ref.result);}
                if(label.equals("bad-slice")){eq(arg(r.packets(),0),new IntTag(-33));eq(arg(r.packets(),1),new IntTag(17));}
            }else{
                var result=dispatch(command,2,true).orElseThrow(()->new AssertionError("refused "+command));
                if(!ref.result.matches("[0-9]+"))eq(key(result),ref.result);
            }
            state(label);
            eq(!Arrays.equals(before,bytes()),expectedWrites>0);writes+=expectedWrites;
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var refs=reference();eq(refs.size(),21);
        Path tmp=Files.createTempDirectory("stock-block-source"),root=tmp.resolve("world"),logs=tmp.resolve("rescue");
        CompoundTag sourceRow,opaque;byte[] finalBytes;
        try{
            StockWorldInitializer.createFlat(root,assets,42);Files.createDirectory(logs);
            Path pack=root.resolve("datapacks/blocksource");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"native block source\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/fixture/function/take.mcfunction","$data modify storage "+ID+" macro set value {id:\"$(id)\",count:$(count)}\n");
            put(pack,"data/fixture/function/whole.mcfunction","$data modify storage "+ID+" meta set value {id:\"$(id)\",x:$(x),items:$(Items)}\n");
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                save.registry(registry);var pubs=new LiveBlockPublications();
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        live.replace(SOURCE,state("chest"));live.replace(OPAQUE,state("barrel"));
                        var chest=new StockStorageMenu(live,List.of(SOURCE),StockStorageMenu.Kind.CHEST,null,true);
                        chest.writeCommandItem(0,stack("diamond",3));chest.writeCommandItem(7,stack("stone",41));
                        live.blockEntityField(OPAQUE,"LootTable",new StringTag("minecraft:chests/simple_dungeon"));
                        sourceRow=live.blockEntity(SOURCE).orElseThrow();opaque=live.blockEntity(OPAQUE).orElseThrow();
                        live.flush();pubs.drain();
                        var r=new Runner(save,owner,root,refs);
                        var view=r.storage.functionArguments("block 4 80 8",null,r.player,List.of(r.player),owner).orElseThrow();
                        check(StockStoragePath.logicalEquals(view,refs.get("view").value),"native full source view");
                        // The actual player dispatch reaches the new block-source parser.
                        check(r.storage.execute(cmd("snapshot set from block 4 80 8"),1,true,r.player,List.of(r.player),owner).isEmpty(),"op1 admitted");
                        r.verify("snapshot",cmd("snapshot set from block 4 80 8"),1);
                        r.verify("itemlist",cmd("itemlist set from block 4 80 8 Items"),1);
                        r.verify("last",cmd("last set from block 4 80 8 Items[].count"),1);
                        r.verify("append",cmd("counts append from block 4 80 8 Items[].count"),1);
                        r.verify("prepend",cmd("counts prepend from block 4 80 8 Items[{Slot:7b}].count"),1);
                        r.verify("insert",cmd("counts insert -2 from block 4 80 8 Items[].count"),1);
                        r.verify("merge",cmd("combined merge from block 4 80 8 Items[]"),1);
                        r.verify("suffix",cmd("strings append string block 4 80 8 Items[].id -5"),1);
                        r.verify("countText",cmd("countText set string block ~ ~ ~ Items[{Slot:7b}].count"),1);
                        r.verify("idTail",cmd("idTail set string block 4 80 8 id 10"),1);
                        r.verify("unchanged",cmd("last set from block 4 80 8 Items[].count"),0);
                        r.verify("missing",cmd("missing set from block 4 80 8 Items[{Slot:99b}]"),0);
                        r.verify("bad-value",cmd("bad set string block 4 80 8 Items"),0);
                        r.verify("bad-slice",cmd("bad set string block 4 80 8 Items[].id -50"),0);
                        r.verify("rows",cmd("rows set value [{n:1},{n:2}]"),1);
                        r.verify("typed","execute positioned 4 80 8 store result storage "+ID+" changed int 1 run "+
                                cmd("rows[].n set from block ~ ~ ~ Items[{Slot:7b}].count"),2);
                        r.verify("invalid","execute store success storage "+ID+" invalid int 1 run "+
                                cmd("bad set from block 5 80 8"),1);
                        // Actual direct player source overload (not just typed terminal).
                        eq(key(r.dispatch(cmd("last set from block 4 80 8 Items[].count"),2,true).orElseThrow()),"commands.data.merge.failed");
                        byte[] before=r.bytes();
                        eq(key(r.dispatch("data modify storage never:unloaded got set from block 10000 80 10000",2,true).orElseThrow()),"argument.pos.unloaded");
                        eq(key(r.dispatch("data modify storage never:missing got set from block 4 80 8 Items[{Slot:99b}]",2,true).orElseThrow()),"arguments.nbtpath.nothing_found");
                        eq(r.dispatch("data modify storage never:opaque got set from block 8 80 8",2,true),Optional.empty());
                        eq(r.storage.execute("data modify storage never:console got set from block 4 80 8",2,true),Optional.empty());
                        check(!Files.exists(root.resolve("data/never/command_storage.dat")),"failed source opened missing target");
                        check(Arrays.equals(before,r.bytes()),"failed source wrote live target");
                        var arg=r.storage.functionArguments("block ~ ~ ~","Items[{Slot:7b}]",r.player,List.of(r.player),owner).orElseThrow();
                        check(StockStoragePath.logicalEquals(arg,refs.get("macro-argument").value),"native exact macro compound");
                        r.verify("macro","function fixture:take with block ~ ~ ~ Items[{Slot:7b}]",1);
                        r.verify("whole","function fixture:whole with block 4 80 8",1);
                        before=r.bytes();
                        var noncompound=r.dispatch("function fixture:take with block 4 80 8 Items",2,true).orElseThrow();
                        eq(key(noncompound),"commands.function.error.argument_not_compound");eq(arg(noncompound,0),new StringTag("LIST"));
                        eq(key(r.dispatch("function fixture:take with block 4 80 8 Items[]",2,true).orElseThrow()),"commands.data.get.multiple");
                        eq(key(r.dispatch("function fixture:take with block 4 80 8 Items[{Slot:99b}]",2,true).orElseThrow()),"arguments.nbtpath.nothing_found");
                        eq(key(r.dispatch("function fixture:take with block 10000 80 10000",2,true).orElseThrow()),"argument.pos.unloaded");
                        eq(key(r.dispatch("function fixture:take with block 5 80 8",2,true).orElseThrow()),"commands.data.block.invalid");
                        eq(key(r.dispatch("function fixture:take with block 8 80 8",2,true).orElseThrow()),"commands.function.error.argument_not_compound");
                        eq(r.dispatch("function fixture:take with block 4 80 8 Items[{Slot:7b}]",1,true),Optional.empty());
                        eq(r.storage.functionArguments("block 4 80 8",null,null,List.of(),owner),Optional.empty());
                        check(Arrays.equals(before,r.bytes()),"macro failure wrote");
                        eq(live.blockEntity(SOURCE).orElseThrow(),sourceRow);eq(live.blockEntity(OPAQUE).orElseThrow(),opaque);
                        eq(pubs.drain(),List.of());
                        eq(r.writes,16);StockStorageLootJournalWitness.verifyKey(logs,r.savedFile,"data/fixture/command_storage.dat",r.writes);
                        finalBytes=r.bytes();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
                eq(rows.size(),2);check(rows.contains(sourceRow)&&rows.contains(opaque),"physical source block rows changed");
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                check(StockStoragePath.logicalEquals(storage.functionArguments("storage "+ID,null,null,List.of()).orElseThrow(),refs.get("whole").value),"cold storage compound");
                check(Arrays.equals(finalBytes,Files.readAllBytes(root.resolve("data/fixture/command_storage.dat"))),"cold raw storage bytes");
            }
            System.out.println("21 native block source/path/value rows, typed count/success, actual two function macros, 16 durable storage journal records; cold same MCA source rows and storage bytes");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

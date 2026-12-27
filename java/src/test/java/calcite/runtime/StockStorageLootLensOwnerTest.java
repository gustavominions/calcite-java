package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.PlayerDigging.Action;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.pack.ServerDataPacks;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockStorageLootLensOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int STONE=state("stone"),GRANITE=state("granite"),DIORITE=state("diorite"),ANDESITE=state("andesite"),TUFF=state("tuff"),
            COBBLE=state("cobblestone"),DEEP=state("deepslate"),BASALT=state("basalt"),BLACKSTONE=state("blackstone"),BRICKS=state("bricks");
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final Vec3 POS=new Vec3(8.5,65,8.5);
    private static final UUID PLAYER=new UUID(0,1);
    private static final AuthoritativeMovement.Snapshot MOTION=motion();
    private static AuthoritativeMovement.Snapshot motion(){
        var zero=new Vec3(0,0,0);var physics=new AuthoritativeMovement.Physics(POS,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,POS,POS,zero,0,0,0,false,0,true,false);
    }
    private static final PreparedCohortService.Player SOURCE=new PreparedCohortService.Player(PLAYER,"Peer",1,DIM,MOTION);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void put(Path root,String name,String text)throws Exception{
        Path file=root.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,text);
    }
    private static String branch(String item,String storage,String path,String fallback,String test){
        String value="{\"type\":\"minecraft:storage\",\"storage\":\""+storage+"\",\"path\":\""+path+"\""+
                (fallback==null?"":",\"fallback\":"+fallback)+"}";
        return "{\"type\":\"minecraft:item\",\"name\":\"minecraft:"+item+"\",\"condition\":{\"type\":\"minecraft:int_value_check\",\"value\":"+value+
                (test==null?"":",\"test\":"+test)+"}}";
    }
    private static String leaf(String item){return "{\"type\":\"minecraft:item\",\"name\":\"minecraft:"+item+"\"}";}
    private static String refLeaf(String item,String predicate,boolean direct){
        String condition=direct?"\""+predicate+"\"":"{\"condition\":\"minecraft:reference\",\"name\":\""+predicate+"\"}";
        return "{\"type\":\"minecraft:item\",\"name\":\"minecraft:"+item+"\",\"condition\":"+condition+"}";
    }
    private static String storagePredicate(String path,int test){
        return "{\"condition\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:storage\",\"storage\":\"lent:box\",\"path\":\""+path+"\"},\"test\":"+test+"}";
    }
    private static String scorePredicate(String target,String test){
        return "{\"condition\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:score\",\"target\":"+target+",\"score\":\"five\",\"fallback\":-1},\"test\":"+test+"}";
    }
    private static String reference(String id){return "{\"condition\":\"minecraft:reference\",\"name\":\""+id+"\"}";}
    private static final String FIXED="{\"type\":\"minecraft:fixed\",\"name\":\"#n\"}";
    private static final PreparedCohortService.CommandAccess BOARD_ACCESS=new PreparedCohortService.CommandAccess(){
        @Override public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError("unexpected give");}
        @Override public void broadcast(List<byte[]> packets){}
    };
    private static void board(StockScoreboardCommands board,String command)throws Exception{
        var output=board.execute(command,4,true,SOURCE,List.of(SOURCE),BOARD_ACCESS).orElseThrow();
        if(output.isEmpty())throw new AssertionError("scoreboard command gave no feedback: "+command);
        String feedback=key(output.getFirst());
        if(!feedback.contains("success")&&!feedback.equals("commands.scoreboard.players.reset.specific.single"))
            throw new AssertionError("scoreboard command failed: "+command+" "+feedback);
    }

    private static String table(String... leaves){
        return "{\"type\":\"minecraft:block\",\"pools\":[{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:alternatives\",\"children\":["+
                String.join(",",leaves)+"]}]}]}";
    }
    private static final String NATIVE=table(branch("emerald","lent:box","v",null,"1"),branch("diamond","lent:box","v",null,"2"),leaf("stick"));
    private static final String RANGE=table(branch("gold_ingot","lent:box","v[]","-2","{\"min\":-2,\"max\":-1}"),leaf("iron_ingot"));
    private static final String OPEN=table(branch("apple","malformed:box","v",null,"{}"),leaf("stick"));
    private static final String BAD=table(branch("emerald","malformed:box","v",null,"1"),leaf("stick"));
    private static String key(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static void set(StockDataCommands storage,String command)throws Exception{
        eq(key(storage.execute(command,4,true).orElseThrow().getFirst()),"commands.data.storage.modified");
    }
    private static void mine(LiveDiggingIngress ingress,BlockPos pos,List<byte[]> out)throws Exception{
        action(ingress,Action.START_DESTROY_BLOCK,pos,out);
        for(int i=0;i<65;i++)ingress.tick(out::add,CENTER::equals);
        action(ingress,Action.STOP_DESTROY_BLOCK,pos,out);
    }
    private static void action(LiveDiggingIngress ingress,Action action,BlockPos pos,List<byte[]> out)throws Exception{
        ingress.receive(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(action.ordinal(),pos.pack(),1,0)),out::add,CENTER::equals);
    }
    private static void checkDrop(LiveDiggingIngress ingress,LivePlayWorld world,LiveItemEntities items,BlockPos pos,int block,String item)throws Exception{
        if(world.state(pos).orElseThrow()!=block)world.replace(pos,block).orElseThrow();
        int before=items.views().size();var out=new ArrayList<byte[]>();
        mine(ingress,pos,out);
        eq(world.state(pos).orElseThrow(),0);eq(items.views().size(),before+1);
        var newDrop=items.views().getLast();
        eq(newDrop.stack().item(),StockItemData.id("minecraft:"+item));eq(newDrop.stack().count(),1);
    }
    private static void badDrop(LiveDiggingIngress ingress,LivePlayWorld world,LiveItemEntities items,BlockPos pos,int block)throws Exception{
        if(world.state(pos).orElseThrow()!=block)world.replace(pos,block).orElseThrow();
        int before=items.views().size();mine(ingress,pos,new ArrayList<>());
        eq(world.state(pos).orElseThrow(),block);eq(items.views().size(),before);
    }
    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        save.registry(registry);
        var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save);
        owner.bindEntityIds(new AtomicInteger(1000)::incrementAndGet);
        return owner;
    }
    private static List<AutoCloseable> hold(PreparedCohortService.TicketedWorld owner)throws Exception{
        var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
        owner.liveItems(DIM).orElseThrow().activate(CENTER);
        return holds;
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-storage-loot-lens");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var pack=root.resolve("datapacks/lent");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"storage loot source\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/minecraft/loot_table/blocks/stone.json",NATIVE);
            put(pack,"data/minecraft/loot_table/blocks/granite.json",RANGE);
            put(pack,"data/minecraft/loot_table/blocks/diorite.json",BAD);
            put(pack,"data/minecraft/loot_table/blocks/andesite.json",OPEN);
            put(pack,"data/minecraft/loot_table/blocks/tuff.json",NATIVE.replace("\"type\":\"minecraft:block\"","\"type\":\"minecraft:block\",\"functions\":[]"));
            put(pack,"data/minecraft/loot_table/blocks/cobblestone.json",table(
                    refLeaf("emerald","lent:storage_one_ref",false),refLeaf("diamond","lent:storage_two",true),leaf("stick")));
            put(pack,"data/lent/predicate/storage_one_ref.json",reference("lent:storage_one"));
            put(pack,"data/lent/predicate/storage_one.json",storagePredicate("v",1));
            put(pack,"data/lent/predicate/storage_two.json",storagePredicate("v",2));
            put(pack,"data/minecraft/loot_table/blocks/deepslate.json",table(
                    refLeaf("gold_ingot","lent:score_good",false),refLeaf("redstone","lent:score_zero",false),
                    refLeaf("lapis_lazuli","lent:score_missing",false),leaf("iron_ingot")));
            put(pack,"data/lent/predicate/score_good.json",scorePredicate(FIXED,"{\"min\":2,\"max\":5}"));
            put(pack,"data/lent/predicate/score_zero.json",scorePredicate(FIXED,"0"));
            put(pack,"data/lent/predicate/score_missing.json",scorePredicate(FIXED,"-1"));
            put(pack,"data/minecraft/loot_table/blocks/basalt.json",table(refLeaf("emerald","lent:cycle_a",false),leaf("stick")));
            put(pack,"data/lent/predicate/cycle_a.json",reference("lent:cycle_b"));
            put(pack,"data/lent/predicate/cycle_b.json",reference("lent:cycle_a"));
            put(pack,"data/minecraft/loot_table/blocks/blackstone.json",table(refLeaf("emerald","lent:unsupported_target",false),leaf("stick")));
            put(pack,"data/lent/predicate/unsupported_target.json",scorePredicate("{\"type\":\"minecraft:context\",\"target\":\"this\"}","1"));
            put(pack,"data/minecraft/loot_table/blocks/bricks.json",table(refLeaf("emerald","lent:failed_edit",false),leaf("stick")));
            put(pack,"data/lent/predicate/failed_edit.json",storagePredicate("rows[0].x[-1]",1));
            // Actual malformed namespace, must not be treated as numeric
            // fallback (except open-line which never reads it at all).
            Path damaged=root.resolve("data/malformed/command_storage.dat");
            Files.createDirectories(damaged.getParent());Files.write(damaged,new byte[]{1,2,3});
            var logs=Files.createDirectory(temp.resolve("rescue"));var pos=new BlockPos(8,65,10);
            var expected=new ArrayList<String>();
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry)){
                if(!save.dataPacks().enabled().contains("file/lent"))throw new AssertionError(save.dataPacks().enabled());
                var holds=hold(owner);
                try{
                    var storage=new StockDataCommands(root);storage.bind(save);
                    var hooks=owner.liveHooks(DIM).orElseThrow();var world=hooks.world();var items=owner.liveItems(DIM).orElseThrow();
                    var loot=owner.blockLoot().orElseThrow();eq(loot.supports(STONE),true);eq(loot.supports(TUFF),false);
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var pick=new ScalarItemStacks.Stack(StockItemData.id("minecraft:iron_pickaxe"),1,List.of());
                    inventory.inventory().setMenuSlot(36,pick);
                    var shapes=MovementShapeCatalog.builtin();var use=new LiveBlockUseIngress(world,hooks.blocks(),inventory,()->MOTION,()->false,-64,320,
                            p->true,p->false,box->true,hand->{},items,false,shapes,PLAYER);
                    var mining=new LiveDiggingIngress(world,inventory,use,()->MOTION,p->true,1,320,owner.miningTools().orElseThrow(),loot,items,null);
                    // No lens read for the native open-line predicate,
                    // even with an unreadable storage file.
                    checkDrop(mining,world,items,pos,ANDESITE,"apple");expected.add("apple");
                    checkDrop(mining,world,items,pos,STONE,"stick");expected.add("stick");
                    eq(Files.exists(root.resolve("data/lent/command_storage.dat")),false);
                    // Compile the real selected block table with a counted view
                    // of the same actual stamped saved namespace reader. Stable
                    // repeats keep the native lent value, not a detached fixture.
                    var actualReader=save.commandStorageReader();var lensReads=new java.util.concurrent.atomic.AtomicInteger();
                    var counted=new SavedWorldStart.CommandStorageReader(){
                        public CompoundTag read(String namespace,String path)throws java.io.IOException{lensReads.incrementAndGet();return actualReader.read(namespace,path);}
                        public long namespaceStamp(String namespace,String path)throws java.io.IOException{return actualReader.namespaceStamp(namespace,path);}
                        public Object namespaceVersion(String namespace,String path)throws java.io.IOException{return actualReader.namespaceVersion(namespace,path);}
                    };
                    var lentLoot=loot.withSelectedStorageBlockLoot(save.dataPacks(),counted,save.scoreReader());
                    var noLoanDraw=new java.util.Random(1){@Override protected int next(int bits){throw new AssertionError("selected storage value drew RNG");}};
                    eq(StockItemData.name(lentLoot.drops(STONE,pick,noLoanDraw).getFirst().item()),"minecraft:stick");
                    int firstLoan=lensReads.get();if(firstLoan<=0)throw new AssertionError("no actual first lens read");
                    for(int i=0;i<32;i++)eq(StockItemData.name(lentLoot.drops(STONE,pick,noLoanDraw).getFirst().item()),"minecraft:stick");
                    eq(lensReads.get(),firstLoan);
                    save.rescueTick(1);set(storage,"data modify storage lent:box v set value 1");
                    eq(StockItemData.name(lentLoot.drops(STONE,pick,noLoanDraw).getFirst().item()),"minecraft:emerald");
                    int nextLoan=lensReads.get();if(nextLoan<=firstLoan)throw new AssertionError("namespace stamp failed to refresh lens");
                    for(int i=0;i<32;i++)eq(StockItemData.name(lentLoot.drops(STONE,pick,noLoanDraw).getFirst().item()),"minecraft:emerald");
                    eq(lensReads.get(),nextLoan);
                    checkDrop(mining,world,items,pos,STONE,"emerald");expected.add("emerald");
                    save.rescueTick(2);set(storage,"data modify storage lent:box v set value 2");
                    checkDrop(mining,world,items,pos,STONE,"diamond");expected.add("diamond");
                    save.rescueTick(3);set(storage,"data modify storage lent:other one set value 1");
                    save.rescueTick(4);
                    var stored=StockExecuteCommand.execute("execute store result storage lent:box v int 1 run data get storage lent:other one",
                            4,true,SOURCE,List.of(SOURCE),owner,null,storage,(c,p,players)->{throw new AssertionError("unexpected dispatch");}).orElseThrow();
                    eq(key(stored.getFirst()),"commands.data.storage.query");
                    checkDrop(mining,world,items,pos,STONE,"emerald");expected.add("emerald");
                    save.rescueTick(5);set(storage,"data modify storage lent:box v set value 4294967298L");
                    checkDrop(mining,world,items,pos,STONE,"diamond");expected.add("diamond");
                    save.rescueTick(6);set(storage,"data modify storage lent:box v set value [-1.9d]");
                    checkDrop(mining,world,items,pos,GRANITE,"gold_ingot");expected.add("gold_ingot");
                    save.rescueTick(7);set(storage,"data modify storage lent:box v set value [3,4]");
                    checkDrop(mining,world,items,pos,GRANITE,"gold_ingot");expected.add("gold_ingot"); // multi-value fallback -2
                    save.rescueTick(8);set(storage,"data modify storage lent:box v set value [2.9d]");
                    checkDrop(mining,world,items,pos,GRANITE,"iron_ingot");expected.add("iron_ingot");
                    // The exact single alternatives table has no RNG work
                    // of its own, and must not inherit the old stock table's
                    // named sequence.
                    var noDraw=new Random(1){@Override protected int next(int bits){throw new AssertionError("storage loot drew randomness");}};
                    eq(loot.drops(STONE,pick,noDraw).getFirst().item(),StockItemData.id("minecraft:stick"));
                    badDrop(mining,world,items,pos,TUFF);
                    badDrop(mining,world,items,pos,DIORITE);
                    StockStorageLootJournalWitness.verify(logs,root.resolve("data/lent/command_storage.dat"),8);
                    eq(Arrays.equals(Files.readAllBytes(damaged),new byte[]{1,2,3}),true);
                    // Resolved selected named predicates, including a
                    // reference chain and a direct named condition.
                    eq(loot.supports(COBBLE),true);eq(loot.supports(DEEP),true);
                    eq(loot.supports(BASALT),false);eq(loot.supports(BLACKSTONE),false);
                    checkDrop(mining,world,items,pos,COBBLE,"stick");expected.add("stick");
                    save.rescueTick(9);set(storage,"data modify storage lent:box v set value 1");
                    checkDrop(mining,world,items,pos,COBBLE,"emerald");expected.add("emerald");
                    save.rescueTick(10);set(storage,"data modify storage lent:box v set value 2");
                    checkDrop(mining,world,items,pos,COBBLE,"diamond");expected.add("diamond");
                    // A real failed multibranch path had one eligible append
                    // before a scalar rejected it. The Java durable fence
                    // retains the prior value for the next loot roll.
                    save.rescueTick(11);set(storage,"data modify storage lent:box rows set value [{x:[1]},{x:9}]");
                    byte[] beforeFail=Files.readAllBytes(root.resolve("data/lent/command_storage.dat"));
                    eq(key(storage.execute("data modify storage lent:box rows[].x append value 2",4,true).orElseThrow().getFirst()),
                            "commands.data.modify.expected_list");
                    eq(Arrays.equals(beforeFail,Files.readAllBytes(root.resolve("data/lent/command_storage.dat"))),true);
                    checkDrop(mining,world,items,pos,BRICKS,"emerald");expected.add("emerald");
                    StockStorageLootJournalWitness.verify(logs,root.resolve("data/lent/command_storage.dat"),11);
                    // Fixed-holder score reads exactly the committed saved
                    // scoreboard, distinguishing missing and explicit zero.
                    var scoreboard=StockScoreboardCommands.open(save);var scoreReader=save.scoreReader();
                    eq(scoreReader.score("#n","five"),OptionalInt.empty());
                    checkDrop(mining,world,items,pos,DEEP,"lapis_lazuli");expected.add("lapis_lazuli");
                    save.rescueTick(20);board(scoreboard,"scoreboard objectives add five dummy");
                    eq(scoreReader.score("#n","five"),OptionalInt.empty());
                    save.rescueTick(21);board(scoreboard,"scoreboard players set #n five 2");
                    eq(scoreReader.score("#n","five"),OptionalInt.of(2));
                    checkDrop(mining,world,items,pos,DEEP,"gold_ingot");expected.add("gold_ingot");
                    save.rescueTick(22);board(scoreboard,"scoreboard players set #n five -3");
                    eq(scoreReader.score("#n","five"),OptionalInt.of(-3));
                    checkDrop(mining,world,items,pos,DEEP,"iron_ingot");expected.add("iron_ingot");
                    save.rescueTick(23);board(scoreboard,"scoreboard players set #n five 0");
                    eq(scoreReader.score("#n","five"),OptionalInt.of(0));
                    checkDrop(mining,world,items,pos,DEEP,"redstone");expected.add("redstone");
                    save.rescueTick(24);board(scoreboard,"scoreboard players reset #n five");
                    eq(scoreReader.score("#n","five"),OptionalInt.empty());
                    checkDrop(mining,world,items,pos,DEEP,"lapis_lazuli");expected.add("lapis_lazuli");
                    save.rescueTick(25);board(scoreboard,"scoreboard players set #n five 5");
                    eq(scoreReader.score("#n","five"),OptionalInt.of(5));
                    checkDrop(mining,world,items,pos,DEEP,"gold_ingot");expected.add("gold_ingot");
                    save.rescueTick(26);board(scoreboard,"scoreboard objectives remove five");
                    eq(scoreReader.score("#n","five"),OptionalInt.empty());
                    checkDrop(mining,world,items,pos,DEEP,"lapis_lazuli");expected.add("lapis_lazuli");
                    StockStorageLootJournalWitness.verifyKey(logs,root.resolve("data/minecraft/scoreboard.dat"),"data/minecraft/scoreboard.dat",7);
                    var foreign=new java.util.concurrent.atomic.AtomicBoolean();
                    Thread readerThread=Thread.ofPlatform().start(()->{try{scoreReader.score("#n","five");}catch(java.io.IOException refused){foreign.set(true);}});
                    readerThread.join();eq(foreign.get(),true);
                    badDrop(mining,world,items,pos,BASALT);badDrop(mining,world,items,pos,BLACKSTONE);
                    badDrop(mining,world,items,pos,DIORITE);

                    // Existing named command loot path stays on the official
                    // bundle, not a new storage command callback capability.
                    eq(loot.namedDrops("minecraft:blocks/stone",pick,new Random(1)).getFirst().item(),StockItemData.id("minecraft:cobblestone"));
                    var disabled=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of("file/lent"))),LevelData.VANILLA_FEATURES);
                    var unselected=StockBlockLoot.load(assets.resolve("server-26.4.1.jar"),registry).withSelectedStorageBlockLoot(disabled,
                            (ns,path)->{throw new AssertionError("disabled storage lens read");});
                    eq(unselected.drops(STONE,pick,new Random(1)).getFirst().item(),StockItemData.id("minecraft:cobblestone"));
                    eq(items.views().stream().map(v->StockItemData.name(v.stack().item())).toList(),
                            expected.stream().map(n->"minecraft:"+n).toList());
                }finally{for(var h:holds)h.close();}
            }
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry)){
                var holds=hold(owner);
                try{
                    var items=owner.liveItems(DIM).orElseThrow();
                    eq(items.views().stream().map(v->StockItemData.name(v.stack().item())).sorted().toList(),
                            expected.stream().map(n->"minecraft:"+n).sorted().toList());
                    eq(owner.liveHooks(DIM).orElseThrow().world().state(pos).orElseThrow(),DIORITE);
                    var storage=new StockDataCommands(root);storage.bind(save);
                    eq(key(storage.execute("data get storage lent:box rows[0].x[-1]",4,true).orElseThrow().getFirst()),"commands.data.storage.query");
                    eq(save.scoreReader().score("#n","five"),OptionalInt.empty());
                }finally{for(var h:holds)h.close();}
            }
            System.out.println(expected.size()+" actual selected-storage loot mining results and physical entity/terrain/data cold reopen; 11 exact storage +7 scoreboard journal writes; fixed-score/selected reference, failed-path and foreign-reader controls; named/disabled routes unchanged");
        }finally{
            try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

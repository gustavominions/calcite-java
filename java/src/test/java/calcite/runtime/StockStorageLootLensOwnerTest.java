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
    private static final int STONE=state("stone"),GRANITE=state("granite"),DIORITE=state("diorite"),ANDESITE=state("andesite"),TUFF=state("tuff");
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
                    save.rescueTick(1);set(storage,"data modify storage lent:box v set value 1");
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
                    eq(key(storage.execute("data get storage lent:box v[-1]",4,true).orElseThrow().getFirst()),"commands.data.storage.query");
                }finally{for(var h:holds)h.close();}
            }
            System.out.println(expected.size()+" actual selected-storage loot mining results and physical entity/terrain/data cold reopen; 8 exact storage journal writes; malformed namespace/table refused; named/disabled routes unchanged");
        }finally{
            try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}

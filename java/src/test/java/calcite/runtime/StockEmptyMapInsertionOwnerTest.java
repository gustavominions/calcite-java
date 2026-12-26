package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

public final class StockEmptyMapInsertionOwnerTest {
    private static final String EMPTY="minecraft:map",USED="minecraft:used";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private record Case(String dimension,double x,double z,int hand,int entity,int id,Mode mode,int count,boolean full,boolean merge){}
    private static final List<Case> CASES=List.of(
            new Case("minecraft:overworld",-64.01,63.99,0,11,7,Mode.SURVIVAL,2,false,false),
            new Case("minecraft:overworld",63.99,-192.01,1,12,8,Mode.ADVENTURE,3,false,true),
            new Case("minecraft:overworld",128.75,-0.01,0,13,9,Mode.CREATIVE,1,false,false),
            new Case("minecraft:the_end",0.5,0.5,0,14,10,Mode.CREATIVE,64,true,false),
            new Case("minecraft:the_end",-128.5,192.1,1,15,11,Mode.CREATIVE,2,false,true));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static String wire(byte[] body){return HexFormat.of().formatHex(body);}
    private static Stack empty(int n){return new Stack(StockItemData.id(EMPTY),n,List.of());}
    private static Stack filled(int id,int n){return new Stack(StockItemData.id("minecraft:filled_map"),n,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static void writeMapIndex(Path path,int id)throws IOException{
        Files.createDirectories(path.getParent());
        var raw=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",new CompoundTag(Map.of("map",new IntTag(id)))))));
        Files.write(path,AnvilCompression.GZIP.compress(raw));
    }
    private static AuthoritativeMovement movement(Case c){
        var geom=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb box,MovementCollisionWorld.Query query){return List.of();}
            public boolean isAir(Snapshot s,BlockPos at){return true;}
        };
        var motion=new AuthoritativeMovement(new MovementCollisionWorld(geom),new Vec3(c.x(),64,c.z()),new Angles(0,0));
        motion.profile(new Profile(c.mode(),Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));motion.markLoaded();
        return motion;
    }
    private static String run(SavedWorldStart save,Path root,StockMapScaling maps,Case c,LiveBlockPublications sounds)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var uuid=new UUID(2026,c.entity());
        var initial=new PlayerInventory<Stack>();int slot=c.hand()==0?36:45;
        if(c.full())for(int n=0;n<PlayerInventory.SLOTS;n++)initial.setSlot(n,0,
                new Stack(StockItemData.id("minecraft:stone"),64,List.of()));
        if(c.merge())initial.setMenuSlot(36,filled(c.id(),63));
        initial.setMenuSlot(slot,empty(c.count()));
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),initial,0));
        var saved=files.load(uuid).orElseThrow().data();
        var inventory=new StockPlayInventoryOwner(saved,0,()->true,null,maps,save.stockPlayerInventory());inventory.ingress().attach();
        var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
        var motion=movement(c);var vitals=new StockPlayVitals(saved);
        inventory.withMode(()->motion.snapshot().profile().mode());
        var receiver=new ArrayList<byte[]>();var nearby=new ArrayList<byte[]>();var swing=new ArrayList<byte[]>();
        var combat=new LivePlayerCombat(new LivePlayerCombat.Fighter(){
            public int entity(){return c.entity();}
            public Snapshot motion(){return motion.snapshot();}
            public boolean alive(){return true;}
            public boolean mayHarm(LivePlayerCombat.Fighter other){throw new AssertionError();}
            public LivePlayerCombat.Attributes attackAttributes(){throw new AssertionError();}
            public PlayerHurt.Result hurt(float damage){throw new AssertionError();}
            public void damaged(LivePlayerCombat.Fighter source,PlayerAttack.Swing hit,PlayerHurt.Result result){throw new AssertionError();}
        },ignored->Optional.empty());
        var punch=new LivePlayerPunch(c.entity(),inventory,vitals,combat,swing::add);
        var food=new LiveStockItemUseWorld(inventory,vitals,c.entity(),ignored->{throw new AssertionError("consumable output");});
        var input=new PlayItemUseIngress(food,new PlayMotionBinding(motion,()->Rules.DEFAULT,()->true),null);input.attach();
        try(var level=new TicketedStockLevel(2,1,new LiveFixedFrameSignalsTest.Storage(),pos->{throw new AssertionError("generation");},
                new LiveFixedFrameSignalsTest.Immediate(),false,SavedChunkTicks.stockOwner(),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            var shapes=MovementShapeCatalog.builtin();
            var world=new LivePlayWorld(level,false,e->{throw new AssertionError("map must not edit terrain");});
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,k->VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(k)),fluids,64);
            var use=new LiveBlockUseIngress(world,blocks,inventory,motion::snapshot,()->false,0,256,
                    p->true,p->false,b->true,h->{},null,false,shapes,uuid);
            use.withPlayerEntity(c.entity());
            use.withEmptyMapUse(maps,c.dimension(),sounds.soundSeeds(c.dimension()),nearby::add,
                    h->punch.feed(h,false,true,ignored->{throw new AssertionError("predicted swing is peer-only");}));
            var packet=PlayItemUsePackets.write(new PlayItemUsePackets.Use(c.hand(),5,8F,-12F));
            var target=root.resolve("data/minecraft/maps/"+c.id()+".dat");
            var creative=c.mode()==Mode.CREATIVE;
            var before=inventory.inventory().snapshot(inventory.selected());
            if(!creative){
                // No free physical slot means no supported survival map use.
                var stockBefore=new ArrayList<Stack>();
                for(int n=0;n<PlayerInventory.SLOTS;n++){
                    var stack=inventory.inventory().slot(n,0);stockBefore.add(stack);
                    if(stack==null)inventory.inventory().setSlot(n,0,
                            new Stack(StockItemData.id("minecraft:stone"),64,List.of()));
                }
                // A future-ID merge might fit a full inventory, but its actual
                // new ID isn't known before durable allocation, so refuse.
                input.receive(packet,use,receiver::add,ignored->true);
                eq(receiver.size(),0);eq(stats.value(USED,EMPTY),0);eq(Files.notExists(target),true);
                for(int n=0;n<PlayerInventory.SLOTS;n++)inventory.inventory().setSlot(n,0,stockBefore.get(n));
                eq(inventory.inventory().snapshot(0),before);
            }
            input.receive(packet,use,body->{
                if(receiver.isEmpty()){
                    eq(stats.value(USED,EMPTY),1);eq(inventory.inventory().menuSlot(slot),empty(c.count()));
                    eq(Files.exists(target),true);
                }
                receiver.add(body);
            },ignored->true);
            eq(receiver.size(),creative?1:2);eq(nearby.size(),1);eq(swing.size(),1);eq(Arrays.equals(receiver.getFirst(),nearby.getFirst()),true);
            eq(inventory.inventory().menuSlot(slot),empty(creative?c.count():c.count()-1));
            // Native matching selected merge, otherwise the first physical
            // empty slot after the still-present source. Full creative discards.
            int destination=c.merge()?36:37;
            if(c.full())eq(inventory.inventory().snapshot(0),before);
            else{
                var result=inventory.inventory().menuSlot(destination);
                eq(result,filled(c.id(),c.merge()?64:1));
            }
            if(creative){
                inventory.ingress().broadcast(receiver::add);
                eq(receiver.size(),c.full()?1:2);
                if(!c.full()){
                    var delta=PlayContainerPackets.readSlot(receiver.get(1),ITEMS.stockMapCodec());
                    eq(delta.state(),2);eq((int)delta.slot(),destination);eq(delta.stack(),filled(c.id(),c.merge()?64:1));
                }
            }else{
                var content=PlayContainerPackets.readContent(receiver.get(1),ITEMS.stockMapCodec());
                eq(content.state(),2);eq(content.slots().get(destination),filled(c.id(),c.merge()?64:1));eq(content.container(),0);
                eq(content.slots().get(slot),empty(c.count()-1));
                inventory.ingress().broadcast(receiver::add);eq(receiver.size(),2);
            }
            eq(stats.takeDirty(),List.of(new PlayerStatistics.Count(USED,EMPTY,1)));
            eq(stats.takeScored(),List.of(new PlayerStatistics.ScoreChange(StatisticRegistry.name(USED,EMPTY),Optional.of(1))));
            eq(Files.notExists(root.resolve("data/minecraft/maps/"+(c.id()+1)+".dat")),true);
            input.close();
        }
        var data=maps.snapshot(c.id());
        eq(data.tracking(),true);eq(data.unlimited(),false);eq(data.locked(),false);
        eq(Arrays.equals(data.contents().colors().value(),new byte[16384]),true);
        return c.id()+" "+data.dimension()+" "+data.centerX()+" "+data.centerZ()+" "+data.scale()+" "+data.tracking()+" "+data.unlimited()+" "+data.locked()+" "+data.contents().colors().value().length+" "+stats.value(USED,EMPTY)+"\n"+
                wire(receiver.getFirst())+"\n"+(receiver.size()>1?wire(receiver.get(1)):"-")+"\n"+wire(swing.getFirst())+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-empty-map-use");
        try{
            SavedWorldStartTest.setUp(root);
            writeMapIndex(root.resolve("data/minecraft/maps/last_id.dat"),6);
            var output=new StringBuilder();
            try(var world=SavedWorldStart.open(root)){
                var maps=world.stockMapScaling();var seeds=new LiveBlockPublications();
                for(var c:CASES)output.append(run(world,root,maps,c,seeds));
            }
            try(var world=SavedWorldStart.open(root)){
                var maps=world.stockMapScaling();
                for(var c:CASES){
                    var d=maps.snapshot(c.id());eq(d.dimension(),c.dimension());eq(d.scale(),0);eq(d.tracking(),true);
                }
                eq(Files.notExists(root.resolve("data/minecraft/maps/12.dat")),true);
                var index=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(
                        Files.readAllBytes(root.resolve("data/minecraft/maps/last_id.dat"))),NbtCodec.DEFAULT_LIMITS).tag();
                eq(((CompoundTag)index.children().get("data")).children().get("map"),new IntTag(11));
            }
            String out=output.toString();
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"eccf4865f569259f439e2af72fef3096546b5e4688bad5606da0bd7978e05138");
                System.out.println("empty map insertion: actual GivePlan, held count reduction, creative insertion delta/discard, durable ID and no full survival allocation");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}

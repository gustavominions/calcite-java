package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkTickets.*;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** #1789 plain accessible item condition through the real saved stock multi-level owner. */
public final class StockAccessibleItemCountTest {
    private static final String OVERWORLD="minecraft:overworld",DEEP="fixture:deep";
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final UUID U1=new UUID(1789,1),U2=new UUID(1789,2),U3=new UUID(1789,3),OTHER=new UUID(1789,4);
    private static final UUID P1=new UUID(1789,11),P2=new UUID(1789,12),P3=new UUID(1789,13),P4=new UUID(1789,14);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item(UUID uuid,double x,double y,int count){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(uuid),
                "Pos",vector(x,y,8.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(count)))));
    }
    private static CompoundTag pig(UUID id,double x,float health,String... tags){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:pig"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vector(x,64,8.5));f.put("Motion",vector(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Health",new FloatTag(health));
        if(tags.length>0)f.put("Tags",new ListTag(8,Arrays.stream(tags).map(t->(Tag)new StringTag(t)).toList()));
        return new CompoundTag(f);
    }
    private static CompoundTag stand(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:armor_stand"),"UUID",LiveItemEntities.uuidTag(OTHER),
                "Pos",vector(22.5,64,8.5),"Motion",vector(0,0,0)));
    }
    private static PreparedCohortService.Player player(String dim){
        var pos=new Vec3(8,64,8);var physics=new AuthoritativeMovement.Physics(pos,ZERO,true,false,false,false,null,false);
        var snapshot=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,ZERO,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(1789,9),"count",900,dim,snapshot);
    }
    private static void seedTerrain(Path root,String dimension,int minY)throws Exception{
        var dir=root.resolve("dimensions/"+dimension.replace(':','/')+"/region");
        for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++){
            var pos=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(pos,minY>>4);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
        }
    }
    private static TicketedStockWorld.MultiDimension world(Path root,SavedWorldStart save,AtomicInteger generation)throws Exception{
        var tag=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
        var settings=(CompoundTag)tag.children().get("data");
        var specs=List.of(OVERWORLD,DEEP).stream().map(d->new TicketedStockWorld.Spec(d,settings,SavedChunkTicks.stockOwner(),
                pos->{generation.incrementAndGet();throw new AssertionError("selector generated "+pos);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError("not a tick");}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError("not a tick");}
                    public void save(calcite.game.BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long age){}
                },2,2,d.equals(OVERWORLD),1,1,()->false,t->{throw new AssertionError("not a function tick");})).toList();
        return new TicketedStockWorld.MultiDimension(save,specs);
    }
    private static void prepare(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(WEST,new Ticket(Type.FORCED,31)),
                new TicketSavedData.Restored(EAST,new Ticket(Type.FORCED,31))));
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!level.entityTickingColumns().containsAll(List.of(WEST,EAST))){
            if(System.nanoTime()>stop)throw new AssertionError("actual owner preparation timeout");
            for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++){
                var pos=new ChunkPos(x,z);if(level.full(pos).isEmpty())level.startWork(pos,true);
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();Thread.sleep(1);
        }
    }
    private static Set<ChunkPos> accessible(TicketedStockLevel level){
        var out=new LinkedHashSet<ChunkPos>();
        for(var c:level.fullDemand())if(level.fullResident(c))out.add(c);
        return out;
    }
    private static CompoundTag response(Optional<List<byte[]>> result,String key)throws Exception{
        var packets=result.orElseThrow();eq(packets.size(),1);
        var message=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(message.children().get("extra") instanceof ListTag extra)message=(CompoundTag)extra.elements().getFirst();
        eq(message.children().get("translate"),new StringTag(key));return message;
    }
    private static void count(Optional<List<byte[]>> result,String key,int n)throws Exception{
        var message=response(result,key);var args=(ListTag)message.children().get("with");
        eq(args.elements(),List.of(new IntTag(n)));
    }
    private static Optional<List<byte[]>> execute(PreparedCohortService.TicketedWorld world,PreparedCohortService.Player source,
                         String command,int permission,List<String> trace)throws Exception{
        return StockExecuteCommand.execute(command,permission,true,source,List.of(source),world,(nested,who,players)->{
            trace.add(nested);return Optional.of(List.of());
        });
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void opaque()throws Exception{
        Path root=Files.createTempDirectory("selector-item-opaque");
        try{
            var disk=new ItemEntityAnvil(root);
            // Valid stock item ID but broken stack: the Java owner keeps
            // the opaque row. Do not pretend it cannot be a native item.
            var f=new LinkedHashMap<>(item(U1,8.5,75,1).children());f.remove("Item");
            disk.initializeIfAbsent(WEST,List.of(new CompoundTag(f)),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(WEST)){
                level.settleBetweenTicks();level.startWork(WEST,true);level.startWork(WEST,false);
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                check(owner.selectorItemCount(Set.of(WEST)).isEmpty(),"opaque stock item silently ignored");
                eq(owner.selectorItemCount(Set.of()),OptionalLong.of(0));
                check(owner.selectorItemCount(Set.of(EAST)).isEmpty(),"unadmitted column silently ignored");
            }
        }finally{clean(root);}
    }
    private static void uncertainPigs()throws Exception{
        // A pig missing its UUID is not a known native absence. A different
        // known root with an admitted nested passenger is likewise uncertain.
        for(int mode=0;mode<3;mode++){
            Path root=Files.createTempDirectory("selector-pig-opaque");
            try{
                var disk=new ItemEntityAnvil(root);
                var f=new LinkedHashMap<>(pig(P1,8.5,10,"one").children());
                if(mode==0)f.remove("UUID");
                if(mode==1){
                    f=new LinkedHashMap<>(item(U1,8.5,64,1).children());
                    f.put("Passengers",new ListTag(10,List.of(pig(P1,8.5,10,"one"))));
                }
                if(mode==2)f.put("Tags",new StringTag("malformed"));
                disk.initializeIfAbsent(WEST,List.of(new CompoundTag(f)),0,()->{});
                try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(WEST)){
                    level.settleBetweenTicks();level.startWork(WEST,true);level.startWork(WEST,false);
                    var owner=ResidentWaterFallTest.residents(level,disk,true);
                    check(owner.selectorPigCount(Set.of(WEST),List.of("one")).isEmpty(),"uncertain pig count: "+mode);
                    eq(owner.selectorPigCount(Set.of(),List.of()),OptionalLong.of(0));
                    if(mode==1){
                        eq(owner.views().size(),1);
                        check(owner.selectorItemCount(Set.of(WEST)).isEmpty(),"admitted rider root ignored by item count");
                    }
                    if(mode==2)eq(owner.selectorPigCount(Set.of(WEST),List.of()),OptionalLong.of(1));
                }
            }finally{clean(root);}
        }
    }
    public static void main(String[] args)throws Exception{
        boolean baseline=Arrays.equals(args,new String[]{"--old-owner-probe"});
        boolean pigBaseline=Arrays.equals(args,new String[]{"--old-pig-probe"});
        Path scratch=Files.createTempDirectory("selector-accessible-items");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            calcite.world.SavedWorldStartTest.setUp(root);
            seedTerrain(root,OVERWORLD,-64);seedTerrain(root,DEEP,0);
            var aDisk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            var bDisk=new ItemEntityAnvil(root.resolve("dimensions/fixture/deep/entities"));
            aDisk.initializeIfAbsent(WEST,List.of(item(U1,8.5,64,2),pig(P1,10.5,10,"every","is_pig","every")),0,()->{});
            aDisk.initializeIfAbsent(EAST,List.of(item(U2,20.5,64,1),stand(),pig(P2,23.5,0,"every","is_pig")),0,()->{});
            bDisk.initializeIfAbsent(WEST,List.of(item(U3,8.5,64,64),pig(P3,9.5,10),pig(P4,11.5,10,"every")),0,()->{});
            var generation=new AtomicInteger();var trace=new ArrayList<String>();
            try(var save=SavedWorldStart.open(root);var world=world(root,save,generation)){
                world.bindItems(save,new AtomicInteger()::incrementAndGet);
                var a=world.liveItems(OVERWORLD).orElseThrow();var b=world.liveItems(DEEP).orElseThrow();
                for(String d:List.of(OVERWORLD,DEEP))prepare(world.level(d));
                var player=player(OVERWORLD);
                if(!baseline&&!pigBaseline){
                    check(world.selectorItemCount().isEmpty(),"incomplete published column set accepted");
                    check(execute(world,player,"execute unless entity @e[type=item] run say no",2,trace).isEmpty(),"incomplete unless passed");
                    check(trace.isEmpty(),"incomplete condition dispatched");
                    check(world.selectorPigCount(List.of()).isEmpty(),"incomplete pig count accepted");
                    check(execute(world,player,"execute unless entity @e[type=pig] run say no",2,trace).isEmpty(),"incomplete pig unless passed");
                }
                var aVisible=accessible(world.level(OVERWORLD));var bVisible=accessible(world.level(DEEP));
                check(aVisible.containsAll(List.of(WEST,EAST))&&bVisible.containsAll(List.of(WEST,EAST)),"published owners");
                for(var pos:aVisible)a.activate(pos);
                for(var pos:bVisible)b.activate(pos);
                if(pigBaseline){
                    check(execute(world,player,"execute if entity @e[type=pig,tag=is_pig] run say yes",2,trace).isPresent(),
                            "legacy owner refused exact stock pig condition");
                    eq(trace,List.of("say yes"));return;
                }
                if(baseline){
                    check(execute(world,player,"execute if entity @e[type=item] run say yes",2,trace).isPresent(),
                            "legacy owner refused plain item condition");
                    eq(trace,List.of("say yes"));
                    return;
                }
                eq(a.selectorItemCount(Set.of(WEST)),OptionalLong.of(1));
                eq(a.selectorItemCount(aVisible),OptionalLong.of(2));
                eq(b.selectorItemCount(bVisible),OptionalLong.of(1));
                eq(world.selectorItemCount(),OptionalLong.of(3)); // not 67 item stack units
                eq(a.selectorPigCount(aVisible,List.of()),OptionalLong.of(1)); // excludes saved dead pig
                eq(b.selectorPigCount(bVisible,List.of()),OptionalLong.of(2));
                eq(world.selectorPigCount(List.of()),OptionalLong.of(3));
                eq(world.selectorPigCount(List.of("is_pig")),OptionalLong.of(1));
                eq(world.selectorPigCount(List.of("every")),OptionalLong.of(2));
                eq(world.selectorPigCount(List.of("!every")),OptionalLong.of(1));
                eq(world.selectorPigCount(List.of("")),OptionalLong.of(1));
                eq(world.selectorPigCount(List.of("!")),OptionalLong.of(2));
                var loadedA=a.loadedColumns();var loadedB=b.loadedColumns();
                long age=world.gameTime();boolean dirtyA=a.pendingTransfers(),dirtyB=b.pendingTransfers();
                count(execute(world,player,"execute if entity @e[type=item]",2,trace),"commands.execute.conditional.pass_count",3);
                count(execute(world,player(DEEP),"execute if entity @e[limit=2,type=minecraft:item]",2,trace),
                        "commands.execute.conditional.pass_count",2);
                count(execute(world,player,"execute unless entity @e[type=item,limit=1]",2,trace),
                        "commands.execute.conditional.fail_count",1);
                count(execute(world,player,"execute if entity @e[type=pig]",2,trace),"commands.execute.conditional.pass_count",3);
                count(execute(world,player(DEEP),"execute if entity @e[limit=1,tag=every,type=minecraft:pig]",2,trace),"commands.execute.conditional.pass_count",1);
                count(execute(world,player,"execute if entity @e[type=pig,tag=every,tag=!is_pig]",2,trace),"commands.execute.conditional.pass_count",1);
                count(execute(world,player,"execute if entity @e[type=pig,tag=]",2,trace),"commands.execute.conditional.pass_count",1);
                count(execute(world,player,"execute unless entity @e[type=pig,tag=!]",2,trace),"commands.execute.conditional.fail_count",2);
                response(execute(world,player,"execute if entity @e[type=pig,tag=missing]",2,trace),"commands.execute.conditional.fail");
                response(execute(world,player,"execute unless entity @e[type=pig,tag=missing]",2,trace),"commands.execute.conditional.pass");
                check(execute(world,player,"execute if entity @e[type=pig,tag=is_pig] run say yes",2,trace).isPresent(),"positive redirected pig count");
                eq(trace,List.of("say yes"));trace.clear();
                check(execute(world,player,"execute unless entity @e[type=pig,tag=every] run say no",2,trace).isPresent(),"negative redirected pig count");
                eq(trace,List.of());
                check(execute(world,player,"execute if entity @e[type=item] run say yes",2,trace).isPresent(),"positive redirected count");
                eq(trace,List.of("say yes"));trace.clear();
                check(execute(world,player,"execute unless entity @e[type=item] run say no",2,trace).isPresent(),"negative redirected count");
                eq(trace,List.of());
                for(String denied:List.of("execute if entity @e[type=item,distance=..10] run say no",
                        "execute if entity @e[type=item,tag=some] run say no",
                        "execute if entity @e[type=item,sort=random] run say no",
                        "execute as @e[type=item] run say no","execute if entity @e[type=falling_block] run say no",
                        "execute if entity @e[type=pig,distance=..10] run say no",
                        "execute if entity @e[type=pig,predicate=fixture:test] run say no",
                        "execute if entity @e[type=pig,sort=random] run say no",
                        "execute as @e[type=pig] run say no","execute at @e[type=pig] run say no",
                        "execute if entity @e[type=!pig] run say no","execute if entity @e[tag=is_pig] run say no"))
                    check(execute(world,player,denied,2,trace).isEmpty(),"unsupported selector accepted "+denied);
                check(execute(world,player,"execute if entity @e[type=item] run say no",1,trace).isEmpty(),"permission bypass");
                check(execute(world,player,"execute if entity @e[type=pig] run say no",1,trace).isEmpty(),"pig permission bypass");
                eq(a.loadedColumns(),loadedA);eq(b.loadedColumns(),loadedB);eq(world.gameTime(),age);
                eq(a.pendingTransfers(),dirtyA);eq(b.pendingTransfers(),dirtyB);eq(generation.get(),0);
                // Partial pickup changes stack units, not entity count.
                var inventory=new PlayerInventory<Stack>();
                for(int i=0;i<PlayerInventory.SLOTS;i++)inventory.setSlot(i,0,new Stack(StockItemData.id("minecraft:dirt"),64,List.of()));
                inventory.setSlot(0,0,new Stack(StockItemData.id("minecraft:stone"),63,List.of()));
                eq(a.pickup(player.id(),new Aabb(8,63,8,9,65,9),inventory,0),1);
                eq(world.selectorItemCount(),OptionalLong.of(3));
                inventory.setSlot(1,0,null);
                eq(a.pickup(player.id(),new Aabb(8,63,8,9,65,9),inventory,0),1);
                eq(world.selectorItemCount(),OptionalLong.of(2));
                count(execute(world,player,"execute if entity @e[type=item]",2,trace),"commands.execute.conditional.pass_count",2);
                // A withdrawn-but-published entity owner cannot silently
                // turn unless into success. Re-admission restores the count.
                world.checkpointEntities();b.unload(WEST);
                check(world.selectorItemCount().isEmpty(),"withdrawn owner treated as zero");
                check(world.selectorPigCount(List.of()).isEmpty(),"withdrawn pig owner treated as zero");
                b.activate(WEST);eq(world.selectorItemCount(),OptionalLong.of(2));
                eq(world.selectorPigCount(List.of("every")),OptionalLong.of(2));
                // A real stock lethal strike removes Alive immediately;
                // the pig still exists as a physical death animation row.
                var p1=a.mobViews().stream().filter(v->v.uuid().equals(P1)).findFirst().orElseThrow();
                var hit=a.prepareMobStrike(a.mobTarget(p1.entity()).orElseThrow(),20,new Vec3(9.5,64,8.5));
                check(hit!=null,"actual stock pig lethal strike unavailable");hit.run();
                eq(world.selectorPigCount(List.of()),OptionalLong.of(2));
                eq(world.selectorPigCount(List.of("is_pig")),OptionalLong.of(0));
                world.checkpointEntities();
                var savedPig=aDisk.read(WEST).entities().stream().filter(row->LiveItemEntities.uuid(row.children().get("UUID")).equals(P1)).findFirst().orElseThrow();
                eq(savedPig.children().get("Health"),new FloatTag(0));
                a.unload(WEST);a.activate(WEST);
                eq(world.selectorPigCount(List.of()),OptionalLong.of(2));
            }
        }finally{clean(scratch);}
        opaque();uncertainPigs();
        System.out.println("StockAccessibleItemCountTest: actual two-level FULL resident cuts, item and pig type/tag count/limit/Alive and redirected conditions, permission/refusals, pickup and pig death before retirement, withdrawal/re-admission, opaque/nested/malformed rows; no selector generation");
    }
}

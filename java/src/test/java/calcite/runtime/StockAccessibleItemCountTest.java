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
        for(int mode=0;mode<4;mode++){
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
                if(mode==3)f.put("Tags",new ListTag(8,Collections.nCopies(1025,new StringTag("one"))));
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
                    if(mode>=2){
                        eq(owner.selectorPigCount(Set.of(WEST),List.of()),OptionalLong.of(1));
                        check(owner.selectorPigCount(Set.of(WEST),List.of("!missing")).isEmpty(),"cached malformed tags became certain");
                        check(owner.selectorPigCount(Set.of(WEST),List.of("one")).isEmpty(),"repeated malformed tags became certain");
                    }
                }
            }finally{clean(root);}
        }
    }
    // A many-entity persisted cut, including a cold second admission. The
    // expected tag predicates are computed from independent fixture rows,
    // never from the optimized owner. Benchmark mode times just read queries.
    private static void largeIndex(boolean bench)throws Exception{
        Path root=Files.createTempDirectory("selector-resident-index");
        try{
            var disk=new ItemEntityAnvil(root);
            int[] itemCount={64,2500},pigCount={256,384};
            List<List<CompoundTag>> rows=new ArrayList<>();
            for(int c=0;c<2;c++){
                var group=new ArrayList<CompoundTag>();double x=c*16+8.5;
                for(int i=0;i<itemCount[c];i++)group.add(item(new UUID(4001+c,i+1),x,72,1+i%64));
                for(int i=0;i<pigCount[c];i++){
                    var tags=switch(i%4){case 0->new String[]{"every","every","red"};case 1->new String[]{"red","blue"};
                        case 2->new String[]{"blue"};default->new String[]{};};
                    group.add(pig(new UUID(5001+c,i+1),x,(i%8==0)?0:10,tags));
                }
                // Many nonmatching but otherwise live stock residents.
                for(int i=0;i<256;i++){
                    var f=new LinkedHashMap<String,Tag>(pig(new UUID(6001+c,i+1),x,10).children());
                    f.put("id",new StringTag("minecraft:cow"));group.add(new CompoundTag(f));
                }
                rows.add(List.copyOf(group));disk.initializeIfAbsent(c==0?WEST:EAST,group,0,()->{});
            }
            var queries=List.of(List.<String>of(),List.of("red"),List.of("!red"),List.of(""),List.of("!"),
                    List.of("blue","!red"),List.of("red","every"),List.of("missing"),List.of("red","!red"));
            var cuts=List.of(Set.of(WEST),Set.of(EAST),Set.of(WEST,EAST),Set.<ChunkPos>of());
            long[][] expected=new long[cuts.size()][queries.size()];
            long[] items=new long[cuts.size()];
            for(int ci=0;ci<cuts.size();ci++)for(int c=0;c<2;c++)if(cuts.get(ci).contains(c==0?WEST:EAST)){
                items[ci]+=itemCount[c];
                for(int i=0;i<pigCount[c];i++)if(i%8!=0){
                    Set<String> tags=switch(i%4){case 0->Set.of("every","red");case 1->Set.of("red","blue");
                        case 2->Set.of("blue");default->Set.of();};
                    for(int qi=0;qi<queries.size();qi++){
                        boolean match=true;for(String q:queries.get(qi)){
                            boolean neg=q.startsWith("!");String t=neg?q.substring(1):q;
                            if((t.isEmpty()?tags.isEmpty():tags.contains(t))==neg){match=false;break;}
                        }
                        if(match)expected[ci][qi]++;
                    }
                }
            }
            for(int cold=0;cold<2;cold++)try(var level=ResidentWaterFallTest.level(0);var west=level.holdSpawn(WEST);var east=level.holdSpawn(EAST)){
                level.settleBetweenTicks();for(var c:List.of(WEST,EAST)){level.startWork(c,true);level.startWork(c,false);}
                var owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root),true);owner.activate(EAST);
                for(int ci=0;ci<cuts.size();ci++){
                    eq(owner.selectorItemCount(cuts.get(ci)),OptionalLong.of(items[ci]));
                    for(int qi=0;qi<queries.size();qi++)eq(owner.selectorPigCount(cuts.get(ci),queries.get(qi)),OptionalLong.of(expected[ci][qi]));
                }
                if(bench&&cold==0){
                    var allocation=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
                    long tid=Thread.currentThread().threadId(),sum=0,benchAllocated=0,expectedBatch=0;long[] ns=new long[100];
                    for(int n=0;n<30;n++)expectedBatch+=items[n%3]+expected[n%3][n%queries.size()];
                    for(int i=-150;i<ns.length;i++){
                        long a=allocation.getThreadAllocatedBytes(tid),begin=System.nanoTime();
                        for(int n=0;n<30;n++){
                            // Both narrow and all-visible counts; actual saved rows.
                            int ci=n%3,qi=n%queries.size();
                            sum+=owner.selectorItemCount(cuts.get(ci)).orElseThrow();
                            sum+=owner.selectorPigCount(cuts.get(ci),queries.get(qi)).orElseThrow();
                        }
                        long elapsed=System.nanoTime()-begin;
                        if(i>=0){ns[i]=elapsed;benchAllocated+=allocation.getThreadAllocatedBytes(tid)-a;}
                    }
                    eq(sum,expectedBatch*250);Arrays.sort(ns);System.out.printf(Locale.ROOT,"selector bench median %.6f ms/30 pairs, allocated %.0f bytes/pair, checksum %d%n",
                            (ns[49]+ns[50])/2e6,benchAllocated/3000.0,sum);
                }
                var origin=new Vec3(8,64,8);
                var westArea=StockResidentSelectorArea.resolve(Map.of("distance","..2"),origin);
                var eastArea=StockResidentSelectorArea.resolve(Map.of("x","24.5","distance","..2"),origin);
                var itemArea=StockResidentSelectorArea.resolve(Map.of("x","8.5","y","72","z","8.5","dx","0","dy","0","dz","0"),origin);
                for(int qi=0;qi<queries.size();qi++){
                    eq(owner.selectorResidentArea("minecraft:pig",cuts.get(2),queries.get(qi),westArea),OptionalLong.of(expected[0][qi]));
                    eq(owner.selectorResidentArea("minecraft:pig",cuts.get(2),queries.get(qi),eastArea),OptionalLong.of(expected[1][qi]));
                }
                eq(owner.selectorResidentArea("minecraft:item",cuts.get(2),List.of(),itemArea),OptionalLong.of(items[0]));
                var before=owner.loadedColumns();boolean dirty=owner.pendingTransfers();
                for(int i=0;i<100;i++){
                    eq(owner.selectorItemCount(cuts.get(i%4)),OptionalLong.of(items[i%4]));
                    eq(owner.selectorPigCount(cuts.get(i%4),queries.get(i%9)),OptionalLong.of(expected[i%4][i%9]));
                }
                eq(owner.loadedColumns(),before);eq(owner.pendingTransfers(),dirty);
                owner.unload(EAST);
                check(owner.selectorItemCount(cuts.get(2)).isEmpty(),"withdrawn large item cut");
                check(owner.selectorPigCount(cuts.get(2),queries.get(1)).isEmpty(),"withdrawn large pig cut");
                owner.activate(EAST);eq(owner.selectorItemCount(cuts.get(2)),OptionalLong.of(items[2]));
                eq(owner.selectorPigCount(cuts.get(2),queries.get(1)),OptionalLong.of(expected[2][1]));
            }
            for(int c=0;c<2;c++)eq(disk.read(c==0?WEST:EAST).entities(),rows.get(c));
        }finally{clean(root);}
        System.out.println("resident selector index: 2,564 items, 640 pigs + 512 cows, exact 4 cuts x 9 native tag predicates, 2 cold admissions, withdrawal/re-admission and unchanged Anvil rows");
    }
    private static void indexedMovement()throws Exception{
        Path root=Files.createTempDirectory("selector-resident-index-seam");
        try{
            var disk=new ItemEntityAnvil(root);
            var itemRow=new LinkedHashMap<>(item(U1,15.75,64,1).children());
            itemRow.put("Motion",vector(.5,0,0));itemRow.put("Pos",vector(15.75,64,4.5));
            var pigRow=new LinkedHashMap<>(pig(P1,15.75,10,"one").children());
            pigRow.remove("NoAI");pigRow.put("Motion",vector(.4,.125,0));pigRow.put("Pos",vector(15.7,75,8.5));
            disk.initializeIfAbsent(WEST,List.of(new CompoundTag(itemRow),new CompoundTag(pigRow)),0,()->{});
            for(int cold=0;cold<2;cold++)try(var level=ResidentWaterFallTest.level(0);var west=level.holdSpawn(WEST);var east=level.holdSpawn(EAST)){
                level.settleBetweenTicks();for(var c:List.of(WEST,EAST)){level.startWork(c,true);level.startWork(c,false);}
                var owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root),true);owner.activate(EAST);
                if(cold==0){
                    eq(owner.selectorItemCount(Set.of(WEST)),OptionalLong.of(1));
                    eq(owner.selectorPigCount(Set.of(WEST),List.of("one")),OptionalLong.of(1));
                    owner.tick(List.of(WEST,EAST),1,2);
                    check(owner.views().getFirst().position().x()>16,"item did not cross actual seam");
                    check(owner.mobViews().getFirst().position().x()>16,"pig did not cross actual seam");
                    owner.flush(1,()->{});
                }
                eq(owner.selectorItemCount(Set.of(WEST)),OptionalLong.of(0));
                eq(owner.selectorPigCount(Set.of(WEST),List.of("one")),OptionalLong.of(0));
                eq(owner.selectorItemCount(Set.of(EAST)),OptionalLong.of(1));
                eq(owner.selectorPigCount(Set.of(EAST),List.of("one")),OptionalLong.of(1));
                eq(owner.selectorItemCount(Set.of(WEST,EAST)),OptionalLong.of(1));
                eq(owner.selectorPigCount(Set.of(WEST,EAST),List.of("one")),OptionalLong.of(1));
            }
            eq(disk.read(WEST).entities(),List.of());eq(disk.read(EAST).entities().size(),2);
        }finally{clean(root);}
        System.out.println("resident selector index: item and tagged pig cross held FULL seam, one physical row each after cold reentry");
    }

    private static CompoundTag living(String kind,UUID uuid,double x,float health,String... tags){
        var fields=new LinkedHashMap<>(pig(uuid,x,health,tags).children());
        fields.put("id",new StringTag("minecraft:"+kind));return new CompoundTag(fields);
    }
    // Native selectors_in_place uses a positive named type and applies
    // positive/inverted/empty tags before copying a generic projection.
    // Admit only the exact already-owned living types in the real cut.
    private static void allLivingCounts(boolean baseline)throws Exception{
        List<String> families=List.of("cow","mooshroom","pig","sheep","chicken","zombie","blaze");
        Path scratch=Files.createTempDirectory("selector-stock-living");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(root);
            seedTerrain(root,OVERWORLD,-64);seedTerrain(root,DEEP,0);
            var aDisk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            var bDisk=new ItemEntityAnvil(root.resolve("dimensions/fixture/deep/entities"));
            var westRows=new ArrayList<CompoundTag>();var eastRows=new ArrayList<CompoundTag>();var deepRows=new ArrayList<CompoundTag>();
            for(int i=0;i<families.size();i++){
                String kind=families.get(i);String tag="is_"+kind;
                westRows.add(living(kind,new UUID(7001,i+1),8.5,10,"every",tag,tag));
                eastRows.add(living(kind,new UUID(7002,i+1),20.5,10));
                eastRows.add(living(kind,new UUID(7003,i+1),22.5,0,"every",tag)); // native death animation not Alive
                deepRows.add(living(kind,new UUID(7004,i+1),8.5,10,"every"));
            }
            aDisk.initializeIfAbsent(WEST,westRows,0,()->{});aDisk.initializeIfAbsent(EAST,eastRows,0,()->{});
            bDisk.initializeIfAbsent(WEST,deepRows,0,()->{});
            var generation=new AtomicInteger();var trace=new ArrayList<String>();int observations=0;
            for(int cold=0;cold<2;cold++)try(var save=SavedWorldStart.open(root);var world=world(root,save,generation)){
                world.bindItems(save,new AtomicInteger()::incrementAndGet);
                var a=world.liveItems(OVERWORLD).orElseThrow();var b=world.liveItems(DEEP).orElseThrow();
                for(String dimension:List.of(OVERWORLD,DEEP))prepare(world.level(dimension));
                for(String kind:families){
                    check(execute(world,player(OVERWORLD),"execute unless entity @e[type="+kind+"] run say no",2,trace).isEmpty(),"incomplete "+kind+" cut");
                    eq(trace,List.of());
                }
                for(var column:accessible(world.level(OVERWORLD)))a.activate(column);
                for(var column:accessible(world.level(DEEP)))b.activate(column);
                eq(a.mobViews().size(),21);eq(b.mobViews().size(),7);
                var player=player(OVERWORLD);var loadedA=a.loadedColumns();var loadedB=b.loadedColumns();
                long time=world.gameTime();boolean dirtyA=a.pendingTransfers(),dirtyB=b.pendingTransfers();
                if(baseline){
                    count(execute(world,player,"execute if entity @e[type=minecraft:zombie,tag=is_zombie]",2,trace),
                            "commands.execute.conditional.pass_count",1);return;
                }
                for(String kind:families){
                    String family="minecraft:"+kind,tag="is_"+kind;
                    for(int permission:List.of(2,3,4)){
                        count(execute(world,player,"execute if entity @e[type="+family+"]",permission,trace),"commands.execute.conditional.pass_count",3);
                        count(execute(world,player,"execute if entity @e[type="+kind+",tag="+tag+"]",permission,trace),"commands.execute.conditional.pass_count",1);
                        count(execute(world,player(DEEP),"execute if entity @e[limit=2,tag=every,type="+kind+"]",permission,trace),"commands.execute.conditional.pass_count",2);
                        count(execute(world,player,"execute unless entity @e[type="+kind+",tag=!"+tag+"]",permission,trace),"commands.execute.conditional.fail_count",2);
                        count(execute(world,player,"execute if entity @e[type="+kind+",tag=]",permission,trace),"commands.execute.conditional.pass_count",1);
                        count(execute(world,player,"execute if entity @e[type="+kind+",tag=!]",permission,trace),"commands.execute.conditional.pass_count",2);
                        response(execute(world,player,"execute unless entity @e[type="+kind+",tag=missing]",permission,trace),"commands.execute.conditional.pass");
                        response(execute(world,player,"execute if entity @e[type="+kind+",tag=every,tag=!every]",permission,trace),"commands.execute.conditional.fail");
                        observations+=8;
                    }
                    eq(world.selectorLivingCount(family,List.of("every")),OptionalLong.of(2));
                    check(execute(world,player,"execute if entity @e[type="+kind+",tag="+tag+"] run say yes",2,trace).isPresent(),"redirected "+kind);
                    eq(trace,List.of("say yes"));trace.clear();
                    check(execute(world,player,"execute unless entity @e[type="+kind+"] run say no",2,trace).isPresent(),"redirected failed unless "+kind);
                    eq(trace,List.of());
                    count(execute(world,player,"execute if entity @e[type="+kind+",distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                    count(execute(world,player,"execute if entity @e[type="+kind+",x=21,dx=-1,y=64,dy=0,z=8,dz=0]",2,trace),"commands.execute.conditional.pass_count",1);
                    count(execute(world,player(DEEP),"execute if entity @e[type="+kind+",x=8,distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                    response(execute(world,player,"execute unless entity @e[type="+kind+",distance=30..31]",2,trace),"commands.execute.conditional.pass");
                    for(String denied:List.of("execute as @e[type="+kind+"] run say no","execute at @e[type="+kind+"] run say no",
                            "execute as @e[type="+kind+",distance=..10] run say no","execute if entity @e[type="+kind+",sort=random] run say no",
                            "execute if entity @e[type=!"+kind+"] run say no","execute if entity @e[type="+kind+",nbt={}] run say no"))
                        check(execute(world,player,denied,2,trace).isEmpty(),"unsupported resident selector "+denied);
                    for(int denied:List.of(0,1))check(execute(world,player,"execute if entity @e[type="+kind+"] run say no",denied,trace).isEmpty(),"permission "+kind);
                }
                for(String kind:List.of("villager","creaking","armor_stand","falling_block","fixture:zombie")){
                    check(execute(world,player,"execute if entity @e[type="+kind+"] run say no",2,trace).isEmpty(),"new unsupported body "+kind);
                }
                eq(a.loadedColumns(),loadedA);eq(b.loadedColumns(),loadedB);eq(world.gameTime(),time);
                eq(a.pendingTransfers(),dirtyA);eq(b.pendingTransfers(),dirtyB);eq(generation.get(),0);
                b.unload(WEST);for(String kind:families){
                    check(world.selectorLivingCount("minecraft:"+kind,List.of()).isEmpty(),"withdrawn "+kind);
                    count(execute(world,player,"execute if entity @e[type="+kind+",distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                    check(execute(world,player(DEEP),"execute unless entity @e[type="+kind+",distance=..10] run say no",2,trace).isEmpty(),"withdrawn local spatial cut");
                }
                b.activate(WEST);for(String kind:families)eq(world.selectorLivingCount("minecraft:"+kind,List.of()),OptionalLong.of(3));
            }
            eq(aDisk.read(WEST).entities(),westRows);eq(aDisk.read(EAST).entities(),eastRows);eq(bDisk.read(WEST).entities(),deepRows);
            eq(observations,336);System.out.println("stock living exact conditions: 7 species, 28 physical rows in 2 realms,336 plain plus 70 spatial terminal replies,2 cold admissions; permission, unsupported/mutation selectors, withdrawal and unchanged Anvil");
        }finally{clean(scratch);}
    }
    private static void uncertainLivingCounts()throws Exception{
        Path root=Files.createTempDirectory("selector-living-uncertain");
        try{
            var disk=new ItemEntityAnvil(root);
            var opaque=new LinkedHashMap<>(living("blaze",U1,8.5,10,"one").children());opaque.remove("UUID");
            var badTags=new LinkedHashMap<>(living("zombie",U2,9.5,10,"one").children());badTags.put("Tags",new StringTag("not a list"));
            var known=living("cow",U3,10.5,10,"one");
            disk.initializeIfAbsent(WEST,List.of(new CompoundTag(opaque),new CompoundTag(badTags),known),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(WEST)){
                level.settleBetweenTicks();level.startWork(WEST,true);level.startWork(WEST,false);
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                for(int i=0;i<2;i++){
                    check(owner.selectorLivingCount("minecraft:blaze",Set.of(WEST),List.of()).isEmpty(),"opaque blaze");
                    check(owner.selectorLivingCount("minecraft:zombie",Set.of(WEST),List.of("!missing")).isEmpty(),"bad zombie tags");
                    eq(owner.selectorLivingCount("minecraft:zombie",Set.of(WEST),List.of()),OptionalLong.of(1));
                    eq(owner.selectorLivingCount("minecraft:cow",Set.of(WEST),List.of("one")),OptionalLong.of(1));
                    eq(owner.selectorLivingCount("minecraft:sheep",Set.of(WEST),List.of()),OptionalLong.of(0));
                    check(owner.selectorLivingCount("minecraft:villager",Set.of(WEST),List.of()).isEmpty(),"unsupported villager");
                }
            }
        }finally{clean(root);}
    }
    private static CompoundTag nonLiving(String type,int number,double x,String...tags)throws Exception{
        var id=new UUID(17890,number);var kind="minecraft:"+type;
        var fields=new LinkedHashMap<String,Tag>(item(id,x,64,1).children());
        fields.put("id",new StringTag(kind));fields.remove("Item");
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        switch(type){
            case "item"->fields.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
            case "experience_orb"->{fields.put("Value",new ShortTag((short)3));fields.put("Count",new IntTag(1));}
            case "snowball"->fields.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id(kind),1,List.of())));
            case "firework_rocket"->{fields.put("Life",new IntTag(1));fields.put("LifeTime",new IntTag(50));
                fields.put("FireworksItem",StockItemData.toSavedPlay(new Stack(StockItemData.id(kind),1,List.of())));}
            default->throw new IllegalArgumentException();
        }
        if(tags.length>0)fields.put("Tags",new ListTag(8,Arrays.stream(tags).map(t->(Tag)new StringTag(t)).toList()));
        return new CompoundTag(fields);
    }
    private static void nonlivingConditions()throws Exception{
        var kinds=List.of("item","experience_orb","snowball","firework_rocket");
        Path scratch=Files.createTempDirectory("selector-stock-nonliving");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(root);seedTerrain(root,OVERWORLD,-64);seedTerrain(root,DEEP,0);
            var aDisk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            var bDisk=new ItemEntityAnvil(root.resolve("dimensions/fixture/deep/entities"));
            var west=new ArrayList<CompoundTag>();var east=new ArrayList<CompoundTag>();var deep=new ArrayList<CompoundTag>();
            for(int i=0;i<kinds.size();i++){
                var kind=kinds.get(i);
                west.add(nonLiving(kind,10*i+1,8.5,"every","one","one"));
                east.add(nonLiving(kind,10*i+2,20.5));
                deep.add(nonLiving(kind,10*i+3,8.5,"every"));
            }
            // Ordinary stationary arrow requires the real held matching stone.
            for(var dimension:List.of(OVERWORLD,DEEP)){
                var p=WEST;var doc=ChunkNbtDocument.createFull(p,dimension.equals(OVERWORLD)?-4:0);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                var registry=VanillaWorldRegistries.v26_4_1();
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),0);
                palette.set(8,0,8,registry.blockStates().decode(new StringTag("minecraft:stone")));
                try(var file=AnvilRegionFile.open(root.resolve("dimensions/"+dimension.replace(':','/')+"/region"),0,0,false)){
                    doc.withTag(new CompoundTag(f)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),palette))
                            .writeTo(file,AnvilCompression.DEFLATE,77);
                }
            }
            west.add(StockEmbeddedArrowSourceTest.row(801,null,new Vec3(8.5,64.25,8.5),15,0));
            deep.add(StockEmbeddedArrowSourceTest.row(802,null,new Vec3(8.5,64.25,8.5),15,0));
            aDisk.initializeIfAbsent(WEST,west,0,()->{});aDisk.initializeIfAbsent(EAST,east,0,()->{});bDisk.initializeIfAbsent(WEST,deep,0,()->{});
            var generation=new AtomicInteger();var trace=new ArrayList<String>();int observations=0;
            for(int cold=0;cold<2;cold++)try(var save=SavedWorldStart.open(root);var world=world(root,save,generation)){
                world.bindItems(save,new AtomicInteger()::incrementAndGet);
                var a=world.liveItems(OVERWORLD).orElseThrow();var b=world.liveItems(DEEP).orElseThrow();
                for(var dim:List.of(OVERWORLD,DEEP))prepare(world.level(dim));
                for(var at:accessible(world.level(OVERWORLD)))a.activate(at);
                for(var at:accessible(world.level(DEEP)))b.activate(at);
                eq(a.embeddedArrowViews().size(),1);eq(b.embeddedArrowViews().size(),1);
                for(var kind:kinds){
                    var player=player(OVERWORLD);
                    for(var test:List.of(new String[]{"","3"},new String[]{",tag=every","2"},new String[]{",tag=!every","1"},
                            new String[]{",tag=one,tag=every","1"},new String[]{",tag=","1"},new String[]{",tag=!","2"},
                            new String[]{",sort=nearest,limit=2","2"},new String[]{",sort=furthest,distance=..10","1"},
                            new String[]{",x=21,dx=-1,y=64,dy=0,z=8,dz=0","1"})){
                        count(execute(world,player,"execute if entity @e[type="+kind+test[0]+"]",2,trace),"commands.execute.conditional.pass_count",Integer.parseInt(test[1]));
                        observations++;
                    }
                    response(execute(world,player,"execute unless entity @e[type="+kind+",tag=missing]",2,trace),"commands.execute.conditional.pass");
                    check(execute(world,player,"execute as @e[type="+kind+"] run say no",2,trace).isEmpty(),"new nonliving target authority");
                    check(execute(world,player,"execute if entity @e[type="+kind+"] run say no",1,trace).isEmpty(),"new nonliving permission");
                    check(execute(world,player,"execute if entity @e[type="+kind+",sort=random] run say no",2,trace).isEmpty(),"random draw owner");
                }
                count(execute(world,player(OVERWORLD),"execute if entity @e[type=arrow,tag=]",2,trace),"commands.execute.conditional.pass_count",2);
                count(execute(world,player(OVERWORLD),"execute if entity @e[type=arrow,distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                b.unload(WEST);
                for(var kind:kinds)check(world.selectorStockCount("minecraft:"+kind,List.of()).isEmpty(),"withdrawn nonliving cut");
                b.activate(WEST);eq(world.selectorStockCount("minecraft:experience_orb",List.of("every")),OptionalLong.of(2));
                eq(generation.get(),0);eq(trace,List.of());check(!a.pendingTransfers()&&!b.pendingTransfers(),"selector changed storage owner");
            }
            eq(aDisk.read(WEST).entities(),west);eq(aDisk.read(EAST).entities(),east);eq(bDisk.read(WEST).entities(),deep);
            eq(observations,72);
            System.out.println("ok: 5 admitted nonliving kinds, 14 physical roots, 76 exact bounded/ordered replies, two cold worlds, no target/RNG/ticket/write grants");
        }finally{clean(scratch);}
    }
    private static void nonlivingMalformed()throws Exception{
        Path root=Files.createTempDirectory("selector-stock-nonliving-malformed");
        try{
            var disk=new ItemEntityAnvil(root);var rows=new ArrayList<CompoundTag>();
            var kinds=List.of("item","experience_orb","snowball","firework_rocket");
            for(int i=0;i<kinds.size();i++){
                var fields=new LinkedHashMap<>(nonLiving(kinds.get(i),199+i,8.5).children());
                fields.put("Tags",new StringTag("wrong type"));rows.add(new CompoundTag(fields));
            }
            disk.initializeIfAbsent(WEST,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(WEST)){
                level.settleBetweenTicks();level.startWork(WEST,true);level.startWork(WEST,false);
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                for(var kind:kinds){
                    var family="minecraft:"+kind;eq(owner.selectorStockCount(family,Set.of(WEST),List.of()),OptionalLong.of(1));
                    check(owner.selectorStockCount(family,Set.of(WEST),List.of("!missing")).isEmpty(),"malformed tag became absence "+kind);
                    var area=StockResidentSelectorArea.resolve(Map.of("distance","..10"),new Vec3(8,64,8));
                    check(owner.selectorResidentArea(family,Set.of(WEST),List.of(""),area).isEmpty(),"malformed spatial tag accepted "+kind);
                }
            }
            eq(disk.read(WEST).entities(),rows);
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--nonliving")){nonlivingConditions();nonlivingMalformed();return;}
        if(args.length==1&&args[0].equals("--old-living-probe")){allLivingCounts(true);return;}
        if(args.length==1&&args[0].equals("--all-living")){allLivingCounts(false);uncertainLivingCounts();return;}
        if(args.length==1&&args[0].equals("--benchmark-index")){largeIndex(true);return;}
        if(args.length==1&&args[0].equals("--large-index")){largeIndex(false);indexedMovement();return;}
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
                    eq(trace,List.of("say yes"));System.out.println("ok");return;
                }
                if(baseline){
                    check(execute(world,player,"execute if entity @e[type=item] run say yes",2,trace).isPresent(),
                            "legacy owner refused plain item condition");
                    eq(trace,List.of("say yes"));
                    System.out.println("ok");return;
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
                count(execute(world,player,"execute if entity @e[type=item,distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                count(execute(world,player,"execute if entity @e[type=pig,distance=..10]",2,trace),"commands.execute.conditional.pass_count",1);
                for(String denied:List.of("execute as @e[type=item,distance=..10] run say no",
                        "execute if entity @e[type=item,sort=random] run say no",
                        "execute as @e[type=item] run say no","execute if entity @e[type=falling_block] run say no",
                        "execute as @e[type=pig,distance=..10] run say no",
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
        opaque();uncertainPigs();largeIndex(false);indexedMovement();allLivingCounts(false);uncertainLivingCounts();nonlivingConditions();nonlivingMalformed();
        System.out.println("StockAccessibleItemCountTest: actual two-level FULL resident cuts, item and pig type/tag count/limit/Alive and redirected conditions, permission/refusals, pickup and pig death before retirement, withdrawal/re-admission, opaque/nested/malformed rows; no selector generation");
    }
}

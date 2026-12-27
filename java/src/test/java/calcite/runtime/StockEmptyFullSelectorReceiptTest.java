package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** A real empty entity slot is a physical absence receipt, not a ticking admission. */
public final class StockEmptyFullSelectorReceiptTest {
    private static final ChunkPos C=new ChunkPos(0,0),ABSENT=new ChunkPos(1,0),EMPTY=new ChunkPos(-1,0),
            BODY=new ChunkPos(0,1),BAD=new ChunkPos(0,-1),ORPHAN=new ChunkPos(1,1),FAR=new ChunkPos(30,0),NEVER=new ChunkPos(90,90);
    private static final List<ChunkPos> FULL=List.of(C,ABSENT,EMPTY,BODY,BAD,ORPHAN,FAR);
    private static final String ZOMBIE="minecraft:zombie";
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item(ChunkPos at,int id){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(1789,id)),
                "Pos",vector(at.x()*16+8.5,75,at.z()*16+8.5),"Motion",vector(0,0,0),"NoGravity",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));
    }
    private static CompoundTag zombie(){
        return new CompoundTag(Map.of("id",new StringTag(ZOMBIE),"UUID",LiveItemEntities.uuidTag(new UUID(1789,2)),
                "Pos",vector(8.5,75,8.5),"Motion",vector(0,0,0),"Health",new FloatTag(20),"NoAI",new ByteTag((byte)1),
                "NoGravity",new ByteTag((byte)1),"Tags",new ListTag(8,List.of(new StringTag("one")))));
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-empty-full-selectors");
        try{
            var disk=new ItemEntityAnvil(dir);
            disk.initializeIfAbsent(C,List.of(zombie()),0,()->{});
            try(var region=AnvilRegionFile.open(dir,EMPTY.regionX(),EMPTY.regionZ(),true)){
                region.write(EMPTY,NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(EMPTY,List.of()))),AnvilCompression.DEFLATE);
            }
            disk.initializeIfAbsent(BODY,List.of(item(BODY,3)),0,()->{});
            try(var region=AnvilRegionFile.open(dir,BAD.regionX(),BAD.regionZ(),true)){
                var root=new LinkedHashMap<>(EntityChunkData.writeCurrent(BAD,List.of()).children());root.put("Entities",new StringTag("not list"));
                region.write(BAD,NbtCodec.writeNamed(new Named("",new CompoundTag(root))),AnvilCompression.DEFLATE);
            }
            Files.write(dir.resolve(ORPHAN.externalFilename()),new byte[]{1,2,3});
            var cBefore=disk.read(C);var emptyBefore=disk.read(EMPTY);var bodyBefore=disk.read(BODY);
            check(emptyBefore.digest().isPresent(),"explicit saved empty row missing");
            try(var level=ResidentWaterFallTest.level(0)){
                var holds=new ArrayList<AutoCloseable>();
                try{
                    for(var at:FULL)if(!at.equals(FAR))holds.add(level.holdSpawn(at));
                    level.restoreTickets(List.of(new TicketSavedData.Restored(FAR,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.UNKNOWN,33))));
                    level.settleBetweenTicks();for(var at:FULL){level.startWork(at,true);level.startWork(at,false);check(level.fullResident(at),"not actual FULL "+at);}
                    var owner=ResidentWaterFallTest.residents(level,disk,true);
                    var allGood=Set.of(C,ABSENT,EMPTY,FAR);
                    check(owner.selectorLivingCount(ZOMBIE,allGood,List.of("one")).isEmpty(),"unproved FULL cut counted");
                    owner.bindEmptySelectorFull(level);
                    var columns=owner.loadedColumns();var live=owner.mobViews();boolean dirty=owner.pendingTransfers();
                    var full=new HashSet<>(level.fullDemand());owner.inspectEmptySelectorFull(full);
                    eq(owner.selectorLivingCount(ZOMBIE,allGood,List.of("one")),OptionalLong.of(1));
                    eq(owner.selectorItemCount(allGood),OptionalLong.of(0));
                    eq(owner.loadedColumns(),columns);eq(owner.mobViews(),live);eq(owner.pendingTransfers(),dirty);
                    for(var refused:List.of(BODY,BAD,ORPHAN,NEVER)){
                        check(owner.selectorItemCount(Set.of(refused)).isEmpty(),"uncertain item slot "+refused);
                        check(owner.selectorLivingCount(ZOMBIE,Set.of(refused),List.of()).isEmpty(),"uncertain living slot "+refused);
                    }
                    eq(disk.read(C),cBefore);eq(disk.read(EMPTY),emptyBefore);eq(disk.read(BODY),bodyBefore);
                    check(disk.read(ABSENT).digest().isEmpty(),"absent column was written");
                    // A subsequent legitimate body owner supersedes an empty receipt.
                    owner.drop(null,new Stack(StockItemData.id("minecraft:stone"),1,List.of()),new Vec3(24.5,75,8.5),new Vec3(0,0,0),32767).orElseThrow();
                    eq(owner.selectorItemCount(allGood),OptionalLong.of(1));check(owner.loadedColumns().contains(ABSENT),"ordinary drop owner not admitted");
                    // Reheld FULL is a different demand: the old empty proof cannot survive it,
                    // even before a new inspection. A now nonempty physical row stays refused.
                    var old=level.fullEntityReceipt(FAR);
                    for(int i=0;i<=calcite.game.ChunkTickets.Type.UNKNOWN.timeout;i++)level.ageTickets(true);
                    level.settleBetweenTicks();
                    check(level.fullEntityReceipt(FAR)==null,"withdrawn FULL receipt still exists");
                    check(owner.selectorItemCount(Set.of(FAR)).isEmpty(),"withdrawn empty proof still counted");
                    disk.initializeIfAbsent(FAR,List.of(item(FAR,99)),0,()->{});
                    level.restoreTickets(List.of(new TicketSavedData.Restored(FAR,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.UNKNOWN,33))));
                    level.settleBetweenTicks();level.startWork(FAR,true);
                    long waitUntil=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                    while(!level.fullResident(FAR)&&System.nanoTime()<waitUntil){level.startWork(FAR,false);Thread.sleep(1);}
                    var renewed=level.fullEntityReceipt(FAR);check(renewed!=null&&!renewed.equals(old),"FULL rehold did not change receipt old="+old+" new="+renewed+" held="+level.fullDemand().contains(FAR)+" loading="+level.loadingLevel(FAR));
                    check(owner.selectorItemCount(Set.of(FAR)).isEmpty(),"stale empty proof after rehold");
                    owner.inspectEmptySelectorFull(new HashSet<>(level.fullDemand()));
                    check(owner.selectorItemCount(Set.of(FAR)).isEmpty(),"nonempty renewed slot was treated as empty");
                    check(!owner.loadedColumns().contains(FAR),"selector inspection admitted a real body");
                    // The actual existing admission remains the only path to a nonempty body.
                    owner.activate(FAR);eq(owner.selectorItemCount(Set.of(FAR)),OptionalLong.of(1));
                    eq(owner.selectorLivingCount(ZOMBIE,Set.of(FAR),List.of()),OptionalLong.of(0));
                }finally{for(var h:holds)h.close();}
            }
            eq(disk.read(C),cBefore);eq(disk.read(EMPTY),emptyBefore);eq(disk.read(BODY),bodyBefore);
            eq(disk.read(FAR).entities(),List.of(item(FAR,99)));eq(Files.readAllBytes(dir.resolve(ORPHAN.externalFilename())).length,3);
            System.out.println("empty FULL physical receipt: absent/saved empty, nonempty/corrupt/orphan/unheld refusals, native owner epoch invalidation/rehold, existing drop/materialization, no new real owners or sidecar writes from inspection");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native Hanging.tick removes below-world cushions before a drop/sound/survival check. */
public final class StockBelowWorldCushionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String[] COLORS={"white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black"};
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(UUID id,String color,double y,boolean silent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cushion"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(8.5,y,8.5));f.put("Motion",vec(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(45),new FloatTag(0))));
        f.put("block_pos",new IntArrayTag(new int[]{8,(int)Math.floor(y),8}));f.put("color",new StringTag(color));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static Map<UUID,CompoundTag> rows(ItemEntityAnvil d)throws Exception{
        var out=new LinkedHashMap<UUID,CompoundTag>();
        for(var row:d.read(COL).entities())out.put(LiveItemEntities.uuid(row.children().get("UUID")),row);
        return out;
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds)throws Exception{
        var shapes=MovementShapeCatalog.builtin();
        // Native void removal performs no terrain mutation or loot.
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,()->{throw new AssertionError("unexpected drop UUID");});
        if(seeds!=null)o.bindBodySeeds(seeds,()->123L);
        o.activate(COL);return o;
    }
    private static void matrix(TicketedStockLevel level,Path dir)throws Exception{
        var saved=new LinkedHashMap<UUID,CompoundTag>();var keep=new LinkedHashMap<UUID,CompoundTag>();int i=0;
        double edge=-128;
        for(String dye:COLORS)for(boolean silent:List.of(false,true))for(double y:List.of(Math.nextDown(edge),edge,Math.nextUp(edge))){
            var id=new UUID(1753,++i);var row=row(id,dye,y,silent);saved.put(id,row);if(y>=edge)keep.put(id,row);
        }
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.copyOf(saved.values()),0,()->{});
        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(null,0);var expected=new RegionCounters.Seeds(null,0);
        var o=owner(level,disk,ids,seeds);
        // Admission reserves native constructor IDs/seeds in stored order
        // only for the narrow below-world bodies; destruction is a tick.
        for(int n=1;n<=32;n++)expected.take(n,123);
        eq(rows(disk),saved,"not removed at load");
        var stale=o.prepareResidents(List.of(COL),Map.of(COL,1L));
        eq(o.tickPrepared(stale,List.of(COL),Map.of(COL,2L),0,2),false,"stale turn");
        o.tick(List.of(),1,2);o.flush(1,()->{});eq(rows(disk),saved,"not entity ticking");
        o.tick(List.of(COL),2,2);o.flush(2,()->{});
        // Compare physical roots including all color/anchor/position bits;
        // surviving edge/above and their opaque saved fields are untouched.
        eq(rows(disk),keep,"native void removals");
        eq(ids.get(),32,"constructor IDs");eq(seeds.snapshot(),expected.snapshot(),"constructor seed draws only");
        eq(o.views().size(),0,"no loose items");
        o.unload(COL);var cold=owner(level,new ItemEntityAnvil(dir),ids,seeds);
        cold.tick(List.of(COL),3,2);cold.flush(3,()->{});
        eq(rows(disk),keep,"cold exact survivors");eq(ids.get(),32,"no repeat void ID");
        eq(seeds.snapshot(),expected.snapshot(),"no second draw");
    }
    private static void refused(TicketedStockLevel level,Path dir,String kind)throws Exception{
        var id=new UUID(1753,1);var f=new LinkedHashMap<>(row(id,"red",-128.01,true).children());var extra=new ArrayList<CompoundTag>();
        switch(kind){
            case "color"->f.put("color",new StringTag("future"));
            case "anchor"->f.put("block_pos",new IntArrayTag(new int[]{9,-129,8}));
            case "rotation"->f.put("Rotation",new ListTag(5,List.of(new FloatTag(Float.NaN),new FloatTag(0))));
            case "position"->f.put("Pos",vec(8.5,Double.NaN,8.5));
            case "column"->f.put("Pos",vec(16.5,-129,8.5));
            case "extra"->f.put("CustomName",new StringTag("named"));
            case "duplicate"->extra.add(row(id,"blue",-129,false));
            case "nested"->extra.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(1753,2)),
                    "Passengers",new ListTag(10,List.of(row(new UUID(1753,3),"white",-129,false))))));
        }
        extra.add(new CompoundTag(f));
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,extra,0,()->{});
        var ids=new AtomicInteger();var seeds=kind.equals("unbound")?null:new RegionCounters.Seeds(null,0);
        var o=owner(level,disk,ids,seeds);o.tick(List.of(COL),1,2);o.flush(1,()->{});
        eq(disk.read(COL).entities(),extra,kind+" saved unchanged");
        eq(ids.get(),0,kind+" no selected constructor");eq(o.views().size(),0,kind+" no drops");
    }
    private static void crossDuplicate(TicketedStockLevel level,Path dir)throws Exception{
        var east=new ChunkPos(1,0);try(var hold=level.holdSpawn(east)){
            level.settleBetweenTicks();level.startWork(east,true);level.startWork(east,false);
            var id=new UUID(1753,1);var west=row(id,"red",-129,true);
            var fields=new LinkedHashMap<>(row(id,"blue",-129,false).children());
            fields.put("Pos",vec(24.5,-129,8.5));fields.put("block_pos",new IntArrayTag(new int[]{24,-129,8}));
            var other=new CompoundTag(fields);var disk=new ItemEntityAnvil(dir);
            disk.initializeIfAbsent(COL,List.of(west),0,()->{});disk.initializeIfAbsent(east,List.of(other),0,()->{});
            var ids=new AtomicInteger();var o=owner(level,disk,ids,new RegionCounters.Seeds(null,0));
            o.activate(east);o.tick(List.of(COL,east),1,2);o.flush(1,()->{});
            eq(disk.read(COL).entities(),List.of(west),"cross owner ambiguous west retained");
            eq(disk.read(east).entities(),List.of(other),"cross owner ambiguous east retained");
            eq(ids.get(),1,"ambiguous second constructor refused");
        }
    }
    private static void staleDisk(TicketedStockLevel level,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);var old=row(new UUID(1753,1),"red",-129,true);
        var replacement=row(new UUID(1753,2),"blue",-128,true);
        disk.initializeIfAbsent(COL,List.of(old),0,()->{});
        var o=owner(level,disk,new AtomicInteger(),new RegionCounters.Seeds(null,0));
        disk.write(Map.of(COL,disk.read(COL)),Map.of(COL,List.of(replacement)),2,()->{});
        o.tick(List.of(COL),1,2);
        boolean refused=false;
        try{o.flush(3,()->{throw new AssertionError("stale before-image opened a write");});}
        catch(java.io.IOException expected){refused=true;}
        eq(refused,true,"physical stale saved owner rejected");
        eq(disk.read(COL).entities(),List.of(replacement),"stale owner leaves real replacement");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("below-world-cushions");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            matrix(level,root.resolve("matrix"));
            for(String kind:List.of("color","anchor","rotation","position","column","extra","duplicate","nested","unbound"))
                refused(level,root.resolve(kind),kind);
            crossDuplicate(level,root.resolve("cross-duplicate"));
            staleDisk(level,root.resolve("stale-disk"));
            eq(StockBelowWorldCushion.read(row(new UUID(0,1),"white",Math.nextDown(-64.0),false),COL,0),new UUID(0,1),"other dimension threshold");
            System.out.println("StockBelowWorldCushionTest: 32 native quiet void removals, 64 exact edge/above survivors, all dyes/Silent flags, ordered constructor IDs/seeds, stale/tick/cold controls, cross-owner duplicate, stale disk CAS, 9 opaque refusals");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual bounded stock Hanging tick/check_hanging/hanging_loot owner without an audience. */
public final class StockHeadlessCushionSupportTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String[] COLORS={"white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black"};
    private static final String[] SUPPORT={"stone","dirt","bedrock","grass_block"};
    private static final long BASE=0x1753, NOW=46;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Vec3 at(int i){return new Vec3(3.5+i%8,64,3.5+i/8);}
    private static int block(String id){
        return id.equals("grass_block")?REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:grass_block"),
                "properties",new CompoundTag(Map.of("snowy",new StringTag("false")))))):REG.blockStates().decode(new StringTag("minecraft:"+id));
    }
    private static CompoundTag row(int i){
        var p=at(i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cushion"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1753,i+1)));
        f.put("Pos",vec(p));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(45),new FloatTag(0))));
        f.put("block_pos",new IntArrayTag(new int[]{(int)p.x(),(int)p.y(),(int)p.z()}));
        f.put("color",new StringTag(COLORS[i/2]));if((i&1)==1)f.put("Silent",new ByteTag((byte)1));
        f.put("Fire",new ShortTag((short)0));return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                          RegionCounters.Seeds seeds,AtomicInteger sounds,boolean drops)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var p=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        var o=new LiveItemEntities(p,disk,ids::incrementAndGet,()->{throw new AssertionError("unseeded body birth");});
        o.bindBodySeeds(seeds,()->NOW);o.bindHeadlessCushionSupport(()->drops,sounds::incrementAndGet);
        o.activate(COL);return o;
    }
    private static void support(TicketedStockLevel level,int i,String block)throws Exception{
        var p=at(i);level.editable(COL).orElseThrow().world().setBlock((int)p.x(),63,(int)p.z(),block(block));
    }
    private static void ticks(LiveItemEntities o,int first,int last)throws Exception{for(int tick=first;tick<=last;tick++)o.tick(List.of(COL),tick,2);}
    private static void matrix(TicketedStockLevel level,Path dir,boolean drops)throws Exception{
        var initial=new ArrayList<CompoundTag>();
        for(int i=0;i<32;i++){initial.add(row(i));support(level,i,SUPPORT[i%4]);}
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,initial,0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();
        var seeds=new RegionCounters.Seeds(BASE,0);var o=owner(level,disk,ids,seeds,sounds,drops);
        try{
            eq(ids.get(),32,"admitted stock constructors");
            ticks(o,1,101);o.flush(101,()->{});
            eq(disk.read(COL).entities(),initial,"valid anchored cushions survive first native due");
            eq(sounds.get(),0,"no sound on survival");
            for(int i=0;i<32;i++)support(level,i,"air");
            ticks(o,102,201);o.flush(201,()->{});
            eq(disk.read(COL).entities(),initial,"support change waits exactly for native counter");
            o.tick(List.of(COL),202,2);o.flush(202,()->{});
            eq(sounds.get(),16,"only non-Silent breaks consume sound seed regardless drop rule");
            eq(ids.get(),drops?64:32,"ordinary drop constructor count");
            eq(o.views().size(),drops?32:0,"physical colored drops");
            var saved=disk.read(COL).entities();eq(saved.size(),drops?32:0,"all broken cushion rows removed");
            if(drops)for(int i=0;i<32;i++){
                var v=o.views().get(i);var birth=ItemBodyRandom.made(RegionCounters.mix(BASE^(33+i)),true);
                eq(v.entity(),33+i,"birth identity");eq(v.uuid(),birth.uuid(),"native constructor UUID");
                eq(v.position(),at(i),"native cushion drop location");
                eq(v.velocity(),birth.motion(),"native constructor motion");eq(v.yaw(),birth.yaw(),"native constructor yaw");
                eq(v.stack().item(),StockItemData.id("minecraft:"+COLORS[i/2]+"_cushion"),"native colored stack");
                eq(v.stack().count(),1,"native one item");
                var f=saved.stream().filter(t->birth.uuid().equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
                eq(f.get("id"),new StringTag("minecraft:item"),"native physical item");
                eq(f.get("Pos"),vec(at(i)),"physical drop position");eq(f.get("Motion"),vec(birth.motion()),"physical drop motion");
                eq(f.get("PickupDelay"),new ShortTag((short)10),"native untouched pickup delay");
                eq(f.get("Age"),new ShortTag((short)0),"no same-turn double tick");
            }
            o.unload(COL);var cold=owner(level,new ItemEntityAnvil(dir),ids,seeds,sounds,drops);
            eq(cold.views().size(),drops?32:0,"cold item ownership");
            eq(sounds.get(),16,"cold reopen does not repeat break");
        }finally{for(int i=0;i<32;i++)support(level,i,"air");}
    }
    private static void coldClock(TicketedStockLevel level,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(1)),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var seeds=new RegionCounters.Seeds(BASE,0);
        support(level,1,"air");
        var o=owner(level,disk,ids,seeds,sounds,false);
        ticks(o,1,100);o.flush(100,()->{});eq(disk.read(COL).entities(),List.of(row(1)),"not due");
        o.unload(COL);o=owner(level,disk,ids,seeds,sounds,false);
        var stale=o.prepareResidents(List.of(COL),Map.of(COL,1L));
        eq(o.tickPrepared(stale,List.of(COL),Map.of(COL,2L),101,2),false,"stale turn does not count");
        for(int t=101;t<105;t++)o.tick(List.of(),t,2);
        ticks(o,105,204);o.flush(204,()->{});eq(disk.read(COL).entities(),List.of(row(1)),"cold transient clock starts at zero");
        o.tick(List.of(COL),205,2);o.flush(205,()->{});
        eq(disk.read(COL).entities(),List.of(),"silent due with drops disabled");eq(sounds.get(),0,"Silent never draws a level sound seed");
        eq(ids.get(),2,"only source admission constructors");
    }
    private static void refused(TicketedStockLevel level,Path dir,String kind)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(0)),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var seeds=new RegionCounters.Seeds(BASE,0);
        support(level,0,"stone");
        var o=owner(level,disk,ids,seeds,sounds,true);ticks(o,1,100);
        support(level,0,kind.equals("unknown")?"blue_ice":"air");
        if(kind.equals("fluid"))level.editable(COL).orElseThrow().world().setBlock(3,64,3,block("water"));
        if(kind.equals("covered"))level.editable(COL).orElseThrow().world().setBlock(3,64,3,block("stone"));
        if(kind.equals("player")){
            var p=new Vec3(8.5,64,8.5);var z=new Vec3(0,0,0);
            var physics=new AuthoritativeMovement.Physics(p,z,true,false,false,false,null,false);
            level.enter(707,new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                    AuthoritativeMovement.Profile.SURVIVAL,p,p,z,0,0,0,false,0,true,false));
        }
        try{
            o.tick(List.of(COL),101,2);o.flush(101,()->{});
            eq(disk.read(COL).entities(),List.of(row(0)),kind+" fail closed");
            eq(o.views().size(),0,kind+" no drop");eq(sounds.get(),0,kind+" no partial sound seed");
        }finally{
            if(kind.equals("player"))level.leave(707);
            level.editable(COL).orElseThrow().world().setBlock(3,64,3,0);support(level,0,"air");
        }
    }
    private static void mixedOrder(TicketedStockLevel level,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);var r=row(0);
        var opaque=new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1753,37)),"Pos",vec(new Vec3(7.5,64,7.5))));
        disk.initializeIfAbsent(COL,List.of(r,opaque),0,()->{});
        var ids=new AtomicInteger();var sound=new AtomicInteger();var o=owner(level,disk,ids,new RegionCounters.Seeds(BASE,0),sound,true);
        support(level,0,"air");ticks(o,1,101);o.flush(101,()->{});
        eq(disk.read(COL).entities(),List.of(r,opaque),"unknown entity ordering retained");eq(sound.get(),0,"no ordering draw");
    }
    private static void staleDisk(TicketedStockLevel level,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(0)),0,()->{});
        var ids=new AtomicInteger();var sound=new AtomicInteger();var o=owner(level,disk,ids,new RegionCounters.Seeds(BASE,0),sound,true);
        support(level,0,"air");ticks(o,1,100);
        var replaced=row(1);disk.write(Map.of(COL,disk.read(COL)),Map.of(COL,List.of(replaced)),3,()->{});
        o.tick(List.of(COL),101,2);o.flush(101,()->{});
        eq(disk.read(COL).entities(),List.of(replaced),"stale before-image retained");
        eq(sound.get(),0,"stale before-image consumes no sound draw");eq(ids.get(),1,"stale before-image consumes no drop birth");
    }
    // Direct complete native Calx MovementStates.outline_boxes plus
    // full-collision and partial-suffocation witness. The Java runtime
    // reads this same pinned stock state/collision catalog at each due cut.
    private static void nativeOutlineTable()throws Exception{
        var shapes=MovementShapeCatalog.builtin();var proof=new StringBuilder();
        int dry=0,wet=0,full=0;
        for(int state=0;state<REG.blockStates().size();state++){
            String key=REG.commandText(state);int i=key.indexOf('[');
            String name=i<0?key:key.substring(0,i);
            if(!name.endsWith("_slab")&&!name.endsWith("_stairs"))continue;
            var outline=LiveItemPhysics.staticDryCushionOutline(shapes,REG,state);
            if(key.contains("waterlogged=true")){eq(outline,null,"wet state refusal "+key);wet++;continue;}
            if(outline==null)throw new AssertionError("missing dry stock outline "+key);
            proof.append(state).append(' ').append(Double.doubleToRawLongBits(outline.minY())).append(' ')
                    .append(Double.doubleToRawLongBits(outline.maxY())).append(' ').append(outline.full())
                    .append(' ').append(outline.anchors(.5,0)).append(' ').append(outline.anchors(1,0)).append('\n');
            dry++;if(outline.full())full++;
        }
        eq(dry,4398,"native dry slab and stair count");eq(full,106,"native whole slab count");
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(proof.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        eq(hash,"5698e5bed67df0b4ba4b55231c7756c9957fa930a9acac3df9f9583878be0805","actual native outline/full table");
        System.out.println("native cushion outline union: "+dry+" exact dry stock states (two anchor heights each), "+wet+" wet states refused");
    }
    public static void main(String[] args)throws Exception{
        nativeOutlineTable();
        Path root=Files.createTempDirectory("stock-headless-cushion");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            matrix(level,root.resolve("drops"),true);matrix(level,root.resolve("no-drops"),false);
            coldClock(level,root.resolve("cold-clock"));
            for(String kind:List.of("unknown","fluid","covered","player"))refused(level,root.resolve(kind),kind);
            mixedOrder(level,root.resolve("mixed-order"));
            staleDisk(level,root.resolve("stale-disk"));
            System.out.println("StockHeadlessCushionSupportTest: 64 actual stock support breaks, 64 preceding native survival checks, all 16 dyes & both Silent/drop flags; 32 exact seeded physical drops, 32 audible draw/32 Silent no-draw; cold 101-turn clock/stale/idle, six headless/shape/order/stale refusals");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}

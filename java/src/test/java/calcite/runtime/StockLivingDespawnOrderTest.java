package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Existing ordinary loaded mobs: native checkDespawn before body tick and death retirement. */
public final class StockLivingDespawnOrderTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1741,1);
    private static final Vec3 ZERO=new Vec3(0,0,0),START=new Vec3(8.5,75,8.5),MOTION=new Vec3(.002,-.003,.006);
    private static void eq(Object a,Object b,String why){
        if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(String species,int mode){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(MOTION));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(mode==3||mode==7?1:0));
        f.put("DeathTime",new ShortTag((short)(mode==3||mode==7?0:mode==6?19:15)));
        f.put("HurtTime",new ShortTag((short)0));f.put("Fire",new ShortTag((short)(mode==3||mode==7?20:0)));
        f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));
        f.put("PortalCooldown",new IntTag(0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)(mode==5?1:0)));f.put("LeftHanded",new ByteTag((byte)0));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void player(LiveItemEntities owner,double x){
        var at=new Vec3(x,75,8.5);
        var state=new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),
                new Profile(Mode.SURVIVAL,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(1741,100),100,state);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.bindBodySeeds(seeds,()->0L);o.bindResidentIdleAmbient(sounds::add);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);
            if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows)throws Exception{
        var first=rows.getFirst();String species=first[0];int mode=Integer.parseInt(first[1]);
        var input=initial(species,mode);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(7593L,0);
        var o=owner(level,disk,ids,seeds,sounds);int deaths=0;
        var previous=List.of(input);
        for(var s:rows){
            int turn=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String message=species+"/"+mode+"/"+turn;
            if(id!=ids.get()){
                o.unload(COL);disk=new ItemEntityAnvil(root);
                o=owner(level,disk,ids,seeds,sounds);
                eq(disk.read(COL).entities(),previous,message+" cold physical input");
            }
            eq(ids.get(),id,message+" constructor count");
            if(mode==2||mode==5||mode==7)player(o,mode==2&&turn<=2?136.5:137.5);
            boolean peaceful=Boolean.parseBoolean(s[4]),listed=Boolean.parseBoolean(s[5]),ticking=Boolean.parseBoolean(s[6]),exists=Boolean.parseBoolean(s[7]);
            var active=ticking?List.of(COL):List.<ChunkPos>of();var listing=listed?Map.of(COL,1L):Map.<ChunkPos,Long>of();
            if(turn==1&&peaceful){
                var cut=o.prepareResidents(active,listing);
                eq(o.tickPrepared(cut,active,Map.of(COL,999L),turn,0),false,message+" stale cut");
                eq(disk.read(COL).entities(),previous,message+" stale physical input");
            }
            o.tick(active,listing,turn,peaceful?0:2);o.flush(turn,()->{});
            var saved=new ItemEntityAnvil(root).read(COL).entities();
            deaths+=Integer.parseInt(s[8]);
            eq(o.mobDeaths().size(),deaths,message+" death event not mistaken for discard");
            eq(sounds.size(),0,message+" native no sound");eq(Integer.parseInt(s[9]),0,message+" native sound count");
            if(exists){
                eq(saved.size(),1,message+" physical count");var f=saved.getFirst().children();
                var expected=new LinkedHashMap<String,Tag>(previous.getFirst().children());
                expected.put("Health",new FloatTag(Float.intBitsToFloat(Integer.parseInt(s[10]))));
                expected.put("DeathTime",new ShortTag(Short.parseShort(s[11])));
                expected.put("Fire",new ShortTag(Short.parseShort(s[12])));
                expected.put("Motion",vec(new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(s[13])),
                        Double.longBitsToDouble(Long.parseUnsignedLong(s[14])),Double.longBitsToDouble(Long.parseUnsignedLong(s[15])))));
                for(var e:expected.entrySet())eq(f.get(e.getKey()),e.getValue(),message+" physical "+e.getKey());
                eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseUnsignedLong(s[16]),message+" body random seed");
                eq(o.mobViews().size(),1,message+" loaded resident");
                if(!ticking)eq(saved,previous,message+" non-ticking leaves entire record unchanged");
            }else{
                eq(saved,List.of(),message+" retired physical record");eq(o.mobViews().size(),0,message+" not alive");
                eq(o.bodyRandomState(ID),Optional.empty(),message+" no retained random");
            }
            // A despawning lethal fire body must not start loot/XP construction at all.
            eq(o.views().size(),0,message+" no item or loot publication");
            eq(o.orbViews().size(),0,message+" no XP publication");
            eq(ids.get(),id,message+" no additional constructor");
            previous=saved;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,sounds);
        eq(o.mobViews().size(),0,"cold terminal remains absent");eq(ids.get(),Integer.parseInt(rows.getLast()[3]),"no re-admitted terminal");
        return rows.size();
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockLivingDespawnOrderTest.class.getResourceAsStream("stock-living-despawn-order-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,Boolean.parseBoolean(s[7])?17:10,"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        eq(cases.size(),22,"native routes");
        var root=Files.createTempDirectory("stock-living-despawn");
        int frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                for(var rows:cases.values())frames+=run(level,root.resolve(rows.getFirst()[0]+"-"+rows.getFirst()[1]),rows);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(frames,62,"native turns");System.out.println("22 physical stock despawn lifecycles, 62 native turns: peaceful/distance before death and burn, persistent and unticked controls, cold terminal absent");
    }
}

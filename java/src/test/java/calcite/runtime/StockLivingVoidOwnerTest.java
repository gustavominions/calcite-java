package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual loaded ordinary stock living body, native base damage and timers outside build height. */
public final class StockLivingVoidOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1741,1);
    private static void eq(Object a,Object b,String why){
        if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);
    }
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag initial(String species,int mode,boolean silent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(8.5,mode==2?-128:-129,8.5));f.put("Motion",vec(0,0,0));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(species.equals("chicken")?4:8));f.put("DeathTime",new ShortTag((short)0));
        f.put("HurtTime",new ShortTag((short)0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)(mode==1?1:0)));
        f.put("PortalCooldown",mode==3?new ShortTag((short)7):new IntTag(mode==2?Integer.MAX_VALUE:mode==5?-8:7));
        f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        if(mode==1)f.put("invulnerable_time",new IntTag(9));
        if(mode==5){f.put("attributes",new ListTag(10,List.of()));f.put("FallFlying",new ByteTag((byte)0));}
        if(species.equals("chicken"))f.put("EggLayTime",new IntTag(6000));
        if(mode==4)f.put("active_effects",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:resistance"),"amplifier",new IntTag(4),"duration",new IntTag(240),
                "ambient",new ByteTag((byte)0),"show_particles",new ByteTag((byte)1),"show_icon",new ByteTag((byte)1))))));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,boolean selected)throws Exception{
        return owner(level,disk,ids,seeds,sounds,selected,false);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,boolean selected,boolean uncertain)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var reservations=new StockConstructorReservations(seeds,0);if(uncertain)reservations.uncertain();
            o.bindNativeSavedConstructorReservations(reservations);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();String species=first[0];int mode=Integer.parseInt(first[1]);boolean silent=Boolean.parseBoolean(first[2]);
        var input=initial(species,mode,silent);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1193L,0);
        var o=owner(level,disk,ids,seeds,sounds,selected);int soundCount=0,deaths=0,ticks=0;
        var previous=List.of(input);
        for(var s:rows){
            int turn=Integer.parseInt(s[3]),id=Integer.parseInt(s[4]);String message=species+"/"+mode+"/"+silent+"/"+selected+"/"+turn;
            if(id!=ids.get()){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,sounds,selected);
                eq(disk.read(COL).entities(),previous,message+" native cold input");
            }
            eq(ids.get(),id,message+" constructor count");
            boolean ticking=Boolean.parseBoolean(s[5]),exists=Boolean.parseBoolean(s[6]);
            var active=ticking?List.of(COL):List.<ChunkPos>of();if(ticking)ticks++;
            o.tick(active,Map.of(COL,1L),turn,2);o.flush(turn,()->{});
            var saved=new ItemEntityAnvil(root).read(COL).entities();
            deaths+=Integer.parseInt(s[7]);eq(o.mobDeaths().size(),deaths,message+" native death event");
            int n=Integer.parseInt(s[8]),off=9+n*3;
            eq(sounds.size(),soundCount+n,message+" native sound count");
            for(int i=0;i<n;i++){
                var sound=sounds.get(soundCount+i);
                eq(sound.kind().name(),"minecraft:"+s[9+i*3],message+" native sound");
                eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(s[10+i*3]),message+" native volume");
                eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(s[11+i*3]),message+" native pitch");
            }
            soundCount+=n;
            if(exists){
                eq(saved.size(),1,message+" physical count");var f=saved.getFirst().children();
                var health=new FloatTag(Float.intBitsToFloat(Integer.parseInt(s[off])));
                eq(f.get("Health"),health,message+" health");
                eq(f.get("DeathTime"),new ShortTag(Short.parseShort(s[off+1])),message+" deathTime");
                eq(f.get("HurtTime"),new ShortTag(Short.parseShort(s[off+2])),message+" hurtTime");
                eq(o.residentDamageCooldown(ID),Integer.parseInt(s[off+3]),message+" damageCooldown");
                int portal=Integer.parseInt(s[off+4]),unhurt=Integer.parseInt(s[off+5]);
                eq(f.get("PortalCooldown"),new IntTag(portal),message+" portalCooldown");
                eq(f.get("invulnerable_time"),unhurt>0?new IntTag(unhurt):null,message+" unhurt");
                eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseUnsignedLong(s[off+6]),message+" native raw random");
                eq(f.get("Pos"),input.children().get("Pos"),message+" feet exact");
                eq(f.get("Motion"),input.children().get("Motion"),message+" no knockback");
                eq(f.get("Invulnerable"),input.children().get("Invulnerable"),message+" permanent flag");
                eq(f.get("AbsorptionAmount"),input.children().get("AbsorptionAmount"),message+" absorption");
                if(!ticking)eq(saved,previous,message+" unticked whole root");
                if(mode==4){
                    var fx=(CompoundTag)((ListTag)f.get("active_effects")).elements().getFirst();
                    eq(fx.children().get("duration"),new IntTag(240-ticks),message+" effect duration");
                }
            }else{
                eq(saved,List.of(),message+" terminal physical record");eq(o.mobViews().size(),0,message+" retired");
                eq(o.bodyRandomState(ID),Optional.empty(),message+" no retained RNG");
            }
            eq(o.views().size(),0,message+" no drop");eq(o.orbViews().size(),0,message+" no XP");
            eq(ids.get(),id,message+" no additional constructor");
            previous=saved;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,sounds,selected);
        eq(o.mobViews().size(),previous.size(),"cold terminal/body count");eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"cold entire row");
        return rows.size();
    }
    private static void uncertain(TicketedStockLevel level,Path root)throws Exception{
        var fields=new LinkedHashMap<String,Tag>(initial("cow",2,false).children());
        fields.put("Health",new FloatTag(10));fields.put("PortalCooldown",new IntTag(0));
        for(String key:List.of("AbsorptionAmount","CanPickUpLoot","LeftHanded"))fields.remove(key);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var o=owner(level,disk,new AtomicInteger(),new RegionCounters.Seeds(1193L,0),sounds,true,true);
        o.tick(List.of(COL),1,2);o.flush(1,()->{});
        eq(o.mobViews().size(),1,"uncertain body still uses ordinary admission");
        eq(o.bodyRandomState(ID),Optional.empty(),"no guessed private constructor");eq(sounds.size(),0,"uncertain no guessed sound");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockLivingVoidOwnerTest.class.getResourceAsStream("stock-living-void-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,9+Integer.parseInt(s[8])*3+(Boolean.parseBoolean(s[6])?7:0),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);
            }
        }
        eq(cases.size(),74,"native routes");
        var root=Files.createTempDirectory("stock-living-void");int frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                uncertain(level,root.resolve("uncertain"));
                for(var rows:cases.values()){
                    if(args.length>0&&!rows.getFirst()[0].equals(args[0]))continue;
                    var s=rows.getFirst();
                    for(boolean selected:List.of(false,true))frames+=run(level,root.resolve(s[0]+"-"+s[1]+"-"+s[2]+"-"+selected),rows,selected);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0)eq(frames,3668,"native turns");System.out.println("stock living void and portal timers: "+frames+" physical native frames over both constructor owners");
    }
}

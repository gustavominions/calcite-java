package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;

/** Actual loaded chicken constructor timer and pre-lay body RNG; no production lay RNG activation. */
public final class StockProductionChickenIdleFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(80,90),DUE=new ChunkPos(83,90),CTRL=new ChunkPos(83,91);
    private static final long NOW=45678L,GOLDEN=0x9e3779b97f4a7c15L;
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private record Case(int index,ChunkPos column,double x,double z,String variant,String voice,Integer timer,boolean silent) {
        UUID uuid(){return new UUID(1739,index);}
        Vec3 at(){return new Vec3(column.x()*16+x,75,column.z()*16+z);}
    }
    private static final List<Case> CASES=List.of(new Case(1,C,4.5,4.5,"warm","classic",null,false),
            new Case(2,C,11.5,4.5,"cold","picky",1100,false),
            new Case(3,C,4.5,11.5,"temperate","picky",1000,true));
    private static final Case LAY=new Case(4,DUE,8.5,8.5,"warm","classic",121,false);
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(Case c){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:chicken"));f.put("UUID",LiveItemEntities.uuidTag(c.uuid()));
        f.put("Pos",vector(c.at()));f.put("Motion",vector(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(13),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("variant",new StringTag("minecraft:"+c.variant));f.put("sound_variant",new StringTag("minecraft:"+c.voice));
        if(c.timer!=null)f.put("EggLayTime",new IntTag(c.timer));if(c.silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static CompoundTag control(int id,String key,Tag value){
        var c=new Case(id,CTRL,3.5+(id-5)%4*3,5.5+(id-5)/4*4,"temperate","classic",500,false);
        var fields=new LinkedHashMap<>(row(c).children());fields.put(key,value);return new CompoundTag(fields);
    }
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=5;dx++)for(int dz=-2;dz<=3;dz++){
            var c=new ChunkPos(C.x()+dx,C.z()+dz);
            var rows=c.equals(C)?CASES.stream().map(StockProductionChickenIdleFixture::row).toList():
                    c.equals(DUE)?List.of(row(LAY)):c.equals(CTRL)?List.of(
                            control(5,"IsChickenJockey",new ByteTag((byte)1)),
                            control(6,"EggLayTime",new ShortTag((short)500)),
                            control(7,"EggLayTime",new IntTag(12000)),
                            control(8,"Age",new IntTag(-1)),
                            control(9,"variant",new StringTag("fixture:unproved")),
                            control(10,"EggLayTime",new IntTag(0))):List.<CompoundTag>of();
            StockProductionConstructorFixture.seed(root,DIM,c,null,List.of(),rows);
        }
    }
    private static long stream(int count){return NOW+1+GOLDEN*count;}
    private static final class Model {
        final Case c;final int id;final Random rnd;
        int quiet,turns,timer;
        private static Random initial(int id){var r=new Random(RegionCounters.mix(stream(id)));r.nextLong();r.nextLong();r.nextFloat();return r;}
        Model(Case c,int id,Integer saved){
            this.c=c;this.id=id;rnd=initial(id);int nativeTimer=6000+rnd.nextInt(6000);timer=saved==null?nativeTimer:saved;
        }
        Optional<Float> next(){
            check(timer>1,"model must end before lay");timer--;turns++;
            boolean due=rnd.nextInt(1000)<quiet;quiet++;
            if(!due)return Optional.empty();quiet=-120;float pitch=(rnd.nextFloat()-rnd.nextFloat())*.2F+1F;
            return c.silent?Optional.empty():Optional.of(pitch);
        }
        void verify(LiveItemEntities items){
            var actual=items.savedResidentAmbientRandomState(c.uuid()).orElseThrow();
            var witness=initial(id);witness.nextInt(6000);int q=0;
            for(int t=0;t<turns;t++){boolean due=witness.nextInt(1000)<q;q++;if(due){q=-120;witness.nextFloat();witness.nextFloat();}}
            eq(WorldgenRandom.Legacy.fromState(actual).nextLong(),witness.nextLong(),"exact native private continuation");
            eq(items.bodyRandomState(c.uuid()),Optional.empty(),"general body RNG stays legacy");
            var mob=items.mobViews().stream().filter(x->x.uuid().equals(c.uuid())).findFirst().orElseThrow();
            eq(mob.entity(),id,"native constructor id");eq(mob.position(),c.at(),"still physical position");eq(mob.velocity(),ZERO,"still physical motion");
        }
    }
    private static int sounds;
    private static void tick(LiveItemEntities items,LiveBlockPublications pub,ChunkPos c,List<Model> models,int tick)throws Exception{
        var expected=new ArrayList<Map.Entry<Model,Float>>();
        for(var m:models)m.next().ifPresent(p->expected.add(Map.entry(m,p)));
        items.tick(List.of(c),Map.of(c,1L),tick,2);
        var actual=pub.drain();eq(actual.size(),expected.size(),"native pre-lay sound publication count");
        for(int i=0;i<expected.size();i++){
            var m=expected.get(i).getKey();var p=m.c.at();String name="minecraft:entity.chicken"+(m.c.voice.equals("picky")?"_picky":"")+".ambient";
            var packet=new PlaySoundPackets.At(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(name)),
                    PlaySoundPackets.Source.NEUTRAL,PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),1F,expected.get(i).getValue(),RegionCounters.mix(GOLDEN*(++sounds)));
            check(Arrays.equals(actual.get(i).body(),packet.encode()),"exact native positional sound bytes");
        }
        for(var m:models)m.verify(items);
    }
    private static CompoundTag saved(ItemEntityAnvil disk,Case c)throws Exception{
        return disk.read(c.column).entities().stream().filter(r->c.uuid().equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void flush(LiveItemEntities items,ItemEntityAnvil disk,List<Model> models,int tick)throws Exception{
        items.flush(tick,()->{});
        for(var m:models){
            var f=saved(disk,m.c).children();
            eq(f.get("EggLayTime"),new IntTag(m.timer),"exact physical saved countdown");
            check(!f.containsKey("ambient_sound_time")&&!f.containsKey("AmbientSoundTime"),"transient ambient clock serialized");
        }
    }
    public static void oldProbe(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,C)){
            owner.handedMillis(NOW);var items=owner.liveItems(DIM).orElseThrow();items.activate(C);
            var m=new Model(CASES.getFirst(),1,null);items.tick(List.of(C),1,2);items.flush(1,()->{});
            eq(saved(save.stockEntityStorage(DIM),m.c).children().get("EggLayTime"),new IntTag(m.timer-1),"absent timer uses native constructor, not legacy UUID seed");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        sounds=0;var items=owner.liveItems(DIM).orElseThrow();var disk=save.stockEntityStorage(DIM);
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,C)){
            owner.handedMillis(NOW);items.activate(C);
            var models=new ArrayList<Model>();for(int i=0;i<3;i++){var c=CASES.get(i);models.add(new Model(c,i+1,c.timer));models.getLast().verify(items);}
            eq(save.stockConstructorSeeds().snapshot().next(),stream(3),"one ordered constructor each");
            for(int t=1;t<=400;t++)tick(items,pub,C,models,t);
            flush(items,disk,models,400);eq(items.views().size(),0,"no lay before due");
            items.unload(C);items.activate(C);
            for(int i=0;i<3;i++)models.set(i,new Model(models.get(i).c,i+4,models.get(i).timer));
            for(int t=401;t<=500;t++)tick(items,pub,C,models,t);
            flush(items,disk,models,500);eq(save.stockConstructorSeeds().snapshot().next(),stream(6),"cold roots keep timers and restart native private source");
        }
        try(var held=StockProductionConstructorFixture.hold(owner,DIM,DUE)){
            items.activate(DUE);var model=new Model(LAY,7,LAY.timer);model.verify(items);
            for(int t=1;t<=120;t++)tick(items,pub,DUE,List.of(model),t);
            flush(items,disk,List.of(model),120);eq(items.views().size(),0,"no lay at timer one");
            items.tick(List.of(DUE),Map.of(DUE,1L),121,2);items.flush(121,()->{});
            eq(items.savedResidentAmbientRandomState(LAY.uuid()),Optional.empty(),"private receipt retires before unsupported fresh lay");
            var eggs=items.views();eq(eggs.size(),1,"existing legacy egg path still runs");
            eq(eggs.getFirst().stack().item(),StockItemData.id("minecraft:brown_egg"),"legacy variant egg preserved");
            eq(items.bodyRandomState(eggs.getFirst().uuid()),Optional.empty(),"fresh item private RNG still disabled");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(8),"known constructor reservation only, no new draw");
            eq(disk.read(DUE).entities().size(),2,"legacy egg and chicken still persisted");
            pub.drain();
            items.tick(List.of(DUE),Map.of(DUE,1L),122,2);
            eq(items.savedResidentAmbientRandomState(LAY.uuid()),Optional.empty(),"private receipt never restarts after lay");
            var level=owner.level(DIM);StockLocalBlockCommandOwnerTest.load(level,CTRL);level.promoteWaitingBodies();level.settleBetweenTicks();
            items.activate(CTRL);
            for(int i=5;i<=10;i++)eq(items.savedResidentAmbientRandomState(new UUID(1739,i)),Optional.empty(),"noncanonical chicken refused "+i);
        }
        check(sounds>2,"insufficient ambient sounds");
        System.out.println("actual saved chickens: 1620 native pre-lay body turns, "+sounds+" exact ambient packets, three physical cold constructors and saved timers, six malformed/jockey/baby/variant refusals; first due retires private source and preserves prior legacy egg birth");
    }
    public static void coldLease(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,boolean recording)throws Exception{
        sounds=0;var items=owner.liveItems(DIM).orElseThrow();
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,C)){
            owner.handedMillis(NOW);items.activate(C);
            if(recording){
                for(var c:CASES)eq(items.savedResidentAmbientRandomState(c.uuid()),Optional.empty(),"recording native private receipt still refused");
                eq(save.stockConstructorSeeds().snapshot().next(),0L,"recording source untouched");return;
            }
            var disk=save.stockEntityStorage(DIM);var models=new ArrayList<Model>();
            for(int i=0;i<3;i++){var c=CASES.get(i);int value=((IntTag)saved(disk,c).children().get("EggLayTime")).value();models.add(new Model(c,i+1,value));}
            for(int t=1;t<=90;t++)tick(items,pub,C,models,t);
            flush(items,disk,models,90);eq(save.stockConstructorSeeds().snapshot().next(),stream(3),"new exclusive native constructor order");
        }
        System.out.println("fresh exclusive physical lease: 270 exact pre-lay turns, "+sounds+" positional packets, three persisted timers and fresh private receipts");
    }
}

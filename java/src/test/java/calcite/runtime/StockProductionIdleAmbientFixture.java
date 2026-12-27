package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;

/** Actual saved ordinary private constructor receipt, idle-only native body sound turns. */
public final class StockProductionIdleAmbientFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(80,90),CTRL=new ChunkPos(83,90),UNCERTAIN=new ChunkPos(84,90);
    private static final long NOW=56789L,GOLDEN=0x9e3779b97f4a7c15L;
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private record Case(String species,String variant,String sound,float volume,boolean silent,double x,double z){}
    private static final List<Case> CASES=List.of(new Case("cow","moody","cow_moody",.4F,false,3.5,3.5),
            new Case("pig","big","pig_big",1F,false,12.5,3.5),new Case("sheep","classic","sheep",1F,false,3.5,12.5),
            new Case("mooshroom","classic","cow",.4F,true,12.5,12.5));
    private static Vec3 at(Case c){return new Vec3(C.x()*16+c.x,75,C.z()*16+c.z);}
    private static UUID uuid(int index){return new UUID(158,index);}
    private static void eq(Object got,Object expected,String why){if(!Objects.equals(got,expected))throw new AssertionError(why+": "+got+" != "+expected);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(int i,Case c,Vec3 p){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+c.species));f.put("UUID",LiveItemEntities.uuidTag(uuid(i)));
        f.put("Pos",vector(p));f.put("Motion",vector(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(13),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));if(c.silent)f.put("Silent",new ByteTag((byte)1));
        if(c.species.equals("cow")||c.species.equals("pig")){
            f.put("variant",new StringTag("minecraft:temperate"));f.put("sound_variant",new StringTag("minecraft:"+c.variant));
        }
        if(c.species.equals("sheep"))f.put("Color",new ByteTag((byte)0));
        if(c.species.equals("mooshroom"))f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static CompoundTag control(int id,double x,double z,String key,Tag value){
        var f=new LinkedHashMap<>(row(id,CASES.getFirst(),new Vec3(CTRL.x()*16+x,75,CTRL.z()*16+z)).children());
        if(key!=null)f.put(key,value);return new CompoundTag(f);
    }
    public static void prepare(Path root)throws Exception{
        var rows=new ArrayList<CompoundTag>();for(int i=0;i<4;i++)rows.add(row(i+1,CASES.get(i),at(CASES.get(i))));
        for(int dx=-2;dx<=4;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(C.x()+dx,C.z()+dz);
            if(col.equals(C)||col.equals(CTRL)||col.equals(UNCERTAIN))continue;
            StockProductionConstructorFixture.seed(root,DIM,col,null,List.of(),List.of());
        }
        StockProductionConstructorFixture.seed(root,DIM,C,null,List.of(),rows);
        // Canonical peers in actual contact, plus roots with unproved motion/active AI.
        StockProductionConstructorFixture.seed(root,DIM,CTRL,"water",List.of(),List.of(control(5,6.5,6.5,null,null),
                control(6,6.5,6.5,null,null),control(7,11.5,3.5,"Motion",vector(new Vec3(.001,0,0))),
                control(8,11.5,12.5,"NoAI",new ByteTag((byte)0)),
                control(9,3.5,12.5,"sound_variant",new StringTag("fixture:unproved")),
                control(10,3.5,3.5,"Motion",vector(new Vec3(-0.0,0,0))),
                row(11,CASES.getFirst(),new Vec3(CTRL.x()*16+8.5,64.25,CTRL.z()*16+8.5))));
        var at=new Vec3(UNCERTAIN.x()*16+8.5,75,UNCERTAIN.z()*16+8.5);
        var opaque=new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(uuid(90)),
                "Pos",vector(at),"Motion",vector(ZERO)));
        StockProductionConstructorFixture.seed(root,DIM,UNCERTAIN,null,List.of(),List.of(opaque,row(12,CASES.getFirst(),at)));
    }
    private static long mix(long n){n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;n=(n^(n>>>27))*0x94d049bb133111ebL;return n^(n>>>31);}
    private static long stream(int n){return NOW+1+GOLDEN*n;}
    // Independent java.util.Random scalar implementation of native UUID,
    // Living yaw, ambientSoundTime and f32 voice pitch draw order.
    private static final class Model {
        final Case c;final int index,entity;final Random rnd;int quiet,turns;boolean retired;
        Model(int i,int id){c=CASES.get(i);index=i+1;entity=id;rnd=initial(id);}
        static Random initial(int id){var random=new Random(mix(stream(id)));random.nextLong();random.nextLong();random.nextFloat();return random;}
        Optional<Float> advance(){turns++;int draw=rnd.nextInt(1000);boolean due=draw<quiet;quiet++;
            if(!due)return Optional.empty();quiet=-120;float pitch=(rnd.nextFloat()-rnd.nextFloat())*.2F+1F;
            return c.silent?Optional.empty():Optional.of(pitch);
        }
        void verify(LiveItemEntities owner){
            eq(owner.bodyRandomState(uuid(index)),Optional.empty(),"general body source stays legacy");
            var actual=owner.savedResidentAmbientRandomState(uuid(index));
            if(retired){eq(actual,Optional.empty(),"retired private stream");return;}
            var witness=initial(entity);int timer=0;
            for(int t=0;t<turns;t++){
                boolean due=witness.nextInt(1000)<timer;timer++;
                if(due){timer=-120;witness.nextFloat();witness.nextFloat();}
            }
            eq(WorldgenRandom.Legacy.fromState(actual.orElseThrow()).nextLong(),witness.nextLong(),"exact private source continuation "+index+"/"+turns);
        }
    }
    private static int soundCount;
    private static void turn(LiveItemEntities owner,LiveBlockPublications publications,List<Model> models,int tick)throws Exception{
        var expected=new ArrayList<Map.Entry<Model,Float>>();
        for(var m:models)if(!m.retired)m.advance().ifPresent(p->expected.add(Map.entry(m,p)));
        owner.tick(List.of(C),Map.of(C,1L),tick,2);
        var actual=publications.drain();eq(actual.size(),expected.size(),"source ambient publication count");
        for(int i=0;i<expected.size();i++){
            var m=expected.get(i).getKey();float pitch=expected.get(i).getValue();var packet=actual.get(i);long levelSeed=mix(GOLDEN*(++soundCount));
            var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:entity."+m.c.sound+".ambient")),
                    PlaySoundPackets.Source.NEUTRAL,PlaySoundPackets.Position.fromBlocks(at(m.c).x(),at(m.c).y(),at(m.c).z()),m.c.volume,pitch,levelSeed);
            check(Arrays.equals(packet.body(),sound.encode()),"exact positional sound bytes "+m.index);
            eq(packet.dimension(),DIM,"realm");eq(packet.effect(),at(m.c),"position");eq(packet.radius(),16.0,"existing audience radius");eq(packet.except(),-1,"existing audience exclusion");
        }
        for(var m:models){
            m.verify(owner);var mob=owner.mobViews().stream().filter(v->v.uuid().equals(uuid(m.index))).findFirst().orElseThrow();
            eq(mob.position(),at(m.c),"physical idle position");eq(mob.velocity(),ZERO,"physical idle movement");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld world,SavedWorldStart save,LiveBlockPublications publications)throws Exception{
        soundCount=0;var owner=world.liveItems(DIM).orElseThrow();int exact=0;
        try(var held=StockProductionConstructorFixture.hold(world,DIM,C)){
            world.handedMillis(NOW);owner.activate(C);eq(publications.drain().size(),0,"construction no ambient");
            var models=new ArrayList<Model>();for(int i=0;i<4;i++){
                var m=new Model(i,i+1);models.add(m);m.verify(owner);
                int entity=owner.mobViews().stream().filter(v->v.uuid().equals(uuid(m.index))).findFirst().orElseThrow().entity();
                eq(entity,i+1,"exact ordered entity ID reservation");
            }
            eq(save.stockConstructorSeeds().snapshot().next(),stream(4),"one seed per saved root");
            for(int t=1;t<=400;t++){turn(owner,publications,models,t);exact+=4;}
            owner.flush(400,()->{});eq(save.stockConstructorSeeds().snapshot().next(),stream(4),"ambient no more constructor draws");
            var stored=save.stockEntityStorage(DIM).read(C).entities();eq(stored.size(),4,"four actual saved rows");
            for(var row:stored)check(!row.children().containsKey("ambient_sound_time")&&!row.children().containsKey("AmbientSoundTime"),"transient timer serialized");
            owner.unload(C);owner.activate(C);models.clear();
            for(int i=0;i<4;i++){var m=new Model(i,5+i);models.add(m);m.verify(owner);}
            eq(save.stockConstructorSeeds().snapshot().next(),stream(8),"cold constructor receipt order");
            for(int t=401;t<=520;t++){turn(owner,publications,models,t);exact+=4;}
            // Actual ordinary mutation retires sheep despite continued dry/calm body.
            var sheep=owner.mobViews().stream().filter(v->v.uuid().equals(uuid(3))).findFirst().orElseThrow();
            var target=owner.mobTarget(sheep.entity()).orElseThrow();
            var dyed=owner.dyeSheep(target,new ScalarItemStacks.Stack(StockItemData.id("minecraft:red_dye"),1,List.of()));
            check(dyed!=null,"actual sheep dye did not commit");
            eq(((PlaySoundPackets.FromEntity)PlaySoundPackets.decode(dyed.packet())).seed(),mix(GOLDEN*(++soundCount)),"ordinary dye level sound stream");
            models.get(2).retired=true;
            // Same private retirement used after existing authorized paired interaction.
            var cow=owner.mobViews().stream().filter(v->v.uuid().equals(uuid(1))).findFirst().orElseThrow();
            owner.retireSavedResidentAmbient(owner.mobTarget(cow.entity()).orElseThrow());models.getFirst().retired=true;
            for(int t=521;t<=720;t++){turn(owner,publications,models,t);exact+=2;}
            owner.flush(720,()->{});
            eq(save.stockConstructorSeeds().snapshot().next(),stream(8),"no replacement seed after retirement");
        }
        try(var held=StockProductionConstructorFixture.hold(world,DIM,CTRL);var next=StockProductionConstructorFixture.hold(world,DIM,UNCERTAIN)){
            owner.activate(CTRL);
            check(owner.savedResidentAmbientRandomState(uuid(5)).isPresent()&&owner.savedResidentAmbientRandomState(uuid(6)).isPresent(),"canonical contact bodies missing initial receipt");
            eq(owner.savedResidentAmbientRandomState(uuid(7)),Optional.empty(),"nonzero entry motion never selects");
            eq(owner.savedResidentAmbientRandomState(uuid(8)),Optional.empty(),"active AI never selects");
            eq(owner.savedResidentAmbientRandomState(uuid(9)),Optional.empty(),"unsupported saved sound variant never selects");
            eq(owner.savedResidentAmbientRandomState(uuid(10)),Optional.empty(),"signed-zero noncanonical root never selects");
            check(owner.savedResidentAmbientRandomState(uuid(11)).isPresent(),"canonical wet source initial constructor missing");
            owner.tick(List.of(CTRL),Map.of(CTRL,2L),721,2);
            eq(owner.savedResidentAmbientRandomState(uuid(5)),Optional.empty(),"near actual peer retires");
            eq(owner.savedResidentAmbientRandomState(uuid(6)),Optional.empty(),"near actual peer retires");
            eq(owner.savedResidentAmbientRandomState(uuid(11)),Optional.empty(),"physical fluid contact retires private stream");
            owner.activate(UNCERTAIN);eq(owner.savedResidentAmbientRandomState(uuid(12)),Optional.empty(),"opaque prior root makes seed order uncertain");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(16),"known rows reserve exactly once, opaque no guessed constructor");
        }
        check(soundCount>8,"insufficient actual sounds");
        System.out.println("actual saved stock ambient: "+exact+" exact native idle private turns, "+(soundCount-1)+" exact positional sound packets,4 physical cold constructors, actual interaction/contact withdrawals and uncertain/motion/AI refusals; all other body RNG stays legacy");
    }
    public static void coldLease(PreparedCohortService.TicketedWorld world,SavedWorldStart save,LiveBlockPublications publications)throws Exception{
        soundCount=0;
        try(var held=StockProductionConstructorFixture.hold(world,DIM,C)){
            var owner=world.liveItems(DIM).orElseThrow();world.handedMillis(NOW);owner.activate(C);
            eq(publications.drain().size(),0,"cold lease construction no ambient");
            var models=new ArrayList<Model>();for(int i=0;i<4;i++){var m=new Model(i,i+1);models.add(m);m.verify(owner);}
            eq(save.stockConstructorSeeds().snapshot().next(),stream(4),"new physical exclusive lease constructor source");
            for(int t=1;t<=150;t++)turn(owner,publications,models,t);
            eq(save.stockConstructorSeeds().snapshot().next(),stream(4),"new lease private draws do not consume counter");
            owner.flush(150,()->{});
        }
        System.out.println("actual reopened exclusive save:4 fresh canonical constructors/600 exact private turns, "+soundCount+" exact native sound publications");
    }
    public static void oldProbe(PreparedCohortService.TicketedWorld world,LiveBlockPublications publications)throws Exception{
        try(var held=StockProductionConstructorFixture.hold(world,DIM,C)){
            var owner=world.liveItems(DIM).orElseThrow();world.handedMillis(NOW);owner.activate(C);publications.drain();
            int heard=0;for(int t=1;t<=400;t++){owner.tick(List.of(C),Map.of(C,1L),t,2);heard+=publications.drain().size();}
            check(heard>0,"historical actual factory produced no ordinary saved idle ambient publications");
        }
    }
    public static void legacy(PreparedCohortService.TicketedWorld world,SavedWorldStart save)throws Exception{
        try(var held=StockProductionConstructorFixture.hold(world,DIM,C)){
            var owner=world.liveItems(DIM).orElseThrow();owner.activate(C);
            for(int i=1;i<=4;i++)eq(owner.savedResidentAmbientRandomState(uuid(i)),Optional.empty(),"recording private receipt refused");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"recorded ordinary source unused");
        }
    }
}
